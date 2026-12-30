package com.incedo.spacio.core

import com.ibm.icu.util.ULocale
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readText
import kotlin.io.path.walk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.ibm.icu.text.PluralRules as IcuPluralRules

/** Bewaakt dat elke taal compleet is. Wie een vertaalbestand toevoegt of wijzigt, ziet hier wat er nog ontbreekt. */
class TranslationTest {
    private val english = Translations.of("en").entries

    private fun variants(entry: Translation.Entry) = listOfNotNull(entry.text) + entry.plurals.values
    private fun places(text: String) = Translation.place.findAll(text).map { it.groupValues[1].toInt() }.toSet()

    @Test
    fun elkeTaalHeeftElkeTekst() {
        val problems = Translations.languages.flatMap { language ->
            val entries = Translations.of(language).entries
            (english.keys - entries.keys).map { "$language mist $it" } +
                (entries.keys - english.keys).map { "$language kent een onbekende sleutel $it" }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun elkeTekstHeeftDezelfdePlekkenVoorNamenEnGetallen() {
        val problems = Translations.languages.flatMap { language ->
            Translations.of(language).entries.mapNotNull { (key, entry) ->
                val expected = places(variants(english.getValue(key)).last())
                // Een vorm voor precies één of twee mag het aantal in woorden zeggen.
                val wrong = variants(entry).filterNot {
                    places(it) == expected ||
                        entry.text == null && places(it) == expected - 1
                }
                "$language, $key: $wrong".takeIf {
                    wrong.isNotEmpty() ||
                        variants(entry).any {
                            it.isBlank() || it != it.trim() && !key.startsWith(
                                "readme",
                            )
                        }
                }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun elkeTaalHeeftZijnMeervoudsvormen() {
        val problems = Translations.languages.flatMap { language ->
            Translations.of(language).entries.filterValues { it.text == null }.mapNotNull { (key, entry) ->
                "$language, $key: ${entry.plurals.keys}".takeIf { entry.plurals.keys != PluralRules.needed(language) }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    /** Voor precies een miljoen kennen Spaans, Frans, Italiaans en Portugees nog een aparte vorm. Zulke aantallen toont de app niet. */
    @Test
    fun meervoudKloptMetUnicode() {
        for (language in Translations.languages) {
            val rules = IcuPluralRules.forLocale(ULocale(if (language == "pt") "pt-PT" else language))
            for (count in 0L..2000L) {
                assertEquals(
                    rules.select(count.toDouble()),
                    PluralRules.of(language, count).name.lowercase(),
                    "$language, $count",
                )
            }
        }
    }

    /** Een sleutel met een typefout zou de gebruiker te zien krijgen, en een vergeten sleutel laat vertalers voor niets werken. */
    @Test
    fun codeEnVertaalbestandenGebruikenDezelfdeSleutels() {
        val root = generateSequence(Path.of("").toAbsolutePath()) { it.parent }.first {
            it.resolve(
                "settings.gradle.kts",
            ).toFile().exists()
        }
        val code = listOf("core/src", "app/src/main").flatMap { root.resolve(it).walk().toList() }
            .filter { it.extension == "kt" && "Test/" !in it.toString() }.joinToString("\n") { it.readText() } +
            root.resolve(
                "app/build.gradle.kts",
            ).readText()
        val used =
            Regex("""\b(?:msg|tr)\(\s*(?:if \([^"]*\) )?"([^"$]+)"""").findAll(code).map { it.groupValues[1] }.toSet()
        assertEquals(emptySet(), used - english.keys, "In de code, maar niet in het vertaalbestand")
        val quoted = Regex(""""([a-z][a-z0-9_.]+)"""").findAll(code).map { it.groupValues[1] }.toSet()
        assertEquals(emptySet(), english.keys - quoted, "In het vertaalbestand, maar niet in de code")
    }

    @Test
    fun meldingOverleeftHetBewaren() {
        val messages = listOf(
            plain("film [1].mov"),
            plain("""["lijkt op een melding"]"""),
            plain(""),
            msg("clean.effect.rebuild"),
            msg("sentence", Protection.Synced.label),
            msg("quiet.files", 3),
            msg("restore.no_space", "a \"b\" \\ c\n", Size(5_000_000_000)),
            joined(listOf(plain("a"), msg("packages.dart")), ": ")!!,
        )
        for (message in messages) assertEquals(message, MessageFormat.read(MessageFormat.write(message)))
        assertEquals(
            "film.mov",
            MessageFormat.write(plain("film.mov")),
            "Een gewone naam blijft leesbaar voor oudere versies",
        )
    }

    @Test
    fun taalVolgtDeVoorkeurVanDeGebruiker() {
        assertEquals("nl", Translations.best(listOf("nl-NL", "en-GB")))
        assertEquals("nl", Translations.best(listOf("ja-JP", "nl-BE")))
        assertEquals("en", Translations.best(listOf("ja-JP")))
        assertEquals("1 nieuw of gewijzigd bestand", Translations.of("nl").text("quiet.files", 1))
        assertEquals("1.234 nieuwe of gewijzigde bestanden", Translations.of("nl").text("quiet.files", 1234))
    }
}
