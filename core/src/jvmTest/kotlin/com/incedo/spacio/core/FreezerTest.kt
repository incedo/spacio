package com.incedo.spacio.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.attribute.UserDefinedFileAttributeView
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Alles met een zelfgemaakte app in een tijdelijke map. */
class FreezerTest {
    private val base: Path = Files.createTempDirectory("spacio-vries").toRealPath()
    private val home = base.resolve("mac").createDirectories()

    /** Met scripts/test-volumes.sh is dit een exFAT-schijf, die net als sommige NAS-mappen niet alle kenmerken kent. */
    private val nas =
        System.getenv("SPACIO_TEST_VOLUMES")?.let { Path.of(it, "nas", base.name).createDirectories().toRealPath() }
            ?: base.resolve("nas").createDirectories()
    private val backup = base.resolve("backup").createDirectories()
    private val bin = base.resolve("trash").createDirectories()
    private val apps = home.resolve("Applications")
    private val store = Store(base.resolve("db/index.sqlite"))
    private var refuse: String? = null
    private val trash = Trash { path ->
        if (path.name == refuse) {
            null
        } else {
            Files.move(path, bin.resolve("${path.name}-${System.nanoTime()}"))
        }
    }
    private var running: List<String>? = emptyList()
    private var opened = emptyList<OpenFile>()
    private val facts = object : AppFacts {
        override fun lastOpened(apps: List<String>) = emptyMap<String, Long>()
        override fun team(app: String): String? = null
        override fun openPrograms() = running
        override fun registeredIds(): Set<String>? = null
    }
    private val places = Places(home, nas, backup)
    private val rules = Rules(emptySet(), ArchiveFilter(), System.currentTimeMillis())
    private val app = apps.resolve("Proefapp.app")
    private val data = home.resolve("Library/Application Support/Proefapp")

    @AfterTest
    fun clean() {
        store.close()
        nas.deleteTree()
        if (Os.current != Os.Mac) return base.deleteTree()
        ProcessBuilder("/usr/bin/chflags", "-R", "nouchg", base.toString()).start().waitFor()
        ProcessBuilder("/bin/chmod", "-R", "-N", base.toString()).start().waitFor()
        base.deleteTree()
    }

    private fun freezer(services: List<Path> = emptyList(), space: Long = Long.MAX_VALUE / 4) = Freezer(
        store,
        Archiver(
            store,
            trash,
            storageOf = { if (it.startsWith(nas)) "nas" else base.relativize(it).getName(0).toString() },
            home = home.toString(),
            shares = { emptyList() },
            openFiles = { emptyList() },
        ),
        home, trash, facts, listOf(apps), { opened }, { space }, serviceFolders = services,
    )

    private fun make(): InstalledApp {
        val program = app.resolve("Contents/MacOS/Proefapp").also { it.parent.createDirectories() }
        // Een programma van macOS zelf mag na een andere handtekening niet meer starten, dus dit is een eigen
        // programma.
        val code = base.resolve("proef.c").also { it.writeText("int main(void) { return 0; }") }
        assertEquals(0, ProcessBuilder("/usr/bin/clang", "-o", program.toString(), code.toString()).start().waitFor())
        app.resolve("Contents/Info.plist").writeText(
            """<?xml version="1.0"?><plist version="1.0"><dict><key>CFBundleIdentifier</key><string>nl.proef.app</string><key>CFBundleExecutable</key><string>Proefapp</string></dict></plist>""",
        )
        app.resolve("Contents/Resources/Cache").createDirectories().resolve("hoort-bij-de-app").writeText("ja")
        assertEquals(
            0,
            ProcessBuilder("/usr/bin/codesign", "--force", "--deep", "-s", "-", app.toString()).start().waitFor(),
        )
        assertEquals(0, ProcessBuilder(program.toString()).start().waitFor())
        data.resolve("Projecten").createDirectories()
        data.resolve("Projecten/werk één.txt").writeText("mijn werk")
        Files.setPosixFilePermissions(
            data.resolve("Projecten/werk één.txt"),
            PosixFilePermissions.fromString("rw-------"),
        )
        Files.getFileAttributeView(data.resolve("Projecten/werk één.txt"), UserDefinedFileAttributeView::class.java).write(
            "nl.label",
            java.nio.ByteBuffer.wrap("rood".toByteArray()),
        )
        Files.setLastModifiedTime(data.resolve("Projecten/werk één.txt"), FileTime.fromMillis(1_600_000_000_000))
        Files.createSymbolicLink(data.resolve("laatste"), Path.of("Projecten/werk één.txt"))
        data.resolve("leeg").createDirectories()
        data.resolve("Cache").createDirectories().resolve("tijdelijk").writeText("x".repeat(9000))
        data.resolve("CacheBelangrijk").createDirectories().resolve("geen-cache").writeText("houden")
        home.resolve("Library/Preferences").createDirectories().resolve("nl.proef.app.plist").writeText("instellingen")
        home.resolve("Library/Preferences/nl.ander.plist").writeText("niet van deze app")
        home.resolve("Library/Caches/nl.proef.app").createDirectories().resolve("x").writeText("x".repeat(9000))
        return runBlocking { AppFinder(home, listOf(apps), facts).find() }.apps.single()
    }

