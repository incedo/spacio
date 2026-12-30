package com.incedo.spacio.app

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.Advice
import com.incedo.spacio.core.AdviceModel
import com.incedo.spacio.core.Advisor
import com.incedo.spacio.core.AppFinder
import com.incedo.spacio.core.AppLimits
import com.incedo.spacio.core.AppsResult
import com.incedo.spacio.core.ArchiveFilter
import com.incedo.spacio.core.ArchiveTask
import com.incedo.spacio.core.Archiver
import com.incedo.spacio.core.CheckFailed
import com.incedo.spacio.core.CleanItem
import com.incedo.spacio.core.Cleaner
import com.incedo.spacio.core.CleanupResult
import com.incedo.spacio.core.Comparer
import com.incedo.spacio.core.Comparison
import com.incedo.spacio.core.DiskSpace
import com.incedo.spacio.core.DuplicateGroup
import com.incedo.spacio.core.Explained
import com.incedo.spacio.core.FactSheet
import com.incedo.spacio.core.FileEntry
import com.incedo.spacio.core.Fingerprint
import com.incedo.spacio.core.Freezer
import com.incedo.spacio.core.FrozenApp
import com.incedo.spacio.core.FrozenState
import com.incedo.spacio.core.Group
import com.incedo.spacio.core.Growth
import com.incedo.spacio.core.InstalledApp
import com.incedo.spacio.core.LastScan
import com.incedo.spacio.core.LastUse
import com.incedo.spacio.core.Limit
import com.incedo.spacio.core.MacSpace
import com.incedo.spacio.core.Message
import com.incedo.spacio.core.NasProposal
import com.incedo.spacio.core.NasShare
import com.incedo.spacio.core.NasShares
import com.incedo.spacio.core.NoAnswerException
import com.incedo.spacio.core.OllamaModel
import com.incedo.spacio.core.Places
import com.incedo.spacio.core.Protection
import com.incedo.spacio.core.Removal
import com.incedo.spacio.core.Rules
import com.incedo.spacio.core.Safety
import com.incedo.spacio.core.SavedState
import com.incedo.spacio.core.ScanResult
import com.incedo.spacio.core.Scanner
import com.incedo.spacio.core.Sizes
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.SyncFolders
import com.incedo.spacio.core.TaskState
import com.incedo.spacio.core.TimeLimit
import com.incedo.spacio.core.isWithin
import com.incedo.spacio.core.joined
import com.incedo.spacio.core.keepFor
import com.incedo.spacio.core.msg
import com.incedo.spacio.core.sizes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path

enum class Folder(val setting: String, val label: Message, val choose: Message) {
    Mac("folder.mac", msg("folder_name.mac"), msg("folder_name.choose.mac")),
    Nas(
        "folder.nas",
        msg("folder_name.nas"),
        msg("folder_name.choose.nas"),
    ),
    Backup("folder.backup", msg("folder_name.backup"), msg("folder_name.choose.backup")),
}

