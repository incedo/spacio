package com.incedo.spacio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.Folder
import com.incedo.spacio.core.Explain
import com.incedo.spacio.core.FileEntry
import com.incedo.spacio.core.FileTree
import com.incedo.spacio.core.NasStatus
import com.incedo.spacio.core.Node
import com.incedo.spacio.core.ViewFilter
import com.incedo.spacio.core.formatBytes
import com.incedo.spacio.core.nasStatus
import com.incedo.spacio.core.treemap
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun ColumnScope.SpaceScreen(model: AppModel, ui: UiState, actions: FileActions) {
    val scan = model.scan
    var reviewing by remember { mutableStateOf<List<FileEntry>?>(null) }
    val freed = model.freedSinceLastScan
    val subtitle = when {
        scan == null -> "Zie wat de meeste ruimte inneemt."
        freed == null || kotlin.math.abs(freed) < 1_000_000 -> "${shortPath(scan.root)} met ${scan.fileCount.let { if (it >= 1000) "%,d".format(java.util.Locale.forLanguageTag("nl"), it) else "$it" }} bestanden. Vrij op deze schijf: ${formatBytes(scan.freeBytes)}."
        else -> "Vrij op deze schijf: ${formatBytes(scan.freeBytes)}, ${formatBytes(kotlin.math.abs(freed))} ${if (freed > 0) "meer" else "minder"} dan bij de vorige meting."
    }
    Header("Schijfruimte", subtitle) {
        if (scan != null) {
            ViewSwitch(ui)
            PlainButton("Opnieuw scannen", enabled = !model.isBusy) { model.startScan() }
        }
    }
    if (scan == null) return NeedsScan(model, ui)

    val review = reviewing
    if (review != null) {
        Review(model, review, Modifier.weight(1f))
        Footer(selectionText(model)) {
            PlainButton("Terug naar overzicht") { reviewing = null }
            PrimaryButton("Archiveren voorbereiden", enabled = model.selection.isNotEmpty()) { ui.archiveTab = 0; ui.screen = Screen.Archive }
        }
        return
    }

    val root = rememberTree(model, ui)
    // Verdwijnt een map na een scan of door een filter, dan valt het overzicht terug op de hoofdmap.
    val folder = root?.let { it.find(ui.folder ?: it.path) ?: it }
    val colors = folderColors(root)
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.weight(1f).padding(horizontal = 24.dp, vertical = 16.dp).focusRequester(focus).focusable().onPreviewKeyEvent { event ->
            val path = focused
            when {
                path == null || event.type != KeyEventType.KeyDown -> false
                event.key == Key.R && event.isMetaPressed -> { actions.reveal(path); true }
                else -> false
            }
        },
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Filters(root, folder, ui)
        if (root == null || folder == null) return@Column Waiting("Je kaart wordt getekend")
        val open: (Node) -> Unit = { node -> ui.folder = node.path }
        val pick: (Node) -> Unit = { node ->
            focused = node.path
            if (node.isFolder && !isLibrary(node)) open(node) else if (node.selectable) toggle(model, node)
        }
        Explain.of(folder.path, model.folders[Folder.Mac] ?: "")?.let { Text(it, color = Palette.muted) }
        if (ui.view == DiskView.Tree) {
            TreeList(model, ui, folder, colors, Modifier.weight(1f)) { focused = it.path }
        } else {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (ui.view == DiskView.Rings) Rings(model, folder, root, colors, Modifier.weight(1.15f).fillMaxHeight(), { ui.folder = it }, pick)
                else NestedMap(model, folder, root.path, colors, Modifier.weight(1.15f).fillMaxHeight(), pick)
                Contents(model, folder, scan.totalAllocated, colors, Modifier.weight(1f), pick)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val skipped = if (scan.unreadable.isEmpty()) "" else (if (scan.unreadable.size == 1) "1 map of bestand was niet leesbaar en telt niet mee. " else "${scan.unreadable.size} mappen of bestanden waren niet leesbaar en tellen niet mee. ")
            Small(skipped + (focused?.let(::shortPath) ?: "Klik op een map om erin te kijken, of op een bestand om het te kiezen."), Modifier.weight(1f), maxLines = 2)
            if (scan.unreadable.isNotEmpty() && model.access.granted == false) LinkText("Geef toegang") { model.access.ask() }
            focused?.takeIf { !it.endsWith("/" + FileTree.SMALL_FILES) }?.let { path ->
                LinkText("Voorvertoning") { actions.preview(path) }
                LinkText("Toon in Finder") { actions.reveal(path) }
                LinkText(if (path in model.pins) "Maak los" else "Zet vast") { model.setPinned(path, path !in model.pins) }
            }
        }
    }
    Footer(selectionText(model)) {
        PlainButton("Wis selectie", enabled = model.selection.isNotEmpty()) { model.replaceSelection(emptyList()) }
        PrimaryButton("Bekijk selectie", enabled = model.selection.isNotEmpty()) { reviewing = model.selectedFiles() }
    }
}