    @kotlin.test.BeforeTest
    fun alleenOpDeMac() = onlyOn(Os.Mac)

    @Test
    fun heleReisHeenEnTerug() = runBlocking {
        val found = make()
        val freezer = freezer()
        assertNull(freezer.limits(found).park)
        val frozen = freezer.freeze(found, places)
        assertTrue(app.exists() && data.exists(), "Parkeren haalt nog niets weg")
        assertEquals(listOf(frozen.key), Freezer.shelf(nas).toFile().list()!!.filterNot { it.startsWith("._") })
        assertTrue(Path.of(frozen.backupFolder!!).startsWith(backup) && frozen.signed)
        assertEquals(listOf("Cache"), frozen.parts.flatMap { it.skipped })
        assertEquals(frozen, freezer.all().single())

        val removed = freezer.remove(frozen, places, rules)
        assertEquals(FrozenState.Removed, removed.state)
        for (path in listOf(
            app,
            data,
            home.resolve("Library/Preferences/nl.proef.app.plist"),
            home.resolve("Library/Caches/nl.proef.app"),
        )) {
            assertTrue(!path.exists(), "$path")
        }
        assertTrue(home.resolve("Library/Preferences/nl.ander.plist").exists())
        assertEquals(4, store.removals().size)

        // Valt de NAS weg, dan is er nog de tweede kopie.
        Files.move(nas, nas.resolveSibling("nas-weg-${base.name}"))
        val back = freezer.restore(removed)
        assertEquals(FrozenState.Restored, back.state)
        val work = data.resolve("Projecten/werk één.txt")
        assertEquals("mijn werk", work.readText())
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(work)))
        assertEquals(1_600_000_000_000, Files.getLastModifiedTime(work).toMillis())
        assertTrue("nl.label" in Files.getFileAttributeView(work, UserDefinedFileAttributeView::class.java).list())
        assertEquals("Projecten/werk één.txt", Files.readSymbolicLink(data.resolve("laatste")).toString())
        assertTrue(
            data.resolve("leeg").exists() && data.resolve("CacheBelangrijk/geen-cache").exists() && !data.resolve(
                "Cache",
            ).exists(),
        )
        assertEquals("instellingen", home.resolve("Library/Preferences/nl.proef.app.plist").readText())
        assertEquals("ja", app.resolve("Contents/Resources/Cache/hoort-bij-de-app").readText())
        assertEquals(
            0,
            ProcessBuilder("/usr/bin/codesign", "--verify", "--deep", "--strict", app.toString()).start().waitFor(),
        )
        assertEquals(0, ProcessBuilder(app.resolve("Contents/MacOS/Proefapp").toString()).start().waitFor())
        assertTrue(home.toFile().walk().none { it.name.startsWith(".spacio-") })
    }

    @Test
    fun deNasIsGenoegMaarMoetKloppen() = runBlocking {
        val found = make()
        val alone = Places(home, nas, null)
        val frozen = freezer().freeze(found, alone)
        assertNull(frozen.backupFolder)
        val archive = Path.of(frozen.nasFolder, frozen.parts[0].file)
        val good = Files.readAllBytes(archive)
        Files.write(archive, good.copyOf(good.size - 1))
        assertFailsWith<CheckFailed> { freezer().remove(frozen, alone, rules) }
        Files.delete(archive)
        assertFailsWith<CheckFailed> { freezer().remove(frozen, alone, rules) }
        Files.write(archive, good)
        assertFailsWith<CheckFailed> {
            freezer().remove(
                frozen,
                Places(home, nas.resolve("andere").createDirectories(), null),
                rules,
            )
        }
        assertTrue(app.exists() && data.exists())
        freezer().restore(freezer().remove(frozen, alone, rules))
        assertTrue(app.exists() && data.exists())

        // Een tweede kopie die er wel is, moet ook kloppen.
        Thread.sleep(1100)
        val second = freezer().addBackup(freezer().freeze(found, alone), places)
        val copy = Path.of(second.backupFolder!!, second.parts[0].file)
        val whole = Files.readAllBytes(copy)
        Files.write(copy, whole.copyOf(10))
        assertFailsWith<CheckFailed> { freezer().remove(second, places, rules) }
        Files.write(copy, whole)
        freezer().remove(second, places, rules)
        assertTrue(!app.exists())
    }

    @Test
    fun verwijderenNeemtAlleenMeeWatGekozenIs() = runBlocking {
        val found = make()
        home.resolve("Library/Group Containers/ABCDEFGHIJ.samen").createDirectories().resolve("x").writeText(
            "van meer apps",
        )
        // Geen antwoord van macOS is geen bewijs dat de app dicht is.
        running = null
        assertFailsWith<CheckFailed> { freezer().delete(found, true, true, rules) }
        assertTrue(app.exists())
        running = listOf("$app/Contents/MacOS/Proefapp")
        assertFailsWith<CheckFailed> { freezer().delete(found, true, true, rules) }
        running = emptyList()
        assertFailsWith<CheckFailed> {
            freezer().delete(
                found,
                true,
                true,
                Rules(setOf(app.toString()), ArchiveFilter(), 0),
            )
        }
        assertTrue(app.exists() && store.removals().isEmpty())

        freezer().delete(found, withCache = true, withData = false, rules)
        assertTrue(!app.exists() && !home.resolve("Library/Caches/nl.proef.app").exists())
        assertTrue(
            data.resolve("Projecten/werk één.txt").exists() &&
                home.resolve("Library/Preferences/nl.proef.app.plist").exists(),
        )
        assertEquals(setOf("Proefapp", "Proefapp: nl.proef.app"), store.removals().map { it.title.nl }.toSet())

        // Een nieuwe versie op dezelfde plek wordt niet overschreven.
        app.createDirectories()
        assertFailsWith<CheckFailed> { freezer().undelete(store.removals().reversed()) }
        Files.delete(app)
        freezer().undelete(store.removals().reversed())
        assertEquals(0, ProcessBuilder(app.resolve("Contents/MacOS/Proefapp").toString()).start().waitFor())
        assertTrue(home.resolve("Library/Caches/nl.proef.app/x").exists() && store.removals().isEmpty())

        freezer().delete(found, withCache = false, withData = true, rules)
        assertTrue(!app.exists() && !data.exists() && !home.resolve("Library/Preferences/nl.proef.app.plist").exists())
        assertTrue(
            home.resolve("Library/Caches/nl.proef.app/x").exists() &&
                home.resolve("Library/Preferences/nl.ander.plist").exists(),
        )
        assertTrue(home.resolve("Library/Group Containers/ABCDEFGHIJ.samen/x").exists())
        freezer().undelete(store.removals().reversed())
        assertEquals("mijn werk", data.resolve("Projecten/werk één.txt").readText())

        refuse = "nl.proef.app.plist"
        assertFailsWith<CheckFailed> { freezer().delete(found, true, true, rules) }
        assertTrue(
            app.exists() && data.exists() && store.removals().isEmpty(),
            "Lukt een deel niet, dan blijft alles staan",
        )
    }

    @Test
    fun gewijzigdBeschadigdOfInGebruik() = runBlocking {
        val found = make()
        running = listOf("$app/Contents/MacOS/Proefapp")
        assertFailsWith<CheckFailed> { freezer().freeze(found, places) }
        running = emptyList()
        opened = listOf(OpenFile("hulpje", "$data/Projecten/x"))
        assertFailsWith<CheckFailed> { freezer().freeze(found, places) }
        opened = emptyList()
        val frozen = freezer().freeze(found, places)

        // Zelfde grootte en datum, toch andere inhoud op de NAS.
        val archive = Path.of(frozen.nasFolder, frozen.parts[1].file)
        val good = Files.readAllBytes(archive)
        Files.write(archive, good.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        assertFailsWith<CheckFailed> { freezer().remove(frozen, places, rules) }
        Files.write(archive, good)

        assertFailsWith<CheckFailed> {
            freezer().remove(
                frozen,
                places,
                Rules(setOf("$data/Projecten"), ArchiveFilter(), 0),
            )
        }
        data.resolve("nieuw.txt").writeText("na het bevriezen gemaakt")
        assertFailsWith<CheckFailed> { freezer().remove(frozen, places, rules) }
        assertTrue(app.exists() && data.resolve("nieuw.txt").exists())
        assertTrue(store.removals().isEmpty())
    }

    @Test
    fun halfWeggehaaldGaatHelemaalTerug() = runBlocking {
        val frozen = freezer().freeze(make(), places)
        refuse = "nl.proef.app.plist"
        assertFailsWith<CheckFailed> { freezer().remove(frozen, places, rules) }
        assertTrue(app.exists() && data.resolve("Projecten").exists())
        assertTrue(store.removals().isEmpty())
        assertEquals(FrozenState.Stored, freezer().all().single().state)
    }

    /** Weet Spacio niet of een onderdeel bij macOS hoort, dan blijft de app staan. */
    @Test
    fun onleesbaarOnderdeelHoudtDeAppOpZijnPlek() = runBlocking {
        val found = make()
        val description = app.resolve("Contents/PlugIns/Deel.appex/Contents/Info.plist")
        description.parent.createDirectories()
        assertNull(freezer().limits(found).delete)
        description.writeText("dit is geen instellingenbestand")
        assertEquals(msg("limit.system"), freezer().limits(found).park?.label)
        assertEquals(msg("limit.maker"), freezer().limits(found).delete?.label)
    }

    @Test
    fun gestoptVlakVoorHetVerplaatsen() = runBlocking {
        val frozen = freezer().freeze(make(), places)
        // Zo staat het in het register als de app precies na het vastleggen stopt.
        store.saveFrozen(frozen.copy(state = FrozenState.Removed))
        val seen = freezer().all().single()
        assertEquals(FrozenState.Stored, seen.state)
        assertEquals(FrozenState.Removed, freezer().remove(seen, places, rules).state)
        assertEquals(FrozenState.Removed, freezer().all().single().state)
        freezer().restore(freezer().all().single())
        assertTrue(app.exists() && data.exists())
    }

    @Test
    fun terugzettenOverschrijftNiets() = runBlocking {
        val frozen = freezer().remove(freezer().freeze(make(), places), places, rules)
        data.createDirectories().resolve("nieuw").writeText("van een nieuwe installatie")
        assertFailsWith<CheckFailed> { freezer().restore(frozen) }
        assertEquals("van een nieuwe installatie", data.resolve("nieuw").readText())
        assertTrue(!app.exists())
        data.deleteTree()
        assertFailsWith<CheckFailed> { freezer(space = 1000).restore(frozen) }

        for (folder in listOf(frozen.nasFolder, frozen.backupFolder!!)) {
            Path.of(folder, frozen.parts[1].file).let { file ->
                Files.write(file, Files.readAllBytes(file).copyOf(200))
            }
        }
        assertFailsWith<CheckFailed> { freezer().restore(frozen) }
        assertTrue(!app.exists() && !data.exists())
        assertTrue(home.toFile().walk().none { it.name.startsWith(".spacio-") }, "Geen resten na een fout")
    }

    private fun run(vararg command: String): String = ProcessBuilder(*command).redirectErrorStream(true).start().let {
        String(it.inputStream.readAllBytes()).also { _ -> assertEquals(0, it.waitFor()) }
    }

    /** Een koppeling in de gegevens van een app mag nooit de weg wijzen naar bestanden daarbuiten. */
    @Test
    fun misluktTerugzettenRaaktNietsBuitenDeAppAan() = runBlocking {
        val outside = home.resolve("Documenten/foto's").createDirectories()
        val precious = outside.resolve("onvervangbaar.jpg").also { it.writeText("van de gebruiker") }
        val found = make()
        Files.createSymbolicLink(data.resolve("naar-buiten"), outside)
        Files.createSymbolicLink(data.resolve("Projecten/ook-naar-buiten"), outside)
        // Ook een slot en een toegangsregel buiten de app moeten blijven zoals ze waren.
        run("/bin/chmod", "+a", "everyone deny delete", precious.toString())
        run("/usr/bin/chflags", "uchg", precious.toString())
        val before = run("/bin/ls", "-leO", precious.toString())
        val removed = freezer().remove(freezer().freeze(found, places), places, rules)
        assertTrue(precious.exists())

        // Het laatste deel is kapot, dus de gegevens met de koppelingen zijn dan al uitgepakt en worden weer opgeruimd.
        for (folder in listOf(removed.nasFolder, removed.backupFolder!!)) {
            Path.of(folder, removed.parts.last().file).let { file ->
                Files.write(file, Files.readAllBytes(file).copyOf(20))
            }
        }
        assertFailsWith<CheckFailed> { freezer().restore(removed) }
        assertEquals("van de gebruiker", precious.readText())
        assertEquals(before, run("/bin/ls", "-leO", precious.toString()))
        assertTrue(
            home.toFile().walk().onEnter { !Files.isSymbolicLink(it.toPath()) }.none { it.name.startsWith(".spacio-") },
            "De tijdelijke mappen zijn wel weg",
        )
    }

    @Test
    fun onleesbaarBestandGeeftGeenPakket() = runBlocking {
        val found = make()
        val locked = data.resolve("Projecten/dicht").also { it.writeText("geheim") }
        Files.setPosixFilePermissions(locked, emptySet())
        assertFailsWith<CheckFailed> { freezer().freeze(found, places) }
        assertEquals(emptyList(), Freezer.shelf(nas).toFile().list()!!.filterNot { it.startsWith("._") })
        assertTrue(freezer().all().isEmpty())
        Unit
    }

    @Test
    fun nietAlleAppsKunnen() = runBlocking {
        val found = make()
        val services = base.resolve("diensten").createDirectories()
        services.resolve("nl.proef.hulp.plist").writeText("x")
        assertNotNull(freezer(listOf(services)).limits(found).park)
        assertNotNull(freezer(listOf(services)).limits(found).delete)
        assertFailsWith<CheckFailed> { freezer(listOf(services)).delete(found, true, true, rules) }
        assertNotNull(freezer().limits(found.copy(id = "com.apple.dt.Xcode")).park)
        assertNotNull(freezer().limits(found.copy(id = "com.qnap.qsync")).park)
        val sandbox = home.resolve("Library/Containers/nl.proef.app").createDirectories()
        assertNotNull(freezer().limits(found).park)
        Files.delete(sandbox)
        assertNull(freezer().limits(found).park)
        app.resolve("Contents/Library/SystemExtensions/x.systemextension").createDirectories()
        assertNotNull(freezer().limits(found).park)
        Unit
    }
}
