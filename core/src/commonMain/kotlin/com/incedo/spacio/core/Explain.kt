package com.incedo.spacio.core

/** Legt in gewone taal uit wat een bekende map is. Null als de app het niet weet. */
object Explain {
    private val byName = mapOf(
        "node_modules" to "Pakketten van anderen waar een JavaScript-project op draait. Opnieuw op te halen met npm install.",
        ".git" to "De geschiedenis van een project. Haal je deze map weg, dan ben je alle oude versies kwijt.",
        ".venv" to "Een eigen Python met pakketten voor één project.",
        "venv" to "Een eigen Python met pakketten voor één project.",
        "target" to "Vaak het bouwresultaat van een Rust- of Java-project.",
        "build" to "Vaak het resultaat van het bouwen van een app.",
        "dist" to "Vaak de gebouwde versie van een app of website.",
        "Pods" to "Pakketten van anderen voor een iPhone-app.",
        "DerivedData" to "Tussenresultaten van Xcode. Xcode maakt ze opnieuw.",
        ".next" to "Tussenresultaten van een Next.js-website.",
        ".gradle" to "Downloads en tussenresultaten van Gradle, de bouwer van Android- en Kotlin-apps.",
        ".DS_Store" to "Finder onthoudt hierin hoe een map eruitziet.",
    )
    private val inHome = mapOf(
        "Library" to "Hier bewaren je apps hun gegevens, instellingen en caches. Kies liever in Opruimen dan zelf in deze map.",
        "Library/Caches" to "Tijdelijke bestanden van apps. Het scherm Opruimen laat zien wat hiervan weg kan.",
        "Library/Application Support" to "De gegevens van je apps, zoals databases, gesprekken en projecten. Laat dit staan.",
        "Library/Containers" to "Afgeschermde gegevens per app. Laat dit staan.",
        "Library/Group Containers" to "Gegevens die apps van dezelfde maker met elkaar delen. Laat dit staan.",
        "Library/Developer" to "Alles van Xcode: simulators, bouwresultaten en hulpbestanden.",
        "Library/Mobile Documents" to "Je bestanden in iCloud Drive. Wat je hier weggooit, verdwijnt ook op je andere apparaten.",
        "Library/CloudStorage" to "Je bestanden in bijvoorbeeld Google Drive, Dropbox of OneDrive.",
        "Library/Android" to "De Android-SDK, die je nodig hebt om Android-apps te bouwen.",
        "Library/Messages" to "Je berichten, met alle foto's en video's die je ooit kreeg.",
        "Library/Mail" to "Je e-mail, met alle bijlagen.",
        "Library/Photos" to "Hulpbestanden van de app Foto's.",
        "Downloads" to "Alles wat je ooit hebt gedownload. Vaak staat hier veel dat je maar één keer nodig had.",
        ".cache" to "Tijdelijke bestanden van programma's in Terminal, zoals AI-modellen van Hugging Face.",
        ".ollama" to "AI-modellen die je met Ollama hebt gedownload.",
        ".lmstudio" to "AI-modellen en gesprekken van LM Studio.",
        ".claude" to "Gesprekken en instellingen van Claude Code.",
        ".codex" to "Gesprekken en instellingen van Codex.",
        ".cursor" to "Uitbreidingen en instellingen van Cursor.",
        ".vscode" to "Uitbreidingen van Visual Studio Code.",
        ".npm" to "Bewaarde downloads van npm.",
        ".cargo" to "Pakketten en hulpmiddelen van Rust.",
        ".rustup" to "Geïnstalleerde versies van Rust.",
        ".nvm" to "Geïnstalleerde versies van Node.js.",
        ".m2" to "Bibliotheken voor Java- en Kotlinprojecten.",
        ".docker" to "Instellingen van Docker. De images staan ergens anders.",
        ".ssh" to "Je sleutels om in te loggen op servers en GitHub. Laat dit altijd staan.",
        ".Trash" to "De prullenmand. De ruimte komt vrij als je hem leegt.",
    )

    fun of(path: String, home: String): String? =
        (if (isWithin(path, home)) inHome[path.removePrefix(home).trim('/')] else null) ?: byName[path.substringAfterLast('/')]
}
