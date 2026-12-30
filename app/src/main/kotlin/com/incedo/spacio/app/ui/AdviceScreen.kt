package com.incedo.spacio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.core.Proposal
import com.incedo.spacio.core.Verification
import com.incedo.spacio.core.formatBytes

private const val EXAMPLE = "Ik wil 30 GB vrijmaken. Welke video’s kunnen naar de NAS?"

@Composable
fun ColumnScope.AdviceScreen(model: AppModel, ui: UiState, actions: FileActions) {
    var asked by remember { mutableStateOf<String?>(null) }
    var modelView by remember { mutableStateOf(false) }
    var ignored by remember(model.factSheet) { mutableStateOf<Set<String>>(emptySet()) }
    Header("Vraag de AI om advies", "De app verzamelt de feiten, de AI rangschikt en legt uit.") {
        PlainButton("Lokaal model", on = model.useAi) { model.changeUseAi(true) }
        PlainButton("Geen AI", on = !model.useAi) { model.changeUseAi(false) }
    }
    if (model.scan == null) return NeedsScan(model, ui)

    fun ask(question: String) {
        if (question.isBlank() || model.isBusy) return
        asked = question
        model.askAdvice(question)
        ui.question = ""
    }

    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        asked?.let {
            Text(it, Modifier.align(Alignment.End).widthIn(max = 560.dp).background(Palette.selected, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 12.dp), fontSize = 16.sp, lineHeight = 22.sp)
        }
        val advice = model.advice
        val sheet = model.factSheet
        if (advice == null || sheet == null) {
            Text("Stel een vraag over je bestanden, bijvoorbeeld:", color = Palette.muted)
            LinkText(EXAMPLE) { ask(EXAMPLE) }
            LinkText("Welke installatiebestanden kunnen weg van mijn Mac?") { ask("Welke installatiebestanden kunnen weg van mijn Mac?") }
            return@Column
        }
        val facts = sheet.facts.associateBy { it.code }
        val current = advice.suggestions.filter { it.code !in ignored }
        fun paths(proposal: Proposal) = current.filter { it.proposal == proposal }.mapNotNull { sheet.pathOf(it.code) }
        fun bytes(proposal: Proposal) = formatBytes(current.filter { it.proposal == proposal }.sumOf { facts.getValue(it.code).bytes })

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Strong(advice.summary, Modifier.widthIn(max = 760.dp), size = 20)
            Small("Bron: ${advice.source}. De app controleert elk voorstel aan de vaste regels." + if (advice.rejected > 0) " ${advice.rejected} voorstellen voldeden daar niet aan en zijn weggelaten." else "")
        }
        Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(bytes(Proposal.ArchiveNow), "Staat al op de NAS", "De inhoud is identiek. Na de back-upcontrole kan de lokale kopie weg.", Palette.green, Modifier.weight(1f)) {
                PrimaryButton("Archiveren voorbereiden", paths(Proposal.ArchiveNow).isNotEmpty()) { toArchive(model, ui, paths(Proposal.ArchiveNow)) }
            }
            Card(bytes(Proposal.CopyFirst), "Eerst kopiëren", "Hiervan is nog geen kopie op de NAS bevestigd.", Palette.orange, Modifier.weight(1f)) {
                PlainButton("Kopiëren voorbereiden", paths(Proposal.CopyFirst).isNotEmpty()) { toArchive(model, ui, paths(Proposal.CopyFirst)) }
            }
            Card(bytes(Proposal.Keep), "Blijft op de Mac", "Vastgezet, in gebruik of buiten het startfilter.", Palette.blue, Modifier.weight(1f)) {}
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Strong("Gebruikte gegevens", Modifier.weight(1f), size = 16)
            PlainButton(if (modelView) "Toon echte namen" else "Toon wat het model ziet") { modelView = !modelView }
        }
        Column(Modifier.border(1.dp, Palette.line, RoundedCornerShape(10.dp))) {
            TableHead("Bestand" to 3f, "Type" to 1f, "Grootte" to 1f, "Ongewijzigd" to 1.2f, "Project" to 1.2f, "Kopie op NAS" to 1.4f, "" to 2.4f)
            for (fact in sheet.facts) {
                val path = sheet.pathOf(fact.code) ?: continue
                val suggestion = advice.suggestions.find { it.code == fact.code }
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(3f)) {
                        Strong(if (modelView) fact.code else path.substringAfterLast('/'), maxLines = 1)
                        if (fact.code in ignored) Small("Genegeerd") else suggestion?.let { Small(it.reason + if (it.uncertain) " Onzeker." else "") }
                    }
                    Text(fact.kind.label, Modifier.weight(1f))
                    Text(formatBytes(fact.bytes), Modifier.weight(1f))
                    Text(daysText(fact.ageDays), Modifier.weight(1.2f))
                    Text(fact.project, Modifier.weight(1.2f))
                    Strong(fact.nasCopy.label, Modifier.weight(1.4f), color = if (fact.nasCopy == Verification.Identical) Palette.green else Palette.orange)
                    Row(Modifier.weight(2.4f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinkText(if (fact.code in ignored) "Zet terug" else "Negeer") { ignored = if (fact.code in ignored) ignored - fact.code else ignored + fact.code }
                        LinkText(if (path in model.pins) "Maak los" else "Zet vast") { model.setPinned(path, path !in model.pins) }
                        LinkText("Finder") { actions.reveal(path) }
                    }
                }
                HorizontalDivider(color = Palette.track)
            }
        }
        Small(if (modelView) "Het model krijgt alleen een tijdelijke code. Het kan geen bestanden wijzigen." else "De app vult de echte namen zelf in. Het model krijgt die niet te zien.")
    }
    Footer2 {
        Input(ui.question, "Stel een vraag over je bestanden", Modifier.weight(1f), onSubmit = { ask(ui.question) }) { ui.question = it }
        PrimaryButton("Vraag", enabled = ui.question.isNotBlank() && !model.isBusy) { ask(ui.question) }
    }
}

private fun toArchive(model: AppModel, ui: UiState, paths: List<String>) {
    model.replaceSelection(paths)
    ui.archiveTab = 0
    ui.screen = Screen.Archive
}

@Composable
private fun Footer2(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    HorizontalDivider(color = Palette.line)
    Row(Modifier.fillMaxWidth().background(Palette.panel).padding(horizontal = 24.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
private fun Card(value: String, title: String, text: String, color: Color, modifier: Modifier, action: @Composable () -> Unit) =
    Column(modifier.fillMaxHeight().border(1.dp, Palette.line, RoundedCornerShape(10.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Strong(value, color = color, size = 24)
        Strong(title)
        Text(text, color = Palette.muted)
        Spacer(Modifier.weight(1f))
        action()
    }
