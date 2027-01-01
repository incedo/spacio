package com.incedo.spacio.core

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.UserDefinedFileAttributeView
import java.util.concurrent.CountDownLatch
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NasTest {
    private val folders = TestFolders()
    private val home = folders.mac.toString()
    private val storage: (Path) -> String = { folders.base.relativize(it).getName(0).toString() }

    @AfterTest
    fun close() = folders.close()

    /** Zo legt Qsync zijn koppelingen vast, hier als leesbare plist met dezelfde velden. */
    private fun pair(vararg paths: String) = folders.mac.resolve(".Qsync/NAS").createDirectories().resolve(
        "qsNASPairListInfo",
    ).writeText(
        """<?xml version="1.0" encoding="UTF-8"?><!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd"><plist version="1.0"><dict><key>${'$'}objects</key><array>""" +
            paths.joinToString("") { "<string>$it</string>" } + "</array></dict></plist>",
    )

    private fun scan() = runBlocking { Scanner(home = home).scan(folders.mac) }
    private val rules = Rules(emptySet(), ArchiveFilter(1, 180), System.currentTimeMillis())
    private fun propose(comparison: Comparison = Comparison()) = NasProposal.of(scan(), comparison, rules, home) {
        LastUse.of(it.path)
    }

    @Test
    fun voorstelLaatStaanWatNietMeeMoet() {
        for (path in listOf(
            "Movies/oud.mov", "Movies/Exports/film.mp4", "Downloads/app.dmg", "Documents/map.zip", "Documents/raar.xyz",
            "Pictures/Photos Library.photoslibrary/originals/a.mov", "Music/Music/Media/lied.wav",
            "Documents/klanten.sqlite",
            "werk/site/package.json", "werk/site/public/film.mp4", "werk/site/node_modules/a.mp4",
            "data/klant/opname.mov", "Downloads/half.crdownload",
        )) {
            folders.file(folders.mac, path)
        }
        folders.file(folders.mac, "Movies/nieuw.mov", ageDays = 20)
        pair("$home/data", "/data")

        val proposal = propose()
        assertEquals(
            mapOf(
                "oud.mov" to MoveKind.Videos,
                "film.mp4" to MoveKind.Exports,
                "app.dmg" to MoveKind.Installers,
                "map.zip" to MoveKind.Archives,
                "raar.xyz" to MoveKind.Other,
            ),
            proposal.items.associate { it.file.name to it.kind },
        )
        assertEquals(StayReason.entries, proposal.stays.map { it.first })
        assertEquals(proposal.items.filter { it.kind != MoveKind.Other }.sumOf { it.file.allocated }, proposal.bytes)
        assertEquals(MoveKind.Other, proposal.groups.last().first)
    }

    @Test
    fun onlangsGeopendBlijftStaan() {
        onlyOn(Os.Mac)
        val film = folders.file(folders.mac, "Movies/oud.mov")
        assertEquals(1, propose().items.size)
        val view = Files.getFileAttributeView(film, UserDefinedFileAttributeView::class.java)
        view.write(
            "com.apple.lastuseddate#PS",
            ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putLong(System.currentTimeMillis() / 1000 - 86400).putLong(
                0,
            ).flip(),
        )
        assertEquals(0, propose().items.size)
    }

    @Test
    fun extraKopieStaatNietInHetVoorstel() {
        val a = folders.file(folders.mac, "Movies/a.mov", "zelfde")
        folders.file(folders.mac, "Movies/map/b.mov", "zelfde")
        val files = scan().files
        val keep = files.single { it.path == a.toString() }
        assertEquals(
            listOf(keep),
            propose(Comparison(duplicates = listOf(DuplicateGroup("h", files, keep, plain(""))))).items.map { it.file },
        )
    }

    @Test
    fun qsyncMapIsBeschermd() {
        val inside = folders.file(folders.mac, "data/film.mov")
        val ready = folders.file(folders.mac, "Movies/film.mov", "film").let { source ->
            folders.file(folders.backup, "film.mov", "film")
            val archiver = Archiver(folders.store, folders.trash, storageOf = storage, home = home)
            val task = runBlocking { archiver.prepare(folders.task(source), folders.places) }
            assertEquals(TaskState.Ready, task.state, task.message.nl)
            // Pas na het klaarzetten gekoppeld: dan mag het origineel alsnog niet weg.
            pair("$home/data", "$home/Movies", "/data")
            runBlocking { archiver.confirm(task, folders.places, rules) }.also { assertTrue(source.exists()) }
        }
        assertEquals(TaskState.Failed, ready.state)
        val file = scan().files.single { it.path == inside.toString() }
        assertEquals(Protection.Synced, file.protection)
        assertNotNull(rules.cleanupBlocker(file))
        val cleaner = Cleaner(folders.store, folders.mac, folders.trash, runningApps = { emptySet() })
        assertFailsWith<CheckFailed> { runBlocking { cleaner.trashFile(file.copy(protection = null), rules) } }
        assertTrue(inside.exists() && folders.trashFolder.listDirectoryEntries().isEmpty())
    }

    @Test
    fun onleesbareKoppellijstBeschermtDeVasteMap() {
        folders.mac.resolve(".Qsync/NAS").createDirectories().resolve("qsNASPairListInfo").writeText("onzin {{{")
        assertEquals(setOf("$home/Qsync"), Qsync.localFolders(home))
    }

    @Test
    fun gesynchroniseerdeNasMapIsGeenBestemming() {
        pair("$home/data", "/data", "/home/.Qsync")
        val shares = listOf(
            NasShare("nas", "Data", "/Volumes/Data", "smb://nas/Data"),
            NasShare("nas", "Archief", "/Volumes/Archief", "smb://nas/Archief"),
        )
        assertNotNull(NasShares.syncProblem(Path.of("/Volumes/Data/oud"), home, shares))
        assertNotNull(NasShares.syncProblem(Path.of("$home/data/kopie"), home, shares))
        assertNull(NasShares.syncProblem(Path.of("/Volumes/Archief/oud"), home, shares))
    }

    @Test
    fun leestVerbondenMappenEnAdressen() {
        assertEquals(
            NasShare("nas.local", "Mijn map", "/Volumes/Mijn map", "smb://jan@nas.local/Mijn%20map"),
            NasShares.parse("//jan@nas.local/Mijn%20map on /Volumes/Mijn map (smbfs, nodev, nosuid, mounted by jan)"),
        )
        assertEquals("smb://jan@nas/x", NasShares.parse("//jan:geheim@nas/x on /Volumes/x (smbfs, nodev)")?.address)
        assertNull(NasShares.parse("/dev/disk3s1s1 on / (apfs, sealed, local)"))
        assertEquals("smb://192.168.1.10", NasShares.address(" 192.168.1.10 "))
        assertEquals("smb://nas/Mijn%20map", NasShares.address("smb://nas/Mijn map/"))
        for (bad in listOf("", "file:///etc", "nas; rm -rf", "-R", "http://x")) assertNull(NasShares.address(bad), bad)
    }

    @Test
    fun stilleNasHoudtDeAppNietVast() {
        val source = folders.file(folders.mac, "film.mov", "de film")
        folders.file(folders.backup, "film.mov", "de film")
        val stuck = CountDownLatch(1)
        var block = true
        val archiver = Archiver(
            folders.store,
            folders.trash,
            storageOf = {
                if (block && it.startsWith(folders.nas)) stuck.await()
                storage(it)
            },
            patienceMillis = 300,
        )
        val task = runBlocking { withTimeout(10_000) { archiver.prepare(folders.task(source), folders.places) } }
        assertEquals(TaskState.Failed, task.state)
        assertTrue("geen antwoord" in task.message.nl)
        // Komt de NAS later terug, dan mag het opgegeven werk niets meer vastleggen.
        stuck.countDown()
        Thread.sleep(500)
        assertEquals(TaskState.Failed, folders.store.tasks().single().state)
        assertTrue(source.exists() && !folders.nas.resolve("film.mov").exists())
        block = false
        assertEquals(TaskState.Ready, runBlocking { archiver.prepare(task, folders.places) }.state)
    }

    @Test
    fun stilleNasBijBevestigenVerplaatstLaterNiets() {
        val source = folders.file(folders.mac, "film.mov", "de film")
        folders.file(folders.backup, "film.mov", "de film")
        val stuck = CountDownLatch(1)
        var block = false
        val archiver = Archiver(
            folders.store,
            folders.trash,
            storageOf = {
                if (block && it.startsWith(folders.nas)) stuck.await()
                storage(it)
            },
            patienceMillis = 300,
        )
        val ready = runBlocking { archiver.prepare(folders.task(source), folders.places) }
        block = true
        assertEquals(
            TaskState.Failed,
            runBlocking { withTimeout(10_000) { archiver.confirm(ready, folders.places, rules) } }.state,
        )
        stuck.countDown()
        Thread.sleep(500)
        assertTrue(source.exists() && folders.trashFolder.listDirectoryEntries().isEmpty())
        assertEquals(TaskState.Failed, folders.store.tasks().single().state)
    }

    @Test
    fun stoppenWachtNietOpEenStilleNas() = runBlocking {
        val source = folders.file(folders.mac, "film.mov", "de film")
        val stuck = CountDownLatch(1)
        val archiver = Archiver(
            folders.store,
            folders.trash,
            storageOf = {
                if (it.startsWith(folders.nas)) stuck.await()
                storage(it)
            },
        )
        val job = launch { archiver.prepare(folders.task(source), folders.places) }
        delay(300)
        withTimeout(8_000) { job.cancelAndJoin() }
        stuck.countDown()
        assertEquals(TaskState.Waiting, folders.store.tasks().single().state)
        assertTrue(source.exists())
    }
}
