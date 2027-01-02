package com.incedo.spacio.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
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

/** Wat alleen op Linux bestaat: de prullenmand van freedesktop.org, /proc en de mappen van XDG. */
class LinuxTest {
    private val folders = TestFolders()
    private val home = folders.mac
    private val trashFolder = LinuxTrash.homeTrash(home.toString())
    private val trash = LinuxTrash(trashFolder)

    @BeforeTest
    fun alleenOpLinux() = onlyOn(Os.Linux)

    @AfterTest
    fun close() = folders.close()

    private fun file(path: String, content: String = "inhoud van $path") = folders.file(home, path, content)

    @Test
    fun prullenmandVolgtDeAfspraakVanFreedesktop() {
        val photo = file("foto's/vakantie één %.jpg")
        val trashed = trash.move(photo)!!
        assertEquals(trashFolder.resolve("files/vakantie één %.jpg"), trashed)
        assertTrue(!photo.exists() && trashed.exists())
        val info = Files.readAllLines(trashFolder.resolve("info/${trashed.name}.trashinfo"))
        assertEquals("[Trash Info]", info[0])
        assertEquals(
            "Path=" + java.net.URI(null, null, "$home/foto's/", null).rawPath.replace("'", "%27") +
                "vakantie%20%C3%A9%C3%A9n%20%25.jpg",
            info[1],
        )
        assertTrue(info[2].matches(Regex("""DeletionDate=\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d""")), info[2])
        assertEquals(
            "rwx------",
            java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(trashFolder)),
        )
    }

    @Test
    fun gelijkeNamenOverschrijvenElkaarNooit() {
        val names = listOf("a", "b", "c").map { trash.move(file("$it/foto.jpg", it))!! }
        assertEquals(listOf("foto.jpg", "foto.2.jpg", "foto.3.jpg"), names.map { it.name })
        assertEquals(listOf("a", "b", "c"), names.map { it.readText() })
        // Ligt er iets zonder regel over de herkomst, dan blijft ook dat staan.
        trashFolder.resolve("files/los.txt").writeText("van een ander")
        assertEquals("los.2.txt", trash.move(file("los.txt"))!!.name)
        assertEquals("van een ander", trashFolder.resolve("files/los.txt").readText())
        assertTrue(!trashFolder.resolve("info/los.txt.trashinfo").exists())
    }

    @Test
    fun terugzettenRuimtOokDeHerkomstOp() = runBlocking {
        val cleaner = Cleaner(folders.store, home, trash, runningApps = { emptySet() }, openFiles = { emptyList() })
        file("app/package.json")
        val module = file("app/node_modules/a.js")
        cleaner.trash(cleaner.find(minimumBytes = 1).items.single())
        assertEquals(1, trashFolder.resolve("info").listDirectoryEntries().size)
        cleaner.undo(cleaner.removals().single())
        assertTrue(module.exists())
        assertTrue(trashFolder.resolve("info").listDirectoryEntries().isEmpty())
    }

    @Test
    fun weigerenLaatAllesStaan() {
        val film = file("film.mov")
        home.resolve(".local").createDirectories()
        home.resolve(".local/share").writeText("geen map")
        assertNull(trash.move(film))
        assertTrue(film.exists())
    }

    /** /dev/shm is op Linux altijd een andere schijf dan de tijdelijke map. */
    @Test
    fun andereSchijfKrijgtEenEigenPrullenmand() {
        val disk = Path.of("/dev/shm")
        org.junit.Assume.assumeTrue(
            Files.isWritable(disk) && Files.getAttribute(disk, "unix:dev") != Files.getAttribute(home, "unix:dev"),
        )
        val user = Files.getAttribute(home, "unix:uid") as Int
        val own = disk.resolve(".Trash-$user")
        org.junit.Assume.assumeTrue("Er is al een prullenmand", !own.exists())
        val folder = Files.createTempDirectory(disk, "spacio-test")
        try {
            val film = folder.resolve("film.mov").apply { writeText("film") }
            assertEquals(own.resolve("files/film.mov"), LinuxTrash(trashFolder, user = { user }).move(film))
            assertTrue(
                "Path=${folder.name}/film.mov" in own.resolve("info/film.mov.trashinfo").readText(),
                "Op een andere schijf is het pad vanaf de bovenste map",
            )
        } finally {
            folder.deleteTree()
            own.deleteTree()
        }
    }

    @Test
    fun kenmerkenZijnGelijkAanDieVanJava() {
        val plain = file("a.bin", "x".repeat(10_000))
        Files.createLink(home.resolve("b.bin"), plain)
        Files.createSymbolicLink(home.resolve("c"), plain)
        home.resolve("map").createDirectories()
        val items = FolderReader.read(home.toString()).associateBy { it.name }
        assertEquals(Item.Type.Folder, items.getValue("map").type)
        assertEquals(Item.Type.Link, items.getValue("c").type)
        val item = items.getValue("a.bin")
        val java = Files.readAttributes(plain, "unix:ino,dev,nlink,size,lastModifiedTime")
        assertEquals(java["ino"], item.inode)
        assertEquals((java["dev"] as Long).toInt(), item.device)
        assertEquals(2, item.links)
        assertEquals(java["size"], item.size)
        assertEquals(Files.getLastModifiedTime(plain).toMillis(), item.modifiedMillis)
        assertTrue(item.allocated >= 10_000 && item.allocated % 512 == 0L)
    }

    @Test
    fun openBestandenKomenUitProc() {
        val film = file("film.mov")
        val reader =
            ProcessBuilder("sh", "-c", "exec sleep 30 < \"$1\"", "sh", "$film").directory(home.toFile()).start()
        val writer = ProcessBuilder("sh", "-c", "exec sleep 30 >> \"$1\"", "sh", "$film").start()
        try {
            Thread.sleep(300)
            val open = OpenFiles.now().filter { it.path == "$film" || it.path == "$home" }
            assertEquals(setOf(false, true), open.filter { !it.folder }.map { it.writing }.toSet())
            assertTrue(open.any { it.folder && it.program == "sleep" })
            assertEquals("sleep", OpenFiles.writer("$film", open))
        } finally {
            reader.destroyForcibly()
            writer.destroyForcibly()
        }
        assertNull(LinuxOpenFiles.now(home), "Zonder /proc is er geen antwoord")
    }

    @Test
    fun bekendePlekkenEnCachesVanLinux() = runBlocking {
        file(".cache/pip/http/a")
        file(".config/Code/CachedData/x/a")
        file(".local/share/containers/storage/a")
        val big = "x".repeat(1_000_000)
        repeat(51) { file(".cache/spotify/$it", big) }
        repeat(51) { file(".cache/evolution/$it", big) }
        val cleaner = Cleaner(folders.store, home, trash, runningApps = { emptySet() }, openFiles = { emptyList() })
        val items = cleaner.find(minimumBytes = 1).items.associateBy { it.path.removePrefix("$home/") }
        assertEquals(
            setOf(".cache/pip", ".config/Code/CachedData", ".local/share/containers/storage", ".cache/spotify"),
            items.keys,
        )
        assertEquals("podman system prune", items.getValue(".local/share/containers/storage").toolCommand)
        assertFailsWith<CheckFailed> {
            cleaner.trash(items.getValue(".cache/spotify").copy(path = "$home/.cache/evolution"))
        }
        cleaner.trash(items.getValue(".cache/pip"))
        assertTrue(!home.resolve(".cache/pip").exists())
    }

    @Test
    fun downloadsHeetInElkeTaalAnders() {
        file(
            ".config/user-dirs.dirs",
            "# uitleg\nXDG_DOWNLOAD_DIR=\"\$HOME/Téléchargements\"\nXDG_MUSIC_DIR=\"\$HOME/\"\n",
        )
        file("Téléchargements/app.deb")
        assertEquals("$home/Téléchargements", UserFolders(home.toString()).downloads)
        val cleaner = Cleaner(folders.store, home, trash, runningApps = { emptySet() })
        val item = runBlocking { cleaner.find(minimumBytes = 1) }.items.single()
        assertEquals(CleanGroup.Installers, item.group)
    }

    @Test
    fun instellingenVanGelijklopendeMappen() {
        file(".config/Nextcloud/nextcloud.cfg", "[Accounts]\n0\\Folders\\1\\localPath=$home/Wolk/\n")
        file(".local/state/syncthing/config.xml", "<configuration><folder path=\"~/Samen\"/></configuration>")
        val synced = SyncFolders.read(home.toString())
        assertEquals(SyncService.Nextcloud, synced.serviceOf("$home/Wolk/a"))
        assertEquals(SyncService.Syncthing, synced.serviceOf("$home/Samen/a"))
    }

    @Test
    fun prullenmandTeltMee() {
        trash.move(file("a.bin", "x".repeat(100_000)))
        assertTrue(MacSpace.trashBytes(home.toString())!! >= 100_000)
        assertNotNull(MacSpace.of(home.toString()).total.takeIf { it > 0 })
    }

    @Test
    fun gedeeldeMapUitDeBestandsbeheerder() {
        val folder = "/run/user/1000/gvfs/smb-share:server=nas.local,share=foto%27s%20oud,user=jan"
        assertEquals(
            NasShare("nas.local", "foto's oud", folder, "smb://jan@nas.local/foto's%20oud"),
            LinuxShares.parseDesktop(folder),
        )
        assertEquals(null, LinuxShares.parseDesktop("/run/user/1000/gvfs/mtp:host=telefoon"))
        assertEquals(null, LinuxShares.parseDesktop("/run/user/1000/gvfs/smb-share:server=nas"))
    }
}
