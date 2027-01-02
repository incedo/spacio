package com.incedo.spacio.core

import java.nio.file.Files
import kotlin.io.path.Path

/**
 * De vaste mappen van de gebruiker. Op Linux heten die in elke taal anders, zoals Téléchargements, en op Windows
 * kan de gebruiker ze verplaatsen.
 */
internal class UserFolders(private val home: String, os: Os = Os.current) {
    private val named: Map<String, String> = when {
        os == Os.Linux -> readNames()
        os == Os.Windows && Os.current == Os.Windows && home == Os.home -> WindowsFolders.read()
        else -> emptyMap()
    }

    val downloads: String = named["DOWNLOAD"] ?: "$home/Downloads"

    val all: Set<String> =
        setOf(home) + listOf("Desktop", "Documents", "Downloads", "Movies", "Videos", "Music", "Pictures").map {
            "$home/$it"
        } + named.values

    /** Regels als XDG_DOWNLOAD_DIR="$HOME/Téléchargements". Alleen mappen binnen de thuismap tellen. */
    private fun readNames(): Map<String, String> = runCatching {
        Files.readAllLines(Path(home, ".config", "user-dirs.dirs")).mapNotNull { text ->
            val (name, path) = line.matchEntire(text.trim())?.destructured ?: return@mapNotNull null
            name to "$home/${path.trim('/')}"
        }.filter { (_, path) -> path != "$home/" }.toMap()
    }.getOrDefault(emptyMap())

    private companion object {
        val line = Regex("XDG_([A-Z]+)_DIR=\"\\\$HOME/(.*)\"")
    }
}
