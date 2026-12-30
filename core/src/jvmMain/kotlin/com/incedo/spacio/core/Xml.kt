package com.incedo.spacio.core

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Leest instellingen van andere programma's. Een bestand mag een DTD op internet noemen, maar die wordt nooit
 * opgehaald.
 */
internal fun parseXml(bytes: ByteArray): Document = DocumentBuilderFactory.newInstance().apply {
    setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    setFeature("http://xml.org/sax/features/external-general-entities", false)
}.newDocumentBuilder().parse(bytes.inputStream())

/** Leest een instellingenbestand van macOS, ook als het in de binaire vorm is opgeslagen. */
internal fun readPlist(file: Path): Document {
    val process = ProcessBuilder("/usr/bin/plutil", "-convert", "xml1", "-o", "-", file.toString()).redirectError(
        ProcessBuilder.Redirect.DISCARD,
    ).start()
    val text = process.inputStream.use { it.readBytes() }
    check(process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0)
    return parseXml(text)
}

/** Alleen de onderdelen direct onder dit element, dus niet wat dieper zit. */
internal fun Element.children(name: String): List<Element> = (0 until childNodes.length).map(childNodes::item).filter {
    it.nodeType == Node.ELEMENT_NODE && it.nodeName == name
}.map {
    it as Element
}
