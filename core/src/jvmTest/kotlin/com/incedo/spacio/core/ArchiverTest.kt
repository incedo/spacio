package com.incedo.spacio.core

import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.UserDefinedFileAttributeView
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArchiverTest {
    private val folders = TestFolders()
    private val archiver = folders.archiver
    private val source = folders.file(folders.mac, "Exports/film.mov", "de film")

    @AfterTest
    fun close() = folders.close()

    private fun backUp() = folders.file(folders.backup, "elders/kopie.mov", "de film")
    private fun prepare(places: Places = folders.places, onUpdate: (ArchiveTask) -> Unit = {}) =
        runBlocking { archiver.prepare(folders.task(source), places, onUpdate = onUpdate) }

    private fun confirm(task: ArchiveTask, rules: Rules = folders.rules) = runBlocking {
        archiver.confirm(
            task,
            folders.places,
            rules,
        )
    }

    private fun assertSourceUntouched() {
        assertEquals("de film", source.readText())
        assertTrue(folders.trashFolder.listDirectoryEntries().isEmpty())
    }

    private fun assertNoLeftovers() = Files.walk(folders.nas).use { files ->
        assertTrue(files.noneMatch { it.name.endsWith(".deel") })
    }

    @Test
    fun heleRouteEnTerughalenNaarLegeMap() {
        backUp()
        val ready = prepare()
        assertEquals(TaskState.Ready, ready.state, ready.message.nl)
        assertSourceUntouched()
        val copy = folders.nas.resolve("Exports/film.mov")
        assertEquals("de film", copy.readText())
        assertEquals(Files.getLastModifiedTime(source).toMillis(), Files.getLastModifiedTime(copy).toMillis())

        val done = confirm(ready)
        assertEquals(TaskState.Done, done.state, done.message.nl)
        assertTrue(!source.exists() && folders.trashFolder.resolve("film.mov").exists())
        assertEquals(done, folders.store.tasks().single())

        val empty = Files.createDirectory(folders.base.resolve("terug"))
        assertEquals("de film", runBlocking { archiver.restore(done, empty) }.readText())
        assertTrue(copy.exists())
        assertFailsWith<CheckFailed> { runBlocking { archiver.restore(done, empty) } }
    }

    @Test
    fun zonderBackupBlijftOpruimenGeblokkeerd() {
        folders.file(folders.backup, "Exports/film.mov", "de fil_")
        val task = prepare()
        assertEquals(TaskState.WaitingForBackup, task.state)
        assertEquals(TaskState.Failed, confirm(task).state)
        assertSourceUntouched()

        backUp()
        assertEquals(TaskState.Ready, runBlocking { archiver.prepare(task, folders.places) }.state)
    }

    @Test
    fun backupOpDezelfdeOpslagTeltNiet() {
        backUp()
        val same = Archiver(
            folders.store,
            folders.trash,
            storageOf = { if (it.startsWith(folders.mac)) "mac" else "server" },
        )
        val task = runBlocking { same.prepare(folders.task(source), folders.places) }
        assertEquals(TaskState.WaitingForBackup, task.state)
    }

    @Test
    fun bestaandAnderBestandWordtNooitOverschreven() {
        val other = folders.file(folders.nas, "Exports/film.mov", "iets anders")
        assertEquals(TaskState.Failed, prepare().state)
        assertEquals("iets anders", other.readText())
        assertSourceUntouched()
    }

    @Test
    fun bestaandeIdentiekeKopieWordtGebruikt() {
        backUp()
        val existing = folders.file(folders.nas, "Oud/andere naam.mov", "de film")
        val task = runBlocking { archiver.prepare(folders.task(source), folders.places, nasCopy = existing.toString()) }
        assertEquals(existing.toString(), task.nasPath)
        assertEquals(TaskState.Ready, task.state)
        assertTrue(!folders.nas.resolve("Exports/film.mov").exists())
    }

    @Test
    fun gewijzigdeBronTijdensKopierenStopt() {
        backUp()
        val task = prepare { if (it.stepsDone == 2) source.writeText("nieuwe versie") }
        assertEquals(TaskState.Failed, task.state)
        assertEquals("nieuwe versie", source.readText())
        assertTrue(!folders.nas.resolve("Exports/film.mov").exists())
        assertNoLeftovers()
    }

    @Test
    fun verdwenenNasTijdensKopierenLaatBronStaan() {
        backUp()
        val task = prepare { if (it.stepsDone == 2) folders.nas.deleteTree() }
        assertEquals(TaskState.Failed, task.state)
        assertSourceUntouched()
    }

    @Test
    fun legeMapOpDePlekVanDeNasTeltNietAlsNas() {
        backUp()
        val task = prepare {
            if (it.stepsDone == 1) {
                folders.nas.deleteTree()
                Files.createDirectory(folders.nas)
            }
        }
        assertEquals(TaskState.Failed, task.state)
        assertTrue(!folders.nas.resolve("Exports/film.mov").exists())
        assertSourceUntouched()
    }

    @Test
    fun anderVolumeOpHetNasPadWordtGeweigerd() {
        backUp()
        val ready = prepare()
        Files.delete(folders.nas.resolve(Archiver.MARKER))
        assertEquals(TaskState.Failed, confirm(ready).state)
        assertSourceUntouched()
    }

    @Test
    fun nieuweVersieOpHetPadBlokkeertOpruimen() {
        backUp()
        val ready = prepare()
        // Zelfde grootte en zelfde datum, zodat alleen de inhoud het verschil verraadt.
        val modified = Files.getLastModifiedTime(source)
        source.writeText("de filX")
        Files.setLastModifiedTime(source, modified)
        assertEquals(TaskState.Failed, confirm(ready).state)
        assertEquals("de filX", source.readText())
    }

    @Test
    fun beschadigdeNasKopieOfVerdwenenBackupBlokkeertOpruimen() {
        val backup = backUp()
        val ready = prepare()
        Files.delete(backup)
        assertEquals(TaskState.WaitingForBackup, confirm(ready).state)
        assertSourceUntouched()

        backUp()
        val again = runBlocking { archiver.prepare(folders.store.tasks().single(), folders.places) }
        Path(again.nasPath!!).writeText("kapot!!")
        assertEquals(TaskState.Failed, confirm(again).state)
        assertSourceUntouched()
    }

    @Test
    fun vastzettenNaDeControleBlokkeertOpruimen() {
        backUp()
        val ready = prepare()
        val pinned = Rules(
            setOf(folders.mac.resolve("Exports").toString()),
            ArchiveFilter(1, 1),
            System.currentTimeMillis(),
        )
        assertEquals(TaskState.Failed, confirm(ready, pinned).state)
        assertSourceUntouched()
    }

    @Test
    fun misluktePrullenmandKomtNietInHetRegister() {
        backUp()
        val broken = Archiver(
            folders.store,
            { null },
            storageOf = { folders.base.relativize(it).getName(0).toString() },
        )
        val ready = runBlocking { broken.prepare(folders.task(source), folders.places) }
        assertEquals(TaskState.Failed, runBlocking { broken.confirm(ready, folders.places, folders.rules) }.state)
        assertEquals(TaskState.Failed, folders.store.tasks().single().state)
        assertSourceUntouched()
    }

    @Test
    fun finderLabelsGaanMee() {
        onlyOn(Os.Mac)
        backUp()
        val name = "com.apple.metadata:_kMDItemUserTags"
        fun view(path: Path) = Files.getFileAttributeView(path, UserDefinedFileAttributeView::class.java)
        view(source).write(name, ByteBuffer.wrap("Rood".toByteArray()))
        val ready = prepare()
        assertEquals(TaskState.Ready, ready.state, ready.message.nl)
        assertTrue(name in view(Path(ready.nasPath!!)).list())
    }

    @Test
    fun beschadigdArchiefWordtNietTeruggezet() {
        backUp()
        val done = confirm(prepare())
        Path(done.nasPath!!).writeText("kapot!!")
        val empty = Files.createDirectory(folders.base.resolve("terug"))
        assertFailsWith<CheckFailed> { runBlocking { archiver.restore(done, empty) } }
        assertTrue(empty.listDirectoryEntries().isEmpty())
    }

    @Test
    fun dubbeleKopieAlleenWegAlsBeideNogGelijkZijn() = runBlocking {
        val copy = folders.file(folders.mac, "Downloads/film.mov", "de film")
        val scan = Scanner(home = "/nergens").scan(folders.mac)
        val extra = scan.files.single { it.path == copy.toString() }
        val keep = scan.files.single { it.path == source.toString() }

        val modified: FileTime = Files.getLastModifiedTime(source)
        source.writeText("de filX")
        Files.setLastModifiedTime(source, modified)
        assertFailsWith<CheckFailed> { archiver.trashDuplicate(extra, keep, folders.rules) }
        assertTrue(copy.exists())

        source.writeText("de film")
        archiver.trashDuplicate(extra, keep, folders.rules)
        assertTrue(!copy.exists() && source.exists())
    }

    @Test
    fun afgerondeTaakBlijftInHetRegister() {
        backUp()
        val done = confirm(prepare())
        folders.store.removeTask(done.id)
        assertEquals(1, folders.store.tasks().size)
        assertNull(folders.store.setting("bestaat niet"))
    }
}
