package com.incedo.spacio.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.Path

/**
 * Leest kenmerken van foto's en video's. Wat al eens berekend is, komt uit de index, en een bestand dat blijft hangen
 * valt af.
 */
internal class Media(
    private val cache: HashCache,
    private val patienceMillis: Long,
    private val uncertain: MutableMap<String, Message>,
    private val onProgress: (done: Int, total: Int, progressKey: String, path: String) -> Unit = { _, _, _, _ -> },
) {
    /** Geeft per bestand het antwoord van [read], of null als het bestand niet te lezen is. */
    suspend fun read(
        files: List<FileEntry>,
        kind: String,
        progressKey: String,
        parallel: Int,
        read: (String) -> String?,
    ): Map<FileEntry, String> = coroutineScope {
        val limit = Semaphore(parallel)
        val done = AtomicInteger()
        val stuck = AtomicInteger()
        files.map { file ->
            async {
                limit.withPermit {
                    onProgress(done.get(), files.size, progressKey, file.path)
                    file to one(file, kind, stuck, read).also { done.incrementAndGet() }
                }
            }
        }.awaitAll().mapNotNull { (file, answer) -> answer?.let { file to it } }.toMap()
    }

    private suspend fun one(file: FileEntry, kind: String, stuck: AtomicInteger, read: (String) -> String?): String? {
        val fingerprint = runCatching { Fingerprint.of(Path(file.path)) }.getOrNull() ?: return null
        // Een pad begint altijd met een schuine streep, dus deze sleutel botst nooit met de hash van de inhoud.
        val key = "$kind:${file.path}"
        val answer = cache.find(key, fingerprint) ?: run {
            // Blijven er meer hangen, dan ligt het aan macOS zelf en heeft doorgaan geen zin.
            if (stuck.get() >= MAX_STUCK) return null
            try {
                TimeLimit.run(file.path, patienceMillis) { runCatching { read(file.path) }.getOrNull() } ?: UNREADABLE
            } catch (_: NoAnswerException) {
                stuck.incrementAndGet()
                STUCK
            }.also { cache.save(key, fingerprint, it) }
        }
        if (answer == STUCK) uncertain[file.path] = Comparer.NO_ANSWER
        return answer.takeIf { it != STUCK && it != UNREADABLE }
    }

    private companion object {
        const val MAX_STUCK = 5
        const val STUCK = "vast"
        const val UNREADABLE = "-"
    }
}
