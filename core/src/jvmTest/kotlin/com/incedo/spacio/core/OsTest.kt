package com.incedo.spacio.core

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regels per systeem die op elk systeem te controleren zijn. */
class OsTest {
    @Test
    fun eigenGegevensStaanPerSysteemOpDeGewonePlek() {
        fun folder(os: Os, vararg settings: Pair<String, String>) = Os.dataFolder("/h", os) { settings.toMap()[it] }
        assertEquals(Path.of("/h/Library/Application Support/com.incedo.spacio"), folder(Os.Mac))
        assertEquals(Path.of("/h/.local/share/com.incedo.spacio"), folder(Os.Linux))
        assertEquals(Path.of("/data/com.incedo.spacio"), folder(Os.Linux, "XDG_DATA_HOME" to "/data"))
        assertEquals(Path.of("/h/.local/share/com.incedo.spacio"), folder(Os.Linux, "XDG_DATA_HOME" to "data"))
        assertEquals(Path.of("/h/AppData/Local/com.incedo.spacio"), folder(Os.Windows))
    }

    /** Wat op de Mac bekend was, moet precies zo blijven. */
    @Test
    fun plekkenVanEenAnderSysteemBlijvenWeg() {
        val mac = knownPlacesOn(Os.Mac).map { it.path }
        assertTrue(
            "Library/Caches/pip" in mac && "Library/Developer/Xcode/DerivedData" in mac && ".nuget/packages" !in mac,
        )
        for (os in listOf(Os.Linux, Os.Windows)) {
            assertTrue(knownPlacesOn(os).none { it.path.startsWith("Library") || it.app == "Xcode" }, "$os")
        }
        assertTrue(knownPlacesOn(Os.Linux).none { it.path.startsWith("AppData") })
    }

    @Test
    fun nasUitDeLijstVanLinux() {
        assertEquals(
            NasShare("nas", "Mijn map", "/mnt/mijn nas", "smb://jan@nas/Mijn%20map"),
            LinuxShares.parse("""//nas/Mijn\040map /mnt/mijn\040nas cifs rw,username=jan,uid=1000 0 0"""),
        )
        assertEquals(
            NasShare("nas.local", "volume1/data", "/mnt/data", "nfs://nas.local/volume1/data"),
            LinuxShares.parse("nas.local:/volume1/data /mnt/data nfs4 rw,vers=4.2 0 0"),
        )
        assertNull(LinuxShares.parse("/dev/sda1 / ext4 rw 0 0"))
        assertNull(LinuxShares.parse("onzin"))
    }

    @Test
    fun appUitHetPadVanEenProgramma() {
        assertEquals("Visual Studio Code", Cleaner.appOf("/usr/share/code/code"))
        assertEquals("Android Studio", Cleaner.appOf("/opt/android-studio/jbr/bin/java"))
        assertEquals("JetBrains", Cleaner.appOf("C:\\Program Files\\JetBrains\\PyCharm\\bin\\pycharm64.exe"))
        assertNull(Cleaner.appOf("/usr/bin/bash"))
    }

    @Test
    fun tekstenNoemenHetJuisteSysteem() {
        fun text(language: String, key: String, os: Os, vararg args: Any) =
            Translation(language, Translations.of(language).entries, null, os).text(key, *args)
        assertEquals("Alles blijft op je Mac", text("nl", "promise.local", Os.Mac))
        assertEquals("Alles blijft op je PC", text("nl", "promise.local", Os.Linux))
        assertEquals("Show in Finder", text("en", "button.show_in_finder", Os.Mac))
        assertEquals("Show in folder", text("en", "button.show_in_finder", Os.Windows))
        assertEquals(
            "Windows kon Mac.txt niet naar de prullenmand verplaatsen.",
            text("nl", "trash.refused", Os.Windows, "Mac.txt").substringBefore(" Misschien"),
        )
        val apple = Regex("""(?<!\p{L})(Mac(?!h)|macOS|Finder)""")
        for (language in Translations.languages) {
            val translation = Translation(language, Translations.of(language).entries, null, Os.Linux)
            for ((key, entry) in translation.entries) {
                // Deze horen bij de Mac zelf of bij de Mac-versie van een tekst.
                if (key == "konan.what") continue
                val left = (entry.plurals.values + listOfNotNull(entry.text)).map {
                    Wording.adapt(
                        key,
                        it,
                        language,
                        Os.Linux,
                    )
                }
                assertTrue(left.none(apple::containsMatchIn), "$language, $key: $left")
            }
        }
    }

    @Test
    fun kenmerkenVanWindows() {
        val folder = 0x10
        val reparse = 0x400
        assertEquals(Item.Type.File, WindowsStat.typeOf(0x20, 0))
        assertEquals(Item.Type.Folder, WindowsStat.typeOf(folder, 0))
        val junction = 0xA0000003.toInt()
        val symbolic = 0xA000000C.toInt()
        for (tag in listOf(junction, symbolic)) {
            assertEquals(Item.Type.Link, WindowsStat.typeOf(folder or reparse, tag))
        }
        val oneDrive = 0x9000601A.toInt()
        assertEquals(Item.Type.Folder, WindowsStat.typeOf(folder or reparse, oneDrive))
        assertEquals(Item.Type.Other, WindowsStat.typeOf(reparse, 0x8000001B.toInt()))
        assertTrue(
            WindowsStat.isCloudOnly(0x400000) && WindowsStat.isCloudOnly(0x1000) && !WindowsStat.isCloudOnly(0x20),
        )
        assertEquals(0, WindowsStat.millis(116_444_736_000_000_000))
        assertEquals("\\\\?\\C:\\Users\\jan", WindowsApi.extended("C:/Users/jan"))
        assertEquals("\\\\?\\C:\\", WindowsApi.extended("C:"))
        assertEquals("\\\\?\\UNC\\nas\\data\\x", WindowsApi.extended("//nas/data/x"))
    }

    @Test
    fun nasOpWindows() {
        assertEquals(
            NasShare("nas", "Mijn map", "Z:/", "smb://nas/Mijn%20map"),
            WindowsShares.parse("\\\\nas\\Mijn map", "Z:/"),
        )
        assertEquals("//nas/data", WindowsShares.of("//nas/data/oud/foto.jpg")?.path)
        assertNull(WindowsShares.of("C:/Users/jan"))
        assertNull(WindowsShares.of("//nas"))
    }

    @Test
    fun windowsMappenZijnBeschermd() {
        val home = "C:/Users/jan"
        for (path in listOf(
            "C:/Windows/System32/x.dll",
            "c:/program files (x86)/Spel/a.exe",
            "D:/\$RECYCLE.BIN/S-1/\$R1.jpg",
            "$home/AppData/Roaming/x",
            "$home/NTUSER.DAT",
        )) {
            assertEquals(Protection.System, PathProtection.of(path, home), path)
        }
        assertEquals(Protection.Synced, PathProtection.of("$home/OneDrive - Bedrijf/x.docx", home))
        for (path in listOf("$home/Videos/film.mkv", "D:/Windowsfoto's/x.jpg")) {
            assertNull(PathProtection.of(path, home), path)
        }
    }
}
