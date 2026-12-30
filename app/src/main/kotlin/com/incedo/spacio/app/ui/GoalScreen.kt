package com.incedo.spacio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.core.Plan
import com.incedo.spacio.core.PlanAction
import com.incedo.spacio.core.formatBytes

@Composable
fun ColumnScope.GoalScreen(model: AppModel, ui: UiState) {
    val scan = model.scan
    Header("Hoeveel ruimte wil je vrijmaken?", "De app zet de bestanden op volgorde. Jij beslist.")
    if (scan == null) return NeedsScan(model, ui)
    // Wat programma's zelf opnieuw maken gaat voor je eigen bestanden.
    val easy = model.cleanup?.easy.orEmpty()
    val easyBytes = easy.sumOf { it.bytes }
    val items = remember(scan, model.comparison, model.groups, easy) {
        Plan.candidates(scan, model.comparison, model.groups).filter { item -> easy.none { item.file.path.startsWith(it.path + "/") || item.file.path == it.path } }
    }
    if (items.isEmpty() && easy.isEmpty()) {
        return Empty("Niets om voor te stellen", "Er zijn geen dubbele bestanden en geen bestanden die aan het startfilter voldoen. In Instellingen kun je dat filter ruimer zetten.") {
            PlainButton("Naar instellingen") { ui.screen = Screen.Settings }
        }
    }
    val max = easyBytes + items.sumOf { it.file.allocated }
    val goal = ui.goal.coerceAtMost(max)
    val count = if (goal <= easyBytes) 0 else Plan.needed(items, goal - easyBytes)
    val chosen = items.take(count)

    Column(Modifier.weight(1f).padding(horizontal = 24.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Text(formatBytes(goal), Modifier.width(220.dp), fontSize = 46.sp, lineHeight = 52.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Column(Modifier.weight(1f)) {
                Slider((goal.toDouble() / max).toFloat(), { ui.goal = (it.toDouble() * max).toLong().coerceAtLeast(1) }, Modifier.semantics { contentDescription = "Doel" })
                Row { Small("0", Modifier.weight(1f)); Small("${formatBytes(max)} is het maximum in deze scan") }
            }
        }
        Column {
            Strong(
                if (easy.isEmpty()) "${filesText(count)} ${if (count == 1) "is" else "zijn"} genoeg, samen ${formatBytes(chosen.sumOf { it.file.allocated })}"
                else if (count == 0) "Dit haal je zonder aan je eigen bestanden te komen"
                else "Opruimen en daarna ${filesText(count)}, samen ${formatBytes(easyBytes + chosen.sumOf { it.file.allocated })}",
                size = 20,
            )
            Text("Volgorde: eerst wat programma’s zelf opnieuw maken, dan wat al op de NAS staat, dan wat nog gekopieerd moet worden, dan dubbele bestanden.", color = Palette.muted)
        }
        if (model.cleanup == null) Row(Modifier.fillMaxWidth().background(Palette.greenSoft, RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Misschien hoef je niet aan je eigen bestanden te komen.", Modifier.weight(1f))
            PlainButton("Kijk eerst wat er weg kan", enabled = !model.isBusy) { model.findCleanup() }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (easy.isNotEmpty()) item(key = "opruimen") {
                HorizontalDivider(color = Palette.line)
                Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Box(Modifier.size(26.dp).background(Palette.green, CircleShape), contentAlignment = Alignment.Center) { Strong("1", color = Palette.surface, size = 12) }
                    Column(Modifier.weight(1.4f)) { Strong("Opruimen wat veilig weg kan"); Small(if (easy.size == 1) "1 onderdeel" else "${easy.size} onderdelen") }
                    LinkText("Bekijk en ruim op", Modifier.weight(1f)) {
                        model.chooseCleanup(easy.map { it.id }, true)
                        ui.cleanupConfirm = true
                        ui.screen = Screen.Cleanup
                    }
                    Text(formatBytes(easyBytes), Modifier.width(70.dp), textAlign = TextAlign.End)
                    Text("samen ${formatBytes(easyBytes)}", Modifier.width(110.dp), color = Palette.muted, textAlign = TextAlign.End)
                }
            }
            itemsIndexed(items, key = { _, item -> item.file.path }) { i, item ->
                val needed = i < count
                HorizontalDivider(color = Palette.line)
                Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Box(Modifier.size(26.dp).background(if (needed) Palette.blue else Palette.track, CircleShape), contentAlignment = Alignment.Center) {
                        Strong("${i + if (easy.isEmpty()) 1 else 2}", color = if (needed) Palette.onBlue else Palette.text, size = 12)
                    }
                    Column(Modifier.weight(1.4f)) { Strong(item.file.name, maxLines = 1); Small(shortPath(item.file.parent), maxLines = 1) }
                    Text(item.action.label, Modifier.weight(1f))
                    Text(formatBytes(item.file.allocated), Modifier.width(70.dp), textAlign = TextAlign.End)
                    Text(if (needed) "samen ${formatBytes(easyBytes + items.take(i + 1).sumOf { it.file.allocated })}" else "niet nodig", Modifier.width(110.dp), color = Palette.muted, textAlign = TextAlign.End)
                }
            }
        }
    }
    Footer("Dit is een voorstel. Er is niets aangevinkt of verplaatst. De echte besparing kan lager uitvallen.") {
        if (chosen.any { it.action == PlanAction.Duplicate }) PlainButton("Kies bij dubbele bestanden") { ui.duplicateTab = 0; ui.screen = Screen.Duplicates }
        val archive = chosen.filter { it.action != PlanAction.Duplicate }.map { it.file.path }
        PrimaryButton("Controleer dit voorstel", enabled = archive.isNotEmpty()) {
            model.replaceSelection(archive)
            ui.archiveTab = 0
            ui.screen = Screen.Archive
        }
    }
}
