package com.incedo.spacio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class CommandTest {
    @Test
    fun geeftUitvoerEnUitkomst() {
        onlyOn(Os.Mac, Os.Linux)
        val answer = assertNotNull(Command.run("/bin/sh", "-c", "echo hallo; echo fout >&2; exit 3"))
        assertEquals("hallo\n", answer.output.decodeToString())
        assertEquals(3, answer.exitCode)
        val both = assertNotNull(Command.run("/bin/sh", "-c", "echo hallo; echo fout >&2", withErrors = true))
        assertEquals("hallo\nfout\n", both.output.decodeToString())
        assertTrue(both.succeeded)
    }

    @Test
    fun stoptEenOpdrachtDieBlijftHangen() {
        onlyOn(Os.Mac, Os.Linux)
        val time = measureTime { assertNull(Command.run("/bin/sleep", "20", seconds = 1)) }
        assertTrue(time < 10.seconds, "Duurde $time")
    }

    @Test
    fun geenAntwoordAlsHetProgrammaNietBestaat() = assertNull(Command.run("/bestaat/niet"))
}