/** Een app of beheerde bibliotheek is één geheel. Daar valt niets in te kiezen. */
private fun isLibrary(node: Node) = node.isFolder && node.children.isEmpty() || node.isFolder && !node.selectable && node.name.contains('.') && !node.name.startsWith(".")

private fun selectionText(model: AppModel): String {
    val files = model.selectedFiles()
    if (files.isEmpty()) return "Nog niets gekozen."
    return "${filesText(files.size)} geselecteerd, ${formatBytes(files.sumOf { it.allocated })}. Dit is een schatting."
}

internal fun state(model: AppModel, node: Node): ToggleableState {
    val chosen = node.chosenCount(model.selection)
    return if (chosen == 0) ToggleableState.Off else if (chosen == node.selectableCount) ToggleableState.On else ToggleableState.Indeterminate
}

private fun toggle(model: AppModel, node: Node) =
    model.select(node.selectableFiles().map { it.path }, state(model, node) != ToggleableState.On)

@Composable
private fun Filters(root: Node?, folder: Node?, ui: UiState) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (root != null && folder != null) Crumbs(root, folder, ui, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
        Input(ui.filter.query, "Zoek op naam", Modifier.width(150.dp)) { ui.filter = ui.filter.copy(query = it) }
        Choice(listOf(0L to "Alle groottes", 100_000_000L to "Vanaf 100 MB", 1_000_000_000L to "Vanaf 1 GB", 10_000_000_000L to "Vanaf 10 GB"), ui.filter.minBytes) {
            ui.filter = ui.filter.copy(minBytes = it)
        }
        Choice(listOf(0 to "Elke ouderdom", 180 to "Vanaf 180 dagen", 365 to "Vanaf 1 jaar"), ui.filter.minAgeDays) { ui.filter = ui.filter.copy(minAgeDays = it) }
        Choice(listOf<Pair<NasStatus?, String>>(null to "Elke NAS-status", NasStatus.Copy to "Ook op NAS", NasStatus.NoCopy to "Niet op NAS"), ui.filter.nas) {
            ui.filter = ui.filter.copy(nas = it)
        }
        ui.filter.sort?.let { Strong("Soort: ${it.label}", maxLines = 1) }
        if (ui.filter.isActive) PlainButton("Wis filters") { ui.filter = ViewFilter() }
    }
}

@Composable
private fun NodeCheck(model: AppModel, node: Node) {
    if (node.selectable) {
        TriStateCheckbox(state(model, node), { toggle(model, node) }, Modifier.size(24.dp).semantics { contentDescription = "Selecteer ${node.name}" })
    } else {
        Lock(node.lockedReason ?: "Blijft staan")
    }
}

@Composable
fun Lock(reason: String) = Text("🔒", Modifier.width(24.dp).semantics { contentDescription = reason }, fontSize = 12.sp, textAlign = TextAlign.Center)

private fun info(model: AppModel, node: Node): String {
    val file = node.file
    return when {
        file == null && !node.isFolder -> "${node.fileCount} bestanden, elk te klein om los te tonen"
        !node.selectable -> node.lockedReason ?: "Blijft staan, om verschillende redenen"
        file == null -> filesText(node.fileCount)
        else -> (if (model.rules.ageDays(file) <= 0) "Vandaag gewijzigd, " else "${daysText(model.rules.ageDays(file))} ongewijzigd, ") + "${model.comparison.nasStatus(file).label.replaceFirstChar { if (it == 'N' && !model.comparison.nasChecked) it else it.lowercaseChar() }}"
    }
}

