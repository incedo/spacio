package com.incedo.spacio.core

enum class FileKind(val label: String) {
    Video("Video"), Photo("Foto"), Audio("Audio"), Archive("Archief"), Document("Document"), Other("Overig");

    companion object {
        private val byExtension = buildMap {
            listOf("mov", "mp4", "m4v", "mkv", "avi", "mxf", "webm", "mpg").forEach { put(it, Video) }
            listOf("jpg", "jpeg", "png", "heic", "gif", "tif", "tiff", "bmp", "webp", "dng", "cr2", "cr3", "nef", "arw", "psd").forEach { put(it, Photo) }
            listOf("wav", "mp3", "aif", "aiff", "m4a", "flac", "aac", "ogg").forEach { put(it, Audio) }
            listOf("zip", "dmg", "pkg", "iso", "tar", "gz", "tgz", "7z", "rar", "xz", "bz2").forEach { put(it, Archive) }
            listOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "pages", "numbers", "key", "csv").forEach { put(it, Document) }
        }

        fun of(name: String): FileKind = byExtension[name.substringAfterLast('.', "").lowercase()] ?: Other
    }
}

/** Waarom de app een bestand nooit voor archiveren of opruimen voorstelt. */
enum class Protection(val label: String) {
    System("Hoort bij macOS of de gegevens van je apps"),
    ManagedLibrary("Hoort bij een app of beheerde bibliotheek"),
    Synced("Staat in een gesynchroniseerde map"),
    ProjectInternals("Hoort bij de interne bestanden van een project"),
    Hidden("Verborgen bestand of map van een programma"),
    CloudOnly("Staat alleen in de cloud"),
}

/**
 * Eén bestand uit de scan.
 *
 * [size] is de bestandsgrootte, [allocated] de schijfruimte die macOS ervoor toewijst.
 * [primaryLink] is false voor elke volgende harde koppeling naar hetzelfde bestand; die telt niet mee.
 */
data class FileEntry(
    val path: String,
    val size: Long,
    val allocated: Long,
    val modifiedMillis: Long,
    val fileId: String,
    val primaryLink: Boolean = true,
    val protection: Protection? = null,
    val inActiveProject: Boolean = false,
) {
    val name: String get() = path.substringAfterLast('/')
    val parent: String get() = path.substringBeforeLast('/')
    val kind: FileKind get() = FileKind.of(name)
}

/** Kleine bestanden van één map samen. */
data class SmallFiles(val bytes: Long, val count: Int)

data class ScanResult(
    val root: String,
    val files: List<FileEntry>,
    /** Per map wat er aan bestanden is die geen eigen regel kregen. */
    val small: Map<String, SmallFiles> = emptyMap(),
    val unreadable: List<String> = emptyList(),
    val skippedLinks: Int = 0,
    val changedDuringScan: List<String> = emptyList(),
    val finishedAtMillis: Long,
    val freeBytes: Long,
    /** Mappen met een herkend project erin, actief of niet. */
    val projects: Set<String> = emptySet(),
    /** Mappen die gelijklopen met iCloud of een NAS. */
    val synced: Set<String> = emptySet(),
) {
    val counted: List<FileEntry> = files.filter { it.primaryLink }
    val totalAllocated: Long = counted.sumOf { it.allocated } + small.values.sumOf { it.bytes }
    val fileCount: Int = files.size + small.values.sumOf { it.count }
}

data class DuplicateGroup(
    val hash: String,
    val files: List<FileEntry>,
    val suggestedKeep: FileEntry,
    val suggestionReason: String,
    /** Per pad de ruimte die alleen dat bestand gebruikt, als dat minder is dan de toegewezen ruimte. */
    val ownBytes: Map<String, Long> = emptyMap(),
) {
    val extraBytes: Long get() = files.filter { it != suggestedKeep }.sumOf(::freed)

    /** Wat er echt vrijkomt als [file] weggaat. Een APFS-kloon deelt zijn inhoud en levert dus niets op. */
    fun freed(file: FileEntry): Long = ownBytes[file.path] ?: file.allocated
}

data class SimilarPair(val first: FileEntry, val second: FileEntry, val firstLabel: String, val secondLabel: String)

data class UncertainFile(val path: String, val reason: String)

data class Comparison(
    val duplicates: List<DuplicateGroup> = emptyList(),
    val similar: List<SimilarPair> = emptyList(),
    val uncertain: List<UncertainFile> = emptyList(),
    /** Pad op de Mac naar het pad van een byte voor byte gelijke kopie op de NAS. */
    val nasCopies: Map<String, String> = emptyMap(),
    val nasChecked: Boolean = false,
    val nasFiles: List<FileEntry> = emptyList(),
    /** Of alle bestanden met elkaar vergeleken zijn. Zo niet, dan zegt een lege lijst niets. */
    val exactDone: Boolean = false,
    /** Of ook gelijkende foto's en video's gezocht zijn. */
    val similarDone: Boolean = false,
) {
    internal val uncertainPaths: Set<String> = uncertain.mapTo(HashSet()) { it.path }
}

fun isWithin(path: String, folder: String): Boolean =
    path == folder || path.startsWith(folder.trimEnd('/') + "/")

fun formatBytes(bytes: Long): String {
    val units = listOf("bytes", "kB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 999.5 && unit < units.lastIndex) {
        value /= 1000
        unit++
    }
    if (unit == 0) return "$bytes bytes"
    val tenths = kotlin.math.round(value * 10).toLong()
    val text = if (tenths >= 100 || tenths % 10 == 0L) "${kotlin.math.round(value).toLong()}" else "${tenths / 10},${tenths % 10}"
    return "$text ${units[unit]}"
}

/** Wat er van een vergelijking bij [before] nog klopt voor [scan]. Alles wat weg of gewijzigd is, valt eruit. */
fun Comparison.keepFor(before: ScanResult, scan: ScanResult, rules: Rules): Comparison {
    val now = scan.files.associateBy { it.path }
    fun same(old: FileEntry): FileEntry? = now[old.path]?.takeIf { it.size == old.size && it.modifiedMillis == old.modifiedMillis && it.fileId == old.fileId }
    val copied = before.files.filter { it.path in nasCopies }.associateBy { it.path }
    return copy(
        duplicates = duplicates.mapNotNull { group ->
            val left = group.files.mapNotNull(::same).filter { it.protection == null }
            if (left.size < 2) return@mapNotNull null
            val (keep, reason) = rules.suggestKeep(left)
            group.copy(files = left, suggestedKeep = keep, suggestionReason = reason)
        },
        similar = similar.mapNotNull { pair -> same(pair.first)?.let { a -> same(pair.second)?.let { b -> pair.copy(first = a, second = b) } } },
        uncertain = uncertain.filter { it.path in now },
        nasCopies = nasCopies.filterKeys { path -> copied[path]?.let(::same) != null },
    )
}
