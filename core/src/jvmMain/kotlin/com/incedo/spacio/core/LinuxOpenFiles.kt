package com.incedo.spacio.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.name

/** Leest in /proc welke bestanden de programma's van deze gebruiker openhouden. */
internal object LinuxOpenFiles {
    // Deze zoeken overal naar tekst en hebben er geen last van als iets verdwijnt.
    private val harmless = listOf("tracker-", "localsearch", "baloo_file", "gvfsd")

    /** Null als /proc geen antwoord geeft. Dan is niet te zeggen of iets in gebruik is. */
    fun now(processes: Path = Path("/proc")): List<OpenFile>? {
        val own = ProcessHandle.current().pid().toString()
        if (links(processes.resolve("$own/fd")) == null) return null
        val folders = runCatching {
            Files.newDirectoryStream(processes) { it.name.all(Char::isDigit) && it.name != own }.use { it.toList() }
        }.getOrNull() ?: return null
        // Programma's van een ander zijn niet te lezen. Dat geldt op de Mac net zo.
        return folders.flatMap(::of)
    }

    private fun of(process: Path): List<OpenFile> {
        val program = runCatching { Files.readString(process.resolve("comm")).trim() }.getOrNull() ?: return emptyList()
        if (harmless.any(program::startsWith)) return emptyList()
        val running = target(process.resolve("cwd"))?.let { OpenFile(program, it, folder = true) }
        val open = links(process.resolve("fd")).orEmpty().map { (number, path) ->
            OpenFile(program, path, writing = canWrite(process.resolve("fdinfo/$number")))
        }
        return listOfNotNull(running) + open
    }

    private fun links(folder: Path): List<Pair<String, String>>? = try {
        Files.newDirectoryStream(folder).use { stream ->
            stream.mapNotNull { link -> target(link)?.let { link.name to it } }
        }
    } catch (_: IOException) {
        null
    } catch (_: java.nio.file.DirectoryIteratorException) {
        null
    }

    /** Alleen echte paden, dus geen pijpen, verbindingen of bestanden die al weg zijn. */
    private fun target(link: Path): String? = runCatching { Files.readSymbolicLink(link).toString() }.getOrNull()
        ?.takeIf { it.startsWith("/") && !it.endsWith(" (deleted)") }

    /** De laatste twee bits van flags: 0 is alleen lezen, 1 schrijven en 2 allebei. */
    private fun canWrite(info: Path): Boolean = runCatching {
        val flags = Files.readAllLines(info).first { it.startsWith("flags:") }.substringAfter(':').trim().toLong(8)
        flags and 3 != 0L
    }.getOrDefault(true)
}
