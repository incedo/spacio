package com.incedo.spacio.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createDirectories
import kotlin.io.path.name
import kotlin.io.path.writeBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScanAndCompareTest {
    private val folders = TestFolders()
    private val scanner = Scanner(home = "/nergens")

    @AfterTest
    fun close() = folders.close()

    @Test
    fun hardeKoppelingTeltEenKeerEnSymbolischeLinkNiet() = runBlocking {
        val file = folders.file(folders.mac, "a.bin")
        Files.createLink(folders.mac.resolve("b.bin"), file)
        Files.createSymbolicLink(folders.mac.resolve("c.bin"), file)
        val scan = scanner.scan(folders.mac)
        assertEquals(2, scan.files.size)
        assertEquals(1, scan.counted.size)
        assertEquals(1, scan.skippedLinks)
        assertTrue(Comparer().compare(scan, null, folders.rules).duplicates.isEmpty())
    }

    @Test
    fun toegewezenRuimteStaatLosVanGrootte() = runBlocking {
        // Windows laat zulke lege stukken alleen weg als een programma daarom vraagt. Zie WindowsTest.
        onlyOn(Os.Mac, Os.Linux)
        java.io.RandomAccessFile(folders.mac.resolve("ijl.bin").toFile(), "rw").use { it.setLength(50_000_000) }
        val file = scanner.scan(folders.mac).files.single()
        assertEquals(50_000_000, file.size)
        assertTrue(file.allocated < file.size, "toegewezen: ${file.allocated}")
    }

    @Test
    fun onleesbareMapWordtGemeld() = runBlocking {
        onlyOn(Os.Mac, Os.Linux)
        val closed = Files.createDirectory(folders.mac.resolve("dicht"))
        folders.file(folders.mac, "open.txt")
        Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("---------"))
        try {
            val scan = scanner.scan(folders.mac)
            assertEquals(listOf(closed.slashed()), scan.unreadable)
            assertEquals(1, scan.files.size)
        } finally {
            Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("rwx------"))
        }
    }

    @Test
    fun annulerenLaatBestandenIntact() {
        val file = folders.file(folders.mac, "a.txt", "blijft")
        assertFailsWith<CancellationException> {
            runBlocking {
                coroutineScope {
                    cancel()
                    scanner.scan(folders.mac)
                }
            }
        }
        assertEquals("blijft", Files.readString(file))
    }

    @Test
    fun recentGewijzigdProjectIsActief() = runBlocking {
        folders.file(folders.mac, "app/package.json", ageDays = 400)
        folders.file(folders.mac, "app/src/a.js", ageDays = 2)
        folders.file(folders.mac, "app/groot.mov", ageDays = 400)
        folders.file(folders.mac, "los.mov", ageDays = 400)
        val active = scanner.scan(folders.mac).files.filter { it.inActiveProject }.map { it.name }.toSet()
        assertEquals(setOf("package.json", "a.js", "groot.mov"), active)
    }

    @Test
    fun alleenGelijkeInhoudIsDubbel() = runBlocking {
        folders.file(folders.mac, "Projecten/film.mov", "AAAA")
        folders.file(folders.mac, "Downloads/kopie.mov", "AAAA")
        folders.file(folders.mac, "Elders/film.mov", "BBBB")
        folders.file(folders.nas, "Archief/film.mov", "AAAA")
        val scan = scanner.scan(folders.mac)
        val result = Comparer(folders.store).compare(scan, scanner.scan(folders.nas), folders.rules)
        val group = result.duplicates.single()
        assertEquals(setOf("film.mov", "kopie.mov"), group.files.map { it.name }.toSet())
        assertTrue("Projecten" in group.suggestedKeep.path)
        assertFalse(result.nasCopies.keys.any { "Elders" in it })
        assertEquals(2, result.nasCopies.size)
        assertEquals(result, Comparer(folders.store).compare(scan, scanner.scan(folders.nas), folders.rules))
    }

    @Test
    fun verdwenenBestandIsOnzeker() = runBlocking {
        folders.file(folders.mac, "a.mov", "AAAA")
        val gone = folders.file(folders.mac, "b.mov", "AAAA")
        val scan = scanner.scan(folders.mac)
        Files.delete(gone)
        val result = Comparer().compare(scan, null, folders.rules)
        assertTrue(result.duplicates.isEmpty())
        assertEquals(gone.slashed(), result.uncertain.single().path)
    }

    @Test
    fun kleinereVersieVanEenFotoIsVergelijkbaar() = runBlocking {
        fun picture(name: String, width: Int, height: Int, mirrored: Boolean = false) {
            val image = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB)
            for (x in 0 until width) {
                for (y in 0 until height) {
                    val u = (if (mirrored) width - 1 - x else x).toDouble() / width
                    val v = y.toDouble() / height
                    val gray = (127 + 120 * Math.sin(u * 4) * Math.cos(v * 5)).toInt()
                    image.setRGB(x, y, gray * 0x010101)
                }
            }
            javax.imageio.ImageIO.write(image, "png", folders.mac.resolve(name).toFile())
        }
        picture("groot.png", 800, 600)
        picture("klein.png", 400, 300)
        picture("anders.png", 800, 600, mirrored = true)
        val result = Comparer().compare(scanner.scan(folders.mac), null, folders.rules)
        assertTrue(result.duplicates.isEmpty())
        val pair = result.similar.single()
        assertEquals(setOf("groot.png", "klein.png"), setOf(pair.first.name, pair.second.name))
    }

    @Test
    fun snelleLezerZietHetzelfdeAlsJava() {
        onlyOn(Os.Mac, Os.Linux)
        folders.file(folders.mac, "map/ünïcode bestand.txt", "x".repeat(9000))
        folders.file(folders.mac, "leeg.txt", "")
        Files.createSymbolicLink(folders.mac.resolve("link"), folders.mac)
        repeat(3000) { folders.file(folders.mac, "veel/bestand-$it", "$it") }
        for (folder in listOf(folders.mac, folders.mac.resolve("map"), folders.mac.resolve("veel"))) {
            val expected = Files.newDirectoryStream(folder).use { paths ->
                paths.map { path ->
                    val link = java.nio.file.LinkOption.NOFOLLOW_LINKS
                    val values = Files.readAttributes(path, "unix:size,ino,nlink,lastModifiedTime", link)
                    val file = Files.isRegularFile(path, link)
                    val time = (values["lastModifiedTime"] as java.nio.file.attribute.FileTime).toMillis()
                    listOf(
                        path.name,
                        values["ino"],
                        file,
                        if (file) values["size"] else null,
                        if (file) values["nlink"] else null,
                        time,
                    )
                }
            }
            val actual = FolderReader.read(folder.slashed()).map {
                val file = it.type == Item.Type.File
                listOf(
                    it.name,
                    it.inode,
                    file,
                    if (file) it.size else null,
                    if (file) it.links else null,
                    it.modifiedMillis,
                )
            }
            assertEquals(expected.toSet(), actual.toSet())
        }
    }

    @Test
    fun kleineBestandenTellenMeeZonderEigenRegel() = runBlocking {
        folders.file(folders.mac, "map/klein.txt", "x".repeat(5_000))
        folders.file(folders.mac, "map/groot.bin", "x".repeat(300_000))
        folders.file(folders.mac, "app/node_modules/a/groot.bin", "x".repeat(300_000))
        val all = scanner.scan(folders.mac)
        val scan = Scanner(home = "/nergens", smallFileBytes = 256_000).scan(folders.mac)
        assertEquals(listOf("groot.bin"), scan.files.map { it.name })
        assertEquals(all.totalAllocated, scan.totalAllocated)
        assertEquals(3, scan.fileCount)
        val tree = FileTree.build(scan, Comparison(), folders.rules)
        assertEquals(scan.totalAllocated, tree.bytes)
        assertFalse(tree.find("${folders.mac.slashed()}/app/node_modules")!!.selectable)
        assertTrue(tree.find("${folders.mac.slashed()}/map")!!.selectable)
    }

    @Test
    fun kloonLevertNietsOpEnRuimteDelenHoudtBeideBestanden() = runBlocking {
        onlyOn(Os.Mac)
        val content = "x".repeat(400_000)
        val keep = folders.file(folders.mac, "a.bin", content)
        val extra = folders.file(folders.mac, "b.bin", content, ageDays = 50)
        val before = scanner.scan(folders.mac)
        val group = Comparer().compare(before, null, folders.rules).duplicates.single()
        assertTrue(group.extraBytes >= 400_000)
        val modified = Files.getLastModifiedTime(extra)
        folders.archiver.shareDuplicate(
            before.files.single { it.name == "b.bin" },
            before.files.single { it.name == "a.bin" },
            folders.rules,
        )
        assertEquals(content, Files.readString(extra))
        assertEquals(content, Files.readString(keep))
        assertEquals(modified, Files.getLastModifiedTime(extra))
        assertEquals(
            setOf("a.bin", "b.bin"),
            Files.list(folders.mac).use { it.map { path -> path.name }.toList().toSet() },
        )
        assertTrue(Files.exists(folders.trashFolder.resolve("b.bin")))
        assertEquals(
            0,
            Comparer().compare(scanner.scan(folders.mac), null, folders.rules).duplicates.single().extraBytes,
        )
    }

    @Test
    fun macOSLeestHeicEnDeKleurenKloppen() {
        onlyOn(Os.Mac)
        val image = java.awt.image.BufferedImage(400, 200, java.awt.image.BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            color = java.awt.Color.RED
            fillRect(0, 0, 400, 100)
            color = java.awt.Color.BLUE
            fillRect(
                0,
                100,
                400,
                100,
            )
            dispose()
        }
        val png = folders.mac.resolve("a.png").toFile()
        javax.imageio.ImageIO.write(image, "png", png)
        val heic = folders.mac.resolve("a.heic").slashed()
        assertEquals(
            0,
            ProcessBuilder("sips", "-s", "format", "heic", "$png", "--out", heic).redirectErrorStream(true).start().apply {
                inputStream.readAllBytes()
            }.waitFor(),
        )
        val picture = MacImages.read(heic, 100)!!
        assertEquals(400 to 200, picture.width to picture.height)
        assertEquals(100 to 50, picture.image.width to picture.image.height)
        val top = java.awt.Color(picture.image.getRGB(50, 5))
        val bottom = java.awt.Color(picture.image.getRGB(50, 45))
        assertTrue(top.red > 180 && top.blue < 80, "$top")
        assertTrue(bottom.blue > 180 && bottom.red < 80, "$bottom")
        assertEquals(null, MacImages.read(folders.file(folders.mac, "tekst.png", "geen beeld").toString(), 100))
    }

    @Test
    fun eenLosProjectbestandZetGeenAlgemeneMapOpSlot() = runBlocking {
        folders.file(folders.mac, "package.json", "{}")
        folders.file(folders.mac, "Movies/Bruiloft.fcpbundle/x.mov", "x")
        folders.file(folders.mac, "Movies/nieuw.mov", "nieuw", ageDays = 1)
        folders.file(folders.mac, "Projecten/a/package.json", "{}")
        folders.file(folders.mac, "Projecten/a/b.txt", "b", ageDays = 1)
        val files = Scanner(home = folders.mac.slashed(), smallFileBytes = 0).scan(folders.mac).files.associateBy {
            it.name
        }
        assertEquals(false, files.getValue("nieuw.mov").inActiveProject)
        assertEquals(true, files.getValue("b.txt").inActiveProject)
    }

    /** Nodig: ffmpeg. Zonder ffmpeg slaat deze test zichzelf over. */
    @Test
    fun eenKleinereExportVanEenVideoWordtHerkend() = runBlocking {
        val ffmpeg =
            listOf("/opt/homebrew/bin/ffmpeg", "/usr/local/bin/ffmpeg").find { java.io.File(it).exists() }
                ?: return@runBlocking
        fun make(name: String, source: String, vararg options: String) {
            val target = folders.mac.resolve(name).slashed()
            assertEquals(
                0,
                ProcessBuilder(ffmpeg, "-loglevel", "error", "-f", "lavfi", "-i", source, *options, "-pix_fmt", "yuv420p", target).redirectErrorStream(
                    true,
                ).start().apply { inputStream.readAllBytes() }.waitFor(),
            )
        }
        make("opname é.mov", "mandelbrot=size=1280x720:rate=25", "-t", "4", "-c:v", "libx264")
        make("export.mp4", "mandelbrot=size=1280x720:rate=25", "-t", "4", "-vf", "scale=640:360", "-c:v", "libx264", "-crf", "32", "-g", "13")
        make("anders.mp4", "testsrc2=size=640x360:rate=25", "-t", "4", "-c:v", "libx264")
        assertEquals(4.0, MacVideos.duration(folders.mac.resolve("export.mp4").slashed())!!, .1)
        assertEquals(null, MacVideos.duration(folders.file(folders.mac, "nep.mp4", "geen video").toString()))
        val scan = Scanner(home = "/nergens").scan(folders.mac)
        val pair = Comparer().compare(scan, null, Rules(emptySet(), ArchiveFilter(), 0)).similar.single()
        assertEquals(setOf("opname é.mov", "export.mp4"), setOf(pair.first.name, pair.second.name))
        assertEquals("0:04", pair.firstLabel)
    }

    @Test
    fun delenWeigertAlsDeInhoudVerschilt() = runBlocking {
        onlyOn(Os.Mac)
        folders.file(folders.mac, "a.bin", "AAAA")
        val extra = folders.file(folders.mac, "b.bin", "BBBB")
        val files = scanner.scan(folders.mac).files
        assertFailsWith<CheckFailed> {
            folders.archiver.shareDuplicate(
                files.single { it.name == "b.bin" },
                files.single { it.name == "a.bin" },
                folders.rules,
            )
        }
        assertEquals("BBBB", Files.readString(extra))
        assertEquals(2, Files.list(folders.mac).use { it.count() })
    }

    @Test
    fun hangendeVideoHoudtNietsOp() = runBlocking {
        onlyOn(Os.Mac)
        folders.file(folders.mac, "Movies/a.mov", "video een")
        folders.file(folders.mac, "Movies/b.mov", "video twee")
        folders.file(folders.mac, "Movies/c.bin", "gelijk")
        folders.file(folders.mac, "Movies/d.bin", "gelijk")
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val stuck = object : SimilarVideos.Answer {
            override fun seconds(path: String): Double? {
                asked.incrementAndGet()
                // Net als een aanroep naar macOS trekt dit zich niets aan van afbreken.
                while (true) {
                    try {
                        Thread.sleep(60_000)
                    } catch (_: InterruptedException) { }
                }
            }
            override fun frames(path: String): List<Long?>? = null
        }
        val scan = scanner.scan(folders.mac)
        val comparer = Comparer(folders.store, patienceMillis = 200, videos = stuck)
        var exact: Comparison? = null
        val result = kotlinx.coroutines.withTimeout(10_000) {
            comparer.compare(
                scan,
                null,
                folders.rules,
                onExact = { exact = it },
            )
        }
        assertEquals(1, exact!!.duplicates.size)
        assertEquals(listOf("a.mov", "b.mov"), result.uncertain.map { it.path.substringAfterLast('/') })
        assertTrue(result.similarDone)
        // De volgende scan wacht er niet opnieuw op.
        comparer.compare(scan, null, folders.rules)
        assertEquals(2, asked.get())
        // Stoppen werkt ook midden in een aanroep die nooit terugkomt.
        val running = launch(kotlinx.coroutines.Dispatchers.IO) {
            Comparer(patienceMillis = 600_000, videos = stuck).compare(
                scan,
                null,
                folders.rules,
            )
        }
        while (asked.get() < 4) kotlinx.coroutines.delay(10)
        kotlinx.coroutines.withTimeout(2_000) { running.cancelAndJoin() }
    }

    @Test
    fun zelfdeBeginMiddenEnEindIsNogNietGelijk() = runBlocking {
        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        val folder = folders.mac.resolve("Movies").createDirectories()
        folder.resolve("a.bin").writeBytes(bytes)
        folder.resolve("b.bin").writeBytes(bytes)
        folder.resolve("c.bin").writeBytes(bytes.copyOf().also { it[60_000] = 99 })
        assertEquals(Content.sample(folder.resolve("a.bin")), Content.sample(folder.resolve("c.bin")))
        val group = Comparer().compare(scanner.scan(folders.mac), null, folders.rules).duplicates.single()
        assertEquals(setOf("a.bin", "b.bin"), group.files.map { it.name }.toSet())
    }
}
