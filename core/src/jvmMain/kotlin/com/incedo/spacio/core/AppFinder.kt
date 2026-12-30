package com.incedo.spacio.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.Path
import kotlin.io.path.name

/** Wat macOS over apps weet. Vervangbaar in tests. */
interface AppFacts {
    /** Wanneer Spotlight een app het laatst zag openen, per pad. Ontbreekt vaak, en begint opnieuw als macOS de index vernieuwt. */
    fun lastOpened(apps: List<String>): Map<String, Long>

    /** De maker volgens de handtekening. */
    fun team(app: String): String?
    fun openPrograms(): List<String>

    /** Alle programma's die macOS kent, ook onderdelen van andere apps. Null als dat niet te zien is. */
    fun registeredIds(): Set<String>?
}

object MacAppFacts : AppFacts {
    override fun lastOpened(apps: List<String>): Map<String, Long> = apps.chunked(100).flatMap { part ->
        val dates = output(20, "/usr/bin/mdls", "-raw", "-name", "kMDItemLastUsedDate", *part.toTypedArray())?.split(
            '\u0000',
        ).orEmpty()
        if (dates.size <
            part.size
        ) {
            emptyList()
        } else {
            part.zip(dates).mapNotNull { (app, date) ->
                runCatching {
                    app to
                        OffsetDateTime.parse(
                            date.trim(),
                            DATE,
                        ).toInstant().toEpochMilli()
                }.getOrNull()
            }
        }
    }.toMap()

    override fun team(app: String): String? = output(20, "/usr/bin/codesign", "-dv", app)?.lineSequence()?.find {
        it.startsWith(
            "TeamIdentifier=",
        )
    }?.substringAfter('=')?.takeIf { it.length == 10 }

    override fun openPrograms(): List<String> = output(10, "/bin/ps", "-axo", "comm=")?.lines().orEmpty()

    override fun registeredIds(): Set<String>? {
        val tool = "/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister"
        val process = runCatching {
            ProcessBuilder(tool, "-dump", "Bundle").redirectError(
                ProcessBuilder.Redirect.DISCARD,
            ).start()
        }.getOrNull() ?: return null
        // De lijst is tientallen megabytes, dus alleen de regels met een naam blijven bewaard.
        val ids = process.inputStream.bufferedReader().useLines { lines ->
            lines.filter { it.startsWith("identifier:") }.mapTo(
                HashSet(),
            ) { it.substringAfter(':').trim() }
        }
        return ids.takeIf { process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0 && it.size > 50 }
    }

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z")

    private fun output(seconds: Long, vararg command: String): String? = runCatching {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        process.outputStream.close()
        val text = process.inputStream.use { String(it.readAllBytes()) }
        if (process.waitFor(seconds, TimeUnit.SECONDS)) text else null
    }.getOrNull()
}

