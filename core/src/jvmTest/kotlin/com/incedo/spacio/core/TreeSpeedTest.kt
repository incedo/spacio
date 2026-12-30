package com.incedo.spacio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.measureTime

class TreeSpeedTest {
    /** Een schijf met veel bestanden. De grens is ruim, het gaat om een orde van grootte. */
    @Test
    fun eenVolleSchijfIsSnelGetekend() {
        val files = List(400_000) { i ->
            FileEntry(
                "/u/m${i % 40}/p${i % 900}/src/d${i % 7000}/lang-bestand-$i.bin",
                5_000,
                5_000L + i % 100,
                0,
                "$i",
            )
        }
        val scan = ScanResult("/u", files, finishedAtMillis = 0, freeBytes = 0)
        val rules = Rules(setOf("/u/m3"), ArchiveFilter(), 0)
        lateinit var root: Node
        val build = (1..3).map { measureTime { root = FileTree.build(scan, Comparison(), rules) } }.min()
        assertEquals(scan.totalAllocated, root.bytes)
        assertEquals(400_000, root.fileCount)
        val chosen = files.take(200_000).filter { !it.path.startsWith("/u/m3/") }.mapTo(HashSet()) { it.path }
        val count = measureTime { assertEquals(chosen.size, root.chosenCount(chosen)) }
        val again = measureTime { repeat(1000) { for (child in root.children) child.chosenCount(chosen) } }
        assertSame(root.children[0], root.find(root.children[0].path))
        assertEquals(files[17].path, root.find(files[17].path)!!.path)
        assertNull(root.find("/u/m1" + "x"))
        assertNull(root.find("/elders"))
        assertEquals(root.children.sumOf { it.selectableFiles().size }, root.selectableCount)
        println("boom $build, tellen $count, opnieuw tellen $again")
        assertTrue(build.inWholeMilliseconds < 5_000 && again.inWholeMilliseconds < 1_000)
    }
}
