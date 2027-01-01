package com.incedo.spacio.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Leest een map met meerdere mappen tegelijk, zonder iets te wijzigen. Annuleren kan op elk moment. */
class Scanner(
    private val home: String = System.getProperty("user.home"),
    /**
     * Kleinere bestanden tellen wel mee in hun map, maar krijgen geen eigen regel. Dat houdt miljoenen bestanden
     * werkbaar.
     */
    private val smallFileBytes: Long = 0,
    private val now: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(PARALLEL),
    private val freeSpace: (Path) -> Long = { Files.getFileStore(it).usableSpace },
) {
    private class Bucket {
        val bytes = AtomicLong()
        val count = AtomicInteger()
    }

    /**
     * In deze mappen staat van alles door elkaar. Eén los projectbestand maakt ze nog geen project, anders zou je hele
     * thuismap op slot gaan.
     */
    private val general =
        setOf(home) + listOf("Desktop", "Documents", "Downloads", "Movies", "Music", "Pictures").map { "$home/$it" }

    private inner class Run(val scope: CoroutineScope, val root: String, val onProgress: (Int) -> Unit) {
        val files = ConcurrentLinkedQueue<FileEntry>()
        val small = ConcurrentHashMap<String, Bucket>()
        val unreadable = ConcurrentLinkedQueue<String>()
        val projects = ConcurrentHashMap.newKeySet<String>()!!
        val recentFolders = ConcurrentHashMap.newKeySet<String>()!!
        val links = AtomicInteger()
        val count = AtomicInteger()
        val linked = ConcurrentHashMap.newKeySet<Long>()!!
        val recent = now() - ACTIVE_DAYS * DAY_MILLIS
        val synced = SyncFolders.read(home).paths

        /**
         * [bucket] is de map waar losse kleine bestanden bij tellen. [closed] betekent dat de hele map als één geheel
         * telt.
         */
        fun folder(path: String, device: Int?, bucket: String, depth: Int, closed: Boolean) {
            scope.launch {
                scope.ensureActive()
                val items = try {
                    FolderReader.read(path)
                } catch (_: IOException) {
                    unreadable += path
                    return@launch
                }
                val prefix = path.trimEnd('/') + "/"
                if (path !in general && items.any { isProjectMarker(it.name) }) projects += path
                val inside =
                    PathProtection.of(prefix + "x", home)
                        ?: if (synced.any { isWithin(path, it) }) Protection.Synced else null
                for (item in items) {
                    val child = prefix + item.name
                    when (item.type) {
                        Item.Type.Link -> links.incrementAndGet()

                        Item.Type.Other -> Unit

                        Item.Type.File -> file(child, item, bucket, closed, inside)

                        Item.Type.Folder -> {
                            // Andere schijven horen er niet bij, en een map die alleen in de cloud staat zou door lezen
                            // gedownload worden.
                            if (item.cloudOnly || (device != null && item.device != device)) continue
                            val protection = PathProtection.of(child, home)
                            val whole =
                                closed || protection == Protection.ManagedLibrary ||
                                    protection == Protection.ProjectInternals
                            val deepSystem = protection == Protection.System && depth > 3
                            folder(
                                child,
                                item.device,
                                if ((closed || deepSystem) && smallFileBytes > 0) bucket else child,
                                depth + 1,
                                whole,
                            )
                        }
                    }
                }
            }
        }

        private fun file(path: String, item: Item, bucket: String, closed: Boolean, protection: Protection?) {
            val total = count.incrementAndGet()
            if (total % 2000 == 0) onProgress(total)
            if (item.modifiedMillis >= recent) recentFolders += path.substringBeforeLast('/')
            // Een kleine foto telt wel los mee, want die kan op een andere foto lijken.
            val comparable = item.size >= SMALL_PICTURE_BYTES && isPicture(item.name)
            if (smallFileBytes > 0 && (closed || (item.size < smallFileBytes && !comparable))) {
                if (item.links > 1 && !linked.add(item.inode)) return
                small.getOrPut(bucket) { Bucket() }.let {
                    it.bytes.addAndGet(item.allocated)
                    it.count.incrementAndGet()
                }
                return
            }
            files += FileEntry(
                path = path,
                size = item.size,
                allocated = item.allocated,
                modifiedMillis = item.modifiedMillis,
                fileId = item.inode.toString(),
                primaryLink = item.links <= 1,
                protection =
                protection ?: PathProtection.of(path, home) ?: if (item.cloudOnly) Protection.CloudOnly else null,
            )
        }
    }

    suspend fun scan(root: Path, onProgress: (files: Int) -> Unit = {}): ScanResult = withContext(dispatcher) {
        coroutineContext.ensureActive()
        val start = root.toString()
        val run: Run
        coroutineScope {
            run = Run(this, start, onProgress)
            run.folder(start, null, start, 0, closed = false)
        }
        onProgress(run.count.get())

        // Van harde koppelingen telt er één mee: steeds het eerste pad, zodat elke scan dezelfde keuze maakt.
        val seen = HashSet<String>()
        val files = run.files.sortedBy { it.path }.map {
            if (it.primaryLink) {
                it
            } else {
                it.copy(primaryLink = it.fileId.toLong() !in run.linked && seen.add(it.fileId))
            }
        }
        ScanResult(
            root = start,
            files = markActiveProjects(files, run.projects, run.recentFolders, start),
            small = run.small.mapValues { (_, bucket) -> SmallFiles(bucket.bytes.get(), bucket.count.get()) },
            unreadable = run.unreadable.sorted(),
            skippedLinks = run.links.get(),
            finishedAtMillis = now(),
            freeBytes = freeSpace(root),
            projects = run.projects.toSet(),
            synced = run.synced,
        )
    }

    /** Een project is actief als er in de afgelopen 30 dagen een bestand in wijzigde. */
    private fun markActiveProjects(
        files: List<FileEntry>,
        projects: Set<String>,
        recentFolders: Set<String>,
        root: String,
    ): List<FileEntry> {
        if (projects.isEmpty()) return files
        val projectByFolder = HashMap<String, String?>()
        fun projectOf(folder: String): String? = projectByFolder.getOrPut(folder) {
            when {
                folder in projects -> folder
                folder == root || !folder.startsWith(root) || '/' !in folder.drop(1) -> null
                else -> projectOf(folder.substringBeforeLast('/'))
            }
        }
        val active = recentFolders.mapNotNullTo(HashSet()) { projectOf(it) }
        return files.map { if (projectOf(it.parent) in active) it.copy(inActiveProject = true) else it }
    }

    private fun isPicture(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in SimilarImages.readable

    private fun isProjectMarker(name: String): Boolean =
        name in markerNames || name.substringAfterLast('.', "").lowercase() in markerExtensions

    companion object {
        /** De miljoenen snippers van pakketten blijven hieronder. */
        const val SMALL_FILE_BYTES = 256_000L

        /** Foto's uit bijvoorbeeld WhatsApp zijn klein, maar wel de moeite van vergelijken waard. */
        private const val SMALL_PICTURE_BYTES = 40_000L
        internal val PARALLEL = Runtime.getRuntime().availableProcessors().coerceIn(4, 16)
        private const val ACTIVE_DAYS = 30L
        private val markerNames = setOf(
            ".git", "package.json", "build.gradle", "build.gradle.kts", "pom.xml", "Cargo.toml", "pyproject.toml",
            "Package.swift", "go.mod",
        )
        private val markerExtensions =
            setOf("fcpbundle", "prproj", "drp", "aep", "logicx", "als", "blend", "xcodeproj", "indd")
    }
}

internal fun Path.isPlainDirectory(): Boolean = Files.isDirectory(this, LinkOption.NOFOLLOW_LINKS)
