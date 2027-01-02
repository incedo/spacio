package com.incedo.spacio.core

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Een bestand of map die een programma nu openhoudt. [folder] betekent dat het programma in deze map draait. */
class OpenFile(val program: String, val path: String, val folder: Boolean = false, val writing: Boolean = false)

/** Vraagt het systeem welke bestanden programma's van deze gebruiker openhouden. Duurt ongeveer een halve seconde. */
object OpenFiles {
    // Deze horen bij macOS en lezen overal even mee. Ze hebben er geen last van als iets verdwijnt.
    private val harmless = listOf("mdworker", "mds", "QuickLook", "fileproviderd", "bird", "cloudd", "Finder", "lsof")

    fun now(): List<OpenFile> = when (Os.current) {
        Os.Mac -> fromLsof()

        Os.Linux -> LinuxOpenFiles.now() ?: throw CheckFailed(msg("open_files.unknown"))

        // Windows geeft geen lijst. Daar vraagt de app het per onderdeel, zie [requireNoWriter] en [WindowsOpenFiles].
        Os.Windows -> emptyList()
    }

    private fun fromLsof(): List<OpenFile> {
        val own = ProcessHandle.current().pid().toString()
        val process = ProcessBuilder(
            "/usr/sbin/lsof", "-w", "-b", "-n", "-P", "+c", "0", "-u",
            System.getProperty("user.name"),
            "-F", "pcfan",
        )
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        var tooLate = false
        val limit = CompletableFuture.runAsync(
            {
                tooLate = true
                process.destroyForcibly()
            },
            CompletableFuture.delayedExecutor(15, TimeUnit.SECONDS),
        )
        val found = ArrayList<OpenFile>()
        var id = ""
        var program = ""
        var kind = ""
        var access = ""
        try {
            process.inputStream.bufferedReader().forEachLine { line ->
                val value = line.drop(1)
                when (line.firstOrNull()) {
                    'p' -> id = value

                    'c' -> program = value

                    'f' -> {
                        kind = value
                        access = ""
                    }

                    'a' -> access = value

                    'n' -> if (value.startsWith("/") && id != own && harmless.none { program.startsWith(it) }) {
                        found += OpenFile(
                            program,
                            value,
                            folder = kind == "cwd",
                            writing = access == "w" || access == "u",
                        )
                    }
                }
            }
        } finally {
            limit.cancel(false)
        }
        // Een half antwoord zou ten onrechte zeggen dat niets in gebruik is.
        if (tooLate || found.isEmpty()) throw CheckFailed(msg("open_files.unknown"))
        return found
    }

    /** Een programma dat dit ene bestand nu kan wijzigen. Alleen lezen, zoals een film afspelen, is geen bezwaar. */
    fun writer(path: String, open: List<OpenFile>): String? = open.find { it.path == path && it.writing }?.program

    /** Of een programma dit bestand nu kan wijzigen. */
    internal fun isWritten(path: String, open: List<OpenFile>): Boolean =
        writer(path, open) != null || (Os.current == Os.Windows && WindowsOpenFiles.writer(path) != null)

    /** Stopt als een programma dit bestand nu kan wijzigen. */
    internal fun requireNoWriter(path: String, open: List<OpenFile>) {
        val name = path.substringAfterLast('/')
        writer(path, open)?.let { throw CheckFailed(msg("in_use_by", name, it)) }
        if (Os.current != Os.Windows) return
        val program = WindowsOpenFiles.writer(path) ?: return
        throw CheckFailed(program.name?.let { msg("in_use_by", name, it) } ?: msg("in_use_other", name))
    }
}
