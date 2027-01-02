package com.incedo.spacio.app

import com.incedo.spacio.core.AdviceModel
import com.incedo.spacio.core.ArchiveFilter
import com.incedo.spacio.core.Archiver
import com.incedo.spacio.core.Cleaner
import com.incedo.spacio.core.DAY_MILLIS
import com.incedo.spacio.core.Fact
import com.incedo.spacio.core.Group
import com.incedo.spacio.core.LastScan
import com.incedo.spacio.core.ModelAnswer
import com.incedo.spacio.core.Os
import com.incedo.spacio.core.Proposal
import com.incedo.spacio.core.Scanner
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.Suggestion
import com.incedo.spacio.core.TaskState
import com.incedo.spacio.core.Trash
import com.incedo.spacio.core.deleteTree
import com.incedo.spacio.core.plain
import com.incedo.spacio.core.slashed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.Executors
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Test de hele route op zelfgemaakte bestanden, met een nagemaakte prullenmand. */
class AppModelTest {
    init {
        Language.show("nl")
    }

    private val base: Path = Files.createTempDirectory("spacio-app-test").toRealPath()
    private val mac = base.resolve("mac").createDirectory()
    private val nas = base.resolve("nas").createDirectory()
    private val backup = base.resolve("backup").createDirectory()
    private val trash = base.resolve("trash").createDirectory()
    private val store = Store(base.resolve("db/index.sqlite"))
    private val thread = Executors.newSingleThreadExecutor()
    private val work = SupervisorJob()
    private val archiver = Archiver(
        store,
        Trash { Files.move(it, trash.resolve(it.name)) },
        storageOf = { base.relativize(it).getName(0).toString() },
    )

    private fun model(ai: AdviceModel? = null) = AppModel(
        store,
        CoroutineScope(work + thread.asCoroutineDispatcher()),
        archiver,
        Scanner(home = "/nergens"),
        findModel = { ai },
    )

    private fun file(folder: Path, path: String, text: String): Path = folder.resolve(path).also {
        it.parent.createDirectories()
        it.writeText(text)
        Files.setLastModifiedTime(it, FileTime.fromMillis(System.currentTimeMillis() - 400 * DAY_MILLIS))
    }

    private fun AppModel.await() {
        // Ruim, want op een drukke Mac kan de eerste test lang op gang komen.
        val end = System.currentTimeMillis() + 60_000
        while (isBusy) {
            check(System.currentTimeMillis() < end) { "Duurt te lang: ${tasks.progress}" }
            Thread.sleep(5)
        }
        thread.submit {}.get()
    }

    private fun AppModel.setUp() {
        chooseFolder(Folder.Mac, mac.slashed())
        chooseFolder(Folder.Nas, this@AppModelTest.nas.slashed())
        chooseFolder(Folder.Backup, backup.slashed())
        changeFilter(ArchiveFilter(minBytes = 5, minAgeDays = 180))
        startScan()
        await()
    }

    @AfterTest
    fun close() {
        runBlocking { withTimeoutOrNull(5_000) { work.cancelAndJoin() } }
        thread.shutdown()
        store.close()
        base.deleteTree()
    }

    @Test
    fun vanScanTotTerughalen() {
        val old = file(mac, "Exports/oud.mov", "oude export")
        file(backup, "oud.mov", "oude export")
        val model = model()
        model.setUp()
        assertNull(model.tasks.message)
        assertEquals(Group.Nas, model.groups[old.slashed()])

        model.prepareArchive(listOf(old.slashed()))
        model.await()
        assertEquals(
            TaskState.Ready,
            model.archive.list.single().state,
            model.archive.list.single().message?.let(::text),
        )
        assertTrue(old.exists())

        model.archive.confirm(model.archive.list.single())
        model.await()
        assertTrue(!old.exists() && trash.resolve("oud.mov").exists())
        assertTrue(model.scan!!.files.isEmpty())

        model.archive.restore(model.archive.list.single(), old.parent)
        model.await()
        assertEquals("oude export", old.readText())
        assertEquals(model.settings.folders, model().settings.folders)
    }

