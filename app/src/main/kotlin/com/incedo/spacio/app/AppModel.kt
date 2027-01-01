package com.incedo.spacio.app

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.AdviceModel
import com.incedo.spacio.core.AppFinder
import com.incedo.spacio.core.AppsResult
import com.incedo.spacio.core.ArchiveFilter
import com.incedo.spacio.core.Archiver
import com.incedo.spacio.core.CheckFailed
import com.incedo.spacio.core.Cleaner
import com.incedo.spacio.core.Comparer
import com.incedo.spacio.core.Comparison
import com.incedo.spacio.core.DiskSpace
import com.incedo.spacio.core.FileEntry
import com.incedo.spacio.core.Freezer
import com.incedo.spacio.core.Group
import com.incedo.spacio.core.LastScan
import com.incedo.spacio.core.LastUse
import com.incedo.spacio.core.MacSpace
import com.incedo.spacio.core.Message
import com.incedo.spacio.core.NasProposal
import com.incedo.spacio.core.NasShare
import com.incedo.spacio.core.NasShares
import com.incedo.spacio.core.NoAnswerException
import com.incedo.spacio.core.OllamaModel
import com.incedo.spacio.core.Os
import com.incedo.spacio.core.Protection
import com.incedo.spacio.core.Rules
import com.incedo.spacio.core.SavedState
import com.incedo.spacio.core.ScanResult
import com.incedo.spacio.core.Scanner
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.SyncFolders
import com.incedo.spacio.core.TimeLimit
import com.incedo.spacio.core.isWithin
import com.incedo.spacio.core.keepFor
import com.incedo.spacio.core.msg
import com.incedo.spacio.core.sizes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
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
    archiver: Archiver = Archiver(store),
    private val scanner: Scanner = Scanner(),
    cleaner: Cleaner = Cleaner(store),
    findModel: suspend () -> AdviceModel? = {
        OllamaModel.find(Language.texts.locale.getDisplayLanguage(java.util.Locale.ENGLISH))
    },
    private val now: () -> Long = System::currentTimeMillis,
    /** Zolang de gebruiker geen andere map kiest, kijkt de app in de thuismap. */
    homeFolder: String? = null,
    val access: AccessModel = AccessModel(store),
    private val comparer: (Store) -> Comparer = { Comparer(it) },
    private val home: String = homeFolder ?: System.getProperty("user.home"),
    val nasLink: NasModel = NasModel(store, home),
    private val lastScan: LastScan? = null,
    appFinder: AppFinder = AppFinder(Path(home)),
    freezer: Freezer = Freezer(store, archiver, Path(home), text = ::text),
    private val diskSpace: (String) -> DiskSpace = MacSpace::of,
    countsApps: Boolean = Os.current.countsApps,
) {
    val settings = Settings(store, homeFolder, now)
    val tasks = Tasks(
        scope,
        background = { refreshing },
        whenDone = {
            archive.reload()
            cleaning.readRemovals()
        },
        afterwards = { interrupted ->
            if (interrupted) {
                refresh()
            } else {
                save()
                scope.launch { refreshAllSpace() }
            }
        },
    )
    val cleaning: CleanupModel = CleanupModel(scope, tasks, settings, cleaner, now, onFound = ::showMap)
    val growth: GrowthModel = GrowthModel(scope, store)
    val apps: AppsModel = AppsModel(
        scope,
        tasks,
        settings,
        home,
        appFinder,
        freezer,
        removals = { cleaning.removals },
        onCounted = ::addApps,
        onFinished = ::save,
        isSupported = countsApps,
    )
    val archive: ArchiveModel = ArchiveModel(
        scope,
        tasks,
        settings,
        store,
        archiver,
        knownCopy = { comparison.nasCopies[it] },
        onQueued = { files -> selection = selection - files.mapTo(HashSet()) { it.path } },
        onArchived = ::forget,
    )
    val duplicates: DuplicatesModel = DuplicatesModel(
        tasks,
        settings,
        archiver,
        cleaning,
        comparison = { comparison },
        forget = ::forget,
        onShared = ::markShared,
    )
    val advisor: AdvisorModel = AdvisorModel(tasks, settings, findModel, scan = { scan }, comparison = { comparison })

    val isBusy: Boolean get() = tasks.isBusy
    val rules: Rules get() = settings.rules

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

    /** Verschil in vrije schijfruimte met de vorige meting. Null zolang er pas één meting is. */
    var freedSinceLastScan by mutableStateOf<Long?>(null)
        private set

    /** Paden die de gebruiker koos om te archiveren. Er staat nooit iets vooraf aangevinkt. */
    var selection by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Vrije ruimte op de schijf van de Mac-map. */
    var space by mutableStateOf(DiskSpace(0, 0))
        private set

    /** Of het resultaat van de vorige keer nog geopend wordt. */
    var isOpening by mutableStateOf(lastScan?.exists == true)
        private set

    /** Of de app op de achtergrond nakijkt wat er veranderd is. Alles blijft dan gewoon te gebruiken. */
    var isRefreshing by mutableStateOf(false)
        private set
    private var refreshing: Job? = null

    private var saving: Job? = null
    private var saved: SavedState? = null

    init {
        scope.launch { cleaning.readRemovals() }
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
        if (scan != null || isBusy || state.scan.root != settings.folders[Folder.Mac]) return
        // Een map kan intussen aan een NAS of de cloud gekoppeld zijn. Dan is hij vanaf nu beschermd, ook in een oud
        // resultaat.
        val synced = withContext(Dispatchers.IO) { SyncFolders.read(home).paths }
        fun guard(file: FileEntry) = if (file.protection == null && synced.any { isWithin(file.path, it) }) {
            file.copy(protection = Protection.Synced)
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
            if (store.sizes(opened.root, opened.finishedAtMillis)?.onlyTop != false) growth.measure(opened, state.apps)
        }
        cleaning.show(state.cleanup)
        apps.show(state.apps)
        show(opened, kept)
        saved = SavedState(opened, comparison, cleaning.result, apps.result)
    }

    /** Kijkt opnieuw als het resultaat ouder is dan een half uur, bijvoorbeeld als je terugkomt bij de app. */
    fun refreshIfOld() {
        if (now() - (scan ?: return).finishedAtMillis > 30 * 60_000) refresh()
    }

    /**
     * Leest op de achtergrond opnieuw wat er op de schijf staat. Alleen de inhoud van nieuwe en gewijzigde bestanden
     * wordt gelezen, de rest is al bekend. Begint de gebruiker zelf iets, dan gaat dat voor.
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
                if (growth.isDue(before.root, fresh.finishedAtMillis)) growth.measure(fresh, apps.result)
                show(fresh, kept)
                cleaning.refresh()
                if (old.exactDone) {
                    // De NAS hoeft hiervoor niet aan. Wat daar al stond, blijft gelden voor bestanden die niet
                    // veranderd zijn.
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
                    duplicates.prune()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Bijwerken is een extra. Het vorige resultaat blijft staan, met zijn eigen tijdstip.
            } finally {
                isRefreshing = false
            }
            save()
            if (apps.result != null || lastScan != null) apps.count()
        }
    }

    private fun save() {
        val file = lastScan ?: return
        val state = SavedState(scan ?: return, comparison, cleaning.result, apps.result)
        if (saved?.sameAs(state) == true) return
        saved = state
        val previous = saving
        saving = scope.launch {
            previous?.join()
            // Lukt bewaren niet, bijvoorbeeld op een volle schijf, dan scant de app de volgende keer gewoon opnieuw.
            withContext(Dispatchers.IO) { runCatching { file.save(state) } }
        }
    }

    suspend fun refreshSpace() {
        val folder = settings.folders[Folder.Mac] ?: "/"
        space = withContext(Dispatchers.IO) { diskSpace(folder) }
    }

    /** Wat er in de prullenmand ligt en dus nog niet vrij is. Null als dat onbekend is. */
    var trashBytes by mutableStateOf<Long?>(null)
        private set
    private var measuringTrash = false

    /** Alle cijfers over ruimte, bijvoorbeeld als je terugkomt uit Finder waar je de prullenmand leegde. */
    suspend fun refreshAllSpace() {
        refreshSpace()
        cleaning.readRemovals()
        settings.folders[Folder.Nas]?.let { nasLink.refresh(it) }
        if (measuringTrash) return
        measuringTrash = true
        try {
            trashBytes = runInterruptible(Dispatchers.IO) { MacSpace.trashBytes(home) }
        } finally {
            measuringTrash = false
        }
    }

    fun chooseFolder(folder: Folder, path: String) {
        if (isBusy) return
        if (folder != Folder.Mac) {
            NasShares.syncProblem(Path(path), home)?.let {
                tasks.message = it
                return
            }
        }
        settings.saveFolder(folder, path)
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
                tasks.message = failure.explanation
            }
        }
    }

    fun changeFilter(value: ArchiveFilter) {
        settings.saveFilter(value)
        regroup()
    }

    fun setPinned(path: String, pinned: Boolean) {
        settings.savePinned(path, pinned)
        regroup()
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
            scan?.counted.orEmpty().filter { it.path in selection }.sortedByDescending { it.allocated }
        }
    }

    fun selectedFiles(): List<FileEntry> = chosenFiles

    /** Zet gekozen bestanden in de wachtrij. Alleen wat volgens de regels weg mag, gaat mee. */
    fun prepareArchive(paths: Collection<String>) {
        val allowed = selectable(paths)
        archive.prepare(scan?.files.orEmpty().filter { it.path in allowed })
    }

    private fun selectable(paths: Collection<String>): Set<String> {
        if (paths.isEmpty()) return emptySet()
        val wanted = paths.toSet()
        val current = rules
        return scan?.counted.orEmpty().filter { it.path in wanted && current.selectionBlocker(it) == null }.mapTo(
            HashSet(),
        ) { it.path }
    }

    fun startScan() = tasks.start(msg("scan.progress")) {
        val root = settings.folders[Folder.Mac] ?: throw CheckFailed(msg("scan.need_mac"))
        if (!withContext(Dispatchers.IO) { Files.isDirectory(Path(root)) }) {
            throw CheckFailed(msg("scan.mac_unreachable"))
        }
        val result = scanner.scan(Path(root)) { count -> tasks.report(msg("scan.files_read", count)) }
        // De kaart is er al terwijl de NAS gelezen en alles vergeleken wordt.
        showNew(root, result)
        val nasResult = settings.folders[Folder.Nas]?.let { scanNas(it) }
        show(
            result,
            comparer(store).compare(
                result,
                nasResult,
                rules,
                onExact = { exact -> withContext(scope.coroutineContext.minusKey(Job)) { show(result, exact) } },
                onProgress = tasks::report,
            ),
        )
        if (nasResult == null && settings.folders[Folder.Nas] != null) tasks.message = msg("scan.nas_unreachable")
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
                            tasks.report(msg("scan.nas_files_read", files))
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
        growth.measure(result, apps.result)
        show(result, Comparison())
        advisor.clear()
        duplicates.clear()
    }

    /** De kaart hoort bij het opruimen. Vergelijken duurt langer en begint pas als de gebruiker dat wil. */
    private suspend fun showMap() {
        val root = settings.folders[Folder.Mac]
        if (scan == null && root != null && withContext(Dispatchers.IO) { Files.isDirectory(Path(root)) }) {
            showNew(root, scanner.scan(Path(root)) { count -> tasks.report(msg("scan.map_files_read", count)) })
        }
    }

    private suspend fun addApps(counted: AppsResult) {
        val current = scan?.takeIf { growth.near(counted, it) } ?: return
        growth.addApps(current.root, counted)
        growth.compare(current, counted)
    }

    private fun markShared(file: FileEntry) {
        comparison = comparison.copy(
            duplicates = comparison.duplicates.map { group ->
                if (file in group.files) group.copy(ownBytes = group.ownBytes + (file.path to 0L)) else group
            },
        )
    }

    private fun show(result: ScanResult, compared: Comparison) {
        scan = result
        comparison = compared
        regroup()
        growth.compare(result, apps.result)
    }

    /** Voor het afsluiten: stopt waar de app mee bezig is en wacht tot het laatste onderdeel netjes klaar is. */
    fun stop(whenDone: () -> Unit) {
        refreshing?.cancel()
        apps.counting?.cancel()
        val once = java.util.concurrent.atomic.AtomicBoolean()
        fun finish() {
            if (once.compareAndSet(false, true)) whenDone()
        }
        fun done() {
            saving?.takeIf { it.isActive }?.invokeOnCompletion { finish() } ?: finish()
        }
        val running = tasks.job?.takeIf { it.isActive } ?: return done()
        running.invokeOnCompletion { done() }
        running.cancel()
        // Een NAS die niet meer antwoordt, mag het afsluiten niet eindeloos tegenhouden. De bron staat dan nog op de
        // Mac.
        scope.launch {
            kotlinx.coroutines.delay(10_000)
            finish()
        }
    }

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
        duplicates.prune()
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
                    LastUse.of(it.path)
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
        duplicates.clear()
        growth.compare(null, null)
        advisor.clear()
        freedSinceLastScan = null
    }
}
