package com.incedo.spacio.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileActionsTest {
    /** Een voorbeeld bekijken mag nooit een programma of script starten. */
    @Test
    fun alleenOnschuldigeSoortenGaanOpen() {
        assertTrue(listOf("/h/foto.JPG", "/h/film.mkv", "/h/brief.pdf").all(::isViewable))
        for (name in listOf("x.exe", "x.bat", "foto.jpg.lnk", "x.desktop", "x.sh", "x.html", "zonder")) {
            assertTrue(!isViewable("/h/$name"), name)
        }
    }

    @Test
    fun adresVoorVerkenner() {
        assertEquals("\\\\nas\\Mijn map", windowsAddress("smb://jan@nas/Mijn%20map"))
        assertEquals("\\\\192.168.1.20", windowsAddress("smb://192.168.1.20"))
    }
}