/** Telt per app op wat hij inneemt, met alles wat er in Bibliotheek bij hoort. Wijzigt niets. */
class AppFinder(
    home: Path = Path(System.getProperty("user.home")),
    private val appFolders: List<Path> = listOf(Path("/Applications"), home.resolve("Applications")),
    private val facts: AppFacts = MacAppFacts,
    private val now: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(Scanner.PARALLEL),
) {
    private val home = home.toString()
    private val library = "$home/Library"

    private class Found(val path: String, val id: String, val name: String, val names: Set<String>)

    /** Een map in Bibliotheek, met de map erboven en soms de maker daartussen. */
    private class Root(val path: String, val parent: String, val name: String, val vendor: String? = null)

    private class Tally {
        val data = AtomicLong()
        val cache = AtomicLong()
        val newest = AtomicLong()
        val shared: MutableSet<Long> = ConcurrentHashMap.newKeySet()

        @Volatile
        var complete = true
    }

    suspend fun find(onProgress: (Message) -> Unit = {}): AppsResult = withContext(dispatcher) {
        val unreadable = ConcurrentLinkedQueue<String>()
        coroutineScope {
            val registered = async { facts.registeredIds() }
            onProgress(msg("apps.searching"))
            val found =
                appFolders.flatMap { appsIn(it, 2) }.distinctBy { it }.map { async { describe(it) } }.awaitAll().filterNotNull()
            val teams = found.map { async { it.path to facts.team(it.path) } }.awaitAll().toMap()
            val names = AppNames(found.map { AppNames.Known(it.path, it.id, it.names, teams[it.path]) })
            val opened = facts.lastOpened(found.map { it.path })
            val open = facts.openPrograms()

            onProgress(msg("apps.library"))
            val roots = roots(unreadable)
            val sizes = ConcurrentHashMap<String, Tally>()
            for (path in found.map { it.path } + roots.map { it.path } + found.flatMap(::extras)) sizes[path] = Tally()
            coroutineScope { for ((path, tally) in sizes) launch { walk(path, tally, inCache(path), unreadable) } }

            val parts = HashMap<String, MutableList<AppPart>>()
            val signs = HashMap<String, Long>()
            fun sign(app: String, millis: Long?) {
                if (millis != null && millis in 1..now()) {
                    signs.merge(
                        app,
                        millis,
                        ::maxOf,
                    )
                }
            }
            fun add(app: String, path: String) {
                val tally = sizes.getValue(path)
                if (tally.data.get() > 0) {
                    parts.getOrPut(app) { ArrayList() } += AppPart(
                        path,
                        PartKind.Data,
                        tally.data.get(),
                    )
                }
                if (tally.cache.get() > 0) {
                    parts.getOrPut(app) { ArrayList() } += AppPart(
                        path,
                        PartKind.Cache,
                        tally.cache.get(),
                    )
                }
                sign(app, tally.newest.get())
            }

            val labels = startupMakers()
            val known = registered.await()?.mapTo(HashSet()) { AppNames.maker(it) }
            val folders = ArrayList<LibraryFolder>()
            for (root in roots) {
                val owners = if (root.parent.isEmpty()) {
                    emptyList()
                } else {
                    names.owners(
                        root.containerId() ?: root.name,
                        root.parent,
                        root.vendor,
                    )
                }
                if (owners.size == 1) {
                    add(owners[0].path, root.path)
                } else {
                    val tally = sizes.getValue(root.path)
                    val kind = if (owners.isNotEmpty()) LibraryKind.Shared else kindOf(root, tally, known, labels)
                    folders += LibraryFolder(
                        root.path,
                        kind,
                        tally.data.get() + tally.cache.get(),
                        tally.newest.get().takeIf { it > 0 },
                        owners.map { owner -> found.first { it.path == owner.path }.name }.distinct(),
                    )
                }
            }
            for (app in found) {
                extras(app).forEach { add(app.path, it) }
                sign(app.path, opened[app.path])
                traces(app.id).forEach { sign(app.path, it) }
            }
            AppsResult(
                apps = found.map { app ->
                    val size = sizes.getValue(app.path).let { it.data.get() + it.cache.get() }
                    InstalledApp(
                        app.id,
                        app.name,
                        app.path,
                        listOf(AppPart(app.path, PartKind.App, size)) +
                            parts[app.path].orEmpty().sortedByDescending { it.bytes },
                        signs[app.path],
                        open.any { it.startsWith(app.path + "/") },
                    )
                }.sortedByDescending { it.bytes },
                folders = folders.filter { it.bytes > 0 }.sortedByDescending { it.bytes },
                library = library,
                atMillis = now(),
                unreadable = unreadable.toList(),
            )
        }
    }

    private fun appsIn(folder: Path, depth: Int): List<String> = read(folder.toString()).flatMap { item ->
        val path = "$folder/${item.name}"
        when {
            item.type != Item.Type.Folder || item.name.startsWith(".") -> emptyList()
            item.name.endsWith(".app") -> listOf(path)
            depth > 1 -> appsIn(Path(path), depth - 1)
            else -> emptyList()
        }
    }

    private fun describe(path: String): Found? {
        val name = Path(path).name.removeSuffix(".app")
        // Een app van de iPhone zit in een map Wrapper.
        val info = listOf(Path(path, "Contents/Info.plist")).plus(
            read("$path/Wrapper").filter { it.name.endsWith(".app") }.map {
                Path(path, "Wrapper", it.name, "Info.plist")
            },
        ).find { Files.isRegularFile(it) } ?: return null
        val values = plist(info) ?: return null
        val id = values["CFBundleIdentifier"]?.takeIf { it.isNotBlank() } ?: return null
        // Safari hoort bij macOS, ook al staat het tussen de apps.
        if (id == "com.apple.Safari") return null
        val names = listOfNotNull(
            name,
            values["CFBundleName"],
            values["CFBundleDisplayName"],
            values["CFBundleExecutable"],
        ) + aliases[id].orEmpty()
        return Found(
            path,
            id,
            name,
            names.map(AppNames::plain).filterTo(HashSet()) { it.length > 2 && it !in tooGeneral },
        )
    }

    private fun extras(app: Found): List<String> = homeFolders[app.id].orEmpty().map { "$home/$it" }.filter {
        Files.isDirectory(
            Path(it),
            LinkOption.NOFOLLOW_LINKS,
        )
    }

    private fun roots(unreadable: ConcurrentLinkedQueue<String>): List<Root> = list(library, unreadable).filter {
        it.type ==
            Item.Type.Folder
    }.flatMap { top ->
        val path = "$library/${top.name}"
        if (top.name !in perApp) {
            listOf(Root(path, "", top.name))
        } else {
            list(path, unreadable).filter { it.type == Item.Type.Folder }.flatMap { child ->
                val inside = "$path/${child.name}"
                if (child.name !in vendors || top.name == "Containers") {
                    listOf(Root(inside, top.name, child.name))
                } else {
                    list(inside, unreadable).filter { it.type == Item.Type.Folder }.map {
                        Root(
                            "$inside/${it.name}",
                            top.name,
                            it.name,
                            child.name,
                        )
                    }
                }
            }
        }
    }

    /** Bij een app van de iPhone heet de map naar een nummer en staat de naam in een bestand erin. */
    private fun Root.containerId(): String? = if (parent == "Containers" && UUID.matches(name)) {
        plist(
            Path(path, ".com.apple.containermanagerd.metadata.plist"),
        )?.get("MCMMetadataIdentifier")
    } else {
        null
    }

    /**
     * Een restant noemen we alleen wat naar een app heet waarvan macOS de maker nergens meer kent, waar geen achtergrondprogramma
     * van is en wat al lang stil ligt. Al het andere is onbekend.
     */
    private fun kindOf(root: Root, tally: Tally, registered: Set<String>?, startup: Set<String>?): LibraryKind {
        val id =
            root.containerId() ?: root.name.replace(Regex("^[A-Z0-9]{10}\\."), "").removePrefix("group.").removeSuffix(
                ".savedState",
            ).removeSuffix(".binarycookies")
        if (id.startsWith("com.apple.", ignoreCase = true) || id.startsWith("systemgroup.")) return LibraryKind.System
        if (root.parent.isEmpty()) return if (root.name in fromMac) LibraryKind.System else LibraryKind.Unknown
        if (root.vendor == null && root.name in fromMacInside) return LibraryKind.System
        val maker = AppNames.maker(id)
        val quiet = tally.newest.get() in 1..(now() - InstalledApp.RARE_DAYS * DAY_MILLIS)
        val gone =
            AppNames.REVERSED_DOMAIN.matches(id) && registered != null && startup != null && maker !in registered &&
                maker !in startup
        return if (gone && quiet && tally.complete) LibraryKind.Leftover else LibraryKind.Unknown
    }

    /** De makers van programma's die vanzelf starten. Null als dat niet te zien is. */
    private fun startupMakers(): Set<String>? = runCatching {
        listOf(
            "$library/LaunchAgents",
            "/Library/LaunchAgents",
            "/Library/LaunchDaemons",
            "/Library/PrivilegedHelperTools",
        ).filter { Files.isDirectory(Path(it)) }
            .flatMap { FolderReader.read(it) }.mapTo(HashSet()) { AppNames.maker(it.name) }
    }.getOrNull()

    /** Bestanden die een app zelf bijwerkt als je hem gebruikt. */
    private fun traces(id: String): List<Long> = listOf(
        "Preferences/$id.plist",
        "Containers/$id/Data/Library/Preferences/$id.plist",
        "Saved Application State/$id.savedState",
        "Containers/$id/Data/Library/Saved Application State/$id.savedState",
    ).mapNotNull {
        runCatching { Files.getLastModifiedTime(Path(library, it), LinkOption.NOFOLLOW_LINKS).toMillis() }.getOrNull()
    }

    private suspend fun walk(
        root: String,
        tally: Tally,
        startsInCache: Boolean,
        unreadable: ConcurrentLinkedQueue<String>,
    ): Unit = coroutineScope {
        fun step(folder: String, cache: Boolean) {
            launch(dispatcher) {
                ensureActive()
                for (item in list(folder, unreadable) { tally.complete = false }) {
                    when (item.type) {
                        Item.Type.Folder -> if (!item.cloudOnly) {
                            step(
                                "$folder/${item.name}",
                                cache || item.name in cacheNames,
                            )
                        }

                        Item.Type.File -> {
                            if (item.links <= 1 ||
                                tally.shared.add(item.inode)
                            ) {
                                (if (cache) tally.cache else tally.data).addAndGet(
                                    item.allocated,
                                )
                            }
                            // Dit bestand werkt macOS zelf bij, dus dat zegt niets over gebruik.
                            if (item.name != ".com.apple.containermanagerd.metadata.plist" && item.name != ".DS_Store" &&
                                item.modifiedMillis <= now()
                            ) {
                                tally.newest.accumulateAndGet(
                                    item.modifiedMillis,
                                    ::maxOf,
                                )
                            }
                        }

                        else -> Unit
                    }
                }
            }
        }
        step(root, startsInCache)
    }

    private fun inCache(path: String) = isWithin(path, "$library/Caches")

    private fun read(folder: String): List<Item> = runCatching { FolderReader.read(folder) }.getOrDefault(emptyList())

    private fun list(folder: String, unreadable: ConcurrentLinkedQueue<String>, onDenied: () -> Unit = {}): List<Item> =
        try {
            FolderReader.read(folder)
        } catch (_: IOException) {
            if (Files.isDirectory(Path(folder), LinkOption.NOFOLLOW_LINKS)) {
                unreadable += folder
                onDenied()
            }
            emptyList()
        }

    companion object {
        private val UUID = Regex("^[0-9A-F]{8}(-[0-9A-F]{4}){3}-[0-9A-F]{12}$")
        private val perApp = setOf(
            "Application Support",
            "Caches",
            "Containers",
            "Group Containers",
            "Logs",
            "HTTPStorages",
            "WebKit",
            "Saved Application State",
        )
        private val vendors = setOf("Google", "JetBrains", "Microsoft", "Adobe", "Mozilla", "BraveSoftware")

        /** Alleen namen die in elke app hetzelfde betekenen. Bij twijfel telt iets als gegevens. */
        internal val cacheNames =
            setOf("Caches", "Cache", "Code Cache", "GPUCache", "CachedData", "DawnCache", "DawnGraphiteCache", "DawnWebGPUCache", "ShaderCache", "GrShaderCache", "GraphiteDawnCache", "CachedExtensionVSIXs", "component_crx_cache")
        private val tooGeneral =
            setOf("app", "electron", "launcher", "applet", "main", "desktop", "cache", "caches", "logs", "data")
        private val aliases = mapOf(
            "com.microsoft.VSCode" to listOf("Code"),
            "com.microsoft.edgemac" to listOf("Microsoft Edge"),
            "net.ankiweb.dtop" to listOf("Anki2"),
        )
        private val homeFolders = mapOf(
            "ai.elementlabs.lmstudio" to listOf(".lmstudio", ".cache/lm-studio"),
            "com.electron.ollama" to listOf(".ollama"),
            "com.microsoft.VSCode" to listOf(".vscode"),
            "com.todesktop.230313mzl4w4u92" to listOf(".cursor"),
            "io.rancherdesktop.app" to listOf(".rd"),
        )
        private val fromMac = setOf(
            "Accessibility", "Accounts", "Android", "AppleMediaServices", "Application Scripts", "Assistant", "Assistants", "Audio", "Autosave Information", "Biome", "Calendars", "CallServices", "CloudStorage",
            "ColorPickers", "Colors", "Compositions", "Contacts", "ContainerManager", "Cookies", "CoreFollowUp", "DES", "Daemon Containers", "DataAccess", "DataDeliveryServices", "Developer", "DoNotDisturb",
            "DuetExpertCenter", "Favorites", "Finance", "FinanceBackup", "FontCollections", "Fonts", "FrontBoard", "GameKit", "HomeKit", "IdentityServices", "Input Methods", "IntelligencePlatform", "Intents",
            "Internet Plug-Ins", "Keyboard", "Keyboard Layouts", "KeyboardServices", "Keychains", "LanguageModeling", "LaunchAgents", "LockdownMode", "Mail", "MediaAnalysis", "Messages", "Metadata",
            "Mobile Documents", "News", "PPM", "Passes", "PersonalizationPortrait", "Photos", "PreferencePanes", "Preferences", "Printers", "PrivateCloudCompute", "Reminders", "Safari", "SafariSafeBrowsing",
            "SafariSandboxBroker", "Screen Savers", "Scripts", "Services", "Sharing", "Shortcuts", "Sounds", "Spelling", "Spotlight", "Staging", "StatusKit", "Suggestions", "SyncedPreferences", "Translation",
            "Trial", "UnifiedAssetFramework", "Weather", "homeenergyd", "iTunes", "studentd",
        )
        private val fromMacInside = setOf(
            "AddressBook", "Animoji", "App Store", "Apple", "CallHistoryDB", "CallHistoryTransactions", "ControlCenter", "CrashReporter", "DifferentialPrivacy", "DiskImages", "Dock", "FaceTime", "FileProvider",
            "Knowledge", "MobileSync", "Music", "Spotlight", "SyncServices", "contactsd", "homeenergyd", "iCloud", "icdd", "identityservicesd", "lifecycle", "locationaccessstored", "networkserviceproxy",
            "privatecloudcomputed", "stickersd", "DiagnosticReports", "CloudKit", "GeoServices", "PassKit", "FamilyCircle", "familycircled", "askpermissiond",
        )

        /** De tekstwaarden op het hoogste niveau van een plist. */
        internal fun plist(file: Path): Map<String, String>? = runCatching {
            val dict = readPlist(file).documentElement.children("dict").first()
            val nodes = (0 until dict.childNodes.length).map(dict.childNodes::item).filter {
                it.nodeName != "#text" &&
                    it.nodeName != "#comment"
            }
            nodes.zipWithNext().filter { (key, value) -> key.nodeName == "key" && value.nodeName == "string" }.associate { (key, value) ->
                key.textContent to
                    value.textContent
            }
        }.getOrNull()
    }
}
