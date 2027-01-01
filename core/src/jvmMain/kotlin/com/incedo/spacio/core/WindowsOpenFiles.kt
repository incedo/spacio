package com.incedo.spacio.core

import com.sun.jna.Memory
import com.sun.jna.ptr.IntByReference

/**
 * Windows geeft geen lijst van alle open bestanden. Het weigert wel om een map te verplaatsen waarin iets open staat,
 * en het vertelt per bestand of een ander programma het vasthoudt.
 */
internal object WindowsOpenFiles {
    private val unknown = Program(null)

    /** Het programma dat iets vasthoudt. De naam is null als Windows die niet geeft. */
    class Program(val name: String?)

    /** Wie dit bestand nu kan wijzigen. Alleen lezen, zoals een film afspelen, is geen bezwaar. */
    fun writer(path: String): Program? {
        val share = WindowsApi.SHARE_READ or WindowsApi.SHARE_DELETE
        return if (WindowsApi.isHeld(path, WindowsApi.READ_DATA, share)) program(path) else null
    }

    /** Of er een programma in deze map draait. Zo'n programma houdt de map zelf vast. */
    fun runsIn(folder: String): Boolean = WindowsApi.isHeld(folder, WindowsApi.DELETE, WindowsApi.SHARE_ALL)

    private fun program(path: String): Program {
        val api = WindowsApi.restartManager
        val session = IntByReference()
        if (api.RmStartSession(session, 0, Memory(KEY_BYTES).apply { clear() }) != 0) return unknown
        try {
            val windows = path.replace('/', '\\')
            val text = Memory((windows.length + 1) * 2L).apply { setWideString(0, windows) }
            val paths = Memory(com.sun.jna.Native.POINTER_SIZE.toLong()).apply { setPointer(0, text) }
            if (api.RmRegisterResources(session.value, 1, paths, 0, null, 0, null) != 0) return unknown
            val count = IntByReference(MOST)
            val found = Memory(MOST * PROCESS_BYTES).apply { clear() }
            val answer = api.RmGetList(session.value, IntByReference(), count, found, IntByReference())
            if (answer != 0 || count.value == 0) return unknown
            // De tekst moet blijven bestaan tot Windows klaar is met lezen.
            java.lang.ref.Reference.reachabilityFence(text)
            return Program(found.getWideString(NAME).ifBlank { null })
        } finally {
            api.RmEndSession(session.value)
        }
    }

    private const val MOST = 16
    private const val KEY_BYTES = 66L
    private const val PROCESS_BYTES = 668L
    private const val NAME = 12L
}
