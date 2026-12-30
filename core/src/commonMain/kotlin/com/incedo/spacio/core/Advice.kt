package com.incedo.spacio.core

enum class Verification(val label: Message) {
    Identical(msg("verification.identical")),
    Missing(
        msg("verification.missing"),
    ),
    Unknown(msg("verification.unknown")),
}

enum class ProjectState(val label: Message) {
    Pinned(msg("project.pinned")),
    Active(msg("project.active")),
    Inactive(
        msg("project.inactive"),
    ),
}

/** Precies wat een model te zien krijgt. Naam en pad ontbreken hier met opzet. */
data class Fact(
    val code: String,
    val kind: FileKind,
    val bytes: Long,
    val ageDays: Long,
    val project: ProjectState,
    val nasCopy: Verification,
    val eligible: Boolean,
)

data class FactSheet(val facts: List<Fact>, private val paths: Map<String, String>) {
    /** Alleen de app kan een code terugvertalen. Een onbekende code levert niets op. */
    fun pathOf(code: String): String? = paths[code]
}

enum class Proposal { ArchiveNow, CopyFirst, Keep }

data class Suggestion(val code: String, val proposal: Proposal, val reason: Message, val uncertain: Boolean)

data class ModelAnswer(val summary: Message, val suggestions: List<Suggestion>)

data class Advice(val source: Message, val summary: Message, val suggestions: List<Suggestion>, val rejected: Int)

/** De koppeling met een AI-model. Een model krijgt feiten en geeft tekst terug, meer kan het niet. */
interface AdviceModel {
    val label: Message
    suspend fun advise(question: String, facts: List<Fact>): ModelAnswer
}

object Advisor {
    /** De grootste bestanden, met een tijdelijke code in plaats van een naam. */
    fun collectFacts(
        scan: ScanResult,
        comparison: Comparison,
        rules: Rules,
        kind: FileKind?,
        newCode: () -> String,
        limit: Int = 40,
    ): FactSheet {
        val files = scan.counted
            .filter { (kind == null || it.kind == kind) && it.protection == null }
            .sortedWith(compareBy<FileEntry> { rules.archiveBlocker(it) != null }.thenByDescending { it.allocated })
            .take(limit)
        val paths = LinkedHashMap<String, String>()
        val facts = files.map { file ->
            var code = newCode()
            while (code in paths) code = newCode()
            paths[code] = file.path
            Fact(
                code = code,
                kind = file.kind,
                bytes = file.allocated,
                ageDays = rules.ageDays(file),
                project = when {
                    rules.isPinned(file.path) -> ProjectState.Pinned
                    file.inActiveProject -> ProjectState.Active
                    else -> ProjectState.Inactive
                },
                nasCopy = when (comparison.nasStatus(file)) {
                    NasStatus.Copy -> Verification.Identical
                    NasStatus.NoCopy -> Verification.Missing
                    NasStatus.Unknown -> Verification.Unknown
                },
                eligible = rules.archiveBlocker(file) == null,
            )
        }
        return FactSheet(facts, paths)
    }

    /** Het advies zonder AI. Dit werkt altijd en is de maatstaf voor wat een model mag voorstellen. */
    fun byRules(question: String, facts: List<Fact>): ModelAnswer {
        val goal = askedBytes(question)
        val eligible = facts.filter { it.eligible }
            .sortedWith(compareBy<Fact> { it.nasCopy != Verification.Identical }.thenByDescending { it.bytes })
        val suggestions = eligible.map { fact ->
            if (fact.nasCopy == Verification.Identical) {
                Suggestion(fact.code, Proposal.ArchiveNow, msg("advice.archive_now", fact.ageDays), false)
            } else {
                Suggestion(
                    fact.code,
                    Proposal.CopyFirst,
                    msg("advice.copy_first", fact.ageDays),
                    fact.nasCopy == Verification.Unknown,
                )
            }
        } + facts.filter { !it.eligible }.map { Suggestion(it.code, Proposal.Keep, msg("advice.keep"), false) }
        val total = eligible.sumOf { it.bytes }
        val onNas = eligible.filter { it.nasCopy == Verification.Identical }.sumOf { it.bytes }
        val summary = when {
            eligible.isEmpty() -> msg("advice.summary.none")
            goal != null && total < goal -> msg("advice.summary.short", Size(goal), Size(total))
            onNas > 0 -> msg("advice.summary.on_nas", Size(total), Size(onNas))
            else -> msg("advice.summary.not_on_nas", Size(total))
        }
        return ModelAnswer(summary, suggestions)
    }

    /**
     * Toetst een antwoord aan de lokale regels. Onbekende of dubbele codes vervallen, en een model kan een bestand
     * niet gunstiger beoordelen dan de feiten toestaan.
     */
    fun validate(source: Message, answer: ModelAnswer, facts: List<Fact>): Advice {
        val byCode = facts.associateBy { it.code }
        val seen = HashSet<String>()
        val accepted = answer.suggestions.filter { suggestion ->
            val fact = byCode[suggestion.code]
            fact != null && when (suggestion.proposal) {
                Proposal.Keep -> true
                Proposal.CopyFirst -> fact.eligible
                Proposal.ArchiveNow -> fact.eligible && fact.nasCopy == Verification.Identical
            } && seen.add(suggestion.code)
        }
        return Advice(source, answer.summary, accepted, answer.suggestions.size - accepted.size)
    }

    fun askedBytes(question: String): Long? {
        val match = Regex("""(\d+(?:[.,]\d+)?)\s*(TB|GB|MB|To|Go|Mo|Tt|Gt|Mt)\b""", RegexOption.IGNORE_CASE).find(
            question,
        ) ?: return null
        val factor = when (match.groupValues[2][0].uppercaseChar()) {
            'T' -> 1e12;
            'G' -> 1e9;
            else -> 1e6
        }
        return (match.groupValues[1].replace(',', '.').toDouble() * factor).toLong()
    }

    /** Het soort bestand waar de vraag over gaat. De woorden waaraan dat te zien is, staan per taal in de vertaalbestanden. */
    fun askedKind(question: String, words: (key: String) -> List<String>): FileKind? {
        val text = question.lowercase()
        return askedWords.entries.find { (_, key) -> words(key).any { it in text } }?.key
    }

    private val askedWords = mapOf(
        FileKind.Video to "advice.words.video",
        FileKind.Photo to "advice.words.photo",
        FileKind.Audio to "advice.words.audio",
        FileKind.Archive to "advice.words.archive",
        FileKind.Document to "advice.words.document",
    )
}
