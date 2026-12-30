package com.incedo.spacio.core

enum class Safety(val label: String) {
    Safe("Veilig weg"),
    Check("Eerst kijken"),
    Tool("Via het programma zelf"),
}

enum class CleanGroup(val label: String, val explanation: String) {
    Projects("Pakketten en bouwresultaten", "Code van anderen en tussenresultaten die bij het bouwen ontstaan. Jouw eigen code zit hier niet in."),
    Worktrees("Extra werkkopieën van git", "Kopieën van een project waarin een AI-assistent of jij aan een aparte taak werkte."),
    QuietProjects("Stille projecten", "Projecten waar je al maanden niets in deed. De app kijkt of je werk ook online staat, bijvoorbeeld op GitHub."),
    AiModels("AI-modellen", "Modellen die lokaal draaien, vaak meerdere gigabytes per stuk. Je kunt ze later opnieuw downloaden."),
    Packages("Downloads van npm, pip en andere", "Pakketten die al eens zijn opgehaald. Ze maken een volgende installatie sneller en meer niet."),
    AppBuilding("Apps bouwen", "Bestanden van Xcode en Android Studio, zoals bouwresultaten en nagebootste telefoons."),
    Containers("Docker en virtuele machines", "Eén groot bestand waarin Docker alles bewaart: images, containers en databases."),
    Editors("Editors en AI-assistenten", "Tijdelijke bestanden van programma's waarin je code schrijft."),
    Installers("Installatiebestanden", "Schijfkopieën en installers in Downloads. Na het installeren zijn ze meestal niet meer nodig."),
    Caches("Tijdelijke bestanden van apps", "Ook wel caches. Een app maakt ze zelf opnieuw."),
}

/**
 * Iets wat ruimte inneemt en dat de app herkent.
 *
 * [what] legt in gewone taal uit wat het is, [effect] wat je merkt als het weg is en [comeBack] welke opdracht het terughaalt.
 */
data class CleanItem(
    val path: String,
    val group: CleanGroup,
    val title: String,
    val what: String,
    val effect: String,
    val safety: Safety,
    val bytes: Long,
    val fileCount: Int,
    val lastUsedMillis: Long? = null,
    val comeBack: String? = null,
    /** Alleen bij [Safety.Tool]: de opdracht waarmee het programma dit zelf opruimt. */
    val toolCommand: String? = null,
    /** Naam van de app die hiervoor gesloten moet zijn. */
    val app: String? = null,
    /** Waarom iets dat meestal veilig is hier toch extra aandacht vraagt. */
    val caution: String? = null,
) {
    val id: String get() = path
    fun usedRecently(nowMillis: Long): Boolean = group == CleanGroup.Projects && lastUsedMillis != null && nowMillis - lastUsedMillis < 14 * DAY_MILLIS
}

/** Een vraag die je aan een AI-assistent kunt geven als je het niet vertrouwt. De thuismap wordt ~, zodat je naam er niet in staat. */
fun CleanItem.question(home: String): String = buildString {
    fun short(text: String) = text.replace(home, "~")
    appendLine("Ik wil ruimte vrijmaken op mijn Mac en weet niet zeker of dit weg kan:")
    appendLine()
    appendLine("- Wat: $title (${formatBytes(bytes)})")
    appendLine("- Waar: ${short(path)}")
    appendLine("- Uitleg van mijn opruim-app: $what $effect")
    caution?.let { appendLine("- Let op: $it") }
    toolCommand?.let { appendLine("- Voorgestelde opdracht: ${short(it)}") }
    comeBack?.let { appendLine("- Terughalen: $it") }
    appendLine()
    append("Kijk eerst alleen en verwijder niets. Leg in gewone taal uit wat dit is, of ik het nog gebruik, wat er misgaat als het weg is en of je het zou opruimen.")
}

/** Iets wat de app naar de prullenmand verplaatste en waarvan bekend is hoe het terug kan. */
data class Removal(val id: Long, val title: String, val path: String, val trashedPath: String, val bytes: Long, val atMillis: Long)

data class CleanupResult(val items: List<CleanItem>, val diskBytes: Long, val freeBytes: Long, val atMillis: Long,
    /** Mappen die macOS niet liet lezen. Daar kan dus meer staan dan de app laat zien. */
    val unreadable: List<String> = emptyList(),
) {
    /** Wat met één klik gekozen kan worden: veilig en niet van een project waar je nu aan werkt. */
    val easy: List<CleanItem> = items.filter { it.safety == Safety.Safe && !it.usedRecently(atMillis) }
    val easyBytes: Long get() = easy.sumOf { it.bytes }
}
