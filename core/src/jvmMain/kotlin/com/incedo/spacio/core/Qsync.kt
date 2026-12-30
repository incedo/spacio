package com.incedo.spacio.core

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.io.path.Path

/**
 * De mappen die Qsync van QNAP gelijk houdt met een NAS. Wat je in zo'n map weghaalt, kan Qsync ook op de NAS weghalen,
 * en andersom. De app leest alleen de paden uit de instellingen van Qsync.
 */
object Qsync {
    fun localFolders(home: String): Set<String> = paths(home).filterTo(HashSet()) { isWithin(it, home) || it.startsWith("/Volumes/") && it.count { c -> c == '/' } > 1 }

    /** De mappen aan de kant van de NAS, zoals /data. Het eerste deel is de naam van de gedeelde map. */
    fun remoteFolders(home: String): Set<String> = paths(home).filterTo(HashSet()) { !it.startsWith("/Users/") && !it.startsWith("/Volumes") && !isWithin(it, home) && it.length > 1 }

    private var last: Triple<String, Long, Set<String>>? = null

    @Synchronized
    private fun paths(home: String): Set<String> {
        val file = Path(home, ".Qsync", "NAS", "qsNASPairListInfo")
        val changed = runCatching { Files.getLastModifiedTime(file).toMillis() }.getOrNull() ?: return emptySet()
        last?.let { if (it.first == home && it.second == changed) return it.third }
        // Is de lijst niet te lezen, dan is er wel een koppeling maar onbekend waar. De vaste map van Qsync is dan het minste.
        val found = runCatching { read(file) }.getOrNull() ?: return setOf("$home/Qsync")
        last = Triple(home, changed, found)
        return found
    }

    private fun read(file: Path): Set<String> {
        val process = ProcessBuilder("/usr/bin/plutil", "-convert", "xml1", "-o", "-", file.toString()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val text = process.inputStream.use { it.readBytes() }
        check(process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0)
        val factory = DocumentBuilderFactory.newInstance().apply {
            // Het bestand noemt een DTD op internet. Die is niet nodig en wordt nooit opgehaald.
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
        }
        val strings = factory.newDocumentBuilder().parse(text.inputStream()).getElementsByTagName("string")
        return (0 until strings.length).map { strings.item(it).textContent }.filter { it.startsWith("/") }.mapTo(HashSet()) { it.trimEnd('/').ifEmpty { "/" } }
    }
}
