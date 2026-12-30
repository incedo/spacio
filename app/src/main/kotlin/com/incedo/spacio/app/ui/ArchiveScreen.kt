package com.incedo.spacio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.Folder
import com.incedo.spacio.core.ArchiveStep
import com.incedo.spacio.core.ArchiveTask
import com.incedo.spacio.core.SideBySide
import com.incedo.spacio.core.SideState
import com.incedo.spacio.core.TaskState
import com.incedo.spacio.core.formatBytes

@Composable
fun ColumnScope.ArchiveScreen(model: AppModel, ui: UiState) {
    val open = model.tasks.filter { it.state != TaskState.Done }
    Header("Archiveren", "Kopiëren, controleren, back-up nagaan en dan pas opruimen.")
    Tabs(listOf("1. Kopiëren naar de NAS", "2. Controleren en bevestigen, ${open.size}"), ui.archiveTab) { ui.archiveTab = it }
    if (ui.archiveTab == 0) CopyTab(model, ui) else ConfirmTab(model, open)
}

@Composable
private fun ColumnScope.CopyTab(model: AppModel, ui: UiState) {
    val scan = model.scan ?: return NeedsScan(model, ui)
    val files = model.selectedFiles()
    val nas = model.folders[Folder.Nas]
    if (files.isEmpty()) {
        return Empty("Nog niets gekozen", "In Voorstel staat wat je waarschijnlijk niet mist op je Mac. Zelf kiezen kan in Schijfruimte.") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Bekijk het voorstel") { ui.screen = Screen.Proposal }
                PlainButton("Naar Schijfruimte") { ui.screen = Screen.Space }
            }
        }
    }
    val rows = remember(files, model.comparison, nas) { SideBySide.rows(files, scan, model.comparison, nas) }
    Row(Modifier.fillMaxWidth().background(Palette.panel).padding(horizontal = 24.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) { Strong("Mac"); Small(shortPath(scan.root), maxLines = 1) }
        Box(Modifier.width(150.dp))
        Column(Modifier.weight(1f)) { Strong("NAS"); Small(if (nas == null) "Nog niet gekozen" else if (!model.comparison.nasChecked) "${shortPath(nas)}, niet bereikbaar bij de scan" else shortPath(nas), maxLines = 1) }
    }
    HorizontalDivider(color = Palette.line)
    LazyColumn(Modifier.weight(1f)) {
        items(rows, key = { (it.mac?.path ?: "") + "|" + (it.nas?.path ?: "") }) { row ->
            Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Cell(row.mac?.name, row.mac?.let { "${shortPath(it.parent)}, ${formatBytes(it.size)}" }, Modifier.weight(1f))
                val color = when (row.state) {
                    SideState.Identical -> Palette.green
                    SideState.Different -> Palette.red
                    SideState.OnlyMac -> Palette.orange
                    SideState.OnlyNas -> Palette.muted
                }
                Column(Modifier.width(150.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Strong(row.state.sign, color = color, size = 20)
                    Small(row.state.label, color = color)
                }
                Cell(row.nas?.name, row.nas?.let { "${shortPath(it.parent)}, ${formatBytes(it.size)}" }, Modifier.weight(1f))
            }
            HorizontalDivider(color = Palette.track)
        }
    }
    val copy = rows.count { it.state == SideState.OnlyMac || it.state == SideState.Different }
    val text = "${filesText(files.size)}, waarvan $copy nog te kopiëren. De Mac-bestanden blijven staan tot je ze één voor één bevestigt." +
        if (rows.any { it.state == SideState.Different }) " Bij andere inhoud krijgt de kopie een eigen naam. Er wordt niets overschreven." else ""
    Footer(if (nas == null) "Kies eerst een map op je NAS." else text) {
        if (nas == null) PlainButton("Koppel je NAS") { ui.screen = Screen.Proposal }
        PrimaryButton(if (copy > 0) "Kopieer naar NAS" else "Controleer kopieën", enabled = nas != null && !model.isBusy) {
            model.prepareArchive(files.map { it.path })
            ui.archiveTab = 1
        }
    }
}

@Composable
private fun Cell(name: String?, info: String?, modifier: Modifier) = Column(modifier) {
    if (name == null) Text("Ontbreekt", color = Palette.muted) else {
        Strong(name, maxLines = 1)
        Small(info.orEmpty(), maxLines = 1)
    }
}

