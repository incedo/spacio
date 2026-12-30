package com.incedo.spacio.core

import com.incedo.spacio.core.Content.toHex
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.coroutineContext
import kotlin.io.path.Path
import kotlin.io.path.name
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** Waarom iets niet kan: [label] past in een regel, [reason] is de hele uitleg. */
data class Limit(val label: String, val reason: String)

data class AppLimits(val park: Limit?, val delete: Limit?)

enum class FrozenState { Stored, Removed, Restored }

/** Eén map of bestand in een pakket. [mark] vat samen hoe de bron eruitzag, zodat een latere wijziging opvalt. */
data class FrozenPart(val path: String, val file: String, val hash: String, val bytes: Long, val mark: String, val skipped: List<String>, val isFile: Boolean = false)

data class FrozenApp(
    val key: String, val id: String, val name: String, val parts: List<FrozenPart>,
    /** Mappen met alleen cache. Die gaan niet mee in het pakket. */
    val caches: List<String>,
    val nasFolder: String, val backupFolder: String?, val atMillis: Long, val signed: Boolean, val state: FrozenState = FrozenState.Stored,
) {
    val bytes: Long get() = parts.sumOf { it.bytes }
}

/**
 * Zet een app met zijn gegevens als gecontroleerd pakket op de NAS en later weer terug.
 *
 * Het inpakken doet Apple Archive van macOS, dat rechten, koppelingen, datums en kenmerken bewaart en alles daarna ook weer
 * met de bron kan vergelijken. Er gaat pas iets van de Mac af in een aparte stap, nadat het pakket op de NAS opnieuw is gelezen.
 */
