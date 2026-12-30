package com.incedo.spacio.core

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.Path
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Bewaart wat er over een bestand berekend is tussen scans, gekoppeld aan grootte, wijzigingstijd en bestandsnummer. */
interface HashCache {
    fun find(path: String, fingerprint: Fingerprint): String?
    fun save(path: String, fingerprint: Fingerprint, hash: String)

    /** Schrijft weg wat [save] nog vasthield. */
    fun flush() = Unit

    object None : HashCache {
        override fun find(path: String, fingerprint: Fingerprint): String? = null
        override fun save(path: String, fingerprint: Fingerprint, hash: String) = Unit
    }
}

/**
 * Zoekt gelijke bestanden: eerst op grootte, dan op een klein stuk van begin, midden en eind, en pas dan op de hele inhoud.
 * Alleen bestanden waarvan elke byte gelezen is, heten gelijk. Vlak voor het opruimen vergelijkt de app ze nog een keer byte voor byte.
 */
class Comparer(
    private val cache: HashCache = HashCache.None,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Zo lang mag een bestand stilstaan voordat de app het overslaat. */
    private val patienceMillis: Long = 30_000,
    private val videos: SimilarVideos.Answer = SimilarVideos.Mac,
) {
    suspend fun compare(
        scan: ScanResult,
        nas: ScanResult?,
        rules: Rules,
        /** Of ook naar gelijkende foto's en video's gezocht wordt. */
        findSimilar: Boolean = true,
        /** Krijgt de exacte kopieën, terwijl het zoeken naar gelijkende foto's en video's nog loopt. */
        onExact: suspend (Comparison) -> Unit = {},
        onProgress: (text: String) -> Unit = {},
    ): Comparison = withContext(dispatcher) {
        try {
            Run(rules, onProgress).compare(scan, nas, findSimilar, onExact)
        } finally {
            cache.flush()
        }
    }

    private inner class Run(val rules: Rules, val onProgress: (String) -> Unit) {
        val uncertain: MutableMap<String, String> = ConcurrentHashMap()
        val samples: MutableMap<String, String> = ConcurrentHashMap()
        val hashes: MutableMap<String, String> = ConcurrentHashMap()
        val local = Semaphore(Scanner.PARALLEL)
        // Een netwerkschijf wordt van veel tegelijk lezen juist trager.
        val remote = Semaphore(3)
        val lastReport = AtomicLong()

        suspend fun compare(scan: ScanResult, nas: ScanResult?, findSimilar: Boolean, onExact: suspend (Comparison) -> Unit): Comparison {
            val files = scan.counted.filter { it.size > 0 && it.protection == null }
            val duplicates = duplicates(files)
            val copies = if (nas == null) emptyMap() else nasCopies(files.filter { rules.selectionBlocker(it) == null }, nas)
            val exact = Comparison(
                duplicates = duplicates, uncertain = uncertainFiles(), nasCopies = copies, nasChecked = nas != null, nasFiles = nas?.counted.orEmpty(), exactDone = true,
            )
            cache.flush()
            onExact(exact)
            if (!findSimilar) return exact
            val media = Media(cache, patienceMillis, uncertain) { done, total, what, path -> report { "Gelijkende $what zoeken: $done van $total, bij ${path.substringAfterLast('/')}" } }
            val similar = SimilarVideos.find(files, duplicates, media, videos) + SimilarImages.find(files, duplicates, media)
            return exact.copy(similar = similar, uncertain = uncertainFiles(), similarDone = true)
        }

        private fun uncertainFiles() = uncertain.map { UncertainFile(it.key, it.value) }.sortedBy { it.path }

        private suspend fun duplicates(files: List<FileEntry>): List<DuplicateGroup> {
            val sameSize = files.groupBy { it.size }.values.filter { it.size > 1 }
            val sampled = sameSize.flatten().filter { it.size > SAMPLE_FROM }
            each(sampled, local, { "Vluchtig vergelijken" }) { sample(it) }
            val equalSamples = sameSize.flatMap { group ->
                if (group[0].size <= SAMPLE_FROM) listOf(group)
                else group.filter { it.path in samples }.groupBy { samples[it.path] }.values.filter { it.size > 1 }
            }
            readAll(equalSamples.flatten(), local)
            return equalSamples.flatMap { group -> group.filter { it.path in hashes }.groupBy { hashes.getValue(it.path) }.entries }
                .filter { it.value.size > 1 }
                .map { (hash, equal) ->
                    val (keep, reason) = rules.suggestKeep(equal)
                    val own = equal.mapNotNull { file -> MacClone.privateBytes(file.path)?.takeIf { it < file.allocated }?.let { file.path to it } }.toMap()
                    DuplicateGroup(hash, listOf(keep) + (equal - keep).sortedBy { it.path }, keep, reason, own)
                }
                .sortedWith(compareByDescending<DuplicateGroup> { it.extraBytes }.thenBy { it.hash })
        }

        private suspend fun nasCopies(files: List<FileEntry>, nas: ScanResult): Map<String, String> {
            val nasBySize = nas.counted.groupBy { it.size }
            val candidates = files.filter { it.size in nasBySize }
            val options = candidates.mapTo(HashSet()) { it.size }.flatMap { nasBySize.getValue(it) }
            each(candidates, local, { "Vluchtig vergelijken" }) { sample(it) }
            each(options, remote, { "NAS vluchtig vergelijken" }) { sample(it) }
            val here = candidates.mapNotNullTo(HashSet()) { samples[it.path] }
            val there = options.filter { samples[it.path] in here }.groupBy { samples.getValue(it.path) }
            val likely = candidates.filter { samples[it.path] in there }
            readAll(likely, local)
            readAll(there.values.flatten(), remote)
            // Een bestand met dezelfde naam is het waarschijnlijkst, dus dat komt eerst.
            return likely.mapNotNull { file ->
                val hash = hashes[file.path] ?: return@mapNotNull null
                there.getValue(samples.getValue(file.path)).filter { hashes[it.path] == hash }.maxByOrNull { it.name == file.name }?.let { file.path to it.path }
            }.toMap()
        }

        private suspend fun sample(file: FileEntry) {
            if (file.path !in samples) guarded(file.path) {
                samples[file.path] = TimeLimit.run(file.path, patienceMillis) {
                    val path = Path(file.path)
                    val fingerprint = Fingerprint.of(path) ?: throw FileChangedException(path)
                    // Ook dit onthouden, zodat bijwerken alleen nieuwe en gewijzigde bestanden hoeft te openen.
                    cache.find("vluchtig:${file.path}", fingerprint) ?: Content.sample(path).also { cache.save("vluchtig:${file.path}", fingerprint, it) }
                } + file.size
            }
        }

        /** Leest elk bestand helemaal, behalve als het sinds de vorige keer niet veranderde. */
        private suspend fun readAll(files: List<FileEntry>, limit: Semaphore) {
            val todo = files.filter { it.path !in hashes }
            val total = todo.sumOf { it.size }
            val read = AtomicLong()
            // Grote bestanden eerst, zodat er aan het eind niet één grote overblijft.
            each(todo.sortedByDescending { it.size }, limit, { "${formatBytes(read.get().coerceAtMost(total))} van ${formatBytes(total)} vergeleken" }) { file ->
                val own = AtomicLong()
                guarded(file.path) {
                    hashes[file.path] = TimeLimit.run(file.path, patienceMillis, own::get) {
                        val path = Path(file.path)
                        val fingerprint = Fingerprint.of(path) ?: throw FileChangedException(path)
                        cache.find(file.path, fingerprint) ?: Content.digest(path) { own.addAndGet(it.toLong()); read.addAndGet(it.toLong()) }.also { cache.save(file.path, fingerprint, it) }
                    }
                }
                read.addAndGet((file.size - own.get()).coerceAtLeast(0))
            }
        }

        private suspend fun each(files: List<FileEntry>, limit: Semaphore, text: () -> String, action: suspend (FileEntry) -> Unit) = coroutineScope {
            val done = AtomicInteger()
            files.map { file ->
                async {
                    limit.withPermit {
                        report { "${text()}, ${done.get()} van ${files.size} bestanden, bij ${file.name}" }
                        action(file)
                        done.incrementAndGet()
                    }
                }
            }.awaitAll()
        }

        private inline fun report(text: () -> String) {
            val now = System.nanoTime()
            val before = lastReport.get()
            if (now - before > 100_000_000 && lastReport.compareAndSet(before, now)) onProgress(text())
        }

        private inline fun guarded(path: String, block: () -> Unit) {
            try {
                block()
            } catch (_: FileChangedException) {
                uncertain[path] = "Gewijzigd tijdens scan"
            } catch (_: NoAnswerException) {
                uncertain[path] = NO_ANSWER
            } catch (_: IOException) {
                uncertain[path] = "Niet leesbaar tijdens scan"
            }
        }
    }

    internal companion object {
        /** Kleinere bestanden zijn in één keer helemaal gelezen. */
        const val SAMPLE_FROM = 64 * 1024L
        const val NO_ANSWER = "Overgeslagen, want het bestand gaf te lang geen antwoord"
    }
}
