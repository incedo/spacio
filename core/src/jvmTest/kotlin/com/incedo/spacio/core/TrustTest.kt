package com.incedo.spacio.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.sql.DriverManager
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wat er op een echte, volle schijf mis kan gaan, nagebootst met zelfgemaakte bestanden. */
class TrustTest {
    private val folders = TestFolders()
    private val home = folders.mac
    private val root = home.slashed()
    private val cleaner = Cleaner(folders.store, home, folders.trash, runningApps = { emptySet() })

    @AfterTest
    fun close() = folders.close()

    private fun file(path: String, content: String = "inhoud van $path"): Path = folders.file(home, path, content, 100)
    private fun find() = runBlocking { cleaner.find(minimumBytes = 1) }
    private fun CleanupResult.at(path: String) = items.find { it.path == "$root/$path" }
    private fun failure(block: suspend () -> Unit) =
        assertFailsWith<CheckFailed> { runBlocking { block() } }.explanation.nl
    private fun entry(path: Path) = runBlocking { Scanner(home = home.slashed()).scan(home) }.files.single {
        it.path ==
            path.toString()
    }
    private fun app() {
        file("app/package.json")
        file("app/package-lock.json")
        file("app/node_modules/a.js")
    }

    /** Laat elke nieuwe regel mislukken met de melding die SQLite op een volle schijf geeft. */
    private fun fillDisk() =
        DriverManager.getConnection("jdbc:sqlite:${folders.base.resolve("db/index.sqlite")}").use { db ->
            for (table in listOf("removal", "hash", "snapshot")) {
                db.createStatement().use {
                    it.execute(
                        "CREATE TRIGGER vol_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(FAIL, 'database or disk is full'); END",
                    )
                }
            }
        }

    @Test
    fun zonderVasteVersiesIsNietZomaarVeilig() {
        app()
        file("los/package.json")
        file("los/node_modules/a.js")
        file("groot/pnpm-lock.yaml")
        file("groot/package.json")
        file("groot/packages/a/package.json")
        file("groot/packages/a/node_modules/b.js")
        file("bot/requirements.txt", "flask\nrequests>=2")
        file("bot/.venv/pyvenv.cfg")
        file("telefoon/build.gradle.kts")
        file("telefoon/build/outputs/bundle/release/app.aab")
        val result = find()
        assertEquals(Safety.Safe, result.at("app/node_modules")!!.safety)
        assertEquals(Safety.Check, result.at("los/node_modules")!!.safety)
        assertEquals(Safety.Safe, result.at("groot/packages/a/node_modules")!!.safety)
        assertEquals(Safety.Check, result.at("bot/.venv")!!.safety)
        assertTrue("uit te brengen" in result.at("telefoon/build")!!.caution.nl)
    }

    @Test
    fun pakkettenDieEenAnderProjectGebruikt() {
        app()
        file("app-kopie/package.json")
        Files.createSymbolicLink(home.resolve("app-kopie/node_modules"), home.resolve("app/node_modules"))
        val result = find()
        assertTrue("app-kopie" in result.items.single().caution.nl)
        assertEquals(Safety.Check, result.items.single().safety)
    }

    @Test
    fun draaiendeServerEnOpenBestandHoudenOpruimenTegen() {
        onlyOn(Os.Mac, Os.Linux)
        app()
        val item = find().items.single()
        // Een echt programma dat een bestand uit node_modules openhoudt.
        val reader = ProcessBuilder("/usr/bin/tail", "-f", "$root/app/node_modules/a.js").start()
        try {
            Thread.sleep(500)
            assertTrue("tail" in failure { cleaner.trash(item) })
        } finally {
            reader.destroyForcibly().waitFor()
        }
        // Een server houdt soms geen enkel pakket open, maar draait wel in de map van het project.
        val busy = Cleaner(
            folders.store,
            home,
            folders.trash,
            runningApps = { emptySet() },
            openFiles = { listOf(OpenFile("node", "$root/app", folder = true)) },
        )
        assertTrue("node" in failure { busy.trash(item) })
        // Een Terminal die er alleen openstaat, is geen bezwaar.
        val shell = Cleaner(
            folders.store,
            home,
            folders.trash,
            runningApps = { emptySet() },
            openFiles = { listOf(OpenFile("zsh", "$root/app", folder = true)) },
        )
        runBlocking { shell.trash(item) }
        assertTrue(!home.resolve("app/node_modules").exists())
    }

    @Test
    fun bestandWaarinNogGeschrevenWordtBlijftStaan() {
        onlyOn(Os.Mac, Os.Linux)
        val film = file("Movies/opname.mov", "dezelfde film")
        val copy = file("Downloads/opname.mov", "dezelfde film")
        val extra = entry(copy)
        val writer = ProcessBuilder("/bin/sh", "-c", "exec sleep 30 >> \"$1\"", "sh", copy.slashed()).start()
        try {
            Thread.sleep(500)
            assertTrue("in gebruik" in failure { cleaner.trashFile(extra, folders.rules) })
            assertTrue("in gebruik" in failure { folders.archiver.trashDuplicate(extra, entry(film), folders.rules) })
        } finally {
            writer.destroyForcibly().waitFor()
        }
        assertTrue(copy.exists() && folders.trashFolder.listDirectoryEntries().isEmpty())
    }

