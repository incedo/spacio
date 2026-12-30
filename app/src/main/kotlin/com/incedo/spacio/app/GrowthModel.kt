package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.AppsResult
import com.incedo.spacio.core.Growth
import com.incedo.spacio.core.ScanResult
import com.incedo.spacio.core.Sizes
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.sizes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Wat er op de schijf groeide of kromp sinds een eerdere meting. */
class GrowthModel(private val scope: CoroutineScope, private val store: Store) {
    /** Wat er sinds een eerdere meting veranderde. Null als er nog niets te vergelijken is. */
    var result by mutableStateOf<Growth?>(null)
        private set

    var isComparing by mutableStateOf(false)
        private set

    /** Eerdere metingen van deze map, nieuwste eerst. */
    var measuredAt by mutableStateOf<List<Long>>(emptyList())
        private set

    private var shown: Pair<ScanResult?, AppsResult?> = null to null
    private var compareWith: Long? = null

    private var comparing: Job? = null

    internal fun near(counted: AppsResult, scan: ScanResult) = abs(counted.atMillis - scan.finishedAtMillis) < DAY / 4

    internal suspend fun measure(result: ScanResult, apps: AppsResult?) = withContext(Dispatchers.IO) {
        store.saveSizes(result.root, Sizes.of(result, apps?.takeIf { near(it, result) }))
    }

    /**
     * Rekent uit wat er veranderde sinds [compareWith]. Zonder keuze is dat de laatste meting van minstens een dag
     * eerder.
     */
    internal fun compare(current: ScanResult?, counted: AppsResult?) {
        shown = current to counted
        comparing?.cancel()
        if (current == null) {
            compareWith = null
            result = null
            measuredAt = emptyList()
            isComparing = false
            return
        }
        comparing = scope.launch {
            val (moments, change) = withContext(Dispatchers.IO) {
                val moments = store.measuredAt(current.root).filter { it < current.finishedAtMillis }
                val at =
                    compareWith?.takeIf { it in moments } ?: moments.find { current.finishedAtMillis - it > DAY }
                        ?: moments.lastOrNull()
                moments to at?.let { store.sizes(current.root, it) }?.let {
                    Growth.between(it, Sizes.of(current, counted))
                }
            }
            measuredAt = moments
            result = change
            isComparing = false
        }
        isComparing = true
    }

    fun since(at: Long) {
        compareWith = at
        compare(shown.first, shown.second)
    }

    /** Of er al een hele tijd geen meting van deze map meer is. */
    internal suspend fun isDue(root: String, atMillis: Long): Boolean = withContext(Dispatchers.IO) {
        store.measuredAt(root).firstOrNull()?.let { atMillis - it > DAY } ?: true
    }

    /** De apps zijn later geteld dan de scan, maar horen bij dezelfde meting. */
    internal suspend fun addApps(root: String, counted: AppsResult): Unit = withContext(Dispatchers.IO) {
        val at = store.measuredAt(root).firstOrNull()?.takeIf { abs(counted.atMillis - it) < DAY / 4 }
        val sizes = at?.let { store.sizes(root, it) }?.takeIf { !it.onlyTop && it.apps.isEmpty() }
        if (sizes != null) store.saveSizes(root, sizes.copy(apps = counted.sizes()))
    }

    private companion object {
        const val DAY = 20 * 60 * 60_000L
    }
}
