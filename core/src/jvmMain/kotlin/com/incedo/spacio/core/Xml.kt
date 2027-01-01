package com.incedo.spacio.core

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.nio.file.Files
import java.nio.file.Path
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
internal fun readPlist(file: Path): Document = parseXml(readPlistText(file))

internal fun readPlistText(file: Path): ByteArray {
    // Alleen macOS schrijft ook een binaire vorm.
    if (Os.current != Os.Mac) return Files.readAllBytes(file)
    val answer = Command.run("/usr/bin/plutil", "-convert", "xml1", "-o", "-", file.toString(), seconds = 5)
    check(answer?.succeeded == true) { "Niet te lezen: $file" }
    return answer.output
}

/** Alleen de onderdelen direct onder dit element, dus niet wat dieper zit. */
internal fun Element.children(name: String): List<Element> = (0 until childNodes.length).map(childNodes::item).filter {
    it.nodeType == Node.ELEMENT_NODE && it.nodeName == name
}.map { it as Element }
