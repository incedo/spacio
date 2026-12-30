package com.incedo.spacio.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RingsTest {
    private fun file(path: String, size: Long) = FileEntry(path, size, size, 0, path)

    @Test
    fun ringenVullenDeCirkelEnBlijvenBinnenHunMap() {
        val files = listOf(file("/m/a/groot", 500), file("/m/a/b/diep", 250), file("/m/los", 245)) + List(5) {
            file(
                "/m/snipper$it",
                1,
            )
        }
        val root = FileTree.build(
            ScanResult("/m", files, finishedAtMillis = 0, freeBytes = 0),
            Comparison(),
            Rules(emptySet(), ArchiveFilter(), 0),
        )
        val arcs = rings(root)
        val inner = arcs.filter { it.level == 0 }
        assertTrue(abs(inner.sumOf { it.sweep } - 360) < 1e-6)
        assertEquals(5L, inner.single { it.node == null }.bytes)
        val a = inner.single { it.node?.name == "a" }
        for (arc in arcs.filter { it.level > 0 }) {
            assertTrue(
                arc.start >= a.start - 1e-6 && arc.start + arc.sweep <= a.start + a.sweep + 1e-6,
            )
        }
        assertEquals("diep", arcs.single { it.level == 2 }.node?.name)
        assertEquals(
            emptyList(),
            rings(
                FileTree.build(
                    ScanResult("/m", emptyList(), finishedAtMillis = 0, freeBytes = 0),
                    Comparison(),
                    Rules(emptySet(), ArchiveFilter(), 0),
                ),
            ),
        )
    }
}
