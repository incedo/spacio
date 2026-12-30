package com.incedo.spacio.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.io.path.Path
import kotlin.io.path.name

/**
 * Zet een app met zijn gegevens als gecontroleerd pakket op de NAS en later weer terug.
 *
 * Het inpakken doet Apple Archive van macOS, dat rechten, koppelingen, datums en kenmerken bewaart en alles daarna ook
 * weer met de bron kan vergelijken. Er gaat pas iets van de Mac af in een aparte stap, nadat het pakket op de NAS
 * opnieuw is gelezen.
 */
class Freezer(
    private val store: Store,
    private val archiver: Archiver,
    home: Path = Path(System.getProperty("user.home")),
    private val trash: Trash = Trash.system,
    private val facts: AppFacts = MacAppFacts,
    appFolders: List<Path> = listOf(Path("/Applications"), home.resolve("Applications")),
    private val openFiles: () -> List<OpenFile> = OpenFiles::now,
    private val freeSpace: (Path) -> Long = { Files.getFileStore(it).usableSpace },
    private val now: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val patienceMillis: Long = 120_000,
    serviceFolders: List<Path> = listOf(
        Path("/Library/LaunchDaemons"),
        Path("/Library/PrivilegedHelperTools"),
    ),
    /** De taal van het bestand met uitleg in een pakket. */
    private val text: (Message) -> String = Translations.of(Translations.FALLBACK)::text,
) {
    private val home = home.toString()
    private val limiter = AppLimiter(this.home, appFolders, serviceFolders)

    /**
     * De pakketten, nieuwste eerst. Stopte Spacio net voor het verplaatsen, dan staat een app als weggehaald in het
     * register terwijl alles er nog is. Zo'n app telt als gewoon ingepakt, zodat weghalen alsnog kan.
     */
    fun all(): List<FrozenApp> = store.frozen().map { app ->
        if (app.state == FrozenState.Removed &&
            app.parts.all { Files.exists(Path(it.path), LinkOption.NOFOLLOW_LINKS) }
        ) {
            app.copy(state = FrozenState.Stored)
        } else {
            app
        }
    }

    /** Wat er met deze app kan. Staat er een reden, dan biedt Spacio het niet aan. */
    suspend fun limits(app: InstalledApp): AppLimits = withContext(dispatcher) { limiter.of(app) }

    /** Maakt het pakket en vergelijkt het met de bron. Er verandert niets aan de app of zijn gegevens. */
    suspend fun freeze(app: InstalledApp, places: Places, onProgress: (Message) -> Unit = {}): FrozenApp = withContext(
        dispatcher,
    ) {
        limits(app).park?.let { throw CheckFailed(it.reason) }
        guarded { pulse ->
            val sources = sources(app)
            requireClosed(app.name, app.path, sources.map { it.path })
            onProgress(msg("park.looking", app.name))
            val before = sources.map { AppPackage.list(it, pulse) }
            val bytes = before.sumOf { it.bytes }
            val nas = archiver.checkDestination(places, bytes, creating = true)
            // Een tweede kopie is bij apps extra. Is die schijf er niet of vol, dan gaat het pakket alleen naar de NAS
            // en zegt het scherm dat.
            val backup = places.backup?.let { runCatching { archiver.requireBackup(places) }.getOrNull() }?.takeIf {
                freeSpace(it) >= bytes + bytes / 20
            }
            val signed = isSigned(app.path)
            val at = now()
            val key = "${safeName(app.name)} ${DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss").withZone(
                ZoneId.systemDefault(),
            ).format(Instant.ofEpochMilli(at))}"
            val final = shelf(nas).resolve(key)
            if (Files.exists(final)) throw CheckFailed(msg("park.same_name"))
            Files.createDirectories(final.parent)
            val part = Files.createDirectory(final.resolveSibling(".${UUID.randomUUID()}.deel"))
            var copy: Path? = null
            try {
                val parts = sources.mapIndexed { index, source ->
                    val seen = before[index]
                    val file = "${index + 1}-${safeName(Path(source.path).name)}.aar"
                    onProgress(msg("park.packing", app.name, index + 1, sources.size))
                    val hash = AppPackage.pack(source, seen, part.resolve(file), pulse)
                    onProgress(msg("park.checking", app.name, index + 1, sources.size))
                    AppPackage.check(part.resolve(file), hash, source, seen, pulse)
                    if (AppPackage.list(source, pulse).mark != seen.mark) {
                        throw CheckFailed(msg("park.changed_while_packing", app.name))
                    }
                    FrozenPart(source.path, file, hash, seen.bytes, seen.mark, seen.skipped, source.isFile)
                }
                var frozen =
                    FrozenApp(
                        key, app.id, app.name, parts,
                        app.looseCaches("$home/Library").map {
                            it.path
                        },
                        final.toString(), null, at, signed,
                    )
                describe(frozen, part)
                if (backup != null) {
                    val second = shelf(backup).resolve(key)
                    if (Files.exists(second)) throw CheckFailed(msg("park.backup_same_name"))
                    Files.createDirectories(second.parent)
                    copy = Files.createDirectory(second.resolveSibling(".${UUID.randomUUID()}.deel"))
                    onProgress(msg("park.second_copy"))
                    for (item in parts) {
                        AppPackage.copyChecked(
                            part.resolve(item.file),
                            copy!!.resolve(item.file),
                            item.hash,
                            pulse,
                        )
                    }
                    describe(frozen, copy!!)
                    archiver.requireBackup(places)
                    pulse.alive { Files.move(copy!!, second) }
                    copy = null
                    frozen = frozen.copy(backupFolder = second.toString())
                }
                // Valt de NAS weg, dan kan er een lege map op de Mac overblijven waar het pakket in terechtkomt.
                archiver.checkDestination(places, 0, creating = false)
                coroutineContext.ensureActive()
                pulse.commit {
                    Files.move(part, final)
                    store.saveFrozen(frozen)
                }
                frozen
            } finally {
                // Alleen de eigen, onaffe map. Een pakket dat klaar is heeft al een andere naam.
                for (left in listOfNotNull(part, copy)) runCatching { discard(left) }
            }
        }
    }

    /** Maakt later alsnog een tweede kopie van een pakket dat al op de NAS staat. */
    suspend fun addBackup(frozen: FrozenApp, places: Places, onProgress: (Message) -> Unit = {}): FrozenApp =
        withContext(dispatcher) {
            guarded { pulse ->
                archiver.checkDestination(places, 0, creating = false)
                val backup = archiver.requireBackup(places)
                val from = Path(frozen.nasFolder)
                val size = frozen.parts.sumOf { Files.size(from.resolve(it.file)) }
                if (freeSpace(backup) < size + size / 20) throw CheckFailed(msg("park.backup_full"))
                val second = shelf(backup).resolve(frozen.key)
                if (Files.exists(second)) throw CheckFailed(msg("park.backup_same_name"))
                Files.createDirectories(second.parent)
                val copy = Files.createDirectory(second.resolveSibling(".${UUID.randomUUID()}.deel"))
                try {
                    onProgress(msg("park.second_copy_of", frozen.name))
                    for (item in frozen.parts) {
                        AppPackage.copyChecked(
                            from.resolve(item.file),
                            copy.resolve(item.file),
                            item.hash,
                            pulse,
                        )
                    }
                    describe(frozen, copy)
                    archiver.requireBackup(places)
                    val result = frozen.copy(backupFolder = second.toString())
                    pulse.commit {
                        Files.move(copy, second)
                        store.saveFrozen(result)
                    }
                    result
                } finally {
                    runCatching { discard(copy) }
                }
            }
        }

    /**
     * Pas na toestemming. Leest het pakket op de NAS opnieuw en verplaatst dan de app en zijn gegevens naar de
     * prullenmand.
     * Anders dan bij archiveren is een tweede kopie hier niet verplicht. Is die er wel, dan moet hij ook kloppen.
     */
    suspend fun remove(frozen: FrozenApp, places: Places, rules: Rules, onProgress: (Message) -> Unit = {}): FrozenApp =
        withContext(dispatcher) {
            guarded { pulse ->
                if (frozen.state == FrozenState.Removed) throw CheckFailed(msg("park.already_gone", frozen.name))
                val sources =
                    frozen.parts.map {
                        AppPackage.Source(
                            it.path,
                            it.isFile,
                            keepCaches = it.path == frozen.parts[0].path,
                        )
                    }
                val caches = frozen.caches.filter { Files.isDirectory(Path(it), LinkOption.NOFOLLOW_LINKS) }
                val paths = sources.map { it.path } + caches
                rules.pins.find { pin -> paths.any { isWithin(pin, it) || isWithin(it, pin) } }?.let {
                    throw CheckFailed(msg("never_clean", frozen.name))
                }
                requireClosed(frozen.name, frozen.parts[0].path, paths)
                archiver.checkDestination(places, 0, creating = false)
                val nas = Path(frozen.nasFolder)
                if (!nas.startsWith(places.nas!!)) throw CheckFailed(msg("park.other_nas", frozen.name))
                onProgress(msg("park.checking_package", frozen.name))
                for (folder in listOfNotNull(nas, frozen.backupFolder?.let(::Path)?.takeIf { Files.isDirectory(it) })) {
                    for (item in frozen.parts) {
                        if (Content.hash(folder.resolve(item.file)) != item.hash) {
                            throw CheckFailed(msg("park.package_changed", frozen.name))
                        }
                    }
                }
                sources.forEachIndexed { index, source ->
                    if (AppPackage.list(source, pulse).mark != frozen.parts[index].mark) {
                        throw CheckFailed(msg("park.changed", frozen.name))
                    }
                }
                requireClosed(frozen.name, frozen.parts[0].path, paths)
                onProgress(msg("to_trash", frozen.name))
                pulse.commit {
                    // Eerst het register, zodat terugzetten ook lukt als Spacio hierna stopt.
                    val result = frozen.copy(state = FrozenState.Removed)
                    store.saveFrozen(result)
                    try {
                        trashTogether(
                            frozen.name,
                            paths.mapIndexed { index, path -> path to (frozen.parts.getOrNull(index)?.bytes ?: 0) },
                        )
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
                store.moveToTrash(
                    trash,
                    plain(if (index == 0) name else "$name: ${Path(path).name}"),
                    Path(path),
                    bytes,
                    at,
                )
                moved += path
            }
        } catch (failure: Exception) {
            for (path in moved.reversed()) {
                store.removals().find { it.path == path }?.let { removal ->
                    runCatching { Files.move(Path(removal.trashedPath), Path(path)) }.onSuccess {
                        store.deleteRemoval(removal.id)
                    }
                }
            }
            throw failure
        }
    }

    /**
     * Pas na toestemming. Verplaatst de app naar de prullenmand, met de cache en gegevens die de gebruiker aanwees.
     * Mappen die hij met andere apps deelt of waarvan onbekend is van wie ze zijn, blijven altijd staan.
     */
    suspend fun delete(app: InstalledApp, withCache: Boolean, withData: Boolean, rules: Rules): Unit = withContext(
        dispatcher,
    ) {
        guarded { pulse ->
            limits(app).delete?.let { throw CheckFailed(msg("stays", app.name, it.reason)) }
            val data = if (withData) {
                sources(app).drop(1).map { source ->
                    source.path to
                        (app.parts.filter { it.path == source.path }.sumOf { it.bytes })
                }
            } else {
                emptyList()
            }
            val caches = if (withCache) {
                app.looseCaches("$home/Library").map { it.path to it.bytes }.filter {
                    Files.isDirectory(Path(it.first), LinkOption.NOFOLLOW_LINKS)
                }
            } else {
                emptyList()
            }
            val items = listOf(app.path to app.bytes(PartKind.App)) + data + caches
            for ((path, _) in items) if (Path(path).toRealPath() != Path(path)) throw CheckFailed(msg("is_link", path))
            rules.pins.find { pin -> items.any { isWithin(pin, it.first) || isWithin(it.first, pin) } }?.let {
                throw CheckFailed(msg("never_clean", app.name))
            }
            requireClosed(app.name, app.path, items.map { it.first })
            pulse.commit { trashTogether(app.name, items) }
        }
    }

    /** Zet een verwijderde app met alles wat er tegelijk mee wegging terug uit de prullenmand. Overschrijft niets. */
    suspend fun undelete(removals: List<Removal>): Unit = withContext(dispatcher) {
        val name = removals.first().title
        removals.find { Files.exists(Path(it.path), LinkOption.NOFOLLOW_LINKS) }?.let {
            throw CheckFailed(msg("undelete.occupied", it.path, name))
        }
        if (removals.any { !Files.exists(Path(it.trashedPath), LinkOption.NOFOLLOW_LINKS) }) {
            throw CheckFailed(msg("undelete.incomplete", name))
        }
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
            throw CheckFailed(msg("undelete.refused", name))
        }
        back.forEach { store.deleteRemoval(it.id) }
    }

    /** Zet alles terug op de oude plek. Staat daar al iets, dan gebeurt er niets. */
    suspend fun restore(frozen: FrozenApp, onProgress: (Message) -> Unit = {}): FrozenApp = withContext(dispatcher) {
        guarded { pulse ->
            val folder =
                listOfNotNull(frozen.nasFolder, frozen.backupFolder).map(::Path).find { Files.isDirectory(it) }
                    ?: throw CheckFailed(msg("unpark.unreachable"))
            val taken = frozen.parts.filter { Files.exists(Path(it.path), LinkOption.NOFOLLOW_LINKS) }
            if (taken.isNotEmpty()) throw CheckFailed(msg("unpark.occupied", taken[0].path))
            val left = freeSpace(Path(home)) - frozen.bytes
            if (left < SPARE_BYTES) throw CheckFailed(msg("unpark.no_space", frozen.name, Size(SPARE_BYTES - left)))
            val ready = ArrayList<Pair<Path, Path>>()
            val temporary = ArrayList<Path>()
            try {
                frozen.parts.forEachIndexed { index, item ->
                    onProgress(msg("unpark.progress", frozen.name, index + 1, frozen.parts.size))
                    val target = Path(item.path)
                    Files.createDirectories(target.parent)
                    if (target.parent.toRealPath() != target.parent) throw CheckFailed(msg("is_link", target.parent))
                    val space = Files.createDirectory(target.resolveSibling(".spacio-${UUID.randomUUID()}"))
                    temporary.add(space)
                    val archive = folder.resolve(item.file)
                    if (AppPackage.feed(archive, pulse, "extract", "-d", space.toString()) != item.hash) {
                        throw CheckFailed(msg("unpark.damaged", frozen.name))
                    }
                    val only = if (item.isFile) arrayOf("-include-path", target.name) else emptyArray()
                    if (AppPackage.feed(archive, pulse, "verify", "-d", space.toString(), *only) != item.hash) {
                        throw CheckFailed(msg("unpark.mismatch"))
                    }
                    if (index == 0 && frozen.signed && !isSigned(space.toString())) {
                        throw CheckFailed(msg("unpark.signature", frozen.name))
                    }
                    ready += (if (item.isFile) space.resolve(target.name) else space) to target
                }
                pulse.commit {
                    val done = ArrayList<Pair<Path, Path>>()
                    try {
                        // De app zelf als laatste, zodat hij er pas staat als zijn gegevens er zijn.
                        for ((from, to) in ready.reversed()) {
                            if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) {
                                throw CheckFailed(msg("unpark.occupied_now", to))
                            }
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
        throw CheckFailed(failure.explanation, failure)
    } catch (failure: IOException) {
        throw CheckFailed(
            when (failure) {
                is CloudOnlyException -> failure.explanation
                is java.nio.file.AccessDeniedException -> msg("no_access", failure.file)
                else -> msg("connection_lost")
            },
            failure,
        )
    }

    private fun sources(app: InstalledApp): List<AppPackage.Source> {
        val data = app.parts.filter { it.kind == PartKind.Data }.map { it.path }.distinct().map {
            AppPackage.Source(
                it,
                isFile = false,
                keepCaches = false,
            )
        }
        val settings = "$home/Library/Preferences/${app.id}.plist"
        val file = if (Files.isRegularFile(Path(settings), LinkOption.NOFOLLOW_LINKS)) {
            listOf(AppPackage.Source(settings, isFile = true, keepCaches = true))
        } else {
            emptyList()
        }
        val all = listOf(AppPackage.Source(app.path, isFile = false, keepCaches = true)) + data + file
        // Een koppeling kan naar iets anders wijzen dan wat er is opgeteld.
        for (source in all) {
            if (Path(source.path).toRealPath() != Path(source.path)) {
                throw CheckFailed(msg("is_link", source.path))
            }
        }
        return all
    }

    private fun requireClosed(name: String, app: String, paths: List<String>) {
        val programs = facts.openPrograms() ?: throw CheckFailed(msg("open_files.unknown"))
        if (programs.any { it.startsWith("$app/") }) throw CheckFailed(msg("quit_first", name))
        openFiles().find { file -> paths.any { isWithin(file.path, it) } }?.let {
            throw CheckFailed(msg("still_in_use", name, it.program))
        }
    }

    private fun isSigned(app: String): Boolean =
        Command.run("/usr/bin/codesign", "--verify", "--deep", "--strict", app, seconds = 600)?.succeeded == true

    /**
     * Ruimt een eigen, tijdelijke map op. Bestanden in een teruggezette map kunnen op slot staan.
     *
     * De gegevens van een app kunnen koppelingen naar mappen elders bevatten. Die worden weggehaald en nooit gevolgd,
     * zodat er buiten deze map niets verandert.
     */
    private fun discard(folder: Path) {
        if (!Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) return
        check(folder.name.startsWith("."))
        Command.run("/usr/bin/chflags", "-R", "-P", "nouchg", folder.toString(), seconds = 600)
        Command.run("/bin/chmod", "-R", "-P", "-N", folder.toString(), seconds = 600)
        folder.deleteTree()
    }

    /** Wat er in het pakket zit en hoe het zonder Spacio terug te halen is. */
    private fun describe(frozen: FrozenApp, folder: Path) {
        Files.writeString(
            folder.resolve("pakket.json"),
            Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), FrozenJson.toJson(frozen)),
            CREATE_NEW,
            WRITE,
        )
        val parts = joined(frozen.parts.map { msg("readme.part", it.file, it.path) }, "\n")!!
        Files.writeString(
            folder.resolve(text(msg("readme.name")) + ".txt"),
            text(msg("readme.text", frozen.name, parts)),
            CREATE_NEW,
            WRITE,
        )
    }

    companion object {
        /** De map met pakketten. Tot en met versie 1.9 had die een Nederlandse naam, en die blijft dan in gebruik. */
        internal fun shelf(root: Path): Path =
            root.resolve("Geparkeerde apps").takeIf { Files.isDirectory(it) } ?: root.resolve("Parked apps")

        private const val SPARE_BYTES = 1_000_000_000L

        private fun safeName(name: String) = name.map {
            if (it.isLetterOrDigit() ||
                it in " -_."
            ) {
                it
            } else {
                '-'
            }
        }.joinToString("").trim(' ', '.').take(60).ifEmpty { "app" }
    }
}