@Composable
private fun ColumnScope.ConfirmTab(model: AppModel, open: List<ArchiveTask>) {
    if (open.isEmpty()) return Empty("Geen open taken", "Bestanden die je naar de NAS kopieert, komen hier om te controleren en te bevestigen.")
    var chosen by remember { mutableStateOf<Long?>(null) }
    val task = open.find { it.id == chosen } ?: open.firstOrNull { it.state == TaskState.Ready } ?: open.first()
    Row(Modifier.weight(1f)) {
        Column(Modifier.width(290.dp).fillMaxHeight()) {
            LazyColumn(Modifier.weight(1f).padding(8.dp)) {
                items(open, key = { it.id }) { item ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (item.id == task.id) Palette.selected else Palette.surface).clickable { chosen = item.id }.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row { Strong(item.name, Modifier.weight(1f), maxLines = 1); Small(formatBytes(item.size)) }
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            repeat(5) { i -> Box(Modifier.weight(1f).height(5.dp).background(stepColor(item, i), RoundedCornerShape(3.dp))) }
                        }
                        Small(item.state.label, color = if (item.state == TaskState.Failed) Palette.red else Palette.muted)
                    }
                }
            }
            Box(Modifier.padding(16.dp)) { PlainButton("Controleer alles opnieuw", enabled = !model.isBusy) { model.recheckArchive() } }
        }
        VerticalDivider(color = Palette.line)
        // Het vinkje hoort bij precies deze taak en deze toestand. Verandert er iets, dan is opnieuw akkoord nodig.
        var agreed by remember(task.id, task.state, task.hash) { mutableStateOf(false) }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column { Strong(task.name, size = 20); Text("${formatBytes(task.size)}, ${task.state.label.lowercase()}", color = Palette.muted) }
                if (task.message.isNotEmpty()) Panel(color = if (task.state == TaskState.Failed) Palette.redSoft else Palette.panel) { Text(task.message) }
                Column(Modifier.border(1.dp, Palette.line, RoundedCornerShape(10.dp))) {
                    ArchiveStep.entries.forEachIndexed { i, step ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            val done = i < task.stepsDone
                            Box(Modifier.size(28.dp).background(stepColor(task, i), CircleShape), contentAlignment = Alignment.Center) {
                                Text(if (done) "✓" else "${i + 1}", color = if (done || stepColor(task, i) == Palette.red) Palette.surface else Palette.text, textAlign = TextAlign.Center)
                            }
                            Column(Modifier.weight(1f)) { Strong(step.title); Small(explain(step)) }
                            Small(if (done) "In orde" else if (i == task.stepsDone) task.state.label else "Nog niet")
                        }
                        if (i < 4) HorizontalDivider(color = Palette.track)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    PathBox("Gaat naar de prullenmand", task.source, Modifier.weight(1f))
                    PathBox("Blijft op de NAS", task.nasPath ?: "Nog geen kopie", Modifier.weight(1f))
                    PathBox("Tweede kopie", task.backupPath ?: "Nog niet gevonden", Modifier.weight(1f))
                }
                if (task.state == TaskState.Ready) {
                    Row(Modifier.toggleable(agreed, role = Role.Checkbox) { agreed = it }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(agreed, null)
                        Text("Ik heb dit bestand onderweg niet nodig")
                    }
                }
            }
            Footer("Vlak voor het verplaatsen worden alle kopieën nog eens vergeleken.") {
                PlainButton("Haal uit de lijst", enabled = !model.isBusy) { model.removeTask(task) }
                PrimaryButton("Verplaats naar prullenmand", enabled = agreed && task.state == TaskState.Ready && !model.isBusy) { model.confirmArchive(task) }
            }
        }
    }
}

@Composable
private fun stepColor(task: ArchiveTask, index: Int): Color = when {
    index < task.stepsDone -> Palette.green
    index == task.stepsDone && task.state == TaskState.Failed -> Palette.red
    index == task.stepsDone -> Color(0xFFE8913A)
    else -> Palette.inputLine
}

private fun explain(step: ArchiveStep) = when (step) {
    ArchiveStep.Destination -> "De NAS is bereikbaar en er is genoeg plek."
    ArchiveStep.Copy -> "Er staat een volledige kopie op de NAS."
    ArchiveStep.Verify -> "De inhoud van de kopie is exact gelijk."
    ArchiveStep.Backup -> "Er is een tweede kopie op een andere opslag."
    ArchiveStep.Confirm -> "Jij geeft akkoord voor dit bestand."
}

@Composable
private fun PathBox(title: String, path: String, modifier: Modifier) = Column(modifier.background(Palette.panel, RoundedCornerShape(8.dp)).padding(12.dp)) {
    Small(title)
    Text(shortPath(path))
}