class Freezer(
    private val store: Store,
    private val archiver: Archiver,
    home: Path = Path(System.getProperty("user.home")),
    private val trash: Trash = Trash.system,
    private val facts: AppFacts = MacAppFacts,
    private val appFolders: List<Path> = listOf(Path("/Applications"), home.resolve("Applications")),
    private val openFiles: () -> List<OpenFile> = OpenFiles::now,
    private val freeSpace: (Path) -> Long = { Files.getFileStore(it).usableSpace },
    private val now: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val patienceMillis: Long = 120_000,
    private val serviceFolders: List<Path> = listOf(Path("/Library/LaunchDaemons"), Path("/Library/PrivilegedHelperTools")),
) {
    private val home = home.toString()

    /** Een onderdeel van een app: de map om in te pakken, en bij een los bestand de naam daarin. */
    private class Source(val path: String, val isFile: Boolean, val keepCaches: Boolean) {
        val base: String get() = if (isFile) path.substringBeforeLast('/') else path
        val only: String? get() = path.substringAfterLast('/').takeIf { isFile }
    }

    private class Listing(val paths: List<String>, val skipped: List<String>, val bytes: Long, val mark: String)

    /**
     * De pakketten, nieuwste eerst. Stopte Spacio net voor het verplaatsen, dan staat een app als weggehaald in het register
     * terwijl alles er nog is. Zo'n app telt als gewoon ingepakt, zodat weghalen alsnog kan.
     */
    fun all(): List<FrozenApp> = store.frozen().map { app ->
        if (app.state == FrozenState.Removed && app.parts.all { Files.exists(Path(it.path), LinkOption.NOFOLLOW_LINKS) }) app.copy(state = FrozenState.Stored) else app
    }

    /** Wat er met deze app kan. Staat er een reden, dan biedt Spacio het niet aan. */
    suspend fun limits(app: InstalledApp): AppLimits = withContext(dispatcher) {
        val path = Path(app.path)
        val system = hasSystemPart(path)
        val service = AppNames.maker(app.id).let { maker -> serviceFolders.any { folder -> names(folder).any { AppNames.maker(it) == maker } } }
        val foreign = runCatching { Files.getOwner(path).name != Files.getOwner(Path(home)).name }.getOrDefault(true)
        val parts = app.parts.map { it.path }
        val synced = Qsync.localFolders(home).any { folder -> parts.any { isWithin(it, folder) || isWithin(folder, it) } }
        val both = when {
            app.id == "com.incedo.spacio" -> Limit("dit is Spacio", "Spacio kan zichzelf niet weghalen.")
            appFolders.none { path.startsWith(it) } || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) -> Limit("andere plek", "Deze app staat niet op een gewone plek.")
            app.id in syncApps -> Limit("houdt mappen gelijk", "Deze app houdt mappen gelijk met een andere plek. Zet dat eerst uit in de app zelf en verwijder hem daarna in Finder.")
            synced -> Limit("staat in Qsync", "Een deel van deze app staat in een map die Qsync gelijk houdt met je NAS.")
            else -> null
        }
        AppLimits(
            park = both ?: when {
                app.id.startsWith("com.apple.", ignoreCase = true) -> Limit("van Apple", "Deze app is van Apple en hangt samen met macOS. Haal hem later liever opnieuw uit de App Store.")
                system -> Limit("zit diep in macOS", "Deze app heeft een onderdeel dat diep in macOS zit, zoals een VPN, virusscanner of schijfkoppeling. Dat gaat niet mee en kan niet zomaar terug.")
                service -> Limit("achtergronddienst", "De maker van deze app installeerde een achtergronddienst buiten de app. Die gaat niet mee in een pakket.")
                parts.any { isWithin(it, "$home/Library/Containers") || isWithin(it, "$home/Library/Group Containers") } || Files.exists(Path(home, "Library/Containers", app.id)) ->
                    Limit("afgeschermd", "macOS schermt de gegevens van deze app af. Terugzetten is dan niet zeker, dus dat biedt Spacio niet aan.")
                foreign -> Limit("via App Store", "Deze app is door de App Store of een beheerder geïnstalleerd. Spacio mag hem niet verplaatsen.")
                else -> null
            },
            delete = both ?: when {
                system || service -> Limit("via de maker", "Deze app heeft onderdelen buiten de app zelf, zoals een VPN of virusscanner die heeft. Gebruik het verwijderprogramma van de maker, anders blijft er iets draaien.")
                foreign -> Limit("via Finder", "Deze app is door de App Store of een beheerder geïnstalleerd. Verwijder hem in Finder, want macOS wil daarvoor je wachtwoord.")
                app.id.startsWith("com.apple.", ignoreCase = true) -> Limit("via Finder", "Deze app is van Apple. Verwijder hem in Finder als je hem echt niet nodig hebt.")
                else -> null
            },
        )
    }

    /** Maakt het pakket en vergelijkt het met de bron. Er verandert niets aan de app of zijn gegevens. */
    suspend fun freeze(app: InstalledApp, places: Places, onProgress: (String) -> Unit = {}): FrozenApp = withContext(dispatcher) {
        limits(app).park?.let { throw CheckFailed(it.reason) }
        guarded { pulse ->
            val sources = sources(app)
            requireClosed(app.name, app.path, sources.map { it.path })
            onProgress("${app.name} nakijken")
            val before = sources.map { list(it, pulse) }
            val bytes = before.sumOf { it.bytes }
            val nas = archiver.checkDestination(places, bytes, creating = true)
            // Een tweede kopie is bij apps extra. Is die schijf er niet of vol, dan gaat het pakket alleen naar de NAS en zegt het scherm dat.
            val backup = places.backup?.let { runCatching { archiver.requireBackup(places) }.getOrNull() }?.takeIf { freeSpace(it) >= bytes + bytes / 20 }
            val signed = isSigned(app.path)
            val at = now()
            val key = "${safeName(app.name)} ${DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(at))}"
            val final = nas.resolve(FOLDER).resolve(key)
            if (Files.exists(final)) throw CheckFailed("Er staat al een pakket met deze naam. Probeer het over een minuut opnieuw.")
            Files.createDirectories(final.parent)
            val part = Files.createDirectory(final.resolveSibling(".${UUID.randomUUID()}.deel"))
            var copy: Path? = null
            try {
                val parts = sources.mapIndexed { index, source ->
                    val seen = before[index]
                    val file = "${index + 1}-${safeName(Path(source.path).name)}.aar"
                    onProgress("${app.name} inpakken, deel ${index + 1} van ${sources.size}")
                    val hash = pack(source, seen, part.resolve(file), pulse)
                    onProgress("${app.name} controleren, deel ${index + 1} van ${sources.size}")
                    check(part.resolve(file), hash, source, seen, pulse)
                    if (list(source, pulse).mark != seen.mark) throw CheckFailed("${app.name} veranderde tijdens het inpakken. Sluit de app en probeer het opnieuw.")
                    FrozenPart(source.path, file, hash, seen.bytes, seen.mark, seen.skipped, source.isFile)
                }
                var frozen = FrozenApp(key, app.id, app.name, parts, app.looseCaches("$home/Library").map { it.path }, final.toString(), null, at, signed)
                describe(frozen, part)
                if (backup != null) {
                    val second = backup.resolve(FOLDER).resolve(key)
                    if (Files.exists(second)) throw CheckFailed("Op de back-upschijf staat al een pakket met deze naam.")
                    Files.createDirectories(second.parent)
                    copy = Files.createDirectory(second.resolveSibling(".${UUID.randomUUID()}.deel"))
                    onProgress("Tweede kopie maken")
                    for (item in parts) copyChecked(part.resolve(item.file), copy!!.resolve(item.file), item.hash, pulse)
                    describe(frozen, copy!!)
                    archiver.requireBackup(places)
                    pulse.alive { Files.move(copy!!, second) }
                    copy = null
                    frozen = frozen.copy(backupFolder = second.toString())
                }
                // Valt de NAS weg, dan kan er een lege map op de Mac overblijven waar het pakket in terechtkomt.
                archiver.checkDestination(places, 0, creating = false)
                coroutineContext.ensureActive()
                pulse.commit { Files.move(part, final); store.saveFrozen(frozen) }
                frozen
            } finally {
                // Alleen de eigen, onaffe map. Een pakket dat klaar is heeft al een andere naam.
                for (left in listOfNotNull(part, copy)) runCatching { discard(left) }
            }
        }
    }

    /** Maakt later alsnog een tweede kopie van een pakket dat al op de NAS staat. */
    suspend fun addBackup(frozen: FrozenApp, places: Places, onProgress: (String) -> Unit = {}): FrozenApp = withContext(dispatcher) {
        guarded { pulse ->
            archiver.checkDestination(places, 0, creating = false)
            val backup = archiver.requireBackup(places)
            val from = Path(frozen.nasFolder)
            val size = frozen.parts.sumOf { Files.size(from.resolve(it.file)) }
            if (freeSpace(backup) < size + size / 20) throw CheckFailed("Er is te weinig vrije ruimte op de back-upschijf voor een tweede kopie.")
            val second = backup.resolve(FOLDER).resolve(frozen.key)
            if (Files.exists(second)) throw CheckFailed("Op de back-upschijf staat al een pakket met deze naam.")
            Files.createDirectories(second.parent)
            val copy = Files.createDirectory(second.resolveSibling(".${UUID.randomUUID()}.deel"))
            try {
                onProgress("Tweede kopie van ${frozen.name} maken")
                for (item in frozen.parts) copyChecked(from.resolve(item.file), copy.resolve(item.file), item.hash, pulse)
                describe(frozen, copy)
                archiver.requireBackup(places)
                val result = frozen.copy(backupFolder = second.toString())
                pulse.commit { Files.move(copy, second); store.saveFrozen(result) }
                result
            } finally {
                runCatching { discard(copy) }
            }
        }
    }

    /**
     * Pas na toestemming. Leest het pakket op de NAS opnieuw en verplaatst dan de app en zijn gegevens naar de prullenmand.
     * Anders dan bij archiveren is een tweede kopie hier niet verplicht. Is die er wel, dan moet hij ook kloppen.
     */
    suspend fun remove(frozen: FrozenApp, places: Places, rules: Rules, onProgress: (String) -> Unit = {}): FrozenApp = withContext(dispatcher) {
        guarded { pulse ->
            if (frozen.state == FrozenState.Removed) throw CheckFailed("${frozen.name} is al van je Mac.")
            val sources = frozen.parts.map { Source(it.path, it.isFile, keepCaches = it.path == frozen.parts[0].path) }
            val caches = frozen.caches.filter { Files.isDirectory(Path(it), LinkOption.NOFOLLOW_LINKS) }
            val paths = sources.map { it.path } + caches
            rules.pins.find { pin -> paths.any { isWithin(pin, it) || isWithin(it, pin) } }?.let { throw CheckFailed("${frozen.name} staat bij Nooit opruimen.") }
            requireClosed(frozen.name, frozen.parts[0].path, paths)
            archiver.checkDestination(places, 0, creating = false)
            val nas = Path(frozen.nasFolder)
            if (!nas.startsWith(places.nas!!)) throw CheckFailed("Het pakket van ${frozen.name} staat niet in je huidige NAS-map. Kies die map weer of parkeer de app opnieuw.")
            onProgress("Het pakket van ${frozen.name} controleren")
            for (folder in listOfNotNull(nas, frozen.backupFolder?.let(::Path)?.takeIf { Files.isDirectory(it) })) for (item in frozen.parts) {
                if (Content.hash(folder.resolve(item.file)) != item.hash) throw CheckFailed("Het pakket is veranderd. ${frozen.name} blijft op je Mac.")
            }
            sources.forEachIndexed { index, source ->
                if (list(source, pulse).mark != frozen.parts[index].mark) throw CheckFailed("${frozen.name} is veranderd sinds het parkeren. Parkeer hem opnieuw.")
            }
            requireClosed(frozen.name, frozen.parts[0].path, paths)
            onProgress("${frozen.name} naar de prullenmand")
            pulse.commit {
                // Eerst het register, zodat terugzetten ook lukt als Spacio hierna stopt.
                val result = frozen.copy(state = FrozenState.Removed)
                store.saveFrozen(result)
                try {
                    trashTogether(frozen.name, paths.mapIndexed { index, path -> path to (frozen.parts.getOrNull(index)?.bytes ?: 0) })
                } catch (failure: Exception) {
                    if (paths.all { Files.exists(Path(it), LinkOption.NOFOLLOW_LINKS) }) store.saveFrozen(frozen)
                    throw failure
                }
                result
            }
        }
    }

    /** Alles of niets. Een halve app is erger dan geen verandering, dus bij een fout gaat alles terug op zijn plek. */
    private fun trashTogether(name: String, items: List<Pair<String, Long>>) {
        val at = now()
        val moved = ArrayList<String>()
        try {
            items.forEachIndexed { index, (path, bytes) ->
                store.moveToTrash(trash, if (index == 0) name else "$name: ${Path(path).name}", Path(path), bytes, at)
                moved += path
            }
        } catch (failure: Exception) {
            for (path in moved.reversed()) store.removals().find { it.path == path }?.let { removal ->
                runCatching { Files.move(Path(removal.trashedPath), Path(path)) }.onSuccess { store.deleteRemoval(removal.id) }
            }
            throw failure
        }
    }

    /**
     * Pas na toestemming. Verplaatst de app naar de prullenmand, met de cache en gegevens die de gebruiker aanwees.
     * Mappen die hij met andere apps deelt of waarvan onbekend is van wie ze zijn, blijven altijd staan.
     */
    suspend fun delete(app: InstalledApp, withCache: Boolean, withData: Boolean, rules: Rules): Unit = withContext(dispatcher) {
        guarded { pulse ->
            limits(app).delete?.let { throw CheckFailed("${app.name} blijft staan. ${it.reason}") }
            val data = if (withData) sources(app).drop(1).map { source -> source.path to (app.parts.filter { it.path == source.path }.sumOf { it.bytes }) } else emptyList()
            val caches = if (withCache) app.looseCaches("$home/Library").map { it.path to it.bytes }.filter { Files.isDirectory(Path(it.first), LinkOption.NOFOLLOW_LINKS) } else emptyList()
            val items = listOf(app.path to app.bytes(PartKind.App)) + data + caches
            for ((path, _) in items) if (Path(path).toRealPath() != Path(path)) throw CheckFailed("$path is een koppeling naar een andere plek.")
            rules.pins.find { pin -> items.any { isWithin(pin, it.first) || isWithin(it.first, pin) } }?.let { throw CheckFailed("${app.name} staat bij Nooit opruimen.") }
            requireClosed(app.name, app.path, items.map { it.first })
            pulse.commit { trashTogether(app.name, items) }
        }
    }

    /** Zet een verwijderde app met alles wat er tegelijk mee wegging terug uit de prullenmand. Overschrijft niets. */
    suspend fun undelete(removals: List<Removal>): Unit = withContext(dispatcher) {
        val name = removals.first().title
        removals.find { Files.exists(Path(it.path), LinkOption.NOFOLLOW_LINKS) }?.let { throw CheckFailed("Er staat alweer iets op ${it.path}. $name blijft in de prullenmand.") }
        if (removals.any { !Files.exists(Path(it.trashedPath), LinkOption.NOFOLLOW_LINKS) }) throw CheckFailed("Een deel van $name ligt niet meer in de prullenmand. Zet de rest terug vanuit Finder.")
        val back = ArrayList<Removal>()
        try {
            // De app zelf als laatste, zodat hij er pas staat als zijn gegevens er zijn.
            for (removal in removals.reversed()) {
                Files.createDirectories(Path(removal.path).parent)
                Files.move(Path(removal.trashedPath), Path(removal.path))
                back += removal
            }
        } catch (_: IOException) {
            for (removal in back.reversed()) runCatching { Files.move(Path(removal.path), Path(removal.trashedPath)) }
            throw CheckFailed("macOS liet het terugzetten van $name niet toe. Open de prullenmand en kies daar 'Zet terug'.")
        }
        back.forEach { store.deleteRemoval(it.id) }
    }

    /** Zet alles terug op de oude plek. Staat daar al iets, dan gebeurt er niets. */
    suspend fun restore(frozen: FrozenApp, onProgress: (String) -> Unit = {}): FrozenApp = withContext(dispatcher) {
        guarded { pulse ->
            val folder = listOfNotNull(frozen.nasFolder, frozen.backupFolder).map(::Path).find { Files.isDirectory(it) } ?: throw CheckFailed("Je NAS is nu niet bereikbaar. Verbind hem en probeer het opnieuw.")
            val taken = frozen.parts.filter { Files.exists(Path(it.path), LinkOption.NOFOLLOW_LINKS) }
            if (taken.isNotEmpty()) throw CheckFailed("Er staat al iets op ${taken[0].path}. Spacio overschrijft dat niet. Verplaats het eerst zelf en probeer het opnieuw.")
            val left = freeSpace(Path(home)) - frozen.bytes
            if (left < SPARE_BYTES) throw CheckFailed("Er is te weinig vrije ruimte om ${frozen.name} terug te zetten. Maak eerst ${formatBytes(SPARE_BYTES - left)} vrij.")
            val ready = ArrayList<Pair<Path, Path>>()
            val temporary = ArrayList<Path>()
            try {
                frozen.parts.forEachIndexed { index, item ->
                    onProgress("${frozen.name} terugzetten, deel ${index + 1} van ${frozen.parts.size}")
                    val target = Path(item.path)
                    Files.createDirectories(target.parent)
                    if (target.parent.toRealPath() != target.parent) throw CheckFailed("${target.parent} is een koppeling naar een andere plek.")
                    val space = Files.createDirectory(target.resolveSibling(".spacio-${UUID.randomUUID()}"))
                    temporary.add(space)
                    val archive = folder.resolve(item.file)
                    if (feed(archive, pulse, "extract", "-d", space.toString()) != item.hash) throw CheckFailed("Het pakket van ${frozen.name} is beschadigd. Er is niets teruggezet.")
                    val only = if (item.isFile) arrayOf("-include-path", target.name) else emptyArray()
                    if (feed(archive, pulse, "verify", "-d", space.toString(), *only) != item.hash) throw CheckFailed("De teruggezette bestanden kloppen niet met het pakket. Er is niets teruggezet.")
                    if (index == 0 && frozen.signed && !isSigned(space.toString())) throw CheckFailed("De handtekening van ${frozen.name} klopt niet meer. Er is niets teruggezet.")
                    ready += (if (item.isFile) space.resolve(target.name) else space) to target
                }
                pulse.commit {
                    val done = ArrayList<Pair<Path, Path>>()
                    try {
                        // De app zelf als laatste, zodat hij er pas staat als zijn gegevens er zijn.
                        for ((from, to) in ready.reversed()) {
                            if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) throw CheckFailed("Er staat intussen iets op $to. Er is niets teruggezet.")
                            Files.move(from, to)
                            done += from to to
                        }
                    } catch (failure: Exception) {
                        for ((from, to) in done.reversed()) runCatching { Files.move(to, from) }
                        throw failure
                    }
                    frozen.copy(state = FrozenState.Restored).also(store::saveFrozen)
                }
            } finally {
                for (space in temporary) runCatching { discard(space) }
            }
        }
    }

    private suspend fun <T> guarded(block: suspend (Pulse) -> T): T = try {
        watched(dispatcher, patienceMillis, block)
    } catch (failure: FileChangedException) {
        throw CheckFailed(failure.message!!)
    } catch (failure: IOException) {
        throw CheckFailed(
            when (failure) {
                is CloudOnlyException -> failure.message!!
                is java.nio.file.AccessDeniedException -> "Geen toegang tot ${failure.file}."
                else -> "De verbinding of het lezen is onderbroken. Probeer het opnieuw."
            },
        )
    }

    private fun sources(app: InstalledApp): List<Source> {
        val data = app.parts.filter { it.kind == PartKind.Data }.map { it.path }.distinct().map { Source(it, isFile = false, keepCaches = false) }
        val settings = "$home/Library/Preferences/${app.id}.plist"
        val file = if (Files.isRegularFile(Path(settings), LinkOption.NOFOLLOW_LINKS)) listOf(Source(settings, isFile = true, keepCaches = true)) else emptyList()
        val all = listOf(Source(app.path, isFile = false, keepCaches = true)) + data + file
        // Een koppeling kan naar iets anders wijzen dan wat er is opgeteld.
        for (source in all) if (Path(source.path).toRealPath() != Path(source.path)) throw CheckFailed("${source.path} is een koppeling naar een andere plek.")
        return all
    }

    private suspend fun list(source: Source, pulse: Pulse): Listing {
        val paths = ArrayList<String>()
        val skipped = ArrayList<String>()
        val lines = ArrayList<String>()
        var bytes = 0L
        suspend fun walk(folder: String, relative: String) {
            coroutineContext.ensureActive()
            pulse.beat()
            for (item in FolderReader.read(folder)) {
                if (source.only != null && item.name != source.only) continue
                val path = if (relative.isEmpty()) item.name else "$relative/${item.name}"
                if (item.cloudOnly) throw CheckFailed("$path staat alleen in iCloud. Download het eerst in Finder.")
                if (item.type == Item.Type.Folder && !source.keepCaches && item.name in AppFinder.cacheNames) { skipped += path; continue }
                // Een aansluitpunt van een programma dat gesloten is, heeft geen inhoud.
                if (item.type == Item.Type.Other) continue
                paths += path
                lines += "$path|${item.type}|${item.size}|${item.modifiedMillis}|${item.inode}"
                if (item.type == Item.Type.File) bytes += item.allocated
                if (item.type == Item.Type.Folder) walk("$folder/${item.name}", path)
            }
        }
        walk(source.base, "")
        if (source.isFile && paths.isEmpty()) throw CheckFailed("${source.path} staat er niet meer.")
        val digest = MessageDigest.getInstance("SHA-256")
        for (line in lines.sorted()) digest.update((line + "\n").toByteArray())
        return Listing(paths, skipped, bytes, digest.digest().toHex())
    }

    private fun options(source: Source, seen: Listing, lists: Path): List<String> = buildList {
        add("-exclude-type"); add("sp")
        source.only?.let { add("-include-path"); add(it) }
        if (seen.skipped.isNotEmpty()) { add("-exclude-path-list"); add(Files.writeString(lists, seen.skipped.joinToString("\n")).toString()) }
    }

    private suspend fun pack(source: Source, seen: Listing, target: Path, pulse: Pulse): String {
        if (seen.skipped.any { '\n' in it }) throw CheckFailed("Een map in ${source.path} heeft een naam die Spacio niet veilig kan inpakken.")
        val lists = Files.createTempFile("spacio", ".txt")
        val process = ProcessBuilder(listOf(AA, "archive", "-d", source.base) + options(source, seen, lists)).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            process.outputStream.close()
            val hash = Files.newOutputStream(target, CREATE_NEW, WRITE).use { copy(process.inputStream, it, pulse) }
            finish(process, pulse, "Inpakken lukte niet. Misschien mag Spacio niet alles van deze app lezen.")
            return hash
        } finally {
            process.destroyForcibly()
            Files.deleteIfExists(lists)
        }
    }

    /** Leest het pakket terug: staat alles erin wat er op de Mac staat, en is elk bestand gelijk? */
    private suspend fun check(archive: Path, hash: String, source: Source, seen: Listing, pulse: Pulse) {
        val lists = Files.createTempFile("spacio", ".txt")
        try {
            if (feed(archive, pulse, "verify", "-d", source.base, *options(source, seen, lists).toTypedArray()) != hash) throw CheckFailed("Het pakket verschilt van de bron. Er is niets veranderd op je Mac.")
            val names = ArrayList<String>()
            if (feed(archive, pulse, "list", onLine = { names += it }) != hash) throw CheckFailed("Het pakket is niet goed terug te lezen.")
            // Een naam kan een regeleinde bevatten, dus vergelijk per regel.
            if (names.filter { it.isNotEmpty() }.sorted() != seen.paths.flatMap { it.split('\n') }.filter { it.isNotEmpty() }.sorted()) throw CheckFailed("Niet alles van deze app zit in het pakket. Er is niets veranderd op je Mac.")
        } finally {
            Files.deleteIfExists(lists)
        }
    }

    /** Geeft het pakket aan Apple Archive en telt ondertussen de inhoudshash. Null als Apple Archive een fout of verschil meldt. */
    private suspend fun feed(archive: Path, pulse: Pulse, vararg command: String, onLine: ((String) -> Unit)? = null): String? {
        val process = ProcessBuilder(AA, *command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val reader = thread(isDaemon = true) { runCatching { process.inputStream.bufferedReader().forEachLine { onLine?.invoke(it) } } }
        try {
            // Leest Apple Archive niet verder, dan telt de hash wel door. De uitkomst hangt dan af van zijn antwoord.
            val sink = object : OutputStream() {
                private var open = true
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) { if (open) try { process.outputStream.write(b, off, len) } catch (_: IOException) { open = false } }
            }
            val hash = Content.open(archive).use { copy(it, sink, pulse) }
            runCatching { process.outputStream.close() }
            while (!process.waitFor(200, TimeUnit.MILLISECONDS)) { coroutineContext.ensureActive() }
            reader.join(5_000)
            return hash.takeIf { process.exitValue() == 0 && !reader.isAlive }
        } finally {
            process.destroyForcibly()
        }
    }

    private suspend fun finish(process: Process, pulse: Pulse, problem: String) {
        while (!process.waitFor(200, TimeUnit.MILLISECONDS)) coroutineContext.ensureActive()
        pulse.beat()
        if (process.exitValue() != 0) throw CheckFailed(problem)
    }

    private suspend fun copy(from: InputStream, to: OutputStream, pulse: Pulse): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 20)
        while (true) {
            coroutineContext.ensureActive()
            val read = from.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
            to.write(buffer, 0, read)
            pulse.beat()
        }
        return digest.digest().toHex()
    }

    private suspend fun copyChecked(from: Path, to: Path, hash: String, pulse: Pulse) {
        val written = Content.open(from).use { input -> Files.newOutputStream(to, CREATE_NEW, WRITE).use { copy(input, it, pulse) } }
        if (written != hash || Content.hash(to) != hash) throw CheckFailed("De tweede kopie klopt niet.")
    }

    private fun requireClosed(name: String, app: String, paths: List<String>) {
        if (facts.openPrograms().any { it.startsWith("$app/") }) throw CheckFailed("Sluit $name eerst af.")
        openFiles().find { file -> paths.any { isWithin(file.path, it) } }?.let { throw CheckFailed("$name is nog in gebruik door ${it.program}. Sluit dat eerst.") }
    }

    private fun isSigned(app: String): Boolean = run("/usr/bin/codesign", "--verify", "--deep", "--strict", app).first == 0

    private fun hasSystemPart(app: Path): Boolean {
        if (listOf("SystemExtensions", "LaunchDaemons", "Extensions").any { names(app.resolve("Contents/Library/$it")).isNotEmpty() }) return true
        val points = names(app.resolve("Contents/PlugIns")).filter { it.endsWith(".appex") }.map { app.resolve("Contents/PlugIns/$it/Contents/Info.plist") }
        if (points.any { file -> runCatching { String(run("/usr/bin/plutil", "-convert", "xml1", "-o", "-", file.toString()).second) }.getOrDefault("").let { "com.apple.fileprovider" in it || "com.apple.networkextension" in it } }) return true
        val rights = String(run("/usr/bin/codesign", "-d", "--entitlements", "-", "--xml", app.toString()).second)
        return listOf("networkextension", "endpoint-security", "system-extension", "driverkit").any { it in rights }
    }

    private fun names(folder: Path): List<String> = runCatching { Files.list(folder).use { stream -> stream.map { it.name }.toList() } }.getOrDefault(emptyList())

    private fun run(vararg command: String): Pair<Int, ByteArray> {
        val process = ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process.outputStream.close()
        val output = process.inputStream.use { it.readAllBytes() }
        return process.waitFor() to output
    }

    /** Wat er in het pakket zit en hoe het zonder Spacio terug te halen is. */
    private fun describe(frozen: FrozenApp, folder: Path) {
        Files.writeString(folder.resolve("pakket.json"), Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), toJson(frozen)), CREATE_NEW, WRITE)
        val lines = frozen.parts.joinToString("\n") { "${it.file}\n  hoort op: ${it.path}\n  uitpakken: aa extract -i \"${it.file}\" -d \"een lege map\"" }
        Files.writeString(folder.resolve("Lees mij.txt"), "${frozen.name}, geparkeerd met Spacio.\nZet dit pakket terug in Spacio, bij Apps. Zonder Spacio kan het met Terminal:\n\n$lines\n", CREATE_NEW, WRITE)
    }

    /**
     * Ruimt een eigen, tijdelijke map op. Bestanden in een teruggezette map kunnen op slot staan.
     *
     * De gegevens van een app kunnen koppelingen naar mappen elders bevatten. Die worden
     * weggehaald en nooit gevolgd, zodat er buiten deze map niets verandert.
     */
    private fun discard(folder: Path) {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) return
        check(folder.name.startsWith("."))
        run("/usr/bin/chflags", "-R", "-P", "nouchg", folder.toString())
        run("/bin/chmod", "-R", "-P", "-N", folder.toString())
        folder.deleteTree()
    }

    companion object {
        const val FOLDER = "Geparkeerde apps"
        private const val AA = "/usr/bin/aa"
        private const val SPARE_BYTES = 1_000_000_000L
        private val syncApps = setOf("com.qnap.qsync", "com.google.drivefs", "com.microsoft.OneDrive", "com.microsoft.OneDrive-mac", "com.getdropbox.dropbox", "com.github.xor-gate.syncthing-macosx", "com.nextcloud.desktopclient", "com.synology.CloudStationUI")

        private fun safeName(name: String) = name.map { if (it.isLetterOrDigit() || it in " -_.") it else '-' }.joinToString("").trim(' ', '.').take(60).ifEmpty { "app" }

        internal fun toJson(app: FrozenApp): JsonObject = buildJsonObject {
            put("key", app.key); put("id", app.id); put("name", app.name); put("nas", app.nasFolder); put("backup", app.backupFolder); put("at", app.atMillis); put("signed", app.signed); put("state", app.state.name)
            put("caches", JsonArray(app.caches.map(::JsonPrimitive)))
            put("parts", JsonArray(app.parts.map { part ->
                buildJsonObject {
                    put("path", part.path); put("file", part.file); put("sha256", part.hash); put("bytes", part.bytes); put("mark", part.mark); put("isFile", part.isFile)
                    put("skipped", JsonArray(part.skipped.map(::JsonPrimitive)))
                }
            }))
        }

        internal fun fromJson(text: String): FrozenApp {
            val app = Json.parseToJsonElement(text).jsonObject
            fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
            fun JsonObject.texts(name: String) = getValue(name).jsonArray.map { it.jsonPrimitive.content }
            return FrozenApp(
                app.text("key"), app.text("id"), app.text("name"),
                app.getValue("parts").jsonArray.map { it.jsonObject }.map { FrozenPart(it.text("path"), it.text("file"), it.text("sha256"), it.getValue("bytes").jsonPrimitive.long, it.text("mark"), it.texts("skipped"), it.getValue("isFile").jsonPrimitive.boolean) },
                app.texts("caches"), app.text("nas"), app["backup"]?.jsonPrimitive?.contentOrNull, app.getValue("at").jsonPrimitive.long, app.getValue("signed").jsonPrimitive.boolean, FrozenState.valueOf(app.text("state")),
            )
        }
    }
}
