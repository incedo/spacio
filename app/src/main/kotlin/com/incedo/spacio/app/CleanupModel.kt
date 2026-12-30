package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.CleanItem
import com.incedo.spacio.core.Cleaner
import com.incedo.spacio.core.CleanupResult
import com.incedo.spacio.core.FileEntry
import com.incedo.spacio.core.Removal
import com.incedo.spacio.core.Safety
import com.incedo.spacio.core.joined
import com.incedo.spacio.core.msg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Wat er opnieuw te maken of te downloaden is, en wat de app daarvan in de prullenmand legde. */
class CleanupModel(
    private val scope: CoroutineScope,
    private val tasks: Tasks,
    private val settings: Settings,
    private val cleaner: Cleaner,
    private val now: () -> Long,
    private val onFound: suspend () -> Unit,
) {
    /** Wat er tijdens het zoeken al gevonden is, zodat het scherm meeleeft. Null als er niet gezocht wordt. */
    var searching by mutableStateOf<List<CleanItem>?>(null)
        internal set

    /** Wat er opnieuw te maken of te downloaden is. Null zolang er niet gezocht is. */
    var result by mutableStateOf<CleanupResult?>(null)
        private set

    var choice by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Wat de app opruimde en nog in de prullenmand ligt. */
    var removals by mutableStateOf<List<Removal>>(emptyList())
        private set

    private val readingRemovals = Mutex()

    /** Leest om de beurt, zodat een ouder antwoord nooit een nieuwer overschrijft. */
    suspend fun readRemovals() = readingRemovals.withLock { removals = cleaner.removals() }

    /** Het getoonde opruimlijstje komt van een vorige keer en is nog niet nagekeken. */
    private var isOld = false

    /** Toont een lijstje van een vorige keer. Dat wordt nagekeken voordat er iets weggaat. */
    internal fun show(old: CleanupResult?) {
        result = old
        isOld = old != null
    }

    /** Kijkt opnieuw, maar alleen als er al een lijstje te zien is. */
    internal suspend fun refresh() {
        if (result != null) take(cleaner.find())
    }

    /** Verplaatst één los bestand dat de gebruiker aanwees. */
    internal suspend fun trashFile(file: FileEntry) = cleaner.trashFile(file, settings.rules)

    internal fun take(found: CleanupResult) {
        // Een vinkje bij iets wat eerst zo weg kon en nu net gebruikt is, vervalt. Dat vraagt om opnieuw kijken.
        val lapsed = result?.easy.orEmpty().mapTo(HashSet()) { it.id } - found.easy.mapTo(HashSet()) { it.id }
        result = found
        isOld = false
        choice = choice.intersect(found.items.mapTo(HashSet()) { it.id }) - lapsed
    }

    fun find() = tasks.start(msg("clean.searching")) {
        searching = emptyList()
        val found = try {
            cleaner.find(onFound = { item -> scope.launch { searching = searching?.plus(item) } }) { tasks.report(it) }
        } finally {
            searching = null
        }
        take(found)
        readRemovals()
        onFound()
    }

    fun choose(ids: Collection<String>, chosen: Boolean) {
        val allowed = result?.items.orEmpty().filter { it.id in ids && it.safety != Safety.Tool }.map { it.id }
        choice = if (chosen) choice + allowed else choice - allowed.toSet()
    }

    fun chosen(): List<CleanItem> = result?.items.orEmpty().filter { it.id in choice }

    /** Verplaatst precies de getoonde [items] naar de prullenmand. Eén mislukking houdt de rest niet tegen. */
    fun trash(chosen: List<CleanItem>) = tasks.start(msg("to_trash_label")) {
        // Ook als het lijstje net op de achtergrond is ververst, gaat het om wat de gebruiker zag.
        val shown = result?.items.orEmpty().toSet()
        val items = if (isOld || chosen.any { it !in shown }) stillTrue(chosen) else chosen
        // Eerst wat in een project zit en dan het project zelf. Terugzetten gaat andersom.
        val problems = tasks.each(items.sortedByDescending { it.path.length }) { item ->
            tasks.report(msg("to_trash", item.title))
            cleaner.trash(item, settings.pins)
            result = result?.let { it.copy(items = it.items - item) }
            choice = choice - item.id
        }
        val changed = chosen.size - items.size
        tasks.message = listOfNotNull(problems, msg("clean.changed_items", changed).takeIf { changed > 0 }).let(
            ::joined,
        )
    }

    /** Kijkt een lijstje van een vorige keer eerst na. Alleen wat nog precies zo beoordeeld wordt, mag weg. */
    private suspend fun stillTrue(chosen: List<CleanItem>): List<CleanItem> {
        tasks.report(msg("clean.rechecking"))
        val fresh = cleaner.find()
        val byId = fresh.items.associateBy { it.id }
        val easyNow = fresh.easy.mapTo(HashSet()) { it.id }
        take(fresh)
        return chosen.mapNotNull { old ->
            byId[old.id]?.takeIf {
                it.safety == old.safety && it.caution == old.caution && it.what == old.what &&
                    (old.safety != Safety.Safe || old.usedRecently(now()) || old.id in easyNow)
            }
        }
    }

    fun undo(items: List<Removal>) = tasks.start(msg("undo.progress")) {
        val problems = tasks.each(items.sortedBy { it.path.length }) { cleaner.undo(it) }
        take(cleaner.find { tasks.report(it) })
        readRemovals()
        tasks.message = problems ?: msg("undo.done")
    }
}
