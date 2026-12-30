package com.incedo.spacio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val GB = 1_000_000_000L
private const val NOW = 1_000 * DAY_MILLIS

class RulesTest {
    private fun file(
        path: String,
        size: Long = GB,
        ageDays: Long = 400,
        protection: Protection? = null,
        active: Boolean = false,
    ) = FileEntry(path, size, size, NOW - ageDays * DAY_MILLIS, path, protection = protection, inActiveProject = active)

    private fun rules(vararg pins: String) = Rules(pins.toSet(), ArchiveFilter(), NOW)
    private fun scan(vararg files: FileEntry) = ScanResult("/m", files.toList(), finishedAtMillis = NOW, freeBytes = 0)

    @Test
    fun startfilterGebruiktGrootteEnOuderdom() {
        assertNull(rules().archiveBlocker(file("/m/a.mov", ageDays = 180)))
        assertTrue(rules().archiveBlocker(file("/m/a.mov", size = GB - 1)) != null)
        assertTrue(rules().archiveBlocker(file("/m/a.mov", ageDays = 179)) != null)
    }

    @Test
    fun vastgezetBeschermdEnActiefWordenOvergeslagen() {
        assertTrue(rules("/m/film").archiveBlocker(file("/m/film/a.mov")) != null)
        assertNull(rules("/m/film").archiveBlocker(file("/m/filmpje/a.mov")))
        assertTrue(rules().archiveBlocker(file("/m/a.mov", protection = Protection.Synced)) != null)
        assertTrue(rules().archiveBlocker(file("/m/a.mov", active = true)) != null)
    }

    @Test
    fun projectversieIsHetVoorstelBovenDownloads() {
        val download = file("/m/Downloads/a.mov")
        val project = file("/m/Projecten/film/bron/a.mov", active = true)
        assertEquals(project, rules().suggestKeep(listOf(download, project)).first)
    }

    @Test
    fun groepenOverlappenNietEnKaartTeltAllesEenKeer() {
        val keep = file("/m/Projecten/film/a.mov", active = true)
        val extra = file("/m/Downloads/a.mov")
        val old = file("/m/Exports/oud.mov", size = 2 * GB)
        val scan = scan(keep, extra, old, file("/m/Projecten/film/b.txt", size = 5))
        val comparison = Comparison(duplicates = listOf(DuplicateGroup("h", listOf(keep, extra), keep, plain(""))))
        val groups = rules().classify(scan, comparison)
        assertEquals(Group.Duplicate, groups[extra.path])
        assertEquals(Group.Nas, groups[old.path])
        assertEquals(Group.Keep, groups[keep.path])
        assertEquals(
            listOf(old.path to PlanAction.CopyFirst, extra.path to PlanAction.Duplicate),
            Plan.candidates(scan, comparison, groups).map { it.file.path to it.action },
        )
    }

    @Test
    fun boomTeltAllesEenKeerEnKentDeKeuzes() {
        val a = file("/m/Films/a.mov", size = 3 * GB)
        val b = file("/m/Films/reis/b.mov", size = 2 * GB, ageDays = 10)
        val photo = file("/m/Foto.photoslibrary/x/1.jpg", protection = Protection.ManagedLibrary)
        val scan = scan(a, b, photo)
        val comparison = Comparison(nasChecked = true, nasCopies = mapOf(a.path to "/nas/a.mov"))
        val tree = FileTree.build(scan, comparison, rules())
        assertEquals(scan.totalAllocated, tree.bytes)
        assertEquals(listOf("Films", "Foto.photoslibrary"), tree.children.map { it.name })
        assertEquals(listOf(a, b), tree.children[0].selectableFiles().sortedBy { it.path })
        assertFalse(tree.children[1].selectable)
        assertEquals(msg("sentence", Protection.ManagedLibrary.label), tree.children[1].lockedReason)
        assertEquals(listOf("b.mov"), tree.find("/m/Films/reis")!!.children.map { it.name })
        fun visible(filter: ViewFilter) = FileTree.build(scan, comparison, rules(), filter).selectableFiles().map {
            it.name
        }
        assertEquals(listOf("a.mov"), visible(ViewFilter(nas = NasStatus.Copy)))
        assertEquals(listOf("b.mov"), visible(ViewFilter(query = "REIS")))
        assertEquals(listOf("a.mov"), visible(ViewFilter(minAgeDays = 180)))
    }

