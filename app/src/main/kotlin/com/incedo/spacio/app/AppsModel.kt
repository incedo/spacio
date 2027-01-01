package com.incedo.spacio.app

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.AppFinder
import com.incedo.spacio.core.AppLimits
import com.incedo.spacio.core.AppsResult
import com.incedo.spacio.core.Freezer
import com.incedo.spacio.core.FrozenApp
import com.incedo.spacio.core.FrozenState
import com.incedo.spacio.core.InstalledApp
import com.incedo.spacio.core.Limit
import com.incedo.spacio.core.Message
import com.incedo.spacio.core.Places
import com.incedo.spacio.core.Removal
import com.incedo.spacio.core.joined
import com.incedo.spacio.core.msg
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.file.Path
import kotlin.io.path.Path

/** De apps op deze Mac: wat ze innemen, wat ermee kan, en welke als pakket op de NAS staan. */
class AppsModel(
    private val scope: CoroutineScope,
    private val tasks: Tasks,
    private val settings: Settings,
    private val home: String,
    private val finder: AppFinder,
    private val freezer: Freezer,
    private val removals: () -> List<Removal>,
    private val onCounted: suspend (AppsResult) -> Unit,
    private val onFinished: () -> Unit,
    /** Op Windows en Linux kan de app nog geen apps tellen. */
    val isSupported: Boolean,
) {
    /** Wat elke app inneemt, met wat er in Bibliotheek bij hoort. Null zolang er niet geteld is. */
    var result by mutableStateOf<AppsResult?>(null)
        private set

    var isCounting by mutableStateOf(false)
        private set

    var progress by mutableStateOf<Message?>(null)
        private set

    internal var counting: Job? = null
        private set

    /** Apps die als pakket op de NAS staan. */
    var frozen by mutableStateOf(freezer.all())
        private set

    /** Per pad wat er met een app kan. Een app die ontbreekt is nog niet nagekeken. */
    var limits by mutableStateOf<Map<String, AppLimits>>(emptyMap())
        private set

    private var checkingLimits: Job? = null

    private var countAgain = false

    /** Toont een telling van een vorige keer, zolang er nog geen nieuwe is. */
    internal fun show(old: AppsResult?) {
        if (result == null) result = old
        checkLimits()
    }

    /**
     * Kijkt per app na wat ermee kan. Dat gebeurt meteen bij het tonen van de lijst, ook bij een bewaarde lijst, want
     * de schijf bijwerken kan minuten duren. Mislukt het bij één app, dan merkt de rest daar niets van.
     */
    private fun checkLimits() {
        val listed = result?.apps ?: return
        checkingLimits?.cancel()
        checkingLimits = scope.launch {
            val few = Dispatchers.IO.limitedParallelism(8)
            limits = coroutineScope {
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
     * Verplaatst apps naar de prullenmand, elk met zijn cache als [withCache] dat zegt en met zijn gegevens als hij in
     * [withData] staat.
     * Eén mislukking houdt de rest niet tegen.
     */
    fun delete(chosen: List<InstalledApp>, withCache: Boolean, withData: Set<String>) =
        tasks.start(msg("to_trash_label")) {
            val done = ArrayList<InstalledApp>()
            val problems = tasks.each(chosen) { app ->
                tasks.report(msg("to_trash", app.name))
                freezer.delete(app, withCache, app.path in withData, settings.rules)
                done += app
                // Meteen uit de lijst. De nieuwe telling komt er op de achtergrond achteraan.
                result = result?.let { shown -> shown.copy(apps = shown.apps.filter { it.path != app.path }) }
            }
            val landed = if (done.isEmpty()) {
                null
            } else if (done.size == 1) {
                msg("task.in_trash_one", done[0].name)
            } else {
                msg("task.in_trash_many", done.size)
            }
            tasks.message = joined(listOfNotNull(landed, problems))
            count()
        }

    /**
     * Verwijderde apps die nog compleet uit de prullenmand terug kunnen, elk met alles wat tegelijk wegging. De app
     * zelf staat voorop.
     */
    val deleted: List<List<Removal>> by derivedStateOf {
        val parked = frozen.filter { it.state == FrozenState.Removed }.mapTo(HashSet()) { it.parts[0].path }
        removals().filter { it.path.endsWith(".app") && it.path !in parked }.map { app ->
            listOf(app) + removals().filter {
                it.atMillis == app.atMillis && it.title.plainText.orEmpty().startsWith("${app.title.plainText}: ")
            }.sortedBy { it.id }
        }
    }

    fun undelete(removed: List<Removal>) = tasks.start(msg("task.put_back", removed[0].title)) {
        freezer.undelete(removed)
        tasks.message = msg("task.back_in_place", removed[0].title)
        count()
    }

    /** Maakt een pakket op de NAS. De app en zijn gegevens blijven staan. */
    fun freeze(app: InstalledApp) = tasks.start(msg("task.park", app.name)) {
        val made = freezer.freeze(app, freezePlaces(), tasks::report)
        frozen = freezer.all()
        tasks.message = if (made.backupFolder == null) {
            msg("task.parked", app.name)
        } else {
            msg(
                "task.parked_twice",
                app.name,
            )
        }
    }

    fun addBackup(app: FrozenApp) = tasks.start(msg("task.second_copy", app.name)) {
        freezer.addBackup(app, freezePlaces(), tasks::report)
        frozen = freezer.all()
    }

    /** Pas na toestemming: haalt de app en zijn gegevens van de Mac, naar de prullenmand. */
    fun removeFrozen(app: FrozenApp) = tasks.start(msg("task.take_off", app.name)) {
        try {
            freezer.remove(app, freezePlaces(), settings.rules, tasks::report)
            tasks.message = msg("task.taken_off", app.name)
        } finally {
            frozen = freezer.all()
        }
        count()
    }

    fun restoreFrozen(app: FrozenApp) = tasks.start(msg("task.put_back", app.name)) {
        freezer.restore(app, tasks::report)
        frozen = freezer.all()
        tasks.message = msg("task.unparked", app.name)
        count()
    }

    /** Apps en Bibliotheek staan altijd op de schijf van de gebruiker, ook als er een andere map gescand is. */
    private fun freezePlaces() = Places(
        Path(home),
        settings.folders[Folder.Nas]?.let(::Path),
        settings.folders[Folder.Backup]?.let(::Path),
    )

    /** Telt op de achtergrond. Er verandert niets op de schijf en de rest van de app blijft te gebruiken. */
    fun count() {
        // Wat tijdens het tellen verandert, bijvoorbeeld een app die weggaat, staat anders na afloop weer in de lijst.
        if (!isSupported) return
        countAgain = isCounting
        if (isCounting) return
        isCounting = true
        counting = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                val counted = finder.find { text -> scope.launch { progress = text } }
                if (countAgain) return@launch
                result = counted
                checkLimits()
                onCounted(counted)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // De vorige telling blijft staan, met een knop om het nog eens te proberen.
            } finally {
                isCounting = false
                if (countAgain && isActive) count()
            }
            onFinished()
        }
    }
}
