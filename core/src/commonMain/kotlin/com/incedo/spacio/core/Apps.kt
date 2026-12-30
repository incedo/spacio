package com.incedo.spacio.core

enum class PartKind(val label: String, val explanation: String) {
    App("De app zelf", "Opnieuw te installeren."),
    Data("Gegevens", "Eerst kijken. Hier kunnen instellingen, projecten of berichten in zitten."),
    Cache("Cache", "Kan meestal weg, want de app maakt het opnieuw."),
}

data class AppPart(val path: String, val kind: PartKind, val bytes: Long)

enum class AppUse(val label: String) { Rare("Weinig gebruikt"), Unknown("Onbekend wanneer"), Regular("Pas nog gebruikt") }

/** Een app met alles wat er zeker bij hoort. */
data class InstalledApp(
    val id: String,
    val name: String,
    val path: String,
    val parts: List<AppPart>,
    /** Het laatste teken van gebruik. Null als macOS en de app zelf er geen spoor van bewaarden. */
    val lastUsedMillis: Long?,
    val isOpen: Boolean = false,
) {
    val bytes: Long get() = parts.sumOf { it.bytes }
    fun bytes(kind: PartKind): Long = parts.filter { it.kind == kind }.sumOf { it.bytes }

    /** Mappen in [library] met alleen cache. Cache die tussen de gegevens zit, hoort bij die gegevens. */
    fun looseCaches(library: String): List<AppPart> {
        val data = parts.filter { it.kind == PartKind.Data }.mapTo(HashSet()) { it.path }
        return parts.filter { it.kind == PartKind.Cache && it.path !in data && isWithin(it.path, "$library/Caches") }
    }

    fun use(now: Long, days: Int = RARE_DAYS): AppUse = when {
        isOpen -> AppUse.Regular
        lastUsedMillis == null -> AppUse.Unknown
        now - lastUsedMillis > days * DAY_MILLIS -> AppUse.Rare
        else -> AppUse.Regular
    }

    companion object {
        const val RARE_DAYS = 180
    }
}

enum class LibraryKind(val label: String, val explanation: String) {
    Leftover("Waarschijnlijk restanten", "Lijken van apps die niet meer op je Mac staan, en zijn al minstens 180 dagen niet veranderd. Kijk er nog even in voordat je iets weghaalt."),
    Shared("Gedeeld door apps", "Meerdere apps gebruiken deze map. Hij telt daarom bij geen van die apps mee."),
    Unknown("Onbekend", "Spacio weet niet zeker van welk programma dit is. Het kan bij een plug-in, achtergrondprogramma of opdracht in Terminal horen."),
    System("macOS en hulpmiddelen", "Laat dit staan. Wat hiervan toch weg kan, zie je bij Opruimen."),
}

/** Een map in Bibliotheek die niet bij precies één app hoort. */
data class LibraryFolder(val path: String, val kind: LibraryKind, val bytes: Long, val changedMillis: Long?, val users: List<String> = emptyList()) {
    val name: String get() = path.substringAfterLast('/')
}

data class AppsResult(val apps: List<InstalledApp>, val folders: List<LibraryFolder>, val library: String, val atMillis: Long, val unreadable: List<String> = emptyList()) {
    /** Hoeveel [kind] er in Bibliotheek staat. Wat een app ergens anders bewaart telt hier niet mee. */
    fun libraryBytes(kind: PartKind): Long = apps.sumOf { app -> app.parts.filter { it.kind == kind && isWithin(it.path, library) }.sumOf { it.bytes } }
    fun libraryBytes(kind: LibraryKind): Long = folders.filter { it.kind == kind }.sumOf { it.bytes }
    val libraryBytes: Long get() = PartKind.entries.sumOf(::libraryBytes) + LibraryKind.entries.sumOf(::libraryBytes)
    fun apps(use: AppUse): List<InstalledApp> = apps.filter { it.use(atMillis) == use }
}

/** Zoekt uit bij welke app een map in Bibliotheek hoort. Bij twijfel hoort hij nergens bij. */
class AppNames(private val known: List<Known>) {
    class Known(val path: String, val id: String, val names: Set<String>, val team: String?)

    /** De apps die bij [folder] horen. Eén app is zeker, meer apps delen de map. */
    fun owners(folder: String, parent: String, vendor: String? = null): List<Known> {
        val group = parent == "Group Containers"
        val team = if (group) TEAM.find(folder)?.groupValues?.get(1) else null
        val id = folder.removePrefix("$team.").removePrefix("group.").removeSuffix(".savedState").removeSuffix(".binarycookies")
        val byId = known.filter { id.equals(it.id, ignoreCase = true) || id.startsWith(it.id + ".", ignoreCase = true) }
        if (byId.isNotEmpty()) return byId.maxOf { it.id.length }.let { longest -> byId.filter { it.id.length == longest } }
        if (group) return if (team == null) emptyList() else known.filter { it.team == team }
        if (parent == "Containers") return emptyList()
        // Zonder versienummer, want JetBrains maakt per versie een map.
        val names = if (vendor == null) setOf(plain(folder)) else setOf(plain(vendor + folder), plain(folder.trimEnd { it.isDigit() || it == '.' }))
        return known.filter { app -> app.names.any { it in names } }
    }

    companion object {
        private val TEAM = Regex("^([A-Z0-9]{10})\\.")
        val REVERSED_DOMAIN = Regex("^[A-Za-z]{2,}\\.[\\w-]+(\\.[\\w-]+)+$")

        fun plain(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

        /** De maker in een naam als com.maker.app. */
        fun maker(id: String): String = id.lowercase().split('.').take(2).joinToString(".")
    }
}