    @Test
    fun tegelsVullenHetVlakNaarVerhouding() {
        val weights = listOf(48.0, 32.0, 24.0, 16.0, 8.0, 0.5)
        val areas = treemap(weights, 800.0, 500.0)
        areas.forEachIndexed { i, area ->
            assertTrue(
                kotlin.math.abs(area.width * area.height - weights[i] / weights.sum()) < 1e-9,
            )
        }
        assertTrue(
            areas.all { it.x >= -1e-9 && it.y >= -1e-9 && it.x + it.width < 1 + 1e-9 && it.y + it.height < 1 + 1e-9 },
        )
        assertTrue(treemap(emptyList(), 1.0, 1.0).isEmpty())
    }

    @Test
    fun doelStoptZodraHetGenoegIs() {
        val items = listOf(16, 12, 8, 4).map { PlanItem(file("/m/$it", size = it * GB), PlanAction.OnNas) }
        assertEquals(1, Plan.needed(items, 16 * GB))
        assertEquals(3, Plan.needed(items, 30 * GB))
        assertEquals(4, Plan.needed(items, 99 * GB))
        assertEquals(0, Plan.needed(items, 0))
    }

    @Test
    fun macNaastNasKentVierUitkomsten() {
        val same = file("/m/x/gelijk.mov")
        val other = file("/m/x/anders.mov")
        val only = file("/m/x/alleen.mov")
        val nas = listOf("gelijk.mov", "anders.mov", "oud.mov").map { file("/n/x/$it") } + file("/n/elders/z.mov")
        val comparison = Comparison(
            nasCopies = mapOf(same.path to "/n/x/gelijk.mov"),
            nasChecked = true,
            nasFiles = nas,
        )
        val rows = SideBySide.rows(listOf(same, other, only), scan(same, other, only), comparison, "/n")
        assertEquals(
            mapOf(
                "gelijk.mov" to SideState.Identical,
                "anders.mov" to SideState.Different,
                "alleen.mov" to SideState.OnlyMac,
                "oud.mov" to SideState.OnlyNas,
            ),
            rows.associate { (it.mac ?: it.nas)!!.name to it.state },
        )
    }

    @Test
    fun beschermdePaden() {
        val home = "/Users/x"
        assertEquals(
            Protection.ManagedLibrary,
            PathProtection.of("$home/Pictures/Foto.photoslibrary/originals/1.jpg", home),
        )
        assertEquals(Protection.Synced, PathProtection.of("$home/Library/CloudStorage/Dropbox/a.mov", home))
        assertEquals(Protection.System, PathProtection.of("$home/Library/Caches/a", home))
        assertEquals(Protection.ProjectInternals, PathProtection.of("$home/app/node_modules/x/a.js", home))
        assertNull(PathProtection.of("$home/Downloads/a.dmg", home))
    }

    @Test
    fun modelZietGeenNamenEnKanRegelsNietOmzeilen() {
        val scan = scan(file("/m/geheim.mov"), file("/m/nieuw.mov", ageDays = 1))
        var n = 0
        val sheet = Advisor.collectFacts(scan, Comparison(nasChecked = true), rules(), FileKind.Video, { "c${n++}" })
        assertFalse(sheet.facts.toString().contains("geheim"))
        val old = sheet.facts.single { it.eligible }.code
        val new = sheet.facts.single { !it.eligible }.code
        val answer = ModelAnswer(
            plain(""),
            listOf(
                Suggestion("onbekend", Proposal.Keep, plain(""), false),
                Suggestion(new, Proposal.CopyFirst, plain(""), false),
                Suggestion(old, Proposal.ArchiveNow, plain(""), false),
                Suggestion(old, Proposal.CopyFirst, plain(""), false),
            ),
        )
        val advice = Advisor.validate(plain("test"), answer, sheet.facts)
        assertEquals(listOf(Suggestion(old, Proposal.CopyFirst, plain(""), false)), advice.suggestions)
        assertEquals(3, advice.rejected)
        assertNull(sheet.pathOf("onbekend"))
    }

    @Test
    fun vraagWordtGelezen() {
        val question = "Ik wil 30 GB vrijmaken. Welke video’s kunnen naar de NAS?"
        assertEquals(30 * GB, Advisor.askedBytes(question))
        assertEquals(FileKind.Video, Advisor.askedKind(question, Translations.of("nl")::words))
        assertNull(Advisor.askedBytes("Wat kan weg?"))
    }

    @Test
    fun grootteInGewoneTaal() {
        fun formatBytes(bytes: Long) = Translations.of("nl").bytes(bytes)
        assertEquals("512 bytes", formatBytes(512))
        assertEquals("1,5 GB", formatBytes(1_500_000_000))
        assertEquals("60 GB", formatBytes(60 * GB))
        assertEquals("1 MB", formatBytes(999_990))
        assertEquals("1.5 GB", Translations.of("en").bytes(1_500_000_000))
    }
}
