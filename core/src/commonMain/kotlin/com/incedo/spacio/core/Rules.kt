package com.incedo.spacio.core

const val DAY_MILLIS: Long = 24L * 60 * 60 * 1000

/** Het instelbare startfilter uit het productvoorstel: minimaal 1 GB en 180 dagen ongewijzigd. */
data class ArchiveFilter(val minBytes: Long = 1_000_000_000, val minAgeDays: Int = 180)

enum class Group(val label: Message) { Keep(msg("keep.mac")), Nas(msg("keep.nas")), Duplicate(msg("keep.duplicate")) }

class Rules(val pins: Set<String>, val filter: ArchiveFilter, val nowMillis: Long) {
    fun isPinned(path: String): Boolean = pins.any { isWithin(path, it) }

    fun ageDays(file: FileEntry): Long = (nowMillis - file.modifiedMillis).coerceAtLeast(0) / DAY_MILLIS

    /** Null als de gebruiker dit bestand zelf mag kiezen om te archiveren. Het startfilter telt hier niet. */
    fun selectionBlocker(file: FileEntry): Message? = when {
        isPinned(file.path) -> msg("rule.pinned")
        file.protection != null -> msg("sentence", file.protection.label)
        file.inActiveProject -> msg("rule.active_project")
        !file.primaryLink -> msg("rule.hard_link")
        else -> null
    }

    /** Null als de app dit bestand zelf mag voorstellen voor archiveren, anders de reden om het over te slaan. */
    fun archiveBlocker(file: FileEntry): Message? = selectionBlocker(file) ?: when {
        file.size < filter.minBytes -> msg("rule.too_small", Size(filter.minBytes))
        ageDays(file) < filter.minAgeDays -> msg("rule.too_recent", filter.minAgeDays)
        else -> null
    }

    /** Null als deze extra kopie opgeruimd mag worden, anders de reden waarom niet. */
    fun cleanupBlocker(file: FileEntry): Message? = when {
        isPinned(file.path) -> msg("rule.pinned")
        file.protection != null -> msg("sentence", file.protection.label)
        else -> null
    }

    fun classify(scan: ScanResult, comparison: Comparison): Map<String, Group> {
        val extras = comparison.duplicates
            .flatMap { group -> group.files.filter { it != group.suggestedKeep && cleanupBlocker(it) == null } }
            .mapTo(HashSet()) { it.path }
        return scan.counted.associate { file ->
            file.path to when {
                file.path in extras -> Group.Duplicate
                archiveBlocker(file) == null -> Group.Nas
                else -> Group.Keep
            }
        }
    }

    /** Kiest een voorstel voor de te bewaren kopie. Dit is alleen advies; de gebruiker beslist. */
    fun suggestKeep(files: List<FileEntry>): Pair<FileEntry, Message> {
        val ranked = files.sortedWith(
            compareByDescending<FileEntry> { isPinned(it.path) }
                .thenByDescending { it.protection != null }
                .thenByDescending { it.inActiveProject }
                .thenBy { isDownload(it.path) }
                .thenBy { it.path.length }
                .thenBy { it.path },
        )
        val keep = ranked.first()
        val reason = when {
            isPinned(keep.path) -> msg("suggest.pinned")
            keep.protection != null -> msg("sentence", keep.protection.label)
            keep.inActiveProject -> msg("suggest.active_project")
            files.any { isDownload(it.path) } && !isDownload(keep.path) -> msg("suggest.download")
            else -> msg("suggest.shortest")
        }
        return keep to reason
    }

    private fun isDownload(path: String) = path.split('/').any { it.equals("Downloads", ignoreCase = true) }
}

object PathProtection {
    private val libraryExtensions = setOf(
        "app", "photoslibrary", "photolibrary", "musiclibrary", "tvlibrary", "aplibrary", "imovielibrary",
        "fcpbundle", "sparsebundle", "bundle", "framework", "plugin", "vmwarevm", "pvm", "utm",
    )
    private val projectInternals = setOf(".git", ".svn", "node_modules", ".gradle", ".venv", "venv", "Pods")
    private val synced = setOf(
        "Dropbox",
        "OneDrive",
        "Google Drive",
        "iCloud Drive",
        "Qsync",
        "SynologyDrive",
        "Nextcloud",
    )

    private val systemFolders = listOf(
        "/System", "/Library", "/Applications", "/usr", "/bin", "/sbin", "/private/var", "/opt",
        "/etc", "/boot", "/lib", "/var", "/snap",
    )

    /** Op elke schijf van Windows, zoals C:/Program Files (x86). Hoofdletters maken daar niet uit. */
    private val windowsFolders = Regex(
        "[a-z]:/(windows|program files|program files \\(x86\\)|programdata|recovery|system volume information|" +
            "\\${'$'}recycle\\.bin|\\${'$'}winreagent|windows\\.old)(/.*)?",
        RegexOption.IGNORE_CASE,
    )

    /** Hierin bewaart Windows het register en de gegevens van alle programma's van deze gebruiker. */
    private fun isWindowsData(path: String, home: String) =
        isWithin(path, "$home/AppData") || path.startsWith("$home/ntuser.", ignoreCase = true)

    fun of(path: String, home: String): Protection? {
        if (windowsFolders.matches(path) && !isWithin(path, home)) return Protection.System
        if (isWindowsData(path, home)) return Protection.System
        if (systemFolders.any { isWithin(path, it) } && !isWithin(path, home) &&
            !path.startsWith("/private/var/folders/")
        ) {
            return Protection.System
        }
        val library = "$home/Library"
        if (isWithin(path, "$library/Mobile Documents") ||
            isWithin(path, "$library/CloudStorage")
        ) {
            return Protection.Synced
        }
        if (listOf(library, "$home/.Trash", "$home/.local/share/Trash", "$home/snap").any { isWithin(path, it) }) {
            return Protection.System
        }
        for (part in path.split('/')) {
            if (part in projectInternals) return Protection.ProjectInternals
            if (part in synced || part.startsWith("OneDrive - ")) return Protection.Synced
            if (part.substringAfterLast('.', "").lowercase() in libraryExtensions) return Protection.ManagedLibrary
        }
        // Mappen als .ssh en .claude bevatten sleutels, instellingen en gesprekken. Daar kiest de app nooit iets uit.
        if (path.split('/').any { it.length > 1 && it.startsWith(".") }) return Protection.Hidden
        return null
    }
}
