package com.incedo.spacio.core

enum class Safety(val label: Message) {
    Safe(msg("safety.safe")),
    Check(msg("safety.check")),
    Tool(msg("safety.tool")),
}

enum class CleanGroup(val label: Message, val explanation: Message) {
    Projects(msg("group.projects"), msg("group.projects.why")),
    Worktrees(msg("group.worktrees"), msg("group.worktrees.why")),
    QuietProjects(msg("group.quiet"), msg("group.quiet.why")),
    AiModels(msg("group.ai_models"), msg("group.ai_models.why")),
    Packages(msg("group.packages"), msg("group.packages.why")),
    AppBuilding(msg("group.app_building"), msg("group.app_building.why")),
    Containers(msg("group.containers"), msg("group.containers.why")),
    Editors(msg("group.editors"), msg("group.editors.why")),
    Installers(msg("group.installers"), msg("group.installers.why")),
    Caches(msg("group.caches"), msg("group.caches.why")),
}

/**
 * Iets wat ruimte inneemt en dat de app herkent.
 *
 * [what] legt in gewone taal uit wat het is, [effect] wat je merkt als het weg is en [comeBack] welke opdracht het terughaalt.
 */
data class CleanItem(
    val path: String,
    val group: CleanGroup,
    val title: Message,
    val what: Message,
    val effect: Message,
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
    val caution: Message? = null,
) {
    val id: String get() = path
    fun usedRecently(nowMillis: Long): Boolean =
        group == CleanGroup.Projects && lastUsedMillis != null && nowMillis - lastUsedMillis < 14 * DAY_MILLIS
}

/** Een vraag die je aan een AI-assistent kunt geven als je het niet vertrouwt. De thuismap wordt ~, zodat je naam er niet in staat. */
fun CleanItem.question(home: String, text: (Message) -> String): String = listOfNotNull(
    msg("question.intro"), plain(""), msg("question.what", title, Size(bytes)), msg("question.where", path),
    msg(
        "question.explanation",
        what,
        effect,
    ),
    caution?.let { msg("question.caution", it) }, toolCommand?.let { msg("question.command", it) },
    comeBack?.let {
        msg(
            "question.come_back",
            it,
        )
    },
    plain(""), msg("question.ask"),
).joinToString("\n") { text(it) }.replace(home, "~")

/** Iets wat de app naar de prullenmand verplaatste en waarvan bekend is hoe het terug kan. */
data class Removal(
    val id: Long,
    val title: Message,
    val path: String,
    val trashedPath: String,
    val bytes: Long,
    val atMillis: Long,
)

data class CleanupResult(
    val items: List<CleanItem>,
    val diskBytes: Long,
    val freeBytes: Long,
    val atMillis: Long,
    /** Mappen die macOS niet liet lezen. Daar kan dus meer staan dan de app laat zien. */
    val unreadable: List<String> = emptyList(),
) {
    /** Wat met één klik gekozen kan worden: veilig en niet van een project waar je nu aan werkt. */
    val easy: List<CleanItem> = items.filter { it.safety == Safety.Safe && !it.usedRecently(atMillis) }
    val easyBytes: Long get() = easy.sumOf { it.bytes }
}
