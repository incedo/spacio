package com.incedo.spacio.core

/**
 * De vertaalbestanden zijn voor de Mac geschreven. Op Windows en Linux vervangt dit de namen van Apple, zodat elke
 * taal maar één bestand nodig heeft. Waar alleen een andere naam niet genoeg is, staat er een eigen tekst klaar.
 */
internal object Wording {
    /** Teksten die buiten de Mac een eigen versie hebben. */
    private val own = mapOf(
        "button.in_finder" to "button.in_finder.pc",
        "button.show_in_finder" to "button.show_in_finder.pc",
        "link.password" to "link.password.pc",
    )

    /** Hier gaat het echt om een Mac, op welk systeem de app ook draait. */
    private val aboutMac = setOf("konan.what")

    fun key(key: String, os: Os): String = if (os == Os.Mac) key else own[key] ?: key

    fun adapt(key: String, text: String, language: String, os: Os): String {
        if (os == Os.Mac || key in aboutMac) return text
        val files = if (os == Os.Windows) "Explorer" else "Files"
        return text.replace("macOS", os.name).replace(finder, files).replace(mac) { match ->
            val ending = match.groupValues[1]
            if (ending.isEmpty()) "PC" else "PC" + endings[language]?.get(ending).orEmpty()
        }
    }

    // Time Machine is een naam en blijft staan.
    private val mac = Regex("""(?<!\p{L})Mac(?!h)(\p{L}*)""")
    private val finder = Regex("""(?<!\p{L})Finder\p{L}*""")

    /** Uitgangen die na PC anders geschreven worden. Talen die hier ontbreken, verbuigen PC niet. */
    private val endings: Map<String, Map<String, String>> = mapOf(
        "et" to mapOf("i" to "", "is" to "-s", "ist" to "-st", "iga" to "-ga"),
        "fi" to mapOf(
            "in" to ":n",
            "iin" to ":hen",
            "issa" to ":ssä",
            "ista" to ":stä",
            "isi" to ":si",
            "issasi" to ":ssäsi",
            "issani" to ":ssäni",
            "istani" to ":stäni",
        ),
        "hr" to mapOf("a" to "-a", "u" to "-u", "om" to "-om"),
        "hu" to mapOf(
            "en" to "-n",
            "ről" to "-ről",
            "re" to "-re",
            "kel" to "-vel",
            "emen" to "-men",
            "emről" to "-mről",
        ),
        "sv" to mapOf("en" to ":n"),
    )
}
