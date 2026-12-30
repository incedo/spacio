package com.incedo.spacio.core

enum class Verification(val label: String) { Identical("Identiek"), Missing("Ontbreekt"), Unknown("Niet gecontroleerd") }

/** Precies wat een model te zien krijgt. Naam en pad ontbreken hier met opzet. */
data class Fact(
    val code: String,
    val kind: FileKind,
    val bytes: Long,
    val ageDays: Long,
    val project: String,
    val nasCopy: Verification,
    val eligible: Boolean,
)

data class FactSheet(val facts: List<Fact>, private val paths: Map<String, String>) {
    /** Alleen de app kan een code terugvertalen. Een onbekende code levert niets op. */
    fun pathOf(code: String): String? = paths[code]
}

enum class Proposal { ArchiveNow, CopyFirst, Keep }

data class Suggestion(val code: String, val proposal: Proposal, val reason: String, val uncertain: Boolean)

data class ModelAnswer(val summary: String, val suggestions: List<Suggestion>)

data class Advice(val source: String, val summary: String, val suggestions: List<Suggestion>, val rejected: Int)

/** De koppeling met een AI-model. Een model krijgt feiten en geeft tekst terug, meer kan het niet. */
interface AdviceModel {
    val label: String
    suspend fun advise(question: String, facts: List<Fact>): ModelAnswer
}

object Advisor {
    /** De grootste bestanden, met een tijdelijke code in plaats van een naam. */
    fun collectFacts(scan: ScanResult, comparison: Comparison, rules: Rules, question: String, newCode: () -> String, limit: Int = 40): FactSheet {
        val kind = askedKind(question)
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
                    rules.isPinned(file.path) -> "Vastgezet"
                    file.inActiveProject -> "Actief"
                    else -> "Niet actief"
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
                Suggestion(fact.code, Proposal.ArchiveNow, "Staat al identiek op de NAS en is ${fact.ageDays} dagen ongewijzigd.", false)
            } else {
                Suggestion(fact.code, Proposal.CopyFirst, "Al ${fact.ageDays} dagen ongewijzigd, maar een kopie op de NAS is niet bevestigd.", fact.nasCopy == Verification.Unknown)
            }
        } + facts.filter { !it.eligible }.map { Suggestion(it.code, Proposal.Keep, "Valt buiten de regels voor archiveren.", false) }
        val total = eligible.sumOf { it.bytes }
        val onNas = eligible.filter { it.nasCopy == Verification.Identical }.sumOf { it.bytes }
        val summary = when {
            eligible.isEmpty() -> "Geen van deze bestanden komt nu in aanmerking voor de NAS."
            goal != null && total < goal -> "Je vraagt om ${formatBytes(goal)}. Er komt ${formatBytes(total)} in aanmerking, dus dat haal je hiermee niet."
            onNas > 0 -> "Van de ${formatBytes(total)} die in aanmerking komt, staat ${formatBytes(onNas)} ook op de NAS."
            else -> "Er komt ${formatBytes(total)} in aanmerking. Een kopie op de NAS is daarvoor nog niet bevestigd."
        }
        return ModelAnswer(summary, suggestions)
    }

    /**
     * Toetst een antwoord aan de lokale regels. Onbekende of dubbele codes vervallen, en een model kan een bestand
     * niet gunstiger beoordelen dan de feiten toestaan.
     */
    fun validate(source: String, answer: ModelAnswer, facts: List<Fact>): Advice {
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
        val match = Regex("""(\d+(?:[.,]\d+)?)\s*(TB|GB|MB)\b""", RegexOption.IGNORE_CASE).find(question) ?: return null
        val factor = when (match.groupValues[2].uppercase()) { "TB" -> 1e12; "GB" -> 1e9; else -> 1e6 }
        return (match.groupValues[1].replace(',', '.').toDouble() * factor).toLong()
    }

    fun askedKind(question: String): FileKind? {
        val text = question.lowercase()
        return when {
            listOf("video", "film", "export").any { it in text } -> FileKind.Video
            "foto" in text -> FileKind.Photo
            listOf("audio", "muziek", "geluid").any { it in text } -> FileKind.Audio
            listOf("installatie", "zip", "dmg").any { it in text } -> FileKind.Archive
            "document" in text -> FileKind.Document
            else -> null
        }
    }
}
