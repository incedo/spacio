package com.incedo.spacio.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Mappen die gelijklopen met een andere plek, met nagemaakte instellingen in dezelfde vorm als die van de programma's.
 */
class SyncFoldersTest {
    private val folders = TestFolders()
    private val home = folders.mac.toString()
    private val later = { System.currentTimeMillis() + 200 * DAY_MILLIS }
    private val cleaner = Cleaner(
        folders.store,
        folders.mac,
        folders.trash,
        now = later,
        runningApps = { emptySet() },
        openFiles = { emptyList() },
    )

    @AfterTest
    fun close() = folders.close()

    private fun settings(path: String, content: String) = folders.mac.resolve(path).also {
        it.parent.createDirectories()
    }.writeText(content)
    private fun iCloud() =
        folders.mac.resolve("Library/Mobile Documents/com~apple~CloudDocs/Documents").createDirectories()
    private fun service(path: String) = SyncFolders.read(home).serviceOf("$home/$path")
    private fun quiet() = runBlocking { cleaner.find(minimumBytes = 1) }.items.single {
        it.group ==
            CleanGroup.QuietProjects
    }

    private fun project(path: String) {
        folders.file(folders.mac, "$path/package.json")
        folders.file(folders.mac, "$path/package-lock.json")
        folders.file(folders.mac, "$path/node_modules/a.js")
        folders.file(folders.mac, "$path/.gitignore", "node_modules\n")
        for (arguments in listOf(listOf("init", "-b", "main"), listOf("add", "."), listOf("commit", "-m", "begin"))) {
            val command =
                listOf("git", "-C", "$home/$path", "-c", "user.name=t", "-c", "user.email=t@example.com") + arguments
            assertEquals(
                0,
                ProcessBuilder(command).redirectErrorStream(true).start().apply { inputStream.readAllBytes() }.waitFor(),
            )
        }
    }

    @Test
    fun stilProjectInICloudWaarschuwtEnKanDaarnaWeg() {
        project("Documents/werk")
        iCloud()
        val items = runBlocking { cleaner.find(minimumBytes = 1) }.items
        val item = items.single { it.group == CleanGroup.QuietProjects }
        assertTrue(item.caution.nl.startsWith(SyncService.ICloud.caution.nl), item.caution.nl)
        assertEquals(1, item.caution.nl.split(SyncService.ICloud.caution.nl).size - 1)
        // Pakketten zijn opnieuw te maken, dus daar is geen waarschuwing nodig.
        assertNull(items.single { it.group == CleanGroup.Projects }.caution)
        runBlocking { cleaner.trash(item) }
        assertTrue(!folders.mac.resolve("Documents/werk").exists())
    }

    @Test
    fun koppelingNaHetZoekenHoudtWeggooienTegen() {
        project("Documents/werk")
        val item = quiet()
        iCloud()
        assertFailsWith<CheckFailed> { runBlocking { cleaner.trash(item) } }
        assertTrue(folders.mac.resolve("Documents/werk/.git").exists())
    }

    @Test
    fun projectMetEenGekoppeldeMapErinWaarschuwtOok() {
        project("werk")
        settings(".dropbox/info.json", """{"personal": {"path": "$home/werk/gedeeld", "host": 1}}""")
        assertTrue(quiet().caution.nl.startsWith(SyncService.Dropbox.caution.nl))
    }

    @Test
    fun losBestandInICloudBlijftStaanOokAlsDeScanOudIs() {
        val film = folders.file(folders.mac, "Documents/film.mov")
        val copy = folders.file(folders.mac, "Movies/film.mov", film.readText())
        val files = runBlocking { Scanner(home = home).scan(folders.mac) }.files
        val entry = files.single { it.path == film.toString() }
        val keep = files.single { it.path == copy.toString() }
        assertNull(entry.protection)
        iCloud()
        val archiver = Archiver(folders.store, folders.trash, home = home, openFiles = { emptyList() })
        for (attempt in listOf<suspend () -> Unit>(
            { cleaner.trashFile(entry, folders.rules) },
            { archiver.trashDuplicate(entry, keep, folders.rules) },
            { archiver.shareDuplicate(entry, keep, folders.rules) },
        )) {
            assertTrue("iCloud" in assertFailsWith<CheckFailed> { runBlocking { attempt() } }.explanation.nl)
        }
        assertTrue(film.exists() && folders.trashFolder.listDirectoryEntries().isEmpty())
    }