    @Test
    fun geweigerdeMappenWordenGemeld() {
        onlyOn(Os.Mac, Os.Linux)
        app()
        val closed = home.resolve("Documents").createDirectories()
        val part = home.resolve("app/node_modules/dicht").createDirectories()
        for (folder in listOf(closed, part)) Files.setPosixFilePermissions(folder, emptySet())
        try {
            val result = find()
            assertEquals(setOf(closed.slashed(), part.slashed()), result.unreadable.toSet())
            assertEquals(Safety.Check, result.items.single().safety)
        } finally {
            for (folder in listOf(closed, part)) {
                Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"))
            }
        }
        assertTrue(find().unreadable.isEmpty())
    }

    @Test
    fun geweigerdePrullenmandLaatAllesStaan() {
        app()
        val item = find().items.single()
        val refused = Cleaner(folders.store, home, { null }, runningApps = { emptySet() }, openFiles = { emptyList() })
        assertTrue("geen toegang" in failure { refused.trash(item) })
        assertTrue(home.resolve("app/node_modules/a.js").exists() && folders.store.removals().isEmpty())
    }

    @Test
    fun onderdelenInICloudZijnNooitVeilig() {
        app()
        cleaner.reader = { folder ->
            FolderReader.read(folder).map {
                if (it.name ==
                    "a.js"
                ) {
                    Item(it.name, it.type, it.device, it.inode, it.links, it.size, 0, it.modifiedMillis, true)
                } else {
                    it
                }
            }
        }
        val result = runBlocking { cleaner.find(minimumBytes = 0) }
        assertEquals(Safety.Check, result.at("app/node_modules")!!.safety)
        assertTrue("iCloud" in result.at("app/node_modules")!!.caution.nl)
    }

    @Test
    fun documentenInICloudZijnBeschermd() {
        val paper = file("Documents/film.mov")
        assertNull(entry(paper).protection)
        home.resolve("Library/Mobile Documents/com~apple~CloudDocs/Documents").createDirectories()
        val synced = entry(paper)
        assertEquals(Protection.Synced, synced.protection)
        failure { cleaner.trashFile(synced, folders.rules) }
        assertTrue(paper.exists())
    }

    @Test
    fun koppelingInHetPadWordtGeweigerd() {
        val real = file("echt/foto.jpg")
        Files.createSymbolicLink(home.resolve("kort"), home.resolve("echt"))
        val viaLink = entry(real).copy(path = "$root/kort/foto.jpg")
        assertTrue("koppeling" in failure { cleaner.trashFile(viaLink, folders.rules) })
        failure { runBlocking { folders.archiver.trashDuplicate(viaLink, entry(real), folders.rules) } }
        assertTrue(real.exists())
    }

    @Test
    fun volleSchijfZetHetOnderdeelTerug() {
        app()
        val film = file("Movies/film.mov", "dezelfde film")
        val copy = file("Downloads/film.mov", "dezelfde film")
        val item = find().items.single()
        fillDisk()
        assertTrue("te weinig vrije ruimte" in failure { cleaner.trash(item) })
        assertTrue(
            "te weinig vrije ruimte" in failure {
                folders.archiver.trashDuplicate(
                    entry(copy),
                    entry(film),
                    folders.rules,
                )
            },
        )
        assertTrue(home.resolve("app/node_modules/a.js").exists() && copy.exists())
        assertTrue(folders.trashFolder.listDirectoryEntries().isEmpty())
        // Scannen gaat gewoon door, alleen zonder tussentijds onthouden.
        val scan = runBlocking { Scanner(home = home.slashed()).scan(home) }
        assertEquals(1, runBlocking { Comparer(folders.store).compare(scan, null, folders.rules) }.duplicates.size)
    }

    @Test
    fun terughalenLaatRuimteOver() {
        val archived = folders.file(folders.nas, "film.mov")
        val task = folders.task(file("film.mov")).copy(nasPath = archived.slashed())
        val full = Archiver(folders.store, folders.trash, freeSpace = { 500_000_000 })
        val target = folders.base.resolve("terug").createDirectories()
        assertTrue("te weinig vrije ruimte" in failure { full.restore(task, target) })
        assertTrue(target.listDirectoryEntries().isEmpty())
    }

    @Test
    fun prullenmandZonderToegangWordtNietVergeten() = runBlocking {
        onlyOn(Os.Mac, Os.Linux)
        app()
        cleaner.trash(find().items.single())
        Files.setPosixFilePermissions(folders.trashFolder, emptySet())
        try {
            cleaner.removals()
            assertEquals(1, folders.store.removals().size)
        } finally {
            Files.setPosixFilePermissions(folders.trashFolder, PosixFilePermissions.fromString("rwx------"))
        }
        assertEquals(1, cleaner.removals().size)
    }

    @Test
    fun afgebrokenKopieStaatNaEenHerstartWeerInDeWachtrij() {
        val task = folders.task(file("film.mov")).copy(
            state = TaskState.Running,
            stepsDone = 1,
            message = msg("archive.copying"),
        )
        folders.store.saveTask(task)
        Store(folders.base.resolve("db/index.sqlite")).use { again ->
            assertEquals(TaskState.Waiting, again.tasks().single().state)
            assertTrue("Onderbroken" in again.tasks().single().message.nl)
        }
    }
}