    @Test
    fun dubbeleKopieOpruimenVolgtDeKeuzeVanDeGebruiker() {
        val project = file(mac, "Projecten/a.mov", "zelfde")
        val download = file(mac, "Downloads/a.mov", "zelfde")
        val model = model()
        model.setUp()
        val group = model.comparison.duplicates.single()
        assertEquals(project.slashed(), group.suggestedKeep.path)

        assertTrue(model.duplicates.chosen().isEmpty())
        model.duplicates.choose(group, download.slashed())
        assertEquals(listOf(project.slashed()), model.duplicates.chosen().map { it.first.path })
        model.duplicates.trash(model.duplicates.chosen())
        model.await()
        assertTrue(download.exists() && !project.exists())
        assertTrue(model.comparison.duplicates.isEmpty())
    }

    @Test
    fun vastzettenHaaltEenVoorstelMeteenWeg() {
        val old = file(mac, "Exports/oud.mov", "oude export")
        val model = model()
        model.setUp()
        model.setPinned(old.parent.slashed(), true)
        assertEquals(Group.Keep, model.groups[old.slashed()])
        model.prepareArchive(listOf(old.slashed()))
        model.await()
        assertTrue(model.archive.list.isEmpty())
    }

    @Test
    fun modelMagAlleenBekendeCodesEnToegestaneVoorstellenDoen() {
        file(mac, "Exports/oud.mov", "oude export")
        val model = model(object : AdviceModel {
            override val label = plain("testmodel")
            override suspend fun advise(question: String, facts: List<Fact>) = ModelAnswer(
                plain("Antwoord"),
                listOf(
                    Suggestion(facts.single().code, Proposal.ArchiveNow, plain(""), false),
                    Suggestion("verzonnen", Proposal.Keep, plain(""), false),
                ),
            )
        })
        model.setUp()
        model.advisor.ask("Welke video's?")
        model.await()
        assertEquals("testmodel", text(model.advisor.result!!.source))
        assertEquals(2, model.advisor.result!!.rejected)
    }

    @Test
    fun kapotModelValtTerugOpVasteRegels() {
        file(mac, "Exports/oud.mov", "oude export")
        val model = model(object : AdviceModel {
            override val label = plain("testmodel")
            override suspend fun advise(question: String, facts: List<Fact>): ModelAnswer = error("stuk")
        })
        model.setUp()
        model.advisor.ask("Welke video's?")
        model.await()
        assertEquals("vaste regels", text(model.advisor.result!!.source))
        assertEquals(Proposal.CopyFirst, model.advisor.result!!.suggestions.single().proposal)
    }

    @Test
    fun stoppenHalverwegeLaatDeRestStaanEnMaaktTerugzettenMogelijk() {
        for (name in listOf("een", "twee", "drie")) {
            for (part in listOf("package.json", "package-lock.json")) {
                file(
                    mac,
                    "$name/$part",
                    "{}",
                )
            }
        }
        for (name in listOf("een", "twee", "drie")) file(mac, "$name/node_modules/a.js", "x".repeat(6_000_000))
        lateinit var model: AppModel
        // Tijdens het eerste onderdeel drukt de gebruiker op Stop.
        val stopping = Trash { source ->
            model.tasks.cancel()
            Files.move(source, trash.resolve(source.parent.name))
        }
        model = AppModel(
            store,
            CoroutineScope(work + thread.asCoroutineDispatcher()),
            archiver,
            Scanner(home = "/nergens"),
            cleaner = Cleaner(store, mac, stopping, runningApps = { emptySet() }, openFiles = { emptyList() }),
            homeFolder = mac.slashed(),
        )
        model.cleaning.find()
        model.await()
        assertEquals(3, model.cleaning.result!!.items.size)
        // Op de thread van het scherm, net als in de app. Anders kan Stop er al zijn voordat het werk bekend is.
        thread.submit { model.cleaning.trash(model.cleaning.result!!.items) }.get()
        model.await()
        assertEquals(1, model.cleaning.removals.size)
        assertEquals(2, listOf("een", "twee", "drie").count { mac.resolve("$it/node_modules/a.js").exists() })
        assertTrue("terugzetten" in text(model.tasks.message!!))
        model.cleaning.undo(model.cleaning.removals)
        model.await()
        assertEquals(3, listOf("een", "twee", "drie").count { mac.resolve("$it/node_modules/a.js").exists() })
    }

    private fun until(what: String, done: () -> Boolean) {
        // Ruim, want op een drukke Mac kan de eerste test lang op gang komen.
        val end = System.currentTimeMillis() + 60_000
        while (!thread.submit<Boolean> { done() }.get()) {
            check(System.currentTimeMillis() < end) { "Duurt te lang: $what" }
            Thread.sleep(5)
        }
    }