/** Alles wat een scherm nodig heeft, zonder iets over de vormgeving te weten. */
class AppModel(
    private val store: Store,
    private val scope: CoroutineScope,
    private val archiver: Archiver = Archiver(store),
    private val scanner: Scanner = Scanner(),
    private val cleaner: Cleaner = Cleaner(store),
    private val findModel: suspend () -> AdviceModel? = {
        OllamaModel.find(
            Language.texts.locale.getDisplayLanguage(java.util.Locale.ENGLISH),
        )
    },
    private val now: () -> Long = System::currentTimeMillis,
    /** Zolang de gebruiker geen andere map kiest, kijkt de app in de thuismap. */
    homeFolder: String? = null,
    val access: AccessModel = AccessModel(store),
    private val comparer: (Store) -> Comparer = { Comparer(it) },
    private val home: String = homeFolder ?: System.getProperty("user.home"),
    val nasLink: NasModel = NasModel(store, home),
    private val lastScan: LastScan? = null,
    private val appFinder: AppFinder = AppFinder(Path(home)),
    private val freezer: Freezer = Freezer(store, archiver, Path(home), text = ::text),
    private val diskSpace: (String) -> DiskSpace = MacSpace::of,
) {
    var folders by mutableStateOf(
        Folder.entries.associateWith { store.setting(it.setting) ?: homeFolder.takeIf { _ -> it == Folder.Mac } },
    )
        private set
    var filter by mutableStateOf(
        ArchiveFilter(
            store.setting("filter.bytes")?.toLongOrNull() ?: ArchiveFilter().minBytes,
            store.setting("filter.days")?.toIntOrNull() ?: ArchiveFilter().minAgeDays,
        ),
    )
        private set
    var pins by mutableStateOf(store.pins())
        private set
    var scan by mutableStateOf<ScanResult?>(null)
        private set
    var comparison by mutableStateOf(Comparison())
        private set

    /** Pas berekend als een scherm erom vraagt, want bij veel bestanden kost dit tijd. */
    val groups: Map<String, Group> by derivedStateOf { scan?.let { rules.classify(it, comparison) }.orEmpty() }

    /** Wat er zonder veel last naar een NAS kan. Null zolang er niet gescand of nog niet gerekend is. */
    var proposal by mutableStateOf<NasProposal?>(null)
        private set
    private var proposing: Job? = null
    var tasks by mutableStateOf(store.tasks())
        private set

    /** Verschil in vrije schijfruimte met de vorige meting. Null zolang er pas één meting is. */
    var freedSinceLastScan by mutableStateOf<Long?>(null)
        private set
    var progress by mutableStateOf<Message?>(null)
        private set
    var message by mutableStateOf<Message?>(null)
        private set
    var advice by mutableStateOf<Advice?>(null)
        private set
    var factSheet by mutableStateOf<FactSheet?>(null)
        private set

    /** Eerdere metingen van deze map, nieuwste eerst. */
    var measuredAt by mutableStateOf<List<Long>>(emptyList())
        private set
    var useAi by mutableStateOf(store.setting("ai") != "none")
        private set

    /** Paden die de gebruiker koos om te archiveren. Er staat nooit iets vooraf aangevinkt. */
    var selection by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Per groep dubbele bestanden het pad dat blijft, zodra de gebruiker gekozen heeft. */
    var duplicateChoices by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    /** Wat er opnieuw te maken of te downloaden is. Null zolang er niet gezocht is. */

    /** Wat er tijdens het zoeken al gevonden is, zodat het scherm meeleeft. Null als er niet gezocht wordt. */
    var searching by mutableStateOf<List<CleanItem>?>(null)
        internal set
    var cleanup by mutableStateOf<CleanupResult?>(null)
        private set
    var cleanupChoice by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Wat de app opruimde en nog in de prullenmand ligt. */
    var removals by mutableStateOf<List<Removal>>(emptyList())
        private set

    private val readingRemovals = Mutex()

    /** Leest om de beurt, zodat een ouder antwoord nooit een nieuwer overschrijft. */
    private suspend fun readRemovals() = readingRemovals.withLock { removals = cleaner.removals() }

    /** Vrije ruimte op de schijf van de Mac-map. */
    var space by mutableStateOf(DiskSpace(0, 0))
        private set

    /** Of de app in de menubalk blijft staan en waarschuwt als de schijf vol raakt. */
    var watchSpace by mutableStateOf(store.setting("watch") == "yes")
        private set

    /** Welke weergave het Overzicht het laatst liet zien. Leeg is de gewone weergave met onderdelen. */
    var overviewView by mutableStateOf(store.setting("view.overview").orEmpty())
        private set

    fun changeOverviewView(name: String) {
        store.saveSetting("view.overview", name)
        overviewView = name
    }

    /** Of het resultaat van de vorige keer nog geopend wordt. */
    var isOpening by mutableStateOf(lastScan?.exists == true)
        private set

    /** Of de app op de achtergrond nakijkt wat er veranderd is. Alles blijft dan gewoon te gebruiken. */
    var isRefreshing by mutableStateOf(false)
        private set
    private var refreshing: Job? = null

    /** Wat elke app inneemt, met wat er in Bibliotheek bij hoort. Null zolang er niet geteld is. */
    var apps by mutableStateOf<AppsResult?>(null)
        private set
    var isCountingApps by mutableStateOf(false)
        private set
    var countingApps by mutableStateOf<Message?>(null)
        private set
    private var counting: Job? = null

    /** Apps die als pakket op de NAS staan. */
    var frozen by mutableStateOf(freezer.all())
        private set

    /** Per pad wat er met een app kan. Een app die ontbreekt is nog niet nagekeken. */
    var appLimits by mutableStateOf<Map<String, AppLimits>>(emptyMap())
        private set
    private var checkingLimits: Job? = null
    private var countAgain = false

    /**
     * Kijkt per app na wat ermee kan. Dat gebeurt meteen bij het tonen van de lijst, ook bij een bewaarde lijst, want de schijf
     * bijwerken kan minuten duren. Mislukt het bij één app, dan merkt de rest daar niets van.
     */
    private fun checkLimits() {
        val listed = apps?.apps ?: return
        checkingLimits?.cancel()
        checkingLimits = scope.launch {
            val few = Dispatchers.IO.limitedParallelism(8)
            appLimits = coroutineScope {
                listed.map { app ->
                    async(few) {
                        app.path to try {
                            freezer.limits(app)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            Limit(msg("limit.unknown"), msg("limit.unknown.why")).let { AppLimits(it, it) }
                        }
                    }
                }.awaitAll().toMap()
            }
        }
    }

    /**
     * Verplaatst apps naar de prullenmand, elk met zijn cache als [withCache] dat zegt en met zijn gegevens als hij in [withData] staat.
     * Eén mislukking houdt de rest niet tegen.
     */
    fun deleteApps(chosen: List<InstalledApp>, withCache: Boolean, withData: Set<String>) =
        work(msg("to_trash_label")) {
            val done = ArrayList<InstalledApp>()
            val problems = each(chosen) { app ->
                report(msg("to_trash", app.name))
                freezer.delete(app, withCache, app.path in withData, rules)
                done += app
                // Meteen uit de lijst. De nieuwe telling komt er op de achtergrond achteraan.
                apps = apps?.let { result -> result.copy(apps = result.apps.filter { it.path != app.path }) }
            }
            val landed = if (done.isEmpty()) {
                null
            } else if (done.size == 1) {
                msg("task.in_trash_one", done[0].name)
            } else {
                msg(
                    "task.in_trash_many",
                    done.size,
                )
            }
            message = joined(listOfNotNull(landed, problems))
            countApps()
        }

    /** Verwijderde apps die nog compleet uit de prullenmand terug kunnen, elk met alles wat tegelijk wegging. De app zelf staat voorop. */
    val deletedApps: List<List<Removal>> by derivedStateOf {
        val parked = frozen.filter { it.state == FrozenState.Removed }.mapTo(HashSet()) { it.parts[0].path }
        removals.filter { it.path.endsWith(".app") && it.path !in parked }.map { app ->
            listOf(app) + removals.filter {
                it.atMillis == app.atMillis && it.title.plainText.orEmpty().startsWith(
                    "${app.title.plainText}: ",
                )
            }.sortedBy { it.id }
        }
    }

    fun undeleteApp(removed: List<Removal>) = work(msg("task.put_back", removed[0].title)) {
        freezer.undelete(removed)
        message = msg("task.back_in_place", removed[0].title)
        countApps()
    }

    /** Maakt een pakket op de NAS. De app en zijn gegevens blijven staan. */
    fun freeze(app: InstalledApp) = work(msg("task.park", app.name)) {
        val made = freezer.freeze(app, freezePlaces(), ::report)
        frozen = freezer.all()
        message = if (made.backupFolder == null) msg("task.parked", app.name) else msg("task.parked_twice", app.name)
    }

    fun addFrozenBackup(app: FrozenApp) = work(msg("task.second_copy", app.name)) {
        freezer.addBackup(app, freezePlaces(), ::report)
        frozen = freezer.all()
    }

    /** Pas na toestemming: haalt de app en zijn gegevens van de Mac, naar de prullenmand. */
    fun removeFrozen(app: FrozenApp) = work(msg("task.take_off", app.name)) {
        try {
            freezer.remove(app, freezePlaces(), rules, ::report)
            message = msg("task.taken_off", app.name)
        } finally {
            frozen = freezer.all()
        }
        countApps()
    }

    fun restoreFrozen(app: FrozenApp) = work(msg("task.put_back", app.name)) {
        freezer.restore(app, ::report)
        frozen = freezer.all()
        message = msg("task.unparked", app.name)
        countApps()
    }

    /** Apps en Bibliotheek staan altijd op de schijf van de gebruiker, ook als er een andere map gescand is. */
    private fun freezePlaces() = Places(
        Path(home),
        folders[Folder.Nas]?.let(::Path),
        folders[Folder.Backup]?.let(::Path),
    )

    /** Telt op de achtergrond. Er verandert niets op de schijf en de rest van de app blijft te gebruiken. */
    fun countApps() {
        // Wat tijdens het tellen verandert, bijvoorbeeld een app die weggaat, staat anders na afloop weer in de lijst.
        countAgain = isCountingApps
        if (isCountingApps) return
        isCountingApps = true
        counting = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                val counted = appFinder.find { text -> scope.launch { countingApps = text } }
                if (countAgain) return@launch
                apps = counted
                checkLimits()
                // De apps zijn later klaar dan de scan, maar horen bij dezelfde meting.
                scan?.takeIf { near(counted, it) }?.let { current ->
                    withContext(Dispatchers.IO) {
                        val at = store.measuredAt(current.root).firstOrNull()
                        at?.takeIf { kotlin.math.abs(counted.atMillis - it) < DAY / 4 }?.let {
                            store.sizes(
                                current.root,
                                it,
                            )
                        }?.takeIf { !it.onlyTop && it.apps.isEmpty() }
                            ?.let { store.saveSizes(current.root, it.copy(apps = counted.sizes())) }
                    }
                    compare()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // De vorige telling blijft staan, met een knop om het nog eens te proberen.
            } finally {
                isCountingApps = false
                if (countAgain && isActive) countApps()
            }
            save()
        }
    }

    /** Wat er sinds een eerdere meting veranderde. Null als er nog niets te vergelijken is. */
    var growth by mutableStateOf<Growth?>(null)
        private set
    var isComparing by mutableStateOf(false)
        private set
    private var compareWith: Long? = null
    private var comparing: Job? = null
    private var saving: Job? = null
    private var saved: SavedState? = null

    /** Het getoonde opruimlijstje komt van een vorige keer en is nog niet nagekeken. */
    private var cleanupIsOld = false

    init {
        scope.launch { readRemovals() }
        scope.launch {
            try {
                open()
            } finally {
                isOpening = false
            }
            refresh()
        }
    }

    /** Toont wat de app de vorige keer zag, ook na een update. */
    private suspend fun open() {
        val state = withContext(Dispatchers.IO) { lastScan?.load() } ?: return
        if (scan != null || isBusy || state.scan.root != folders[Folder.Mac]) return
        // Een map kan intussen aan een NAS of de cloud gekoppeld zijn. Dan is hij vanaf nu beschermd, ook in een oud resultaat.
        val synced = withContext(Dispatchers.IO) { SyncFolders.read(home).paths }
        fun guard(file: FileEntry) = if (file.protection == null && synced.any { isWithin(file.path, it) }) {
            file.copy(
                protection = Protection.Synced,
            )
        } else {
            file
        }
        val currentRules = rules
        val (opened, kept) = withContext(Dispatchers.Default) {
            val guarded = state.scan.copy(files = state.scan.files.map(::guard), synced = state.scan.synced + synced)
            guarded to state.comparison.keepFor(state.scan, guarded, currentRules)
        }
        if (scan != null || isBusy) return
        // Het resultaat van de vorige keer is meteen een meting om straks mee te vergelijken.
        withContext(Dispatchers.IO) {
            if (store.sizes(opened.root, opened.finishedAtMillis)?.onlyTop !=
                false
            ) {
                store.saveSizes(
                    opened.root,
                    Sizes.of(opened, state.apps?.takeIf { near(it, opened) }),
                )
            }
        }
        cleanup = state.cleanup
        cleanupIsOld = state.cleanup != null
        if (apps == null) apps = state.apps
        checkLimits()
        show(opened, kept)
        saved = SavedState(opened, comparison, cleanup, apps)
    }

    /** Kijkt opnieuw als het resultaat ouder is dan een half uur, bijvoorbeeld als je terugkomt bij de app. */
    fun refreshIfOld() {
        if (now() - (scan ?: return).finishedAtMillis > 30 * 60_000) refresh()
    }

    /**
     * Leest op de achtergrond opnieuw wat er op de schijf staat. Alleen de inhoud van nieuwe en gewijzigde bestanden wordt gelezen,
     * de rest is al bekend. Begint de gebruiker zelf iets, dan gaat dat voor.
     */
    fun refresh() {
        val before = scan ?: return
        if (isBusy || isRefreshing) return
        isRefreshing = true
        // Meteen beginnen, want werk dat al voor de start wordt afgebroken komt nooit bij finally.
        refreshing = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                val root = Path(before.root)
                if (!withContext(Dispatchers.IO) { Files.isDirectory(root) }) return@launch
                val fresh = scanner.scan(root)
                val old = comparison
                val kept = withContext(Dispatchers.Default) { old.keepFor(before, fresh, rules) }
                if (withContext(Dispatchers.IO) { store.measuredAt(before.root) }.firstOrNull().let {
                        it == null ||
                            fresh.finishedAtMillis - it > DAY
                    }
                ) {
                    measure(
                        fresh,
                    )
                }
                show(fresh, kept)
                if (cleanup != null) take(cleaner.find())
                if (old.exactDone) {
                    // De NAS hoeft hiervoor niet aan. Wat daar al stond, blijft gelden voor bestanden die niet veranderd zijn.
                    val compared = comparer(store).compare(fresh, null, rules, findSimilar = old.similarDone)
                    show(
                        fresh,
                        compared.copy(
                            nasCopies = kept.nasCopies,
                            nasChecked = kept.nasChecked,
                            nasFiles = kept.nasFiles,
                            similar = if (old.similarDone) compared.similar else kept.similar,
                        ),
                    )
                    duplicateChoices =
                        duplicateChoices.filterKeys { hash -> comparison.duplicates.any { it.hash == hash } }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Bijwerken is een extra. Het vorige resultaat blijft staan, met zijn eigen tijdstip.
            } finally {
                isRefreshing = false
            }
            save()
            if (apps != null || lastScan != null) countApps()
        }
    }

    private fun near(counted: AppsResult, scan: ScanResult) =
        kotlin.math.abs(counted.atMillis - scan.finishedAtMillis) < DAY / 4

    private suspend fun measure(result: ScanResult) = withContext(Dispatchers.IO) {
        store.saveSizes(
            result.root,
            Sizes.of(result, apps?.takeIf { near(it, result) }),
        )
    }

    /** Rekent uit wat er veranderde sinds [compareWith]. Zonder keuze is dat de laatste meting van minstens een dag eerder. */
    private fun compare() {
        comparing?.cancel()
        val current = scan ?: run {
            growth = null
            measuredAt = emptyList()
            return
        }
        val counted = apps
        comparing = scope.launch {
            val (moments, result) = withContext(Dispatchers.IO) {
                val moments = store.measuredAt(current.root).filter { it < current.finishedAtMillis }
                val at =
                    compareWith?.takeIf { it in moments } ?: moments.find { current.finishedAtMillis - it > DAY }
                        ?: moments.lastOrNull()
                moments to at?.let { store.sizes(current.root, it) }?.let {
                    Growth.between(
                        it,
                        Sizes.of(current, counted),
                    )
                }
            }
            measuredAt = moments
            growth = result
            isComparing = false
        }
        isComparing = true
    }

    fun changeCompareWith(at: Long) {
        compareWith = at
        compare()
    }

    private fun take(result: CleanupResult) {
        // Een vinkje bij iets wat eerst zo weg kon en nu net gebruikt is, vervalt. Dat vraagt om opnieuw kijken.
        val lapsed = cleanup?.easy.orEmpty().mapTo(HashSet()) { it.id } - result.easy.mapTo(HashSet()) { it.id }
        cleanup = result
        cleanupIsOld = false
        cleanupChoice = cleanupChoice.intersect(result.items.mapTo(HashSet()) { it.id }) - lapsed
    }

    private fun save() {
        val file = lastScan ?: return
        val state = SavedState(scan ?: return, comparison, cleanup, apps)
        if (saved.let {
                it != null && it.scan === state.scan && it.comparison === state.comparison &&
                    it.cleanup === state.cleanup &&
                    it.apps === state.apps
            }
        ) {
            return
        }
        saved = state
        val previous = saving
        saving = scope.launch {
            previous?.join()
            // Lukt bewaren niet, bijvoorbeeld op een volle schijf, dan scant de app de volgende keer gewoon opnieuw.
            withContext(Dispatchers.IO) { runCatching { file.save(state) } }
        }
    }

    suspend fun refreshSpace() {
        val folder = folders[Folder.Mac] ?: "/"
        space = withContext(Dispatchers.IO) { diskSpace(folder) }
    }

    /** Wat er in de prullenmand ligt en dus nog niet vrij is. Null als dat onbekend is. */
    var trashBytes by mutableStateOf<Long?>(null)
        private set
    private var measuringTrash = false

    /** Alle cijfers over ruimte, bijvoorbeeld als je terugkomt uit Finder waar je de prullenmand leegde. */
    suspend fun refreshAllSpace() {
        refreshSpace()
        readRemovals()
        folders[Folder.Nas]?.let { nasLink.refresh(it) }
        if (measuringTrash) return
        measuringTrash = true
        try {
            trashBytes = runInterruptible(Dispatchers.IO) { MacSpace.trashBytes(home) }
        } finally {
            measuringTrash = false
        }
    }

    fun changeWatchSpace(value: Boolean) {
        store.saveSetting("watch", if (value) "yes" else "no")
        watchSpace = value
    }

    private var job: Job? = null
    val isBusy: Boolean get() = progress != null
    val rules: Rules get() = Rules(pins, filter, now())

    /** Null volgt de taal van de Mac. */
    fun changeLanguage(language: String?) = Language.choose(store, language)

    fun chooseFolder(folder: Folder, path: String) {
        if (isBusy) return
        if (folder != Folder.Mac) {
            NasShares.syncProblem(Path(path), home)?.let {
            message = it
            return
        }
        }
        store.saveSetting(folder.setting, path)
        folders = folders + (folder to path)
        when (folder) {
            Folder.Mac -> clearScan()

            // Wat er op de Mac staat, is niet veranderd. Alleen wat al op de NAS staat, is weer onbekend.
            Folder.Nas -> {
                comparison = comparison.copy(nasCopies = emptyMap(), nasFiles = emptyList(), nasChecked = false)
                if (scan != null) regroup()
            }

            Folder.Backup -> Unit
        }
    }

    /** Kiest een verbonden gedeelde map. De app maakt daar een eigen map in. */
    fun useShare(share: NasShare) {
        if (isBusy) return
        scope.launch {
            try {
                val folder = nasLink.prepareFolder(share)
                chooseFolder(Folder.Nas, folder)
                nasLink.refresh(folder)
            } catch (failure: CheckFailed) {
                message = failure.explanation
            }
        }
    }

    fun changeFilter(value: ArchiveFilter) {
        store.saveSetting("filter.bytes", value.minBytes.toString())
        store.saveSetting("filter.days", value.minAgeDays.toString())
        filter = value
        regroup()
    }

    fun setPinned(path: String, pinned: Boolean) {
        store.setPinned(path, pinned)
        pins = store.pins()
        regroup()
    }

    fun changeUseAi(value: Boolean) {
        store.saveSetting("ai", if (value) "local" else "none")
        useAi = value
    }

    fun select(paths: Collection<String>, selected: Boolean) {
        selection = if (selected) selection + selectable(paths) else selection - paths.toSet()
    }

    fun replaceSelection(paths: Collection<String>) {
        selection = selectable(paths)
    }

    private val chosenFiles by derivedStateOf {
        if (selection.isEmpty()) {
            emptyList()
        } else {
            scan?.counted.orEmpty().filter { it.path in selection }.sortedByDescending {
                it.allocated
            }
        }
    }

    fun selectedFiles(): List<FileEntry> = chosenFiles

    fun chooseDuplicate(group: DuplicateGroup, keepPath: String?) {
        duplicateChoices =
            if (keepPath == null) duplicateChoices - group.hash else duplicateChoices + (group.hash to keepPath)
    }

    fun chooseSuggestedDuplicates() {
        duplicateChoices =
            comparison.duplicates.filter { it.extraBytes > 0 }.associate { it.hash to it.suggestedKeep.path }
    }

    fun clearDuplicateChoices() {
        duplicateChoices = emptyMap()
    }

    /** De kopieën die weg zouden gaan bij de gemaakte keuzes, met het exemplaar dat blijft. */
    fun chosenExtras(): List<Pair<FileEntry, FileEntry>> = comparison.duplicates.flatMap { group ->
        val keep = group.files.find { it.path == duplicateChoices[group.hash] } ?: return@flatMap emptyList()
        group.files.filter { it != keep && rules.cleanupBlocker(it) == null }.map { it to keep }
    }

    fun dismissMessage() {
        message = null
    }

    private fun selectable(paths: Collection<String>): Set<String> {
        if (paths.isEmpty()) return emptySet()
        val wanted = paths.toSet()
        val current = rules
        return scan?.counted.orEmpty().filter { it.path in wanted && current.selectionBlocker(it) == null }.mapTo(
            HashSet(),
        ) { it.path }
    }

    fun startScan() = work(msg("scan.progress")) {
        val root = folders[Folder.Mac] ?: throw CheckFailed(msg("scan.need_mac"))
        if (!withContext(Dispatchers.IO) { Files.isDirectory(Path(root)) }) {
            throw CheckFailed(
                msg("scan.mac_unreachable"),
            )
        }
        val result = scanner.scan(Path(root)) { count -> report(msg("scan.files_read", count)) }
        // De kaart is er al terwijl de NAS gelezen en alles vergeleken wordt.
        showNew(root, result)
        val nasResult = folders[Folder.Nas]?.let { scanNas(it) }
        show(
            result,
            comparer(store).compare(
                result,
                nasResult,
                rules,
                onExact = { exact -> withContext(scope.coroutineContext.minusKey(Job)) { show(result, exact) } },
                onProgress = ::report,
            ),
        )
        if (nasResult == null && folders[Folder.Nas] != null) message = msg("scan.nas_unreachable")
    }

    /** Een NAS die niet antwoordt, mag de scan van de Mac niet ophouden. */
    private suspend fun scanNas(folder: String): ScanResult? {
        val count = java.util.concurrent.atomic.AtomicLong()
        return try {
            TimeLimit.run(folder, 30_000, { count.get() }) {
                if (!Files.isDirectory(Path(folder))) {
                    null
                } else {
                    kotlinx.coroutines.runBlocking {
                        scanner.scan(Path(folder)) { files ->
                            count.set(files.toLong())
                            report(
                                msg("scan.nas_files_read", files),
                            )
                        }
                    }
                }
            }
        } catch (_: NoAnswerException) {
            null
        }
    }

    private suspend fun showNew(root: String, result: ScanResult) {
        val previous = store.setting("free:$root")?.toLongOrNull()
        store.saveSetting("free:$root", result.freeBytes.toString())
        freedSinceLastScan = previous?.let { result.freeBytes - it }
        measure(result)
        show(result, Comparison())
        advice = null
        factSheet = null
        duplicateChoices = emptyMap()
    }

    private fun show(result: ScanResult, compared: Comparison) {
        scan = result
        comparison = compared
        regroup()
        compare()
    }

    fun findCleanup() = work(msg("clean.searching")) {
        searching = emptyList()
        val result = try {
            cleaner.find(onFound = { item -> scope.launch { searching = searching?.plus(item) } }) { report(it) }
        } finally {
            searching = null
        }
        take(result)
        readRemovals()
        // De kaart hoort er meteen bij. Vergelijken duurt langer en begint pas als de gebruiker dat wil.
        val root = folders[Folder.Mac]
        if (scan == null && root != null && withContext(Dispatchers.IO) { Files.isDirectory(Path(root)) }) {
            showNew(root, scanner.scan(Path(root)) { count -> report(msg("scan.map_files_read", count)) })
        }
    }

    fun chooseCleanup(ids: Collection<String>, chosen: Boolean) {
        val allowed = cleanup?.items.orEmpty().filter { it.id in ids && it.safety != Safety.Tool }.map { it.id }
        cleanupChoice = if (chosen) cleanupChoice + allowed else cleanupChoice - allowed.toSet()
    }

    fun chosenCleanup(): List<CleanItem> = cleanup?.items.orEmpty().filter { it.id in cleanupChoice }

    /** Verplaatst precies de getoonde [items] naar de prullenmand. Eén mislukking houdt de rest niet tegen. */
    fun trashCleanup(chosen: List<CleanItem>) = work(msg("to_trash_label")) {
        // Ook als het lijstje net op de achtergrond is ververst, gaat het om wat de gebruiker zag.
        val shown = cleanup?.items.orEmpty().toSet()
        val items = if (cleanupIsOld || chosen.any { it !in shown }) stillTrue(chosen) else chosen
        // Eerst wat in een project zit en dan het project zelf. Terugzetten gaat andersom.
        val problems = each(items.sortedByDescending { it.path.length }) { item ->
            report(msg("to_trash", item.title))
            cleaner.trash(item, pins)
            cleanup = cleanup?.let { result -> result.copy(items = result.items - item) }
            cleanupChoice = cleanupChoice - item.id
        }
        val changed = chosen.size - items.size
        message = listOfNotNull(
            problems,
            msg("clean.changed_items", changed).takeIf { changed > 0 },
        ).let(::joined)
    }

    /** Kijkt een lijstje van een vorige keer eerst na. Alleen wat nog precies zo beoordeeld wordt, mag weg. */
    private suspend fun stillTrue(chosen: List<CleanItem>): List<CleanItem> {
        report(msg("clean.rechecking"))
        val fresh = cleaner.find()
        val byId = fresh.items.associateBy { it.id }
        val easyNow = fresh.easy.mapTo(HashSet()) { it.id }
        take(fresh)
        return chosen.mapNotNull { old ->
            byId[old.id]?.takeIf {
                it.safety == old.safety && it.caution == old.caution && it.what == old.what &&
                    (
                        old.safety != Safety.Safe || old.usedRecently(
                            now(),
                        ) || old.id in easyNow
                        )
            }
        }
    }

    /** Eén mislukking houdt de rest niet tegen. Geeft terug wat er niet lukte, en waarom. */
    private suspend fun <T> each(items: List<T>, action: suspend (T) -> Unit): Message? {
        val problems = ArrayList<Message>()
        for (item in items) {
            // Alleen tussen twee onderdelen stoppen, zodat er nooit iets half gebeurt.
            currentCoroutineContext().ensureActive()
            try {
                action(item)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Exception) {
                problems += if (problem is Explained) {
                    problem.explanation
                } else {
                    msg(
                        "task.one_failed",
                        problem.message ?: problem::class.simpleName.orEmpty(),
                    )
                }
            }
        }
        return joined(
            problems.take(4) + listOfNotNull(msg("task.more_problems", problems.size - 4).takeIf { problems.size > 4 }),
        )
    }

    fun undoCleanup(items: List<Removal>) = work(msg("undo.progress")) {
        val problems = each(items.sortedBy { it.path.length }) { cleaner.undo(it) }
        take(cleaner.find { report(it) })
        readRemovals()
        message = problems ?: msg("undo.done")
    }

    fun cancel() {
        job?.cancel()
    }

    /** Voor het afsluiten: stopt waar de app mee bezig is en wacht tot het laatste onderdeel netjes klaar is. */
    fun stop(whenDone: () -> Unit) {
        refreshing?.cancel()
        counting?.cancel()
        val once = java.util.concurrent.atomic.AtomicBoolean()
        fun finish() {
            if (once.compareAndSet(false, true)) whenDone()
        }
        fun done() {
            saving?.takeIf { it.isActive }?.invokeOnCompletion { finish() } ?: finish()
        }
        val running = job?.takeIf { it.isActive } ?: return done()
        running.invokeOnCompletion { done() }
        running.cancel()
        // Een NAS die niet meer antwoordt, mag het afsluiten niet eindeloos tegenhouden. De bron staat dan nog op de Mac.
        scope.launch {
            kotlinx.coroutines.delay(10_000)
            finish()
        }
    }

    /** Zet bestanden in de wachtrij en begint met kopiëren en controleren. De bronnen blijven staan. */
    fun prepareArchive(paths: Collection<String>) {
        val allowed = selectable(paths)
        val chosen = scan?.files.orEmpty().filter { it.path in allowed }
        if (chosen.isEmpty()) return
        work(msg("button.prepare_archive")) {
            withContext(Dispatchers.IO) {
                for (file in chosen) {
                    val current = Fingerprint.of(Path(file.path))
                    if (current == null || !current.matches(file)) {
                        throw CheckFailed(
                            msg("changed_since_scan", file.name),
                        )
                    }
                    store.addTask(file.path, current)
                }
            }
            selection = selection - allowed
            runQueue()
        }
    }

    /** Controleert alle open taken opnieuw, bijvoorbeeld nadat de back-up gedraaid heeft. */
    fun recheckArchive() = work(msg("task.recheck")) { runQueue() }

    /** De laatste stap, na toestemming van de gebruiker voor precies deze taak. */
    fun confirmArchive(task: ArchiveTask) = work(msg("task.last_check", task.name)) {
        val result = archiver.confirm(task, places(), rules)
        tasks = store.tasks()
        if (result.state == TaskState.Done) forget(task.source) else message = result.message
    }

    fun removeTask(task: ArchiveTask) {
        if (isBusy) return
        store.removeTask(task.id)
        tasks = store.tasks()
    }

    fun restore(task: ArchiveTask, folder: Path) = work(msg("task.bring_back", task.name)) {
        val target = archiver.restore(task, folder)
        message = msg("task.brought_back", target.toString())
    }

    /** Verplaatst na toestemming de getoonde [extras] naar de prullenmand. Elk paar wordt eerst opnieuw vergeleken. */
    fun trashDuplicates(extras: List<Pair<FileEntry, FileEntry>>) = work(msg("task.compare_copies")) {
        val problems = each(extras) { (extra, keep) ->
            report(msg("task.compare_again", extra.name))
            archiver.trashDuplicate(extra, keep, rules)
            forget(extra.path)
        }
        message = problems ?: msg("task.duplicates_done")
    }

    /** Verplaatst één van twee gelijkende foto's of video's, op verzoek van de gebruiker. */
    fun trashFile(file: FileEntry) = work(msg("to_trash", file.name)) {
        // Het getoonde paar kan van een vorige keer zijn. Verdween de andere intussen, dan is dit misschien de laatste.
        val others = comparison.similar.mapNotNull { pair ->
            if (pair.first.path ==
                file.path
            ) {
                pair.second
            } else {
                pair.first.takeIf { pair.second.path == file.path }
            }
        }
        if (others.isNotEmpty() &&
            !withContext(Dispatchers.IO) { others.any { Files.exists(Path(it.path)) } }
        ) {
            throw CheckFailed(
                msg("task.other_gone", file.name),
            )
        }
        cleaner.trashFile(file, rules)
        forget(file.path)
        readRemovals()
    }

    /** Laat de getoonde [extras] hun inhoud delen met het exemplaar ernaast. Alle bestanden blijven op hun plek. */
    fun shareDuplicates(extras: List<Pair<FileEntry, FileEntry>>) = work(msg("task.sharing")) {
        val problems = each(extras) { (extra, keep) ->
            report(msg("task.share_one", extra.name))
            archiver.shareDuplicate(extra, keep, rules)
            comparison = comparison.copy(
                duplicates = comparison.duplicates.map {
                    if (extra in it.files) {
                        it.copy(
                            ownBytes = it.ownBytes + (extra.path to 0L),
                        )
                    } else {
                        it
                    }
                },
            )
        }
        message = problems ?: msg("task.shared")
    }

    /** Vraagt advies aan het lokale model als dat er is, en anders aan de vaste regels. */
    fun askAdvice(question: String) = work(msg("advice.collecting")) {
        val current = scan ?: throw CheckFailed(msg("advice.scan_first"))
        val sheet =
            Advisor.collectFacts(current, comparison, rules, Advisor.askedKind(question, Language.texts::words), newCode = {
                "bestand-" + java.util.HexFormat.of().withUpperCase().formatHex(kotlin.random.Random.nextBytes(3))
            })
        factSheet = sheet
        val fallback = Advisor.validate(msg("advice.source.rules"), Advisor.byRules(question, sheet.facts), sheet.facts)
        val model = if (useAi) findModel() else null
        advice = if (model == null) {
            fallback
        } else {
            report(msg("advice.waiting", model.label))
            try {
                Advisor.validate(model.label, model.advise(question, sheet.facts), sheet.facts)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = msg("advice.unusable")
                fallback
            }
        }
    }

    private suspend fun runQueue() {
        tasks = store.tasks()
        for (task in tasks.filter { it.state != TaskState.Done }) {
            report(msg("task.check", task.name))
            val result = archiver.prepare(task, places(), comparison.nasCopies[task.source]) { update ->
                scope.launch {
                    show(
                        update,
                    )
                }
            }
            // Is de NAS weg, dan heeft de rest proberen geen zin. Die taken blijven klaarstaan.
            val nas = folders[Folder.Nas]
            if (result.state == TaskState.Failed && nas != null && !answers(nas)) {
                tasks = store.tasks()
                throw CheckFailed(msg("task.nas_lost"))
            }
        }
        tasks = store.tasks()
    }

    private suspend fun answers(folder: String): Boolean = try {
        TimeLimit.run(folder, 8_000) { Files.isDirectory(Path(folder)) }
    } catch (_: NoAnswerException) {
        false
    }

    private fun show(update: ArchiveTask) {
        tasks = tasks.map { if (it.id == update.id) update else it }
    }

    private fun places() = Places(
        mac = Path(folders[Folder.Mac] ?: throw CheckFailed(msg("scan.need_mac"))),
        nas = folders[Folder.Nas]?.let(::Path),
        backup = folders[Folder.Backup]?.let(::Path),
    )

    /** Haalt een opgeruimd bestand uit de getoonde uitkomst. De vrije ruimte wijzigt pas na een nieuwe meting. */
    private fun forget(path: String) {
        scan = scan?.let { it.copy(files = it.files.filterNot { file -> file.path == path }) }
        comparison = comparison.copy(
            duplicates = comparison.duplicates.mapNotNull { group ->
                val left = group.files.filterNot { it.path == path }
                if (left.size < 2) {
                    null
                } else {
                    val (keep, reason) = rules.suggestKeep(left)
                    group.copy(files = left, suggestedKeep = keep, suggestionReason = reason)
                }
            },
            similar = comparison.similar.filterNot { it.first.path == path || it.second.path == path },
            nasCopies = comparison.nasCopies - path,
        )
        duplicateChoices = duplicateChoices.filterKeys { hash -> comparison.duplicates.any { it.hash == hash } }
        regroup()
    }

    private fun regroup() {
        selection = selectable(selection)
        propose()
    }

    private fun propose() {
        proposing?.cancel()
        val current = scan ?: return
        val compared = comparison
        val currentRules = rules
        proposing = scope.launch {
            proposal = withContext(Dispatchers.IO) {
                NasProposal.of(current, compared, currentRules, home) {
                    LastUse.of(
                        it.path,
                    )
                }
            }
        }
    }

    private fun clearScan() {
        proposing?.cancel()
        proposal = null
        scan = null
        comparison = Comparison()
        selection = emptySet()
        duplicateChoices = emptyMap()
        compareWith = null
        compare()
        advice = null
        factSheet = null
        freedSinceLastScan = null
    }

    private fun report(text: Message) {
        scope.launch { if (progress != null) progress = text }
    }

    /** Eén taak tegelijk, zodat een scan nooit door een verplaatsing heen loopt. */
    private fun work(title: Message, block: suspend () -> Unit) {
        if (isBusy) return
        progress = title
        message = null
        val interrupted = refreshing?.takeIf { it.isActive }
        interrupted?.cancel()
        job = scope.launch {
            try {
                // Nooit twee tegelijk. Een aanroep naar macOS die blijft hangen mag de gebruiker niet ophouden.
                interrupted?.let { withTimeoutOrNull(3_000) { it.join() } }
                block()
            } catch (cancelled: CancellationException) {
                message = msg("task.stopped")
                throw cancelled
            } catch (failure: CheckFailed) {
                message = failure.explanation
            } catch (failure: Exception) {
                message = msg("task.failed_with", failure.message ?: failure::class.simpleName.orEmpty())
            } finally {
                tasks = store.tasks()
                withContext(NonCancellable) { readRemovals() }
                progress = null
                save()
                scope.launch { refreshAllSpace() }
            }
            if (interrupted != null) refresh()
        }
    }

    private companion object {
        const val DAY = 20 * 60 * 60_000L
    }
}