@Composable
internal fun Contents(model: AppModel, folder: Node, total: Long, colors: FolderColors, modifier: Modifier, onPick: (Node) -> Unit) {
    var byName by remember { mutableStateOf(false) }
    val children = remember(folder, byName) { if (byName) folder.children.sortedBy { it.name.lowercase() } else folder.children }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Strong("${formatBytes(folder.bytes)} zichtbaar", size = 16)
            Text(if (folder.bytes < total) " van ${formatBytes(total)}" else "", Modifier.weight(1f), color = Palette.muted)
            LinkText(if (byName) "Op naam" else "Op grootte") { byName = !byName }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(children, key = { it.path }) { node ->
                val share = if (folder.bytes == 0L) 0f else node.bytes.toFloat() / folder.bytes
                HorizontalDivider(color = Palette.line)
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable { onPick(node) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    NodeCheck(model, node)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(node.name + if (node.isFolder) " ›" else "", fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Small(info(model, node), maxLines = 1)
                        Bar(share, colorOf(node.path, model.scan!!.root, colors).second, Modifier.fillMaxWidth(), height = 5)
                    }
                    Text(formatBytes(node.bytes), Modifier.width(64.dp), textAlign = TextAlign.End)
                    Text("${(share * 100).roundToInt()}%", Modifier.width(38.dp), color = Palette.muted, textAlign = TextAlign.End)
                }
            }
        }
    }
}

@Composable
internal fun TreeList(model: AppModel, ui: UiState, folder: Node, colors: FolderColors, modifier: Modifier, onFocus: (Node) -> Unit) {
    val rows = remember(folder, ui.expanded) {
        buildList {
            fun add(nodes: List<Node>, depth: Int) {
                for (node in nodes) {
                    add(node to depth)
                    if (node.isFolder && node.path in ui.expanded) add(node.children, depth + 1)
                }
            }
            add(folder.children, 0)
        }
    }
    Column(modifier.border(1.dp, Palette.line, RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp))) {
        TableHead("Naam" to 3.8f, "Grootte" to 1f, "Aandeel" to 2f, "Ongewijzigd" to 1.4f, "NAS" to 1.8f)
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows, key = { it.first.path }) { (node, depth) ->
                val file = node.file
                val share = if (folder.bytes == 0L) 0f else node.bytes.toFloat() / folder.bytes
                val chosen = file != null && file.path in model.selection
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 40.dp).background(if (chosen) Palette.selected else Palette.surface)
                        .clickable {
                            onFocus(node)
                            if (node.isFolder) ui.expanded = if (node.path in ui.expanded) ui.expanded - node.path else ui.expanded + node.path
                            else if (node.selectable) toggle(model, node)
                        }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(Modifier.weight(3.8f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Spacer(Modifier.width((depth * 20).dp))
                        Text(if (!node.isFolder) "" else if (node.path in ui.expanded) "⌄" else "›", Modifier.width(12.dp))
                        NodeCheck(model, node)
                        Text(node.name, fontWeight = if (node.isFolder) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    }
                    Text(formatBytes(node.bytes), Modifier.weight(1f))
                    Row(Modifier.weight(2f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Bar(share, colorOf(node.path, model.scan!!.root, colors).second, Modifier.weight(1f))
                        Text("${(share * 100).roundToInt()}%", Modifier.width(38.dp), color = Palette.muted, textAlign = TextAlign.End)
                    }
                    Text(file?.let { daysText(model.rules.ageDays(it)) }.orEmpty(), Modifier.weight(1.4f))
                    Text(if (file == null) "" else if (node.selectable) model.comparison.nasStatus(file).label else "Blijft staan", Modifier.weight(1.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                HorizontalDivider(color = Palette.track)
            }
        }
    }
}

@Composable
private fun Review(model: AppModel, files: List<FileEntry>, modifier: Modifier) {
    val nas = model.folders[Folder.Nas]
    LazyColumn(modifier.padding(horizontal = 24.dp)) {
        item {
            Column(Modifier.padding(vertical = 20.dp)) {
                Strong("Selectie controleren", size = 20)
                Text("Haal een vinkje weg om een bestand uit de selectie te halen. Er is nog niets verplaatst.", color = Palette.muted)
            }
        }
        items(files, key = { it.path }) { file ->
            val on = file.path in model.selection
            val copy = model.comparison.nasCopies[file.path]
            val target = copy ?: nas?.let { it + file.path.removePrefix(model.scan!!.root) }
            HorizontalDivider(color = Palette.line)
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TriStateCheckbox(if (on) ToggleableState.On else ToggleableState.Off, { model.select(listOf(file.path), !on) }, Modifier.size(24.dp).semantics { contentDescription = "Houd ${file.name} in de selectie" })
                Column(Modifier.weight(1f)) { Small("Van de Mac"); Text(shortPath(file.path)) }
                Column(Modifier.weight(1f)) { Small("Naar de NAS"); Text(target?.let(::shortPath) ?: "Kies eerst een NAS-map") }
                Text(if (copy != null) "Kopie gevonden" else "Moet nog gekopieerd", Modifier.width(150.dp), color = Palette.muted)
                Strong(formatBytes(file.allocated), Modifier.width(64.dp))
            }
        }
    }
}