    private fun remembering(
        now: () -> Long = System::currentTimeMillis,
        facts: com.incedo.spacio.core.AppFacts = com.incedo.spacio.core.MacAppFacts,
        bin: Trash = Trash {
            Files.move(it, trash.resolve("${it.name}-${System.nanoTime()}"))
        },
    ) = AppModel(
        store, CoroutineScope(work + thread.asCoroutineDispatcher()), archiver, Scanner(home = "/nergens"),
        cleaner = Cleaner(store, mac, bin, now = now, runningApps = {
            emptySet()
        }, openFiles = { emptyList() }),
        homeFolder = mac.slashed(),
        lastScan = LastScan(base.resolve("last-scan.bin")),
        appFinder = com.incedo.spacio.core.AppFinder(
            mac,
            listOf(mac.resolve("Applications")),
            facts,
        ),
        freezer = com.incedo.spacio.core.Freezer(
            store,
            archiver,
            mac,
            bin,
            facts,
            listOf(mac.resolve("Applications")),
            openFiles = { emptyList() },
            serviceFolders = emptyList(),
        ),
    )

    private fun project(name: String, days: Long = 400) {
        for (path in listOf("package.json", "package-lock.json", "node_modules/a.js")) {
            val made = file(mac, "$name/$path", if (path.endsWith(".js")) "x".repeat(6_000_000) else "{}")
            Files.setLastModifiedTime(made, FileTime.fromMillis(System.currentTimeMillis() - days * DAY_MILLIS))
        }
    }

    /** Alles is bij een volgende start meteen terug, en daarna klopt het weer met de schijf. */
    @Test
    fun vorigResultaatStaatErMeteenEnWerktZichzelfBij() {
        project("een")
        val a = file(mac, "Movies/a.mov", "zelfde inhoud")
        file(mac, "Movies/b.mov", "zelfde inhoud")
        val first = remembering()
        first.cleaning.find()
        first.await()
        first.startScan()
        first.await()
        until("bewaren") { base.resolve("last-scan.bin").exists() }
        if (Os.current != Os.Windows) {
            assertEquals(
                "rw-------",
                java.nio.file.attribute.PosixFilePermissions.toString(
                    Files.getPosixFilePermissions(base.resolve("last-scan.bin")),
                ),
            )
        }
        val done = java.util.concurrent.CountDownLatch(1)
        thread.submit { first.stop { done.countDown() } }
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(first.comparison.duplicates.any { group -> group.files.any { it.name == "b.mov" } })
        val saved = LastScan(base.resolve("last-scan.bin")).load()!!
        assertEquals(first.scan!!.files, saved.scan.files)
        assertEquals(first.scan!!.small, saved.scan.small)
        assertEquals(first.comparison, saved.comparison)
        assertEquals(first.cleaning.result, saved.cleanup)

        // Terwijl de app dicht is, verandert er iets.
        file(mac, "Movies/nieuw.mov", "nieuw")
        file(mac, "Movies/b.mov", "andere inhoud, dus niet meer dubbel")
        val second = remembering()
        until("openen") { second.scan != null && second.cleaning.result != null }
        until("bijwerken") { !second.isRefreshing && second.scan!!.files.any { it.name == "nieuw.mov" } }
        assertTrue(second.comparison.exactDone)
        assertTrue(
            second.comparison.duplicates.none { group -> group.files.any { it.name.endsWith(".mov") } },
            "b.mov is veranderd en telt niet meer als kopie",
        )
        assertEquals(1, second.cleaning.result!!.items.size)
        assertTrue(a.exists() && !second.isBusy)
        assertNull(second.tasks.message)
    }

