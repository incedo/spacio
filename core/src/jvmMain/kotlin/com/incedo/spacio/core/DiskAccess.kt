package com.incedo.spacio.core

import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Of macOS de app Volledige schijftoegang gaf. macOS heeft daar geen vraag voor, en proberen geeft geen melding. */
object DiskAccess {
    // Eén plek is niet genoeg: vanaf macOS 27 blijft de map TCC ook mét toegang dicht. Er wordt niets uit gelezen.
    private val places = listOf("Library/Safari", "Library/Mail", "Library/Application Support/com.apple.TCC")

    /** Null als het niet te bepalen is, omdat geen van de plekken bestaat. Windows en Linux kennen dit niet. */
    fun granted(home: Path): Boolean? {
        if (Os.current != Os.Mac) return null
        val answers = places.mapNotNull { place ->
            try {
                Files.newDirectoryStream(home.resolve(place)).close()
                true
            } catch (_: NoSuchFileException) {
                null
            } catch (_: Exception) {
                false
            }
        }
        return if (answers.isEmpty()) null else answers.any { it }
    }

    /** Een app die al draait, merkt nieuwe toegang soms pas na opnieuw openen. Een los programma ziet die wel. */
    fun grantedAfterRestart(home: Path): Boolean = Os.current == Os.Mac && places.any { place ->
        val check = ProcessBuilder("/bin/ls", home.resolve(place).toString())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        check.waitFor(5, TimeUnit.SECONDS).also { if (!it) check.destroyForcibly() } && check.exitValue() == 0
    }
}
