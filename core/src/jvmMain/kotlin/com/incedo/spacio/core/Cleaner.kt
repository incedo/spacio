package com.incedo.spacio.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.Path

/** Vindt en ruimt op wat opnieuw te maken of te downloaden is. Alles gaat naar de prullenmand en kan terug. */
class Cleaner(
    private val store: Store,
    home: Path = Path(Os.home),
    private val trash: Trash = Trash.system,
    private val now: () -> Long = System::currentTimeMillis,
    private val runningApps: () -> Set<String> = ::runningApps,
    private val openFiles: () -> List<OpenFile> = OpenFiles::now,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(Scanner.PARALLEL),
) {
    private val home = home.slashed()
    private val meter = FolderMeter(this.home, dispatcher)
    private val places = CleanPlaces(this.home, meter)
    private val projects = ProjectFinder(this.home, meter)
    private val quiet = QuietProjects(this.home, meter, now)
    private val trashLog = TrashLog(store, trash, openFiles)

    /** Vervangbaar in tests, want bestanden die alleen in iCloud staan zijn niet na te maken. */
    internal var reader: (String) -> List<Item> by meter::reader

    suspend fun find(
        minimumBytes: Long = 5_000_000,
        onFound: (CleanItem) -> Unit = {},
        onProgress: (Message) -> Unit = {},
    ): CleanupResult = withContext(dispatcher) {
        meter.unreadable.clear()
        val synced = SyncFolders.read(home)

        // Alleen om tijdens het zoeken al iets te laten zien. De uitkomst komt aan het eind in één keer.
        fun show(items: List<CleanItem>) = items.map { markSynced(it, synced) }.also { found ->
            found.filter { it.bytes >= minimumBytes }.forEach(onFound)
        }
        coroutineScope {
            val known = knownPlaces.map { place -> async { show(places.known(place)) } }
            val ollama = async { show(places.ollama()) }
            val installers = async { show(places.installers()) }
            val inProjects = async {
                val walk = projects.walk(onProgress)
                val parts = walk.found.map { found ->
                    async { projects.item(found, walk.links[found.path])?.also { show(listOf(it)) } }
                }.awaitAll().filterNotNull()
                parts + show(walk.worktrees.map(projects::worktreeItem)) + show(quiet.find(walk, parts))
            }
            val caches = async { show(places.appCaches()) }
            val items =
                known.awaitAll().flatten() + ollama.await() + caches.await() + installers.await() + inProjects.await()
            val disk = Files.getFileStore(Path(home))
            CleanupResult(
                items.map { markSynced(it, synced) }.filter { it.bytes >= minimumBytes }.sortedByDescending { it.bytes },
                disk.totalSpace,
                disk.usableSpace,
                now(),
                meter.unreadable.sorted(),
            )
        }
    }

    /**
     * Verplaatst [item] naar de prullenmand. De app herkent de map eerst opnieuw, want tussen kijken en opruimen
     * kan er iets anders op die plek staan.
     */
    suspend fun trash(item: CleanItem, pins: Set<String> = emptySet()): Unit = withContext(dispatcher) {
        if (item.safety == Safety.Tool) throw CheckFailed(msg("clean.use_tool", item.title))
        val path = Path(item.path)
        if (!isWithin(item.path, home) || item.path == home) throw CheckFailed(msg("clean.outside_home", item.title))
        if (pins.any { isWithin(it, item.path) || isWithin(item.path, it) }) {
            throw CheckFailed(msg("clean.pinned", item.title))
        }
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) throw CheckFailed(msg("gone", item.title))
        // Een koppeling onderweg kan naar iets anders wijzen dan wat er is beoordeeld.
        if (path.toRealPath() != path) throw CheckFailed(msg("is_link", item.title))
        val synced = SyncFolders.read(home)
        val again = recognize(item, synced) ?: throw CheckFailed(msg("clean.changed", item.title))
        if (item.safety == Safety.Safe && again.safety != Safety.Safe) {
            throw CheckFailed(msg("clean.no_longer_safe", item.title))
        }
        if (markSynced(item, synced) != item) throw CheckFailed(msg("clean.now_synced", item.title))
        requireUnused(item)
        item.app?.let { app ->
            if (runningApps().any { it.startsWith(app) || (app == "JetBrains" && it in jetBrainsApps) }) {
                throw CheckFailed(msg("clean.quit_first", app, item.title))
            }
        }
        store.moveToTrash(trash, item.title, path, item.bytes, now())
    }

    private var lastOpen: Pair<Long, List<OpenFile>>? = null

    /** Een korte tijd hetzelfde antwoord, zodat tien onderdelen achter elkaar niet tien keer wachten. */
    @Synchronized
    private fun open(): List<OpenFile> = lastOpen?.takeIf { System.nanoTime() - it.first < 3_000_000_000 }?.second
        ?: openFiles().also { lastOpen = System.nanoTime() to it }

    private fun isRuntime(program: String) = runtimes.any { program.startsWith(it, ignoreCase = true) }

    /** Een server die nog draait of een download die nog loopt, gaat stuk als zijn bestanden verdwijnen. */
    private fun requireUnused(item: CleanItem) {
        val project = when (item.group) {
            CleanGroup.Projects -> item.path.substringBeforeLast('/')
            CleanGroup.QuietProjects -> item.path
            else -> null
        }
        val user = open().find { file ->
            isWithin(file.path, item.path) ||
                (project != null && file.folder && isWithin(file.path, project) && isRuntime(file.program))
        }
        if (user != null) throw CheckFailed(msg("in_use_now", item.title, user.program))
        if (Os.current == Os.Windows && listOfNotNull(item.path, project).any { WindowsOpenFiles.runsIn(it) }) {
            throw CheckFailed(msg("in_use_other", item.title))
        }
    }

    /** Verplaatst één bestand dat de gebruiker zelf aanwees, mits het sinds de scan niet is veranderd. */
    suspend fun trashFile(file: FileEntry, rules: Rules): Unit = withContext(dispatcher) {
        rules.cleanupBlocker(file)?.let { throw CheckFailed(msg("stays", file.name, it)) }
        SyncFolders.read(home).serviceOf(file.path)?.let { throw CheckFailed(msg("stays.sure", file.name, it.caution)) }
        val path = Path(file.path)
        if (Fingerprint.of(path)?.matches(file) != true) throw CheckFailed(msg("changed_since_scan_rescan", file.name))
        if (path.toRealPath() != path) throw CheckFailed(msg("is_link", file.name))
        OpenFiles.requireNoWriter(file.path, openFiles())
        store.moveToTrash(trash, plain(file.name), path, file.allocated, now())
    }

    /** Zet iets terug uit de prullenmand. Overschrijft nooit wat er intussen staat. */
    suspend fun undo(removal: Removal): Unit = withContext(dispatcher) { trashLog.undo(removal) }

    /** Wat er nog in de prullenmand ligt en terug kan. */
    suspend fun removals(): List<Removal> = withContext(dispatcher) { trashLog.removals() }

    /** Beoordeelt een onderdeel opnieuw. Null als het niet meer is wat het was. */
    private suspend fun recognize(item: CleanItem, synced: SyncFolders): CleanItem? = when (item.group) {
        CleanGroup.Projects -> projects.recognize(item)

        CleanGroup.QuietProjects -> quiet.recognize(item)?.let { markSynced(it, synced) }
            ?.takeIf { it.caution == item.caution && it.what == item.what }

        else -> item.takeIf { places.stillFits(it.group, it.path) }
    }

    /**
     * In een map die gelijkloopt met een NAS of de cloud verdwijnt iets mogelijk op beide plekken. Voor pakketten en
     * bouwresultaten maakt dat niet uit, want die zijn opnieuw te maken. Voor al het andere hoort de gebruiker het te
     * weten.
     */
    private fun markSynced(item: CleanItem, synced: SyncFolders): CleanItem {
        val warning = synced.touching(item.path)?.caution ?: return item
        val caution = item.caution
        val alreadyWarned = caution == warning || (caution?.key == Message.JOINED && warning in caution.args)
        if (item.safety == Safety.Safe || alreadyWarned) return item
        return item.copy(caution = joined(listOfNotNull(warning, item.caution)))
    }

    companion object {
        private val runtimes =
            listOf(
                "node", "bun", "deno", "npm", "pnpm", "yarn", "python", "ruby", "java", "cargo", "gradle", "flutter",
                "dart", "next", "uvicorn", "gunicorn", "php", "go",
            )
        private val jetBrainsApps =
            setOf(
                "IntelliJ IDEA", "PyCharm", "WebStorm", "GoLand", "CLion", "Rider", "DataGrip", "PhpStorm", "RubyMine",
                "RustRover", "DataSpell", "Fleet",
            )

        /** Namen van geopende apps, zoals ze in [KnownPlace.app] heten. */
        fun runningApps(): Set<String> = ProcessHandle.allProcesses().map { it.info().command().orElse("") }.toList()
            .let { programs ->
                if (Os.current == Os.Mac) {
                    programs.filter { ".app/" in it }
                        .mapTo(HashSet()) { it.substringBefore(".app/").substringAfterLast('/') }
                } else {
                    programs.mapNotNullTo(HashSet(), ::appOf)
                }
            }

        /** Buiten de Mac heeft een programma geen app-map, dus daar zegt het pad welke app het is. */
        internal fun appOf(program: String): String? {
            val parts = program.replace('\\', '/').lowercase().split('/')
            val name = parts.last().removeSuffix(".exe")
            return programs[name] ?: when {
                parts.any { it.startsWith("android-studio") } -> "Android Studio"
                parts.any { it == "jetbrains" || it.startsWith("idea-") || it.startsWith("pycharm-") } -> "JetBrains"
                else -> null
            }
        }

        private val programs = mapOf(
            "code" to "Visual Studio Code", "cursor" to "Cursor", "windsurf" to "Windsurf",
            "antigravity" to "Antigravity", "lm-studio" to "LM Studio", "lm studio" to "LM Studio",
            "idea" to "JetBrains", "pycharm" to "JetBrains", "webstorm" to "JetBrains", "goland" to "JetBrains",
            "clion" to "JetBrains", "rider" to "JetBrains", "datagrip" to "JetBrains", "phpstorm" to "JetBrains",
            "rubymine" to "JetBrains", "rustrover" to "JetBrains", "studio" to "Android Studio",
        )
    }
}
