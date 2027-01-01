package com.incedo.spacio.core

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * De teksten van één taal. Ontbreekt er een, dan komt die uit [fallback]. De bestanden hebben de vorm van Android's
 * strings.xml, zodat gewone vertaalprogramma's ze kunnen lezen. Getallen, komma's en eenheden volgen de taal.
 */
class Translation internal constructor(
    val language: String,
    internal val entries: Map<String, Entry>,
    private val fallback: Translation?,
    private val os: Os = Os.current,
) {
    /** Een vaste tekst, of een tekst per meervoudsvorm. Het eerste aantal in de argumenten kiest de vorm. */
    internal class Entry(val text: String?, val plurals: Map<Plural, String>)

    val locale: Locale = Locale.forLanguageTag(language)
    private val symbols = DecimalFormatSymbols.getInstance(locale)

    fun text(key: String, vararg args: Any): String = text(msg(key, *args))

    fun text(message: Message): String = when (message.key) {
        Message.PLAIN -> message.args[0] as String

        Message.JOINED -> message.args.drop(1).joinToString(message.args[0] as String) { show(it) }

        else -> {
            val pattern = pattern(message)
            if (pattern == null) {
                fallback?.text(message) ?: message.key
            } else {
                // Eerst de woorden, dan pas de namen van bestanden, want daar mag niets aan veranderen.
                fill(Wording.adapt(message.key, pattern, language, os), message.args)
            }
        }
    }

    /** Losse woorden, met een komma ertussen in het vertaalbestand. De woorden van [fallback] horen er ook bij. */
    fun words(key: String): List<String> = listOfNotNull(this, fallback).flatMap { it.text(key).split(',') }.map {
        it.trim()
    }.distinct()

    fun number(value: Long): String = DecimalFormat("#,##0", symbols).format(value)

    /** Schijfruimte zoals Finder die toont: duizendtallen, en één cijfer achter de komma zolang het getal klein is. */
    fun bytes(bytes: Long): String {
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 999.5 && unit < units.lastIndex) {
            value /= 1000
            unit++
        }
        if (unit == 0) return text(units[0], bytes)
        val tenths = kotlin.math.round(value * 10).toLong()
        val shown = if (tenths >= 100 ||
            tenths % 10 == 0L
        ) {
            kotlin.math.round(value).toLong().toString()
        } else {
            "${tenths / 10}${symbols.decimalSeparator}${tenths % 10}"
        }
        return text(units[unit], shown)
    }

    private fun pattern(message: Message): String? {
        val entry = entries[Wording.key(message.key, os)] ?: return null
        entry.text?.let { return it }
        val count = message.args.firstNotNullOfOrNull { it as? Long } ?: 0
        return entry.plurals[PluralRules.of(language, count)] ?: entry.plurals[Plural.Other]
    }

    private fun fill(pattern: String, args: List<Any>): String = if ('%' !in pattern) {
        pattern
    } else {
        place.replace(pattern) { match ->
            args.getOrNull(match.groupValues[1].toInt() - 1)?.let(::show) ?: match.value
        }
    }

    private fun show(value: Any): String = when (value) {
        is Message -> text(value)
        is Size -> bytes(value.bytes)
        is Long -> number(value)
        else -> value.toString()
    }

    internal companion object {
        val place = Regex("""%(\d+)\${'$'}s""")
        private val units = listOf("unit.bytes", "unit.kb", "unit.mb", "unit.gb", "unit.tb")
    }
}

/** Alle talen van de app. Een taal toevoegen is een bestand in translations zetten en de code hier noemen. */
object Translations {
    const val FALLBACK = "en"

    /** De officiële talen van de Europese Unie. */
    val languages =
        listOf(
            "bg", "cs", "da", "de", "el", "en", "es", "et", "fi", "fr", "ga", "hr", "hu", "it", "lt", "lv", "mt", "nl",
            "pl", "pt", "ro", "sk", "sl", "sv",
        )

    private val loaded = ConcurrentHashMap<String, Translation>()

    fun of(language: String): Translation = loaded.getOrPut(language) {
        Translation(language, read(language), if (language == FALLBACK) null else of(FALLBACK))
    }

    /** De eerste voorkeurstaal van de gebruiker die de app kent, en anders Engels. */
    fun best(preferred: List<String>): String =
        preferred.map { it.substringBefore('-').substringBefore('_').lowercase() }.find { it in languages } ?: FALLBACK

    private fun read(language: String): Map<String, Translation.Entry> {
        val file = Translations::class.java.getResourceAsStream("/translations/$language.xml") ?: return emptyMap()
        val root = parseXml(file.use { it.readAllBytes() }).documentElement
        return root.children("string").associate {
            it.getAttribute("name") to Translation.Entry(unescape(it.textContent), emptyMap())
        } +
            root.children("plurals").associate { entry ->
                entry.getAttribute("name") to Translation.Entry(
                    null,
                    entry.children("item").associate { item ->
                        Plural.valueOf(
                            item.getAttribute("quantity").replaceFirstChar(Char::uppercase),
                        ) to unescape(item.textContent)
                    },
                )
            }
    }

    private fun unescape(text: String) = text.replace("\\n", "\n")
}
