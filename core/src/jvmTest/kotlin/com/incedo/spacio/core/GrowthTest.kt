package com.incedo.spacio.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GrowthTest {
    private val mb = 1_000_000L
    private fun entry(path: String, megabytes: Long, protection: Protection? = null) = FileEntry(
        "/u/$path",
        megabytes * mb,
        megabytes * mb,
        0,
        path,
        protection = protection,
    )
    private fun scan(at: Long, free: Long, vararg files: FileEntry) = ScanResult(
        "/u",
        files.toList(),
        finishedAtMillis = at,
        freeBytes = free * mb,
    )

    @Test
    fun groeiKomtUitDeDiepsteMap() {
        val before = scan(
            1,
            1000,
            entry("werk/app/a.bin", 50),
            entry("Movies/x.mov", 200),
            entry("Downloads/oud.zip", 80),
        )
        val now = scan(
            2,
            700,
            entry("werk/app/a.bin", 50),
            entry("werk/app/build/kaart/b.bin", 120),
            entry("Movies/x.mov", 200),
            entry("los.pdf", 30),
        )
        val growth = Growth.between(Sizes.of(before), Sizes.of(now))
        assertEquals(
            listOf("werk/app/build/kaart" to 120 * mb, "Downloads" to -80 * mb, "" to 30 * mb),
            growth.folders.map { it.key to it.bytes },
        )
        assertTrue(growth.folders.last().rest)
        assertEquals(growth.bytes, growth.folders.sumOf { it.bytes }, "Alles telt precies één keer")
        // Er ging 300 MB van de schijf af, waarvan 70 MB in deze map.
        assertEquals(230 * mb, growth.elsewhere)
        assertEquals(
            mapOf("Other" to 120 * mb, "Archive" to -80 * mb, "Document" to 30 * mb),
            growth.sorts.associate { it.key to it.bytes },
        )
        assertNull(growth.apps)
    }

    @Test
    fun veelKleineBeetjesWordenEenMap() {
        val before = (1..20).associate { "foto/dag$it" to 100 * mb } + mapOf("foto" to 2000 * mb, "" to 2000 * mb)
        val now = (1..20).associate { "foto/dag$it" to 110 * mb } + mapOf("foto" to 2200 * mb, "" to 2200 * mb)
        assertEquals(listOf(Change("foto", 2000 * mb, 2200 * mb)), Growth.causes(before, now))
        // Een map die net boven de ondergrens uitkomt, is niet ineens uit het niets gegroeid.
        assertEquals(
            emptyList(),
            Growth.causes(
                mapOf("" to 100 * mb, "a" to 100 * mb),
                mapOf("" to 100 * mb, "a" to 100 * mb, "a/b" to 6 * mb),
            ),
        )
        // Groei en krimp naast elkaar vallen niet tegen elkaar weg.
        val swap = Growth.causes(
            mapOf("" to 90 * mb, "a" to 90 * mb, "a/oud" to 90 * mb),
            mapOf("" to 90 * mb, "a" to 90 * mb, "a/nieuw" to 90 * mb),
        )
        assertEquals(setOf("a/oud" to -90 * mb, "a/nieuw" to 90 * mb), swap.map { it.key to it.bytes }.toSet())
    }

    @Test
    fun metingenBlijvenBewaardEnDunnenUit() {
        val folder = Files.createTempDirectory("spacio-groei")
        Store(folder.resolve("index.sqlite")).use { store ->
            val day = 86_400_000L
            val start = 20_000 * day
            val full = Sizes(
                start,
                mapOf("" to 10L, "map met\ttab" to 5L),
                mapOf(Sort.Video to 3L),
                mapOf("/Applications/A.app" to 2L),
                99,
            )
            store.saveSizes("/u", full)
            assertEquals(full, store.sizes("/u", start))
            for (day0 in 0..9) {
                for (hour in listOf(1, 5, 9)) {
                    store.saveSizes("/u", full.copy(atMillis = start + day0 * day + hour * 3_600_000L))
                }
            }
            val kept = store.measuredAt("/u")
            assertEquals(kept.sortedDescending(), kept)
            assertEquals(3, kept.count { it / day == 20_009L }, "Van vandaag blijft alles")
            assertEquals(1, kept.count { it / day == 20_003L }, "Van eerdere dagen alleen de laatste")
            assertEquals(emptyList(), store.measuredAt("/anders"))
        }
        folder.deleteTree()
    }

    @Test
    fun vrijeRuimteEnPrullenmand() {
        val home = Files.createTempDirectory("spacio-ruimte").toRealPath()
        val space = MacSpace.of(home.slashed())
        assertTrue(space.total > 0 && space.free in 1..space.total && space.purgeable in 0..space.free)
        println(
            "vrij volgens Finder ${Translations.of("nl").bytes(space.free)}, waarvan wisbaar ${Translations.of("nl").bytes(
                space.purgeable,
            )}",
        )
        // Windows telt de Prullenbak zelf, en die is niet na te maken. Zie WindowsTest.
        if (Os.current == Os.Windows) return home.deleteTree()
        assertEquals(0, MacSpace.trashBytes(home.slashed()))
        Files.write(
            Files.createDirectories(
                home.resolve(if (Os.current == Os.Mac) ".Trash/map" else ".local/share/Trash/files/map"),
            ).resolve("x"),
            ByteArray(100_000),
        )
        assertTrue(MacSpace.trashBytes(home.slashed())!! >= 100_000)
        home.deleteTree()
    }
}
