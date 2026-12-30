package com.incedo.spacio.core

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

    private class Size(val bytes: Long, val files: Int, val newestMillis: Long, val inCloud: Boolean, val complete: Boolean)

    private class Project(val path: String) {
        val newest = AtomicLong()
        val ownBytes = AtomicLong()

        /** De map met de hoofdkopie, als dit een extra werkkopie van git is. */
        @Volatile
        var worktreeOf: String? = null
        fun touch(millis: Long) = newest.accumulateAndGet(millis, ::maxOf)
    }

    private class Found(val path: String, val rule: ProjectRule, val siblings: Set<String>, val project: Project)

    private class Walk(val onProgress: (String) -> Unit) {
        val found = ConcurrentLinkedQueue<Found>()
        val worktrees = ConcurrentLinkedQueue<Project>()
        val repositories = ConcurrentLinkedQueue<Project>()
        val count = AtomicInteger()

        /** Mappen met pakketten waar een ander project via een koppeling naar verwijst, met de naam van dat project. */
        val links = ConcurrentHashMap<String, String>()
    }

    private val unreadable: MutableSet<String> = ConcurrentHashMap.newKeySet()

    suspend fun find(minimumBytes: Long = 5_000_000, onFound: (CleanItem) -> Unit = {}, onProgress: (String) -> Unit = {}): CleanupResult = withContext(dispatcher) {
        unreadable.clear()
        val synced = SyncFolders.read(home)
        // Alleen om tijdens het zoeken al iets te laten zien. De uitkomst komt aan het eind in één keer.
        fun show(items: List<CleanItem>) = items.map { markSynced(it, synced) }.also { found -> found.filter { it.bytes >= minimumBytes }.forEach(onFound) }
        coroutineScope {
            val places = knownPlaces.map { place -> async { show(known(place)) } }
            val ollama = async { show(ollama()) }
            val installers = async { show(installers()) }
            val projects = async {
                val walk = Walk(onProgress)
                coroutineScope { walkProjects(this, home, null, walk) }
                val parts = walk.found.map { async { projectItem(it, walk.links[it.path])?.also { item -> show(listOf(item)) } } }.awaitAll().filterNotNull()
                parts + show(walk.worktrees.map(::worktreeItem)) + show(quietProjects(walk, parts))
            }
            val caches = async { show(appCaches()) }
            val items = places.awaitAll().flatten() + ollama.await() + caches.await() + installers.await() + projects.await()
            val disk = Files.getFileStore(Path(home))
            CleanupResult(items.map { markSynced(it, synced) }.filter { it.bytes >= minimumBytes }.sortedByDescending { it.bytes }, disk.totalSpace, disk.usableSpace, now(), unreadable.sorted())
        }
    }

    /**
     * Verplaatst [item] naar de prullenmand. De app herkent de map eerst opnieuw, want tussen kijken en opruimen
     * kan er iets anders op die plek staan.
     */
    suspend fun trash(item: CleanItem, pins: Set<String> = emptySet()): Unit = withContext(dispatcher) {
        if (item.safety == Safety.Tool) throw CheckFailed("${item.title} ruim je op met het programma zelf.")
        val path = Path(item.path)
        if (!isWithin(item.path, home) || item.path == home) throw CheckFailed("${item.title} staat buiten je thuismap.")
        if (pins.any { isWithin(it, item.path) || isWithin(item.path, it) }) throw CheckFailed("${item.title} is vastgezet.")
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) throw CheckFailed("${item.title} staat er niet meer.")
        // Een koppeling onderweg kan naar iets anders wijzen dan wat er is beoordeeld.
        if (path.toRealPath() != path) throw CheckFailed("${item.title} is een koppeling naar een andere plek.")
        val synced = SyncFolders.read(home)
        val again = recognize(item, synced) ?: throw CheckFailed("${item.title} is veranderd sinds het zoeken. Zoek opnieuw.")
        if (item.safety == Safety.Safe && again.safety != Safety.Safe) throw CheckFailed("${item.title} is niet meer zeker veilig. Zoek opnieuw.")
        if (markSynced(item, synced) != item) throw CheckFailed("${item.title} staat in een map die sinds het zoeken gelijkloopt met een andere plek. Zoek opnieuw.")
        requireUnused(item)
        item.app?.let { app -> if (runningApps().any { it.startsWith(app) || (app == "JetBrains" && it in jetBrainsApps) }) throw CheckFailed("Sluit eerst $app. Daarna kan ${item.title} weg.") }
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
            isWithin(file.path, item.path) || project != null && file.folder && isWithin(file.path, project) && runtimes.any { file.program.startsWith(it, ignoreCase = true) }
        } ?: return
        throw CheckFailed("${item.title} is nu in gebruik door ${user.program}. Stop dat eerst.")
    }

    /** Verplaatst één bestand dat de gebruiker zelf aanwees, mits het sinds de scan niet is veranderd. */
    suspend fun trashFile(file: FileEntry, rules: Rules): Unit = withContext(dispatcher) {
        rules.cleanupBlocker(file)?.let { throw CheckFailed("${file.name} blijft staan. $it") }
        SyncFolders.read(home).serviceOf(file.path)?.let { throw CheckFailed("${file.name} blijft staan. ${it.caution} Haal het zelf weg als je zeker bent.") }
        val path = Path(file.path)
        if (Fingerprint.of(path)?.matches(file) != true) throw CheckFailed("${file.name} is veranderd sinds de scan. Scan opnieuw.")
        if (path.toRealPath() != path) throw CheckFailed("${file.name} is een koppeling naar een andere plek.")
        OpenFiles.writer(file.path, openFiles())?.let { throw CheckFailed("${file.name} is in gebruik door $it. Sluit dat eerst.") }
        store.moveToTrash(trash, file.name, path, file.allocated, now())
    }

    /**
     * Zet iets terug uit de prullenmand. Overschrijft nooit wat er intussen staat. Alleen een bestand met precies dezelfde
     * inhoud, zoals na ruimte delen, wisselt van plek: dat gaat dan zelf naar de prullenmand.
     */
    suspend fun undo(removal: Removal): Unit = withContext(dispatcher) {
        val source = Path(removal.trashedPath)
        val target = Path(removal.path)
        val inTheWay = Files.exists(target, LinkOption.NOFOLLOW_LINKS)
        if (inTheWay && !sameFile(source, target)) throw CheckFailed("Op de oude plek staat alweer iets. ${removal.title} blijft in de prullenmand.")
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
            throw CheckFailed("${removal.title} ligt niet meer in de prullenmand.")
        } catch (_: IOException) {
            throw CheckFailed("macOS liet het terugzetten niet toe. Open de prullenmand, klik met rechts op ${source.fileName} en kies 'Zet terug'.")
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
            if (Files.notExists(trashed, LinkOption.NOFOLLOW_LINKS) && Files.isReadable(trashed.parent)) store.deleteRemoval(removal.id)
            Files.exists(trashed, LinkOption.NOFOLLOW_LINKS)
        }
    }

    private suspend fun recognize(item: CleanItem, synced: SyncFolders): CleanItem? {
        val path = Path(item.path)
        return when (item.group) {
            CleanGroup.Projects -> {
                val siblings = FolderReader.read(path.parent.toString()).mapTo(HashSet()) { it.name }
                val rule = projectRules.find { it.folder == path.fileName.toString() && it.evidence(siblings) } ?: return null
                projectItem(Found(item.path, rule, siblings, Project(path.parent.toString()).apply { touch(item.lastUsedMillis ?: 0) }))
            }
            CleanGroup.QuietProjects -> quietItem(item.path, item.bytes, item.fileCount, maxOf(item.lastUsedMillis ?: 0, GitCheck.lastAction(path)), measure(item.path).inCloud)
                ?.let { markSynced(it, synced) }?.takeIf { it.caution == item.caution && it.what == item.what }
            CleanGroup.Installers -> item.takeIf { isInstaller(path.fileName.toString()) && path.parent.toString() == "$home/Downloads" }
            CleanGroup.Caches -> item.takeIf { isAppCache(item.path) }
            else -> item.takeIf { knownPlaces.any { place -> place.safety != Safety.Tool && depthBelow("$home/${place.path}", item.path) == place.each } }
        }
    }

    /**
     * In een map die gelijkloopt met een NAS of de cloud verdwijnt iets mogelijk op beide plekken. Voor pakketten en bouwresultaten maakt dat
     * niet uit, want die zijn opnieuw te maken. Voor al het andere hoort de gebruiker het te weten.
     */
    private fun markSynced(item: CleanItem, synced: SyncFolders): CleanItem {
        val warning = synced.touching(item.path)?.caution ?: return item
        if (item.safety == Safety.Safe || item.caution.orEmpty().startsWith(warning)) return item
        return item.copy(caution = listOfNotNull(warning, item.caution).joinToString(" "))
    }

    private fun depthBelow(folder: String, path: String): Int = when {
        path == folder -> 0
        !isWithin(path, folder) -> -1
        else -> path.removePrefix("$folder/").count { it == '/' } + 1
    }

    private suspend fun known(place: KnownPlace): List<CleanItem> {
        val folder = "$home/${place.path}"
        // Staat deze plek via een koppeling ergens anders, dan is niet zeker wat er staat.
        if (!Path(folder).isPlainDirectory() || runCatching { Path(folder).toRealPath().toString() }.getOrNull() != folder) return emptyList()
        var paths = listOf(folder)
        repeat(place.each) { paths = paths.flatMap { path -> list(path).filter { it.type == Item.Type.Folder }.map { "$path/${it.name}" } } }
        return paths.map { path ->
            val size = measure(path)
            CleanItem(
                path = path, group = place.group, title = if (place.each == 0) place.title else place.name(path.removePrefix("$folder/")),
                what = place.what, effect = place.effect, safety = place.safety, bytes = size.bytes, fileCount = size.files,
                lastUsedMillis = size.newestMillis.takeIf { it > 0 }, comeBack = place.comeBack, toolCommand = place.toolCommand, app = place.app,
            )
        }
    }

    /** Modellen van Ollama delen onderdelen met elkaar, dus alleen Ollama zelf kan er één weghalen. */
    private fun ollama(): List<CleanItem> {
        val library = Path(home, ".ollama", "models", "manifests")
        if (!library.isPlainDirectory()) return emptyList()
        val manifests = try {
            Files.walk(library, 5).use { paths -> paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.toList() }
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
                Json.parseToJsonElement(Files.readString(file)).jsonObject.getValue("layers").jsonArray.sumOf { it.jsonObject.getValue("size").jsonPrimitive.long }
            }.getOrNull() ?: return@mapNotNull null
            CleanItem(
                path = file.toString(), group = CleanGroup.AiModels, title = name, what = "Een AI-model dat je met Ollama hebt gedownload.",
                effect = "Je haalt het later terug met 'ollama pull $name'.", safety = Safety.Tool, bytes = bytes, fileCount = 1,
                lastUsedMillis = Files.getLastModifiedTime(file).toMillis(), toolCommand = "ollama rm $name", comeBack = "ollama pull $name",
            )
        }
    }

    private val cacheFolder = "$home/Library/Caches"

    /** Caches van gewone apps. Die van macOS zelf en de mappen die al een eigen uitleg hebben, blijven buiten beeld. */
    private fun isAppCache(path: String): Boolean = depthBelow(cacheFolder, path) == 1 &&
        !path.substringAfterLast('/').let { it.startsWith(".") || it.startsWith("com.apple.") || it in setOf("CloudKit", "FamilyCircle", "GeoServices", "PassKit") } &&
        knownPlaces.none { isWithin("$home/${it.path}", path) }

    private suspend fun appCaches(): List<CleanItem> = coroutineScope {
        list(cacheFolder).filter { it.type == Item.Type.Folder && isAppCache("$cacheFolder/${it.name}") }.map { item ->
            async {
                val size = measure("$cacheFolder/${item.name}")
                CleanItem(
                    path = "$cacheFolder/${item.name}", group = CleanGroup.Caches, title = "Cache van ${readableName(item.name)}",
                    what = "Tijdelijke bestanden van deze app, zoals beelden en pagina's die al eens geladen zijn.",
                    effect = "De app haalt alles opnieuw op. Sluit de app voordat je dit opruimt.",
                    safety = Safety.Check, bytes = size.bytes, fileCount = size.files, lastUsedMillis = size.newestMillis.takeIf { it > 0 },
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

    private fun isInstaller(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("dmg", "pkg", "xip", "iso", "ipsw")

    private fun installers(): List<CleanItem> = list("$home/Downloads").filter { it.type == Item.Type.File && isInstaller(it.name) && !it.cloudOnly }.map {
        CleanItem(
            path = "$home/Downloads/${it.name}", group = CleanGroup.Installers, title = it.name,
            what = "Een bestand om een app of systeem mee te installeren.", effect = "Een app die al geïnstalleerd is, blijft gewoon werken.",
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
            walk.count.incrementAndGet().let { if (it % 500 == 0) walk.onProgress("$it mappen bekeken") }
            // Een los pakket in een grotere map hoort bij het project eromheen, tenzij het een eigen .git heeft.
            val current = if (folder != home && (project == null || ".git" in names) && names.any(::isProjectFile)) Project(folder) else project
            if (current?.path == folder && items.any { it.name == ".git" && it.type == Item.Type.File }) {
                current.worktreeOf = mainOfWorktree(folder)
                if (current.worktreeOf != null) walk.worktrees += current
            }
            if (current?.path == folder && items.any { it.name == ".git" && it.type == Item.Type.Folder }) walk.repositories += current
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
                            item.name.startsWith(".") || item.name == "node_modules" || PathProtection.of("/_/${item.name}", home) != null -> Unit
                            else -> walkProjects(scope, path, current, walk)
                        }
                    }
                    Item.Type.Link -> if (projectRules.any { it.folder == item.name }) {
                        runCatching { Path(path).toRealPath().toString() }.getOrNull()?.let { walk.links[it] = folder.substringAfterLast('/') }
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
            path = project.path, group = CleanGroup.Worktrees, title = project.path.substringAfterLast('/'),
            what = "Een extra werkkopie van ${main.substringAfterLast('/')}. AI-assistenten maken er vaak een per taak.",
            effect = "Git haalt de map meteen weg, zonder prullenmand. Staat er nog werk open dat niet is vastgelegd, dan weigert git.",
            caution = "Bestanden die git negeert, zoals .env, verdwijnen zonder waarschuwing." +
                if (hasBranch(project.path)) "" else " Deze werkkopie hoort niet bij een branch. Commits die alleen hier staan, raak je kwijt.",
            safety = Safety.Tool, bytes = project.ownBytes.get(), fileCount = 0, lastUsedMillis = project.newest.get().takeIf { it > 0 },
            toolCommand = "git -C ${quote(main)} worktree remove ${quote(project.path)}",
        )
    }

    /** Projecten met een eigen git-map waar al maanden niets gebeurde. Zit er nog een project of werkkopie in, dan blijft de map buiten beeld. */
    private suspend fun quietProjects(walk: Walk, parts: List<CleanItem>): List<CleanItem> = coroutineScope {
        if (!GitCheck.available) return@coroutineScope emptyList()
        val roots = (walk.repositories + walk.worktrees).map { it.path }
        val general = listOf("Desktop", "Documents", "Downloads").map { "$home/$it" }
        walk.repositories.filter { project -> project.path !in general && roots.none { it != project.path && isWithin(it, project.path) } }.map { project ->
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
        fun count(number: Int, one: String, more: String) = if (number == 0) null else if (number == 1) "1 $one" else "$number $more"
        val onlyHere = state?.let {
            listOfNotNull(
                count(it.openFiles, "nieuw of gewijzigd bestand", "nieuwe of gewijzigde bestanden"),
                count(it.unpushed, "vastgelegde wijziging", "vastgelegde wijzigingen"),
                count(it.stashes, "apart gezette wijziging", "apart gezette wijzigingen"),
            )
        }.orEmpty()
        val forgotten = state?.ignored.orEmpty()
        val names = forgotten.take(3).joinToString(", ") + if (forgotten.size > 3) " en nog ${forgotten.size - 3}" else ""
        return CleanItem(
            path = path, group = CleanGroup.QuietProjects, title = path.substringAfterLast('/'),
            what = when {
                state == null -> "Git kon niet nagaan of je werk ook online staat."
                state.online == null -> "Dit project staat alleen op deze Mac."
                state.complete -> "Je vastgelegde werk staat ook op ${state.online}."
                else -> "Er zit werk in dat nog niet op ${state.online} staat."
            },
            effect = if (state?.complete == true) "Je kunt het project later opnieuw ophalen. Dit klopt volgens het laatste contact van git met internet, dus kijk zelf of het daar nog staat."
            else "Gooi dit niet weg zonder kopie. Je AI-assistent kan je helpen om het eerst online te zetten.",
            safety = Safety.Check, bytes = bytes, fileCount = files, lastUsedMillis = last,
            comeBack = state?.takeIf { it.complete }?.cloneUrl?.let { "git clone $it" },
            caution = listOfNotNull(
                "Een deel staat alleen in iCloud. Weggooien kan eerst een download starten.".takeIf { inCloud },
                "Dit project bevat andere projecten (submodules). Kijk zelf of die ook online staan.".takeIf { Files.exists(Path(path, ".gitmodules")) },
                onlyHere.takeIf { it.isNotEmpty() }?.joinToString(", ", "Alleen op deze Mac: ", "."),
                names.takeIf { it.isNotEmpty() }?.let { "Git slaat deze bestanden niet op, bewaar ze zelf: $it." },
            ).joinToString(" ").ifEmpty { null },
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
            size.inCloud -> "Een deel staat alleen in iCloud. Weggooien kan eerst een download starten."
            !size.complete -> "Een deel mocht de app niet lezen, dus niet alles is gecontroleerd."
            isPython && comeBack == null -> "Er is geen lijst met pakketten gevonden, dus je weet later misschien niet meer wat erin zat."
            linkedBy != null -> "Het project $linkedBy gebruikt deze map ook, via een koppeling."
            !versionsKnown(rule.folder, folder, found) -> "Nergens staat precies welke versies erin zitten. Later krijg je misschien nieuwere, en daar kan een oud project op vastlopen."
            rule.folder == "build" && releases.any { Files.exists(Path(found.path, it)) } -> "Hier staat een versie van je app die klaar is om uit te brengen. Bewaar die als je hem nog nodig hebt."
            size.bytes > 0 && trackedByGit(found.path) -> "Deze map is opgeslagen in git. Dan is hij misschien niet alleen bouwresultaat."
            else -> null
        }
        val projectName = found.project.path.substringAfterLast('/')
        val inside = Path(found.path).parent.toString().removePrefix(found.project.path).trim('/')
        return CleanItem(
            path = found.path, group = CleanGroup.Projects, title = projectName + (if (inside.isEmpty()) "" else "/$inside") + ": " + rule.title,
            what = rule.what, effect = when {
                comeBack == null && rule.folder != "DerivedData" -> "Je moet dit zelf opnieuw opbouwen."
                rule.folder in setOf("node_modules", ".venv", "venv", "Pods") -> "Het project start pas weer als je de pakketten opnieuw hebt opgehaald."
                else -> "Dit ontstaat vanzelf opnieuw als je het project weer start of bouwt. Dat duurt één keer langer."
            },
            safety = if (caution == null) Safety.Safe else Safety.Check, bytes = size.bytes, fileCount = size.files,
            lastUsedMillis = found.project.newest.get().takeIf { it > 0 }, comeBack = comeBack, caution = caution,
        )
    }

    /** Of een lockbestand of een lijst met vaste versies zegt wat er precies terugkomt. */
    private fun versionsKnown(folder: String, project: Path, found: Found): Boolean = when (folder) {
        "node_modules" -> generateSequence(project) { it.parent }.takeWhile { it.toString() != home && isWithin(it.toString(), home) }
            .any { parent -> listOf("package-lock.json", "npm-shrinkwrap.json", "yarn.lock", "pnpm-lock.yaml", "bun.lock", "bun.lockb").any { Files.exists(parent.resolve(it)) } }
        "Pods" -> "Podfile.lock" in found.siblings
        ".venv", "venv" -> "uv.lock" in found.siblings || "poetry.lock" in found.siblings || fixedRequirements(project.resolve("requirements.txt"))
        else -> true
    }

    private fun fixedRequirements(file: Path): Boolean = try {
        Files.readAllLines(file).map { it.substringBefore(" #").trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("--hash") }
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
                val process = ProcessBuilder("/usr/bin/git", "-c", "core.fsmonitor=false", "-C", folder.toString(), "ls-files", "--", path)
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
                    for (item in list(folder) { complete.set(false) }) when (item.type) {
                        Item.Type.Folder -> if (item.cloudOnly) inCloud.set(true) else walk("$folder/${item.name}")
                        Item.Type.File -> {
                            files.incrementAndGet()
                            if (item.cloudOnly) inCloud.set(true)
                            newest.accumulateAndGet(item.modifiedMillis, ::maxOf)
                            if (item.links <= 1 || shared.getOrPut(item.inode) { AtomicInteger() }.incrementAndGet() == item.links) bytes.addAndGet(item.allocated)
                        }
                        else -> Unit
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
        private val runtimes = listOf("node", "bun", "deno", "npm", "pnpm", "yarn", "python", "ruby", "java", "cargo", "gradle", "flutter", "dart", "next", "uvicorn", "gunicorn", "php", "go")
        private val releases = listOf("outputs/bundle", "outputs/mapping", "app/outputs/bundle", "app/outputs/mapping", "ios/ipa")
        private const val QUIET_DAYS = 90L
        private const val CACHE_BYTES = 50_000_000L
        private val jetBrainsApps = setOf("IntelliJ IDEA", "PyCharm", "WebStorm", "GoLand", "CLion", "Rider", "DataGrip", "PhpStorm", "RubyMine", "RustRover", "DataSpell", "Fleet")

        /** Namen van geopende apps, zoals ze in hun .app-map heten. */
        fun runningApps(): Set<String> = ProcessHandle.allProcesses().map { it.info().command().orElse("") }.toList()
            .filter { ".app/" in it }.mapTo(HashSet()) { it.substringBefore(".app/").substringAfterLast('/') }
    }
}