    @Test
    fun leestZelfgekozenMappen() {
        settings(
            ".dropbox/info.json",
            """{"personal": {"path": "$home/wolk", "host": 1}, "business": {"path": "$home/zaak"}}""",
        )
        settings(
            "Library/Application Support/Syncthing/config.xml",
            """<configuration version="37"><folder id="a" path="~/delen/"/><folder id="b" path="$home/foto's"/><defaults><folder id="" path="~"/></defaults></configuration>""",
        )
        settings(
            "Library/Preferences/Nextcloud/nextcloud.cfg",
            "[Accounts]\n0\\Folders\\1\\localPath=$home/server/\n0\\Folders\\1\\targetPath=/\n0\\FoldersWithPlaceholders\\2\\localPath=\"$home/caf\\xe9, zaak/\"\n",
        )
        settings(
            "Library/Containers/com.nextcloud.desktopclient/Data/Library/Preferences/Nextcloud/nextcloud.cfg",
            "0\\Folders\\1\\localPath=$home/nieuw/\n",
        )
        assertEquals(
            mapOf(
                "wolk/a" to SyncService.Dropbox, "zaak" to SyncService.Dropbox, "delen/a" to SyncService.Syncthing,
                "foto's/a" to SyncService.Syncthing,
                "server/a" to SyncService.Nextcloud, "café, zaak/a" to SyncService.Nextcloud,
                "nieuw/a" to SyncService.Nextcloud, "gewoon" to null, "wolkje" to null,
            ),
            listOf(
                "wolk/a", "zaak", "delen/a", "foto's/a", "server/a", "café, zaak/a", "nieuw/a", "gewoon", "wolkje",
            ).associateWith(::service),
        )
        folders.file(folders.mac, "wolk/film.mov")
        assertEquals(
            Protection.Synced,
            runBlocking { Scanner(home = home).scan(folders.mac) }.files.single { it.name == "film.mov" }.protection,
        )
    }

    @Test
    fun onleesbareInstellingenBeschermenDeGewoneMap() {
        settings(".dropbox/info.json", "onzin {{{")
        settings("Library/Application Support/Syncthing/config.xml", "onzin")
        assertEquals(setOf("$home/Dropbox", "$home/Sync"), SyncFolders.read(home).paths)
    }

    @Test
    fun herkentVasteMapnamenEnKoppelingen() {
        assertEquals(SyncService.Other, service("OneDrive/werk"))
        assertEquals(SyncService.ICloud, service("Library/Mobile Documents/x"))
        assertEquals(SyncService.Dropbox, service("Dropbox/x"))
        val real = folders.mac.resolve("echt").createDirectories()
        Files.createSymbolicLink(folders.mac.resolve("kort"), real)
        settings(".dropbox/info.json", """{"personal": {"path": "$home/kort"}}""")
        assertEquals(SyncService.Dropbox, service("echt/a"))
    }

    @Test
    fun ruimteDelenStaatInHetOverzichtEnKanTerug() = runBlocking {
        onlyOn(Os.Mac)
        val content = "x".repeat(400_000)
        val keep = folders.file(folders.mac, "a.bin", content)
        val extra = folders.file(folders.mac, "b.bin", content)
        val old = Fingerprint.of(extra)!!.fileId
        val files = Scanner(home = home).scan(folders.mac).files
        // Zoals de echte prullenmand: een tweede bestand met dezelfde naam krijgt een andere naam.
        val trash = Trash { path ->
            Files.move(
                path,
                folders.trashFolder.resolve("${folders.trashFolder.listDirectoryEntries().size}-${path.fileName}"),
            )
        }
        val archiver = Archiver(folders.store, trash, home = home, openFiles = { emptyList() })
        val cleaner = Cleaner(
            folders.store,
            folders.mac,
            trash,
            runningApps = { emptySet() },
            openFiles = { emptyList() },
        )
        archiver.shareDuplicate(files.single { it.name == "b.bin" }, files.single { it.name == "a.bin" }, folders.rules)
        val removal = cleaner.removals().single()
        assertEquals(extra.toString(), removal.path)
        assertTrue(Path(removal.trashedPath).exists() && Fingerprint.of(extra)!!.fileId != old)

        // Is het bestand intussen aangepast, dan blijft de nieuwe inhoud staan.
        extra.writeText("nieuw")
        assertFailsWith<CheckFailed> { cleaner.undo(removal) }
        assertEquals("nieuw", extra.readText())

        extra.writeText(content)
        cleaner.undo(removal)
        assertEquals(old, Fingerprint.of(extra)!!.fileId)
        assertEquals(content, extra.readText())
        assertTrue(cleaner.removals().isEmpty() && keep.exists())
        assertEquals(
            1,
            folders.trashFolder.listDirectoryEntries().size,
            "Het vervangen exemplaar ligt in de prullenmand en is niet gewist",
        )
    }

    @Test
    fun kenmerkenZijnOokOpEenIntelMacTeLezen() {
        onlyOn(Os.Mac)
        assertEquals("lstat", MacStat.functionName("aarch64"))
        assertEquals("lstat\$INODE64", MacStat.functionName("x86_64"))
        assertFailsWith<java.io.IOException> { MacStat.read(Path.of("$home/bestaat-niet"), 0) }
    }
}
