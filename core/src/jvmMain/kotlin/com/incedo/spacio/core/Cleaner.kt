package com.incedo.spacio.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.Path

/** Vindt en ruimt op wat opnieuw te maken of te downloaden is. Alles gaat naar de prullenmand en kan terug. */
class Cleaner(
    private val store: Store,
    home: Path = Path(System.getProperty("user.home")),
    private val trash: Trash = Trash.system,
    private val now: () -> Long = System::currentTimeMillis,
    private val runningApps: () -> Set<String> = ::runningApps,
    private val openFiles: () -> List<OpenFile> = OpenFiles::now,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(Scanner.PARALLEL),
) {
    private val home = home.toString()

    /** Vervangbaar in tests, want bestanden die alleen in iCloud staan zijn niet na te maken. */
    internal var reader: (String) -> List<Item> = FolderReader::read

    /** Schijven die ergens in de thuismap gekoppeld zijn, zoals een NAS of de map van OrbStack, horen er niet bij. */
    private val device = runCatching { (Files.getAttribute(home, "unix:dev") as Number).toInt() }.getOrNull()

    private class Size(
        val bytes: Long,
        val files: Int,
        val newestMillis: Long,
        val inCloud: Boolean,
        val complete: Boolean,
    )

    private class Project(val path: String) {
        val newest = AtomicLong()
        val ownBytes = AtomicLong()

        /** De map met de hoofdkopie, als dit een extra werkkopie van git is. */
        @Volatile
        var worktreeOf: String? = null
        fun touch(millis: Long) = newest.accumulateAndGet(millis, ::maxOf)
    }

    private class Found(val path: String, val rule: ProjectRule, val siblings: Set<String>, val project: Project)

    private class Walk(val onProgress: (Message) -> Unit) {
        val found = ConcurrentLinkedQueue<Found>()
        val worktrees = ConcurrentLinkedQueue<Project>()
        val repositories = ConcurrentLinkedQueue<Project>()
        val count = AtomicInteger()

        /** Mappen met pakketten waar een ander project via een koppeling naar verwijst, met de naam van dat project. */
        val links = ConcurrentHashMap<String, String>()
    }

    private val unreadable: MutableSet<String> = ConcurrentHashMap.newKeySet()

    suspend fun find(
        minimumBytes: Long = 5_000_000,
        onFound: (CleanItem) -> Unit = {},
        onProgress: (Message) -> Unit = {
        },
    ): CleanupResult = withContext(
        dispatcher,
    ) {
        unreadable.clear()
        val synced = SyncFolders.read(home)

        // Alleen om tijdens het zoeken al iets te laten zien. De uitkomst komt aan het eind in één keer.
        fun show(items: List<CleanItem>) = items.map { markSynced(it, synced) }.also { found ->
            found.filter {
                it.bytes >=
                    minimumBytes
            }.forEach(
                onFound,
            )
        }
        coroutineScope {
            val places = knownPlaces.map { place -> async { show(known(place)) } }
            val ollama = async { show(ollama()) }
            val installers = async { show(installers()) }
            val projects = async {
                val walk = Walk(onProgress)
                coroutineScope { walkProjects(this, home, null, walk) }
                val parts = walk.found.map {
                    async {
                        projectItem(it, walk.links[it.path])?.also { item ->
                            show(
                                listOf(item),
                            )
                        }
                    }
                }.awaitAll().filterNotNull()
                parts + show(walk.worktrees.map(::worktreeItem)) + show(quietProjects(walk, parts))
            }
            val caches = async { show(appCaches()) }
            val items =
                places.awaitAll().flatten() + ollama.await() + caches.await() + installers.await() + projects.await()
            val disk = Files.getFileStore(Path(home))
            CleanupResult(
                items.map { markSynced(it, synced) }.filter { it.bytes >= minimumBytes }.sortedByDescending { it.bytes },
                disk.totalSpace,
                disk.usableSpace,
                now(),
                unreadable.sorted(),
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
            throw CheckFailed(
                msg("clean.pinned", item.title),
            )
        }
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) throw CheckFailed(msg("gone", item.title))
        // Een koppeling onderweg kan naar iets anders wijzen dan wat er is beoordeeld.
        if (path.toRealPath() != path) throw CheckFailed(msg("is_link", item.title))
        val synced = SyncFolders.read(home)
        val again = recognize(item, synced) ?: throw CheckFailed(msg("clean.changed", item.title))
        if (item.safety == Safety.Safe && again.safety != Safety.Safe) {
            throw CheckFailed(
                msg("clean.no_longer_safe", item.title),
            )
        }
        if (markSynced(item, synced) != item) throw CheckFailed(msg("clean.now_synced", item.title))
        requireUnused(item)
        item.app?.let { app ->
            if (runningApps().any { it.startsWith(app) || (app == "JetBrains" && it in jetBrainsApps) }) {
                throw CheckFailed(
                    msg("clean.quit_first", app, item.title),
                )
            }
        }
        store.moveToTrash(trash, item.title, path, item.bytes, now())
    }

    private var lastOpen: Pair<Long, List<OpenFile>>? = null

    /** Een korte tijd hetzelfde antwoord, zodat tien onderdelen achter elkaar niet tien keer wachten. */
    @Synchronized
    private fun open(): List<OpenFile> = lastOpen?.takeIf { System.nanoTime() - it.first < 3_000_000_000 }?.second
        ?: openFiles().also { lastOpen = System.nanoTime() to it }

    /** Een server die nog draait of een download die nog loopt, gaat stuk als zijn bestanden verdwijnen. */
    private fun requireUnused(item: CleanItem) {
        val project = when (item.group) {
            CleanGroup.Projects -> item.path.substringBeforeLast('/')
            CleanGroup.QuietProjects -> item.path
            else -> null
        }
        val user = open().find { file ->
            isWithin(file.path, item.path) ||
                project != null && file.folder && isWithin(file.path, project) &&
                runtimes.any {
                    file.program.startsWith(
                        it,
                        ignoreCase = true,
                    )
                }
        } ?: return
        throw CheckFailed(msg("in_use_now", item.title, user.program))
    }

    /** Verplaatst één bestand dat de gebruiker zelf aanwees, mits het sinds de scan niet is veranderd. */
    suspend fun trashFile(file: FileEntry, rules: Rules): Unit = withContext(dispatcher) {
        rules.cleanupBlocker(file)?.let { throw CheckFailed(msg("stays", file.name, it)) }
        SyncFolders.read(home).serviceOf(file.path)?.let { throw CheckFailed(msg("stays.sure", file.name, it.caution)) }
        val path = Path(file.path)
        if (Fingerprint.of(path)?.matches(file) != true) throw CheckFailed(msg("changed_since_scan_rescan", file.name))
        if (path.toRealPath() != path) throw CheckFailed(msg("is_link", file.name))
        OpenFiles.writer(file.path, openFiles())?.let { throw CheckFailed(msg("in_use_by", file.name, it)) }
        store.moveToTrash(trash, plain(file.name), path, file.allocated, now())
    }

    /**
     * Zet iets terug uit de prullenmand. Overschrijft nooit wat er intussen staat. Alleen een bestand met precies dezelfde
     * inhoud, zoals na ruimte delen, wisselt van plek: dat gaat dan zelf naar de prullenmand.
     */
    suspend fun undo(removal: Removal): Unit = withContext(dispatcher) {
        val source = Path(removal.trashedPath)
        val target = Path(removal.path)
        val inTheWay = Files.exists(target, LinkOption.NOFOLLOW_LINKS)
        if (inTheWay && !sameFile(source, target)) throw CheckFailed(msg("undo.occupied", removal.title))
        try {
            Files.createDirectories(target.parent)
            val aside = if (inTheWay) trash.move(target) ?: throw IOException("De prullenmand weigerde $target") else null
            try {
                Files.move(source, target)
            } catch (failure: IOException) {
                aside?.let { Files.move(it, target) }
                throw failure
            }
        } catch (_: java.nio.file.NoSuchFileException) {
            throw CheckFailed(msg("undo.gone", removal.title))
        } catch (_: IOException) {
            throw CheckFailed(msg("undo.refused", source.fileName))
        }
        store.deleteRemoval(removal.id)
    }

    /** Gewone bestanden met dezelfde inhoud, waar op dit moment niemand in schrijft. */
    private suspend fun sameFile(source: Path, target: Path): Boolean {
        val before = Fingerprint.of(target) ?: return false
        if (Fingerprint.of(source) == null || OpenFiles.writer(target.toString(), openFiles()) != null) return false
        val same = try {
            Content.sameBytes(source, target)
        } catch (_: IOException) {
            false
        }
        return same && Fingerprint.of(target) == before
    }

    /** Alleen wat nog in de prullenmand ligt. Wat daar weg is, kan niet meer terug en verdwijnt uit het overzicht. */
    suspend fun removals(): List<Removal> = withContext(dispatcher) {
        store.removals().filter { removal ->
            val trashed = Path(removal.trashedPath)
            // Alleen vergeten wat zeker weg is. Zonder toegang, of met de schijf los, blijft het onthouden.
            if (Files.notExists(trashed, LinkOption.NOFOLLOW_LINKS) &&
                Files.isReadable(trashed.parent)
            ) {
                store.deleteRemoval(
                    removal.id,
                )
            }
            Files.exists(trashed, LinkOption.NOFOLLOW_LINKS)
        }
    }

    private suspend fun recognize(item: CleanItem, synced: SyncFolders): CleanItem? {
        val path = Path(item.path)
        return when (item.group) {
            CleanGroup.Projects -> {
                val siblings = FolderReader.read(path.parent.toString()).mapTo(HashSet()) { it.name }
                val rule =
                    projectRules.find { it.folder == path.fileName.toString() && it.evidence(siblings) } ?: return null
                projectItem(
                    Found(
                        item.path,
                        rule,
                        siblings,
                        Project(path.parent.toString()).apply { touch(item.lastUsedMillis ?: 0) },
                    ),
                )
            }

            CleanGroup.QuietProjects -> quietItem(
                item.path,
                item.bytes,
                item.fileCount,
                maxOf(item.lastUsedMillis ?: 0, GitCheck.lastAction(path)),
                measure(item.path).inCloud,
            )
                ?.let { markSynced(it, synced) }?.takeIf { it.caution == item.caution && it.what == item.what }

            CleanGroup.Installers -> item.takeIf {
                isInstaller(path.fileName.toString()) &&
                    path.parent.toString() == "$home/Downloads"
            }

            CleanGroup.Caches -> item.takeIf { isAppCache(item.path) }

            else -> item.takeIf {
                knownPlaces.any { place ->
                    place.safety != Safety.Tool && depthBelow(
                        "$home/${place.path}",
                        item.path,
                    ) == place.each
                }
            }
        }
    }

    /**
     * In een map die gelijkloopt met een NAS of de cloud verdwijnt iets mogelijk op beide plekken. Voor pakketten en bouwresultaten maakt dat
     * niet uit, want die zijn opnieuw te maken. Voor al het andere hoort de gebruiker het te weten.
     */
    private fun markSynced(item: CleanItem, synced: SyncFolders): CleanItem {
        val warning = synced.touching(item.path)?.caution ?: return item
        if (item.safety == Safety.Safe ||
            item.caution.let { it == warning || it?.key == Message.JOINED && warning in it.args }
        ) {
            return item
        }
        return item.copy(caution = joined(listOfNotNull(warning, item.caution)))
    }

    private fun depthBelow(folder: String, path: String): Int = when {
        path == folder -> 0
        !isWithin(path, folder) -> -1
        else -> path.removePrefix("$folder/").count { it == '/' } + 1
    }

    private suspend fun known(place: KnownPlace): List<CleanItem> {
        val folder = "$home/${place.path}"
        // Staat deze plek via een koppeling ergens anders, dan is niet zeker wat er staat.
        if (!Path(folder).isPlainDirectory() ||
            runCatching { Path(folder).toRealPath().toString() }.getOrNull() != folder
        ) {
            return emptyList()
        }
        var paths = listOf(folder)
        repeat(place.each) {
            paths =
                paths.flatMap { path -> list(path).filter { it.type == Item.Type.Folder }.map { "$path/${it.name}" } }
        }
        return paths.map { path ->
            val size = measure(path)
            CleanItem(
                path = path, group = place.group,
                title = if (place.each == 0) {
                    place.title
                } else {
                    place.name(
                        path.removePrefix("$folder/"),
                    )
                },
                what = place.what, effect = place.effect, safety = place.safety, bytes = size.bytes, fileCount = size.files,
                lastUsedMillis = size.newestMillis.takeIf {
                    it > 0
                },
                    comeBack = place.comeBack, toolCommand = place.toolCommand, app = place.app,
            )
        }
    }

    /** Modellen van Ollama delen onderdelen met elkaar, dus alleen Ollama zelf kan er één weghalen. */
    private fun ollama(): List<CleanItem> {
        val library = Path(home, ".ollama", "models", "manifests")
        if (!library.isPlainDirectory()) return emptyList()
        val manifests = try {
            Files.walk(library, 5).use { paths ->
                paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.toList()
            }
        } catch (_: IOException) {
            return emptyList()
        }
        return manifests.mapNotNull { file ->
            val parts = library.relativize(file).map { it.toString() }
            if (parts.size < 3) return@mapNotNull null
            val name = parts.drop(1).dropWhile { it == "library" }.dropLast(1).joinToString("/") + ":" + parts.last()
            // De naam komt in een opdracht om te plakken, dus alleen gewone tekens mogen erin.
            if (!name.matches(Regex("[A-Za-z0-9._/:-]+"))) return@mapNotNull null
            val bytes = runCatching {
                Json.parseToJsonElement(Files.readString(file)).jsonObject.getValue("layers").jsonArray.sumOf {
                    it.jsonObject.getValue(
                        "size",
                    ).jsonPrimitive.long
                }
            }.getOrNull() ?: return@mapNotNull null
            CleanItem(
                path = file.toString(), group = CleanGroup.AiModels, title = plain(name), what = msg("ollama.what"),
                effect = msg("ollama.effect", name), safety = Safety.Tool, bytes = bytes, fileCount = 1,
                lastUsedMillis = Files.getLastModifiedTime(file).toMillis(), toolCommand = "ollama rm $name", comeBack = "ollama pull $name",
            )
        }
    }

    private val cacheFolder = "$home/Library/Caches"

    /** Caches van gewone apps. Die van macOS zelf en de mappen die al een eigen uitleg hebben, blijven buiten beeld. */
    private fun isAppCache(path: String): Boolean = depthBelow(cacheFolder, path) == 1 &&
        !path.substringAfterLast('/').let {
            it.startsWith(".") || it.startsWith("com.apple.") || it in setOf(
                "CloudKit",
                "FamilyCircle",
                "GeoServices",
                "PassKit",
            )
        } &&
        knownPlaces.none { isWithin("$home/${it.path}", path) }

    private suspend fun appCaches(): List<CleanItem> = coroutineScope {
        list(cacheFolder).filter { it.type == Item.Type.Folder && isAppCache("$cacheFolder/${it.name}") }.map { item ->
            async {
                val size = measure("$cacheFolder/${item.name}")
                CleanItem(
                    path = "$cacheFolder/${item.name}", group = CleanGroup.Caches,
                    title = msg(
                        "cache.title",
                        readableName(item.name),
                    ),
                    what = msg("cache.what"),
                    effect = msg("cache.effect"),
                    safety = Safety.Check, bytes = size.bytes, fileCount = size.files,
                    lastUsedMillis = size.newestMillis.takeIf {
                        it >
                            0
                    },
                )
            }
        }.awaitAll().filter { it.bytes >= CACHE_BYTES }
    }

    /** Van com.spotify.client naar Spotify. */
    private fun readableName(name: String): String {
        val parts = name.split('.')
        if (parts.size < 3) return name
        val general = setOf("client", "app", "mac", "macos", "desktop", "shipit", "helper")
        return parts.drop(1).lastOrNull { it.lowercase() !in general }?.replaceFirstChar { it.uppercase() } ?: name
    }

    private fun isInstaller(name: String) = name.substringAfterLast('.', "").lowercase() in setOf(
        "dmg",
        "pkg",
        "xip",
        "iso",
        "ipsw",
    )

    private fun installers(): List<CleanItem> = list("$home/Downloads").filter {
        it.type == Item.Type.File &&
            isInstaller(
                it.name,
            ) && !it.cloudOnly
    }.map {
        CleanItem(
            path = "$home/Downloads/${it.name}", group = CleanGroup.Installers, title = plain(it.name),
            what = msg("installer.what"), effect = msg("installer.effect"),
            // Een schijfkopie kan ook eigen gegevens bevatten, dus hier beslist de gebruiker altijd zelf.
            safety = Safety.Check, bytes = it.allocated, fileCount = 1, lastUsedMillis = it.modifiedMillis,
        )
    }

    /** Loopt door gewone mappen en onthoudt per project wanneer er voor het laatst aan gewerkt is. */
    private fun walkProjects(scope: CoroutineScope, folder: String, project: Project?, walk: Walk) {
        scope.launch {
            scope.ensureActive()
            val items = list(folder)
            val names = items.mapTo(HashSet()) { it.name }
            walk.count.incrementAndGet().let { if (it % 500 == 0) walk.onProgress(msg("clean.folders_seen", it)) }
            // Een los pakket in een grotere map hoort bij het project eromheen, tenzij het een eigen .git heeft.
            val current = if (folder != home && (project == null || ".git" in names) &&
                names.any(::isProjectFile)
            ) {
                Project(
                    folder,
                )
            } else {
                project
            }
            if (current?.path == folder && items.any { it.name == ".git" && it.type == Item.Type.File }) {
                current.worktreeOf = mainOfWorktree(folder)
                if (current.worktreeOf != null) walk.worktrees += current
            }
            if (current?.path == folder &&
                items.any { it.name == ".git" && it.type == Item.Type.Folder }
            ) {
                walk.repositories += current
            }
            for (item in items) {
                val path = "$folder/${item.name}"
                when (item.type) {
                    Item.Type.File -> {
                        current?.ownBytes?.addAndGet(item.allocated)
                        if (!item.name.startsWith(".")) current?.touch(item.modifiedMillis)
                    }

                    Item.Type.Folder -> {
                        if (item.cloudOnly) continue
                        val rule = projectRules.find { it.folder == item.name && it.evidence(names) }
                        when {
                            rule != null -> walk.found += Found(path, rule, names, current ?: Project(folder))

                            folder == home && item.name == "Library" -> Unit

                            // Hier zetten Claude Code en andere assistenten hun extra werkkopieën neer.
                            item.name == ".claude" && folder != home ->
                                walkProjects(scope, "$path/worktrees", current, walk)

                            item.name == ".worktrees" -> walkProjects(scope, path, current, walk)

                            item.name.startsWith(".") || item.name == "node_modules" || PathProtection.of(
                                "/_/${item.name}",
                                home,
                            ) != null -> Unit

                            else -> walkProjects(scope, path, current, walk)
                        }
                    }

                    Item.Type.Link -> if (projectRules.any { it.folder == item.name }) {
                        runCatching { Path(path).toRealPath().toString() }.getOrNull()?.let {
                            walk.links[it] =
                                folder.substringAfterLast(
                                    '/',
                                )
                        }
                    }

                    Item.Type.Other -> Unit
                }
            }
        }
    }

    private fun mainOfWorktree(folder: String): String? = try {
        Files.readString(Path(folder, ".git")).lineSequence().first().removePrefix("gitdir:").trim()
            .takeIf { "/.git/worktrees/" in it }?.substringBefore("/.git/worktrees/")
    } catch (_: IOException) {
        null
    }

    private fun hasBranch(worktree: String): Boolean = try {
        val folder = Files.readString(Path(worktree, ".git")).removePrefix("gitdir:").trim()
        Files.readString(Path(worktree).resolve(folder).resolve("HEAD")).startsWith("ref:")
    } catch (_: IOException) {
        false
    }

    /** Een werkkopie kan werk bevatten dat nergens anders staat. Git haalt hem daarom weg en weigert als er iets openstaat. */
    private fun worktreeItem(project: Project): CleanItem {
        fun quote(path: String) = "'" + path.replace("'", "'\\''") + "'"
        val main = project.worktreeOf!!
        return CleanItem(
            path = project.path, group = CleanGroup.Worktrees, title = plain(project.path.substringAfterLast('/')),
            what = msg("worktree.what", main.substringAfterLast('/')),
            effect = msg("worktree.effect"),
            caution = joined(
                listOfNotNull(msg("worktree.ignored"), msg("worktree.no_branch").takeIf { !hasBranch(project.path) }),
            ),
            safety = Safety.Tool, bytes = project.ownBytes.get(), fileCount = 0,
            lastUsedMillis = project.newest.get().takeIf {
                it >
                    0
            },
            toolCommand = "git -C ${quote(main)} worktree remove ${quote(project.path)}",
        )
    }

    /** Projecten met een eigen git-map waar al maanden niets gebeurde. Zit er nog een project of werkkopie in, dan blijft de map buiten beeld. */
    private suspend fun quietProjects(walk: Walk, parts: List<CleanItem>): List<CleanItem> = coroutineScope {
        if (!GitCheck.available) return@coroutineScope emptyList()
        val roots = (walk.repositories + walk.worktrees).map { it.path }
        val general = listOf("Desktop", "Documents", "Downloads").map { "$home/$it" }
        walk.repositories.filter { project ->
            project.path !in general && roots.none {
                it != project.path && isWithin(
                    it,
                    project.path,
                )
            }
        }.map { project ->
            async {
                val last = maxOf(project.newest.get(), GitCheck.lastAction(Path(project.path)))
                if (last == 0L || now() - last < QUIET_DAYS * DAY_MILLIS) return@async null
                val size = measure(project.path)
                // Pakketten en bouwresultaten staan al apart in de lijst en tellen maar één keer mee.
                val apart = parts.filter { isWithin(it.path, project.path) }.sumOf { it.bytes }
                quietItem(project.path, (size.bytes - apart).coerceAtLeast(0), size.files, last, size.inCloud)
            }
        }.awaitAll().filterNotNull()
    }

    private fun quietItem(path: String, bytes: Long, files: Int, last: Long, inCloud: Boolean): CleanItem? {
        val days = (now() - last) / DAY_MILLIS
        if (days < QUIET_DAYS || !Path(path, ".git").isPlainDirectory()) return null
        // Git zou de inhoud van bestanden in iCloud eerst downloaden.
        val state = if (inCloud) null else GitCheck.of(Path(path))
        val onlyHere = state?.let {
            listOfNotNull(
                msg("quiet.files", it.openFiles).takeIf { _ -> it.openFiles > 0 },
                msg("quiet.commits", it.unpushed).takeIf { _ -> it.unpushed > 0 },
                msg("quiet.stashes", it.stashes).takeIf { _ -> it.stashes > 0 },
            )
        }.orEmpty()
        val forgotten = state?.ignored.orEmpty()
        val names = forgotten.take(3).joinToString(", ").let {
            if (forgotten.size > 3) {
                msg(
                    "and_more",
                    it,
                    forgotten.size - 3,
                )
            } else {
                plain(it)
            }
        }
        return CleanItem(
            path = path, group = CleanGroup.QuietProjects, title = plain(path.substringAfterLast('/')),
            what = when {
                state == null -> msg("quiet.unknown")
                state.online == null -> msg("quiet.only_here")
                state.complete -> msg("quiet.online", state.online)
                else -> msg("quiet.not_all_online", state.online)
            },
            effect = if (state?.complete == true) {
                msg("quiet.effect.online")
            } else {
                msg("quiet.effect.only_here")
            },
            safety = Safety.Check, bytes = bytes, fileCount = files, lastUsedMillis = last,
            comeBack = state?.takeIf { it.complete }?.cloneUrl?.let { "git clone $it" },
            caution = listOfNotNull(
                msg("partly_in_cloud").takeIf { inCloud },
                msg("quiet.submodules").takeIf { Files.exists(Path(path, ".gitmodules")) },
                joined(onlyHere, ", ")?.let { msg("quiet.here", it) },
                msg("quiet.ignored", names).takeIf { forgotten.isNotEmpty() },
            ).let(::joined),
        )
    }

    private fun isProjectFile(name: String) = name in setOf(
        ".git", "package.json", "Cargo.toml", "pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts",
        "pyproject.toml", "requirements.txt", "pubspec.yaml", "Package.swift", "Podfile", "go.mod",
    )

    private suspend fun projectItem(found: Found, linkedBy: String? = null): CleanItem? {
        val rule = found.rule
        val isPython = rule.folder.endsWith("venv")
        if (isPython && !Files.isRegularFile(Path(found.path, "pyvenv.cfg"))) return null
        val size = measure(found.path)
        val comeBack = rule.comeBack(found.siblings)
        val folder = Path(found.path).parent
        val caution = when {
            size.inCloud -> msg("partly_in_cloud")
            !size.complete -> msg("clean.partly_unreadable")
            isPython && comeBack == null -> msg("clean.no_package_list")
            linkedBy != null -> msg("clean.linked", linkedBy)
            !versionsKnown(rule.folder, folder, found) -> msg("clean.no_versions")
            rule.folder == "build" && releases.any { Files.exists(Path(found.path, it)) } -> msg("clean.release")
            size.bytes > 0 && trackedByGit(found.path) -> msg("clean.tracked")
            else -> null
        }
        val projectName = found.project.path.substringAfterLast('/')
        val inside = Path(found.path).parent.toString().removePrefix(found.project.path).trim('/')
        return CleanItem(
            path = found.path, group = CleanGroup.Projects,
            title = joined(
                listOf(plain(projectName + if (inside.isEmpty()) "" else "/$inside"), rule.title),
                ": ",
            )!!,
            what = rule.what,
            effect = when {
                comeBack == null && rule.folder != "DerivedData" -> msg("clean.effect.rebuild")
                rule.folder in setOf("node_modules", ".venv", "venv", "Pods") -> msg("clean.effect.packages")
                else -> msg("clean.effect.automatic")
            },
            safety = if (caution == null) Safety.Safe else Safety.Check, bytes = size.bytes, fileCount = size.files,
            lastUsedMillis = found.project.newest.get().takeIf { it > 0 }, comeBack = comeBack, caution = caution,
        )
    }

    /** Of een lockbestand of een lijst met vaste versies zegt wat er precies terugkomt. */
    private fun versionsKnown(folder: String, project: Path, found: Found): Boolean = when (folder) {
        "node_modules" -> generateSequence(project) { it.parent }.takeWhile {
            it.toString() != home && isWithin(
                it.toString(),
                home,
            )
        }
            .any { parent ->
                listOf(
                    "package-lock.json",
                    "npm-shrinkwrap.json",
                    "yarn.lock",
                    "pnpm-lock.yaml",
                    "bun.lock",
                    "bun.lockb",
                ).any { Files.exists(parent.resolve(it)) }
            }

        "Pods" -> "Podfile.lock" in found.siblings

        ".venv", "venv" -> "uv.lock" in found.siblings || "poetry.lock" in found.siblings || fixedRequirements(
            project.resolve("requirements.txt"),
        )

        else -> true
    }

    private fun fixedRequirements(file: Path): Boolean = try {
        Files.readAllLines(file).map { it.substringBefore(" #").trim() }.filter {
            it.isNotEmpty() && !it.startsWith("#") &&
                !it.startsWith(
                    "--hash",
                )
        }
            .let { lines -> lines.isNotEmpty() && lines.all { "==" in it || " @ " in it } }
    } catch (_: IOException) {
        false
    }

    private fun trackedByGit(path: String): Boolean {
        if (!GitCheck.available) return true
        var folder: Path? = Path(path).parent
        while (folder != null && isWithin(folder.toString(), home)) {
            if (Files.exists(folder.resolve(".git"), LinkOption.NOFOLLOW_LINKS)) {
                // Zonder fsmonitor, want die instelling kan een programma uit de map zelf starten.
                val process = ProcessBuilder(
                    "/usr/bin/git",
                    "-c",
                    "core.fsmonitor=false",
                    "-C",
                    folder.toString(),
                    "ls-files",
                    "--",
                    path,
                )
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start()
                return process.inputStream.use { stream ->
                    val tracked = stream.read() != -1
                    process.destroy()
                    process.waitFor(2, TimeUnit.SECONDS)
                    tracked
                }
            }
            folder = folder.parent
        }
        return false
    }

    /** Telt een harde koppeling alleen mee als alle koppelingen binnen deze map liggen. Anders komt er niets vrij. */
    private suspend fun measure(root: String): Size {
        val bytes = AtomicLong()
        val files = AtomicInteger()
        val newest = AtomicLong()
        val inCloud = java.util.concurrent.atomic.AtomicBoolean()
        val complete = java.util.concurrent.atomic.AtomicBoolean(true)
        val shared = ConcurrentHashMap<Long, AtomicInteger>()
        coroutineScope {
            fun walk(folder: String) {
                launch(dispatcher) {
                    ensureActive()
                    for (item in list(folder) { complete.set(false) }) {
                        when (item.type) {
                            Item.Type.Folder -> if (item.cloudOnly) inCloud.set(true) else walk("$folder/${item.name}")

                            Item.Type.File -> {
                                files.incrementAndGet()
                                if (item.cloudOnly) inCloud.set(true)
                                newest.accumulateAndGet(item.modifiedMillis, ::maxOf)
                                if (item.links <= 1 ||
                                    shared.getOrPut(item.inode) { AtomicInteger() }.incrementAndGet() == item.links
                                ) {
                                    bytes.addAndGet(
                                        item.allocated,
                                    )
                                }
                            }

                            else -> Unit
                        }
                    }
                }
            }
            walk(root)
        }
        return Size(bytes.get(), files.get(), newest.get(), inCloud.get(), complete.get())
    }

    private fun list(folder: String, onDenied: () -> Unit = {}): List<Item> = try {
        reader(folder).filter { it.type != Item.Type.Folder || device == null || it.device == device }
    } catch (_: IOException) {
        if (Files.isDirectory(Path(folder), LinkOption.NOFOLLOW_LINKS)) {
            unreadable += folder
            onDenied()
        }
        emptyList()
    }

    companion object {
        private val runtimes =
            listOf("node", "bun", "deno", "npm", "pnpm", "yarn", "python", "ruby", "java", "cargo", "gradle", "flutter", "dart", "next", "uvicorn", "gunicorn", "php", "go")
        private val releases = listOf(
            "outputs/bundle",
            "outputs/mapping",
            "app/outputs/bundle",
            "app/outputs/mapping",
            "ios/ipa",
        )
        private const val QUIET_DAYS = 90L
        private const val CACHE_BYTES = 50_000_000L
        private val jetBrainsApps =
            setOf("IntelliJ IDEA", "PyCharm", "WebStorm", "GoLand", "CLion", "Rider", "DataGrip", "PhpStorm", "RubyMine", "RustRover", "DataSpell", "Fleet")

        /** Namen van geopende apps, zoals ze in hun .app-map heten. */
        fun runningApps(): Set<String> = ProcessHandle.allProcesses().map { it.info().command().orElse("") }.toList()
            .filter { ".app/" in it }.mapTo(HashSet()) { it.substringBefore(".app/").substringAfterLast('/') }
    }
}
