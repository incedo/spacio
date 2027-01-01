package com.incedo.spacio.core

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path

/**
 * De mappen die Qsync van QNAP gelijk houdt met een NAS. Wat je in zo'n map weghaalt, kan Qsync ook op de NAS weghalen,
 * en andersom. De app leest alleen de paden uit de instellingen van Qsync.
 */
object Qsync {
    fun localFolders(home: String): Set<String> = paths(home).filterTo(HashSet()) {
        isWithin(it, home) || (it.startsWith("/Volumes/") && it.count { c -> c == '/' } > 1)
    }

    /** De mappen aan de kant van de NAS, zoals /data. Het eerste deel is de naam van de gedeelde map. */
    fun remoteFolders(home: String): Set<String> = paths(home).filterTo(HashSet()) {
        it.startsWith("/") && !it.startsWith("/Users/") &&
            !it.startsWith("/Volumes") && !isWithin(it, home) && it.length > 1
    }

    private var last: Triple<String, Long, Set<String>>? = null

    @Synchronized
    private fun paths(home: String): Set<String> {
        val file = Path(home, ".Qsync", "NAS", "qsNASPairListInfo")
        val changed = runCatching { Files.getLastModifiedTime(file).toMillis() }.getOrNull() ?: return emptySet()
        last?.let { if (it.first == home && it.second == changed) return it.third }
        // Is de lijst niet te lezen, dan is er wel een koppeling maar onbekend waar. De vaste map van Qsync is dan het
        // minste.
        val found = runCatching { read(file) }.getOrNull() ?: return setOf("$home/Qsync")
        last = Triple(home, changed, found)
        return found
    }

    private fun read(file: Path): Set<String> {
        val strings = readPlist(file).getElementsByTagName("string")
        return (0 until strings.length).map { strings.item(it).textContent }.filter {
            it.startsWith("/") ||
                Path(it).isAbsolute
        }.mapTo(
            HashSet(),
        ) { (if (Os.current == Os.Windows) Path(it).slashed() else it).trimEnd('/').ifEmpty { "/" } }
    }
}
