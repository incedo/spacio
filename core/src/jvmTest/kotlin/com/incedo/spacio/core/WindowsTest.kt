package com.incedo.spacio.core

import kotlinx.coroutines.runBlocking
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wat alleen op Windows bestaat, met eigen bestanden in een tijdelijke map. */
class WindowsTest {
    private val folders = TestFolders()
    private val home = folders.mac

    @BeforeTest
    fun alleenOpWindows() = onlyOn(Os.Windows)

    @AfterTest
    fun close() = folders.close()

    private fun file(path: String, content: String = "inhoud van $path") = folders.file(home, path, content)

    /** De Prullenbak is van de gebruiker zelf, dus deze tests draaien alleen op een wegwerpcomputer. */
    private fun withTrash() = org.junit.Assume.assumeTrue("Alleen op GitHub", System.getenv("GITHUB_ACTIONS") == "true")

    @Test
    fun prullenbakEnWeerTerug() {
        withTrash()
        val photo = file("foto's/vakantie één.jpg")
        val folder = file("project/node_modules/diep/x.js").parent.parent
        for (path in listOf(photo, folder)) {
            val before = WindowsTrash.bytes()!!
            val trashed = assertNotNull(WindowsTrash.move(path), "$path")
            assertTrue(!path.exists() && trashed.exists(), "$trashed")
            assertTrue("\$Recycle.Bin" in trashed.toString(), "$trashed")
            assertTrue(WindowsTrash.bytes()!! >= before)
            Files.move(trashed, path)
            WindowsTrash.restored(trashed)
            assertTrue(path.exists() && !trashed.resolveSibling("\$I" + trashed.fileName.toString().drop(2)).exists())
        }
        assertEquals("inhoud van foto's/vakantie één.jpg", photo.readText())
    }

    /** Het belangrijkste: wat niet kan, blijft volledig staan en wordt nooit half of echt verwijderd. */
    @Test
    fun openBestandHoudtDeHeleMapTegen() {
        withTrash()
        val open = file("map/diep/open.db")
        val other = file("map/los.txt")
        RandomAccessFile(open.toFile(), "rw").use {
            assertNull(WindowsTrash.move(home.resolve("map")))
            assertTrue(open.exists() && other.exists())
        }
        assertNotNull(WindowsTrash.move(home.resolve("map")))
    }

    @Test
    fun netwerkmapZonderPrullenbakWeigert() {
        withTrash()
        val file = file("op-de-nas.txt")
        val remote = Path("\\\\localhost\\" + file.toString().replaceFirst(":", "$"))
        org.junit.Assume.assumeTrue("Geen gedeelde schijf", remote.exists())
        assertNull(WindowsTrash.move(remote))
        assertTrue(file.exists())
    }

    @Test
    fun leestKenmerkenMetKoppelingen() {
        val first = file("a/eerste.bin", "x".repeat(50_000))
        Files.createLink(home.resolve("a/tweede.bin"), first)
        home.resolve("doel").createDirectories()
        val junction = home.resolve("a/koppeling")
        ProcessBuilder("cmd", "/c", "mklink", "/J", junction.toString(), home.resolve("doel").toString())
            .start().waitFor(10, TimeUnit.SECONDS)
        val items = FolderReader.read(home.resolve("a").slashed()).associateBy { it.name }
        assertEquals(setOf("eerste.bin", "tweede.bin", "koppeling"), items.keys)
        val one = items.getValue("eerste.bin")
        assertEquals(50_000, one.size)
        assertTrue(one.allocated in 50_000..120_000, "${one.allocated}")
        assertEquals(2, one.links)
        assertEquals(one.inode, items.getValue("tweede.bin").inode)
        assertEquals(Files.getLastModifiedTime(first).toMillis(), one.modifiedMillis)
        assertEquals(Item.Type.Link, items.getValue("koppeling").type)
        val single = WindowsStat.item(first.slashed())!!
        assertEquals(listOf(one.inode, one.size, one.allocated), listOf(single.inode, single.size, single.allocated))
        assertEquals(one.device, single.device)
        assertEquals(one.inode.toString(), Fingerprint.of(first)!!.fileId)
        assertEquals(emptyList(), FolderReader.read(home.resolve("doel").slashed()))
        assertFailsWith<java.io.IOException> { FolderReader.read(home.resolve("weg").slashed()) }
    }

    @Test
    fun wissenVolgtGeenJunction() {
        val outside = file("buiten/blijft.txt")
        val folder = home.resolve("tijdelijk").createDirectories()
        ProcessBuilder("cmd", "/c", "mklink", "/J", folder.resolve("naar-buiten").toString(), outside.parent.toString())
            .start().waitFor(10, TimeUnit.SECONDS)
        assertTrue(folder.resolve("naar-buiten/blijft.txt").exists())
        folder.deleteTree()
        assertTrue(!folder.exists() && outside.exists())
    }

    @Test
    fun langPadEnSamengedruktBestand() {
        val deep = file((1..12).joinToString("/") { "een-map-met-een-lange-naam-$it" } + "/x.txt")
        assertTrue(deep.toString().length > 300)
        assertEquals(listOf("x.txt"), FolderReader.read(deep.parent.slashed()).map { it.name })
        assertEquals(deep.fileSize(), WindowsStat.item(deep.slashed())!!.size)
        val packed = file("leeg.txt", "0".repeat(2_000_000))
        ProcessBuilder("compact", "/c", packed.toString()).start().waitFor(20, TimeUnit.SECONDS)
        val item = FolderReader.read(home.slashed()).first { it.name == "leeg.txt" }
        assertTrue(item.size == 2_000_000L && item.allocated < 1_000_000, "${item.allocated}")
    }

    @Test
    fun herkentEenProgrammaDatSchrijftOfErDraait() {
        val path = file("project/logboek.txt")
        assertNull(WindowsOpenFiles.writer(path.slashed()))
        RandomAccessFile(path.toFile(), "r").use { assertNull(WindowsOpenFiles.writer(path.slashed())) }
        RandomAccessFile(path.toFile(), "rw").use {
            assertNotNull(WindowsOpenFiles.writer(path.slashed())?.name)
            assertFailsWith<CheckFailed> { OpenFiles.requireNoWriter(path.slashed(), emptyList()) }
        }
        val folder = path.parent
        assertTrue(!WindowsOpenFiles.runsIn(folder.slashed()))
        val process = ProcessBuilder("cmd", "/c", "pause").directory(folder.toFile()).start()
        try {
            Thread.sleep(500)
            assertTrue(WindowsOpenFiles.runsIn(folder.slashed()))
        } finally {
            process.destroyForcibly().waitFor()
        }
    }

    @Test
    fun vasteMappenSchijvenEnOpslag() {
        assertTrue(UserFolders(Os.home).downloads.endsWith("/Downloads"))
        assertNotNull(NasShares.connectedForSure())
        assertEquals(Archiver.storageId(home), Archiver.storageId(folders.nas))
        assertTrue(Archiver.storageId(home).startsWith("schijf "))
    }

    /** Scannen, dubbele bestanden en paden met schuine strepen door de hele keten. */
    @Test
    fun scanGeeftPadenMetSchuineStrepen() {
        file("Videos/film.mkv")
        file("AppData/Local/x.bin")
        val scan = runBlocking { Scanner(home.slashed()).scan(home) }
        val paths = scan.files.associate { it.path to it.protection }
        assertEquals(setOf("${home.slashed()}/Videos/film.mkv", "${home.slashed()}/AppData/Local/x.bin"), paths.keys)
        assertEquals(Protection.System, paths["${home.slashed()}/AppData/Local/x.bin"])
    }
}