    /** De knoppen bij een app mogen niet wachten tot de hele schijf is bijgewerkt en alle apps opnieuw zijn geteld. */
    @Test
    fun knoppenBijAppsStaanErMeteenNaHetStarten() {
        assumeTrue("Alleen op de Mac", Os.current == Os.Mac)
        for (name in listOf("Een", "Twee")) {
            file(mac, "Applications/$name.app/Contents/MacOS/$name", "programma")
            file(
                mac,
                "Applications/$name.app/Contents/Info.plist",
                "<?xml version=\"1.0\"?><plist version=\"1.0\"><dict><key>CFBundleIdentifier</key><string>nl.proef.$name</string></dict></plist>",
            )
        }
        val counting = java.util.concurrent.CountDownLatch(1)
        fun facts(wait: Boolean) = object : com.incedo.spacio.core.AppFacts {
            override fun lastOpened(apps: List<String>): Map<String, Long> {
                if (wait) counting.await(20, java.util.concurrent.TimeUnit.SECONDS)
                return emptyMap()
            }
            override fun team(app: String): String? = null
            override fun openPrograms() = emptyList<String>()
            override fun registeredIds(): Set<String>? = null
        }
        val first = remembering(facts = facts(false))
        first.startScan()
        first.await()
        thread.submit { first.apps.count() }.get()
        until("tellen") { !first.apps.isCounting && first.apps.result?.apps?.size == 2 }
        val done = java.util.concurrent.CountDownLatch(1)
        thread.submit { first.stop { done.countDown() } }
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS))

        val second = remembering(facts = facts(true))
        until("nakijken") { second.apps.limits.size == 2 }
        assertTrue(second.apps.limits.values.all { it.delete == null && it.park == null })

        // Tijdens het tellen gaat er een app weg. Die mag daarna niet terugkomen in de lijst.
        until("opnieuw tellen") { second.apps.isCounting }
        thread.submit {
            second.apps.delete(
                second.apps.result!!.apps.filter { it.name == "Een" },
                withCache = true,
                withData = emptySet(),
            )
        }.get()
        until("verwijderen") { !second.isBusy }
        assertEquals(listOf("Twee"), second.apps.result!!.apps.map { it.name }, second.tasks.message.toString())
        counting.countDown()
        until("klaar met tellen") { !second.apps.isCounting }
        assertEquals(listOf("Twee"), second.apps.result!!.apps.map { it.name })
    }

    /** Tot en met versie 1.9 was er alleen Nederlands. Een update mag dat niet ineens veranderen. */
    @Test
    fun taalBlijftNederlandsNaEenUpdate() {
        val before = Language.chosen
        val file = base.resolve("taal/index.sqlite")
        try {
            Store(file).use {
                Language.load(it)
                assertEquals(null, Language.chosen, "Een nieuwe gebruiker krijgt de taal van de Mac")
            }
            Store(file).use {
                Language.load(it)
                assertEquals(null, Language.chosen, "En houdt die bij een volgende start")
            }
            java.sql.DriverManager.getConnection("jdbc:sqlite:$file").use { db ->
                db.createStatement().use { it.execute("DELETE FROM setting WHERE name = 'language'") }
            }
            Store(file).use {
                Language.load(it)
                assertEquals("nl", Language.chosen)
                Language.choose(it, null)
                Language.load(it)
                assertEquals(null, Language.chosen)
            }
        } finally {
            Language.show(before)
        }
    }

    /** Een project dat intussen weer in gebruik is, verdwijnt niet op grond van een oud lijstje. */
    @Test
    fun oudLijstjeWordtEerstNagekeken() {
        project("oud")
        project("weer-bezig")
        val first = remembering()
        first.cleaning.find()
        first.await()
        until("bewaren") { base.resolve("last-scan.bin").exists() }
        val list = first.cleaning.result!!.items
        assertEquals(2, list.size)
        file(mac, "weer-bezig/index.js", "nieuw werk").let {
            Files.setLastModifiedTime(it, FileTime.fromMillis(System.currentTimeMillis()))
        }

        val second = remembering()
        // Meteen opruimen, zonder te wachten op het bijwerken.
        until("openen") { second.cleaning.result != null }
        thread.submit { second.cleaning.trash(list) }.get()
        second.await()
        assertTrue(
            !mac.resolve("oud/node_modules").exists(),
            "melding: ${second.tasks.message}, bezig ${second.isBusy}",
        )
        assertTrue(mac.resolve("weer-bezig/node_modules").exists(), "Net gebruikt, dus dit blijft staan")
    }

    @Test
    fun beschadigdOfOudBestandTeltNiet() {
        base.resolve("last-scan.bin").writeText("kapot")
        val model = remembering()
        until("openen") { !model.isOpening }
        assertNull(model.scan)
        model.startScan()
        model.await()
        assertTrue(model.scan != null)
    }
}
