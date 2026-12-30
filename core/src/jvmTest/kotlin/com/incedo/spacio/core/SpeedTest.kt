package com.incedo.spacio.core

import kotlinx.coroutines.runBlocking
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.time.measureTimedValue

/** Meet de scansnelheid op de map in SPACIO_SPEED. Zonder die variabele doet deze test niets. */
class SpeedTest {
    /** Bouwt de boom van een schijf met een miljoen losse bestanden en een half miljoen mappen met kleine bestanden. */
    @Test
    fun meetBoom() {
        if (System.getenv("SPACIO_SPEED") == null) return
        val files = List(1_000_000) {
            FileEntry(
                "/h/m${it % 40}/d${it % 5000}/s${it % 50000}/bestand$it.bin",
                1000L + it,
                4096L + it,
                0,
                "$it",
            )
        }
        val small = (0 until 500_000).associate { "/h/m${it % 40}/klein/k$it" to SmallFiles(9000, 7) }
        val scan = ScanResult(root = "/h", files = files, small = small, finishedAtMillis = 0, freeBytes = 0)
        repeat(3) {
            val (node, time) = measureTimedValue {
                FileTree.build(
                    scan,
                    Comparison(),
                    Rules(emptySet(), ArchiveFilter(), 0),
                )
            }
            val (count, choose) = measureTimedValue { node.selectableFiles().size }
            println("Boom met ${node.fileCount} bestanden in $time, $count kiesbaar in $choose")
        }
    }

    @Test
    fun meetOpruimen() {
        val folder = System.getenv("SPACIO_SPEED") ?: return
        val store = Store(kotlin.io.path.createTempDirectory("spacio-speed").resolve("index.sqlite"))
        repeat(2) {
            val (result, time) = measureTimedValue {
                runBlocking { Cleaner(store, Path(folder)).find(minimumBytes = 0) }
            }
            println(
                "${result.items.size} onderdelen met ${result.items.sumOf { it.fileCount.toLong() }} bestanden in $time",
            )
        }
        store.close()
    }

    @Test
    fun meetScan() {
        val folder = System.getenv("SPACIO_SPEED") ?: return
        repeat(3) {
            val (result, time) = measureTimedValue {
                runBlocking {
                    Scanner(smallFileBytes = Scanner.SMALL_FILE_BYTES).scan(
                        Path(folder),
                    )
                }
            }
            println(
                "${result.fileCount} bestanden in $time, ${(result.fileCount / time.inWholeMilliseconds.coerceAtLeast(1)) * 1000} per seconde",
            )
        }
    }

    /** Zoekt twee keer naar dubbele bestanden: eerst zonder en dan met bewaarde index. */
    @Test
    fun meetVergelijken() {
        val folder = System.getenv("SPACIO_SPEED") ?: return
        val scan = runBlocking { Scanner(smallFileBytes = Scanner.SMALL_FILE_BYTES).scan(Path(folder)) }
        val file = kotlin.io.path.createTempDirectory("spacio-speed").resolve("index.sqlite")
        repeat(2) { round ->
            Store(file).use { store ->
                val rules = Rules(emptySet(), ArchiveFilter(), 0)
                val (result, time) = measureTimedValue { runBlocking { Comparer(store).compare(scan, null, rules) } }
                println(
                    "Vergelijken ronde ${round + 1}: ${scan.counted.size} bestanden, ${result.duplicates.size} groepen in $time",
                )
            }
        }
    }
}
