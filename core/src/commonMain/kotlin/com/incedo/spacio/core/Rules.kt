package com.incedo.spacio.core

const val DAY_MILLIS: Long = 24L * 60 * 60 * 1000

/** Het instelbare startfilter uit het productvoorstel: minimaal 1 GB en 180 dagen ongewijzigd. */
data class ArchiveFilter(val minBytes: Long = 1_000_000_000, val minAgeDays: Int = 180)

enum class Group(val label: String) { Keep("Op de Mac houden"), Nas("Naar de NAS?"), Duplicate("Dubbel") }

class Rules(val pins: Set<String>, val filter: ArchiveFilter, val nowMillis: Long) {
    fun isPinned(path: String): Boolean = pins.any { isWithin(path, it) }

    fun ageDays(file: FileEntry): Long = (nowMillis - file.modifiedMillis).coerceAtLeast(0) / DAY_MILLIS

    /** Null als de gebruiker dit bestand zelf mag kiezen om te archiveren. Het startfilter telt hier niet. */
    fun selectionBlocker(file: FileEntry): String? = when {
        isPinned(file.path) -> "Vastgezet voor offline gebruik."
        file.protection != null -> "${file.protection.label}."
        file.inActiveProject -> "Hoort bij een project waar je recent aan werkte."
        !file.primaryLink -> "Harde koppeling naar een ander bestand."
        else -> null
    }

    /** Null als de app dit bestand zelf mag voorstellen voor archiveren, anders de reden om het over te slaan. */
    fun archiveBlocker(file: FileEntry): String? = selectionBlocker(file) ?: when {
        file.size < filter.minBytes -> "Kleiner dan het startfilter van ${formatBytes(filter.minBytes)}."
        ageDays(file) < filter.minAgeDays -> "Korter dan ${filter.minAgeDays} dagen ongewijzigd."
        else -> null
    }

    /** Null als deze extra kopie opgeruimd mag worden, anders de reden waarom niet. */
    fun cleanupBlocker(file: FileEntry): String? = when {
        isPinned(file.path) -> "Vastgezet voor offline gebruik."
        file.protection != null -> "${file.protection.label}."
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
    fun suggestKeep(files: List<FileEntry>): Pair<FileEntry, String> {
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
            isPinned(keep.path) -> "Deze map is vastgezet. Een verwijzing vanuit een project kan anders breken."
            keep.protection != null -> "${keep.protection.label}."
            keep.inActiveProject -> "Dit exemplaar hoort bij een actief project. Een verwijzing kan anders breken."
            files.any { isDownload(it.path) } && !isDownload(keep.path) -> "Het andere exemplaar staat in Downloads."
            else -> "Dit exemplaar heeft het kortste pad. Er is geen ander verschil gevonden."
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
    private val synced = setOf("Dropbox", "OneDrive", "Google Drive", "iCloud Drive", "Qsync", "SynologyDrive", "Nextcloud")

    fun of(path: String, home: String): Protection? {
        if (listOf("/System", "/Library", "/Applications", "/usr", "/bin", "/sbin", "/private/var", "/opt").any { isWithin(path, it) } &&
            !isWithin(path, home) && !path.startsWith("/private/var/folders/")
        ) return Protection.System
        val library = "$home/Library"
        if (isWithin(path, "$library/Mobile Documents") || isWithin(path, "$library/CloudStorage")) return Protection.Synced
        if (isWithin(path, library) || isWithin(path, "$home/.Trash")) return Protection.System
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
