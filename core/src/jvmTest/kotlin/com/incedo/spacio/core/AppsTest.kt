package com.incedo.spacio.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppsTest {
    private val home: Path = Files.createTempDirectory("spacio-apps").toRealPath()
    private val now = System.currentTimeMillis()

    @AfterTest
    fun clean() {
        home.deleteTree()
    }

    private fun file(path: String, days: Long, bytes: Int = 100_000): Path = home.resolve(path).also {
        it.parent.createDirectories()
        it.writeText("x".repeat(bytes))
        Files.setLastModifiedTime(it, FileTime.fromMillis(now - days * DAY_MILLIS))
    }

    private fun app(name: String, id: String) {
        file("Applications/$name.app/Contents/MacOS/$name", 1)
        home.resolve("Applications/$name.app/Contents/Info.plist").writeText(
            """<?xml version="1.0"?><plist version="1.0"><dict><key>CFBundleIdentifier</key><string>$id</string><key>CFBundleExecutable</key><string>$name</string></dict></plist>""",
        )
    }

    private var registered: Set<String>? = setOf("com.a.een", "com.bekend.plugin")
    private val facts = object : AppFacts {
        override fun lastOpened(apps: List<String>) = apps.filter { "Spotlight" in it }.associateWith {
            now -
                3 * DAY_MILLIS
        }
        override fun team(app: String) = if ("Twee" in app || "Drie" in app) "ABCDEFGHIJ" else null
        override fun openPrograms() = listOf("$home/Applications/Open.app/Contents/MacOS/Open")
        override fun registeredIds() = registered
    }

    private fun find() = runBlocking { AppFinder(home, listOf(home.resolve("Applications")), facts, { now }).find() }

    @Test
    fun teltAllesBijDeJuisteApp() {
        onlyOn(Os.Mac)
        app("Een", "com.a.een")
        app("Twee", "com.b.twee")
        app("Drie", "com.b.drie")
        app("Open", "com.c.open")
        app("Spotlight", "com.c.spotlight")
        app("Spoorloos", "com.c.spoorloos")
        file("Library/Application Support/Een/projecten.db", 400)
        file("Library/Application Support/Een/Code Cache/js/x", 390)
        file("Library/Caches/com.a.een.ShipIt/x", 300)
        file("Library/Containers/com.b.twee/Data/Documents/x", 2)
        file("Library/Group Containers/ABCDEFGHIJ.Samen/x", 5)
        file("Library/Caches/com.weg.app/x", 500)
        file("Library/Caches/com.weg.vers/x", 5)
        file("Library/Caches/com.bekend.anders/x", 500)
        file("Library/Application Support/Raadsel/x", 500)
        file("Library/Application Support/com.apple.iets/x", 500)
        file("Library/Mail/x", 1)
        val result = find()
        val apps = result.apps.associateBy { it.name }
        val een = apps.getValue("Een")
        assertEquals(
            listOf(PartKind.App, PartKind.Cache, PartKind.Cache, PartKind.Data),
            een.parts.map { it.kind }.sortedBy { it.name },
        )
        assertEquals(AppUse.Rare, een.use(now))
        assertTrue(now - een.lastUsedMillis!! in 299 * DAY_MILLIS..301 * DAY_MILLIS)
        assertEquals(AppUse.Regular, apps.getValue("Twee").use(now))
        assertEquals(AppUse.Regular, apps.getValue("Open").use(now))
        assertEquals(AppUse.Regular, apps.getValue("Spotlight").use(now))
        assertNull(apps.getValue("Spoorloos").lastUsedMillis)
        assertEquals(AppUse.Unknown, apps.getValue("Spoorloos").use(now))
        val kinds = result.folders.associate { it.name to it.kind }
        assertEquals(LibraryKind.Leftover, kinds["com.weg.app"])
        assertEquals(LibraryKind.Unknown, kinds["com.weg.vers"], "Pas nog veranderd, dus misschien nog in gebruik")
        assertEquals(LibraryKind.Unknown, kinds["com.bekend.anders"], "macOS kent nog iets van deze maker")
        assertEquals(LibraryKind.Unknown, kinds["Raadsel"])
        assertEquals(LibraryKind.System, kinds["com.apple.iets"])
        assertEquals(LibraryKind.System, kinds["Mail"])
        assertEquals(listOf("Drie", "Twee"), result.folders.first { it.kind == LibraryKind.Shared }.users.sorted())
        registered = null
        assertTrue(
            find().folders.none { it.kind == LibraryKind.Leftover },
            "Zonder antwoord van macOS is niets een restant",
        )
    }

    @Test
    fun bewarenMetApps() {
        val scan = ScanResult(home.toString(), emptyList(), emptyMap(), emptyList(), 0, emptyList(), 1, 2)
        val state = SavedState(
            scan,
            Comparison(),
            null,
            AppsResult(
                listOf(InstalledApp("a.b", "B", "/x/B.app", listOf(AppPart("/x/B.app", PartKind.App, 9)), null)),
                listOf(LibraryFolder("/l/x", LibraryKind.Unknown, 3, 4, listOf("B"))),
                "/l",
                7,
            ),
        )
        val file = LastScan(home.resolve("last.bin"))
        file.save(state)
        assertEquals(state.apps, file.load()!!.apps)
        file.save(state.copy(apps = null))
        assertEquals(scan, file.load()!!.scan)
    }

    /** Een update mag niet om een hele nieuwe scan vragen, dus het resultaat van versie 1.9 blijft leesbaar. */
    @Test
    fun resultaatVanVersie19BlijftLeesbaar() {
        val path = home.resolve("oud.bin")
        val scan = ScanResult(home.toString(), emptyList(), emptyMap(), emptyList(), 0, emptyList(), 1, 2)
        val item = CleanItem(
            path = "/x/node_modules",
            group = CleanGroup.Projects,
            title = plain("x: node_modules"),
            what = plain("Alle pakketten"),
            effect = plain("Opnieuw"),
            safety = Safety.Safe,
            bytes = 5,
            fileCount = 1,
        )
        val state = SavedState(scan, Comparison(), CleanupResult(listOf(item), 1, 2, 3, emptyList()))
        LastScan(path).save(state)
        fun rewrite(change: (String) -> String) {
            val content = java.util.zip.GZIPInputStream(Files.newInputStream(path)).use { it.readAllBytes() }
            java.util.zip.GZIPOutputStream(Files.newOutputStream(path)).use {
                it.write(change(content.toString(Charsets.ISO_8859_1)).toByteArray(Charsets.ISO_8859_1))
            }
        }
        rewrite { it.replace("SP\u0000\u0002", "SP\u0000\u0001") }
        assertEquals(state, LastScan(path).load())
        rewrite { it.replace("SP\u0000\u0001", "SP\u0000\u0009") }
        assertEquals(null, LastScan(path).load())
    }
}
