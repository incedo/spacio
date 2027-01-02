package com.incedo.spacio.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Bewaakt de afspraken waar de veiligheid van de app op rust. Faalt een test hier, dan is dat geen vormfout: bekijk
 * eerst of de nieuwe plek echt iets mag verplaatsen, verwijderen, starten of verbinden.
 */
class ArchitectureTest {
    private val sources = listOf("src/main", "../core/src/commonMain", "../core/src/jvmMain")
        .flatMap { File(it).walk().filter { file -> file.extension == "kt" } }

    private fun filesWith(pattern: String): Set<String> {
        val regex = Regex(pattern)
        return sources.filter { file -> file.readLines().any { !isComment(it) && regex.containsMatchIn(it) } }
            .mapTo(sortedSetOf()) { it.nameWithoutExtension }
    }

    private fun isComment(line: String) = line.trim().let {
        it.startsWith("*") || it.startsWith("/*") || it.startsWith(
            "//",
        )
    }

    @Test
    fun deBronnenZijnGevonden() = assertTrue(sources.size > 50, "Maar ${sources.size} bestanden")

    /** Van de gebruiker gaat alles naar de prullenmand. Echt verwijderen mag alleen bij eigen, tijdelijke bestanden. */
    @Test
    fun verwijderenGebeurtAlleenBijEigenTijdelijkeBestanden() = assertEquals(
        setOf("AppPackage", "Archiver", "DeleteTree", "Freezer", "LastScan", "LinuxTrash", "WindowsTrash"),
        filesWith(
            """Files\.delete\(|\.delete\(\)|\.(deleteIfExists|deleteOnExit|deleteExisting|deleteRecursively|deleteTree)\(""",
        ),
    )

    @Test
    fun verplaatsenGebeurtOpEenVastAantalPlekken() = assertEquals(
        setOf("Archiver", "Freezer", "LastScan", "LinuxTrash", "Store", "TrashLog"),
        filesWith("""Files\.move\(|\.(moveTo|renameTo)\("""),
    )

    @Test
    fun alleenDezeKlassenGebruikenDePrullenmand() = assertEquals(
        setOf("Archiver", "Store", "TrashLog"),
        filesWith("""\btrash\.move\("""),
    )

    /** De app praat alleen met een taalmodel op deze Mac. */
    @Test
    fun geenVerbindingMetInternet() {
        val network = """HttpClient|HttpURLConnection|\bURL\(|\bURI\(|URI\.create|\bSocket\(|openConnection|openStream\("""
        assertEquals(setOf("OllamaModel"), filesWith(network))
        val model = sources.single { it.name == "OllamaModel.kt" }.readText()
        assertEquals(
            listOf("http://127.0.0.1:11434"),
            Regex("""https?://[^"]+""").findAll(model).map { it.value }.toList(),
        )
    }

    /** Command geeft elke opdracht een tijdslimiet. De andere plekken regelen dat zelf of wachten niet op antwoord. */
    @Test
    fun programmasStartenOpEenVastAantalPlekken() = assertEquals(
        setOf("AppPackage", "Command", "DiskAccess", "FileActions", "Main", "OpenFiles"),
        filesWith("""ProcessBuilder\(|Runtime\.getRuntime\(\)\.exec"""),
    )

    /** De regels zijn zo los van macOS te testen en te hergebruiken. */
    @Test
    fun deRegelsKennenGeenBestandssysteemEnGeenScherm() {
        val common = File("../core/src/commonMain").walk().filter { it.extension == "kt" }
        val wrong = common.filter { file ->
            file.readLines().any {
                it.matches(
                    Regex("import (java|javax|com\\.sun|androidx)\\..*"),
                )
            }
        }
        assertEquals(emptyList(), wrong.map { it.name }.toList())
    }

    @Test
    fun schermenWijzigenZelfNiets() {
        val screens = File("src/main/kotlin/com/incedo/spacio/app/ui").walk().filter { it.extension == "kt" }
        val actions = Regex("""import com\.incedo\.spacio\.core\.(Archiver|Cleaner|Freezer|Store|Trash)$""")
        assertEquals(
            emptyList(),
            screens.filter { file -> file.readLines().any(actions::matches) }.map { it.name }.toList(),
        )
    }

    /** Compose heeft ook een Size. Die belandt anders ongemerkt als "Size(0.0, 0.0)" in een tekst. */
    @Test
    fun deGrootteVanComposeHeeftEenEigenNaam() =
        assertEquals(emptySet(), filesWith("""^import androidx\.compose\.ui\.geometry\.(Size|\*)$"""))
}
