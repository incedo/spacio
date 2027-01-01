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
}
