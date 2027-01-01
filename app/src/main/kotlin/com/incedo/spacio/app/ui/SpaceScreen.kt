package com.incedo.spacio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import com.incedo.spacio.app.formatBytes
import com.incedo.spacio.app.text
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.Explain
import com.incedo.spacio.core.FileEntry
import com.incedo.spacio.core.FileTree
import com.incedo.spacio.core.NasStatus
import com.incedo.spacio.core.Node
import com.incedo.spacio.core.Os
import com.incedo.spacio.core.Size
import com.incedo.spacio.core.ViewFilter
import com.incedo.spacio.core.nasStatus
import kotlin.math.roundToInt

@Composable
fun ColumnScope.SpaceScreen(model: AppModel, ui: UiState, actions: FileActions) {
    val scan = model.scan
    var reviewing by remember { mutableStateOf<List<FileEntry>?>(null) }
    val freed = model.freedSinceLastScan
    val subtitle = when {
        scan == null -> tr("space.subtitle")

        freed == null || kotlin.math.abs(freed) < 1_000_000 -> tr(
            "space.subtitle.free",
            shortPath(scan.root),
            scan.fileCount,
            Size(scan.freeBytes),
        )

        freed > 0 -> tr("space.subtitle.more", Size(scan.freeBytes), Size(freed))

        else -> tr("space.subtitle.less", Size(scan.freeBytes), Size(-freed))
    }
    Header(tr("screen.space"), subtitle) {
        if (scan != null) {
            ViewSwitch(ui)
            PlainButton(tr("button.rescan"), enabled = !model.isBusy) { model.startScan() }
        }
    }
    if (scan == null) return NeedsScan(model, ui)

    val review = reviewing
    if (review != null) {
        Review(model, review, Modifier.weight(1f))
        Footer(selectionText(model)) {
            PlainButton(tr("button.to_overview")) { reviewing = null }
            PrimaryButton(tr("button.prepare_archive"), enabled = model.selection.isNotEmpty()) {
                ui.archiveTab = 0
                ui.screen =
                    Screen.Archive
            }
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
        Modifier.weight(1f).padding(24.dp, 16.dp).focusRequester(focus).focusable().onPreviewKeyEvent { event ->
            val path = focused
            when {
                path == null || event.type != KeyEventType.KeyDown -> false

                event.key == Key.R && event.isMetaPressed -> {
                    actions.reveal(path)
                    true
                }

                else -> false
            }
        },
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Filters(root, folder, ui)
        if (root == null || folder == null) return@Column Waiting(tr("space.drawing"))
        val open: (Node) -> Unit = { node -> ui.folder = node.path }
        val pick: (Node) -> Unit = { node ->
            focused = node.path
            if (node.isFolder && !isLibrary(node)) {
                open(node)
            } else if (node.selectable) {
                toggle(model, node)
            }
        }
        Explain.of(folder.path, model.settings.folders[Folder.Mac] ?: "")?.let { Text(text(it), color = Palette.muted) }
        if (ui.view == DiskView.Tree) {
            TreeList(model, ui, folder, colors, Modifier.weight(1f)) { focused = it.path }
        } else {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (ui.view == DiskView.Rings) {
                    Rings(
                        model,
                        folder,
                        root,
                        colors,
                        Modifier.weight(1.15f).fillMaxHeight(),
                        { ui.folder = it },
                        pick,
                    )
                } else {
                    NestedMap(model, folder, root.path, colors, Modifier.weight(1.15f).fillMaxHeight(), pick)
                }
                Contents(model, folder, scan.totalAllocated, colors, Modifier.weight(1f), pick)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val skipped = if (scan.unreadable.isEmpty()) "" else tr("space.unreadable", scan.unreadable.size) + " "
            Small(skipped + (focused?.let(::shortPath) ?: tr("space.click")), Modifier.weight(1f), maxLines = 2)
            if (scan.unreadable.isNotEmpty() &&
                model.access.granted == false
            ) {
                LinkText(tr("button.give_access")) { model.access.ask() }
            }
            focused?.takeIf { !it.endsWith("/" + FileTree.SMALL_FILES) }?.let { path ->
                LinkText(tr("button.preview")) { actions.preview(path) }
                LinkText(tr("button.show_in_finder")) { actions.reveal(path) }
                LinkText(if (path in model.settings.pins) tr("button.unpin") else tr("button.pin")) {
                    model.setPinned(path, path !in model.settings.pins)
                }
            }
        }
    }
    Footer(selectionText(model)) {
        PlainButton(tr("button.clear_selection"), enabled = model.selection.isNotEmpty()) {
            model.replaceSelection(emptyList())
        }
        PrimaryButton(tr("button.view_selection"), enabled = model.selection.isNotEmpty()) {
            reviewing =
                model.selectedFiles()
        }
    }
}

/** Een app of beheerde bibliotheek is één geheel. Daar valt niets in te kiezen. */
private fun isLibrary(node: Node) =
    node.isFolder && (node.children.isEmpty() || (!node.selectable && '.' in node.name && !node.name.startsWith(".")))

private fun selectionText(model: AppModel): String {
    val files = model.selectedFiles()
    if (files.isEmpty()) return tr("nothing_chosen")
    return tr("space.selected", files.size, Size(files.sumOf { it.allocated }))
}

internal fun state(model: AppModel, node: Node): ToggleableState {
    val chosen = node.chosenCount(model.selection)
    return if (chosen ==
        0
    ) {
        ToggleableState.Off
    } else if (chosen ==
        node.selectableCount
    ) {
        ToggleableState.On
    } else {
        ToggleableState.Indeterminate
    }
}

private fun toggle(model: AppModel, node: Node) =
    model.select(node.selectableFiles().map { it.path }, state(model, node) != ToggleableState.On)

// De letters van Linux en Windows zijn breder dan die van de Mac.
private val searchWidth = if (Os.current == Os.Mac) 150.dp else 158.dp
private val filterGap = if (Os.current == Os.Mac) 8.dp else 5.dp

@Composable
private fun Filters(root: Node?, folder: Node?, ui: UiState) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(filterGap)) {
        if (root != null && folder != null) {
            Crumbs(root, folder, ui, Modifier.weight(1f))
        } else {
            Spacer(Modifier.weight(1f))
        }
        Input(ui.filter.query, tr("filter.name"), Modifier.width(searchWidth)) {
            ui.filter = ui.filter.copy(query = it)
        }
        Choice(
            listOf(
                0L to tr("filter.any_size"),
                100_000_000L to tr("filter.from_size", Size(100_000_000)),
                1_000_000_000L to tr("filter.from_size", Size(1_000_000_000)),
                10_000_000_000L to tr("filter.from_size", Size(10_000_000_000)),
            ),
            ui.filter.minBytes,
        ) {
            ui.filter = ui.filter.copy(minBytes = it)
        }
        Choice(
            listOf(0 to tr("filter.any_age"), 180 to tr("filter.from_days", 180), 365 to tr("filter.one_year")),
            ui.filter.minAgeDays,
        ) { ui.filter = ui.filter.copy(minAgeDays = it) }
        Choice(
            listOf<Pair<NasStatus?, String>>(
                null to tr("filter.any_nas"),
                NasStatus.Copy to tr("nas.copy"),
                NasStatus.NoCopy to tr("nas.no_copy"),
            ),
            ui.filter.nas,
        ) {
            ui.filter = ui.filter.copy(nas = it)
        }
        ui.filter.sort?.let { Strong(tr("filter.sort", it.label), maxLines = 1) }
        if (ui.filter.isActive) PlainButton(tr("button.clear_filters")) { ui.filter = ViewFilter() }
    }
}

@Composable
private fun NodeCheck(model: AppModel, node: Node) {
    if (node.selectable) {
        TriStateCheckbox(
            state(model, node),
            { toggle(model, node) },
            Modifier.size(24.dp).semantics { contentDescription = tr("select_item", node.shownName) },
        )
    } else {
        Lock(node.lockedReason?.let(::text) ?: tr("space.stays"))
    }
}

@Composable
fun Lock(reason: String) = Text(
    "🔒",
    Modifier.width(24.dp).semantics { contentDescription = reason },
    fontSize = 12.sp,
    textAlign = TextAlign.Center,
)

private fun info(model: AppModel, node: Node): String {
    val file = node.file
    return when {
        file == null && !node.isFolder -> tr("small_files.count", node.fileCount)
        !node.selectable -> node.lockedReason?.let(::text) ?: tr("space.stays_mixed")
        file == null -> filesText(node.fileCount)
        else -> "${unchangedText(model.rules.ageDays(file))} · ${text(model.comparison.nasStatus(file).label)}"
    }
}

@Composable
internal fun Contents(
    model: AppModel,
    folder: Node,
    total: Long,
    colors: FolderColors,
    modifier: Modifier,
    onPick: (Node) -> Unit,
) {
    var byName by remember { mutableStateOf(false) }
    val children = remember(folder, byName) {
        if (byName) folder.children.sortedBy { it.name.lowercase() } else folder.children
    }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Strong(tr("space.visible", Size(folder.bytes)), size = 16)
            Text(
                if (folder.bytes < total) " " + tr("space.of", Size(total)) else "",
                Modifier.weight(1f),
                color = Palette.muted,
            )
            LinkText(if (byName) tr("sort.by_name") else tr("sort.by_size")) { byName = !byName }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(children, key = { it.path }) { node ->
                val share = if (folder.bytes == 0L) 0f else node.bytes.toFloat() / folder.bytes
                HorizontalDivider(color = Palette.line)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable { onPick(node) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    NodeCheck(model, node)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            node.shownName + if (node.isFolder) " ›" else "",
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                        Small(info(model, node), maxLines = 2)
                        Bar(
                            share,
                            colorOf(node.path, model.scan!!.root, colors).second,
                            Modifier.fillMaxWidth(),
                            height = 5,
                        )
                    }
                    Text(formatBytes(node.bytes), Modifier.width(64.dp), textAlign = TextAlign.End)
                    Text(
                        "${(share * 100).roundToInt()}%",
                        Modifier.width(38.dp),
                        color = Palette.muted,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
internal fun TreeList(
    model: AppModel,
    ui: UiState,
    folder: Node,
    colors: FolderColors,
    modifier: Modifier,
    onFocus: (Node) -> Unit,
) {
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
        TableHead(
            tr("column.name") to 3.8f,
            tr("column.size") to 1f,
            tr("column.share") to 2f,
            tr("column.unchanged") to 1.4f,
            "NAS" to 1.8f,
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows, key = { it.first.path }) { (node, depth) ->
                val file = node.file
                val share = if (folder.bytes == 0L) 0f else node.bytes.toFloat() / folder.bytes
                val chosen = file != null && file.path in model.selection
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 40.dp).background(
                        if (chosen) Palette.selected else Palette.surface,
                    )
                        .clickable {
                            onFocus(node)
                            if (node.isFolder) {
                                ui.expanded =
                                    if (node.path in ui.expanded) ui.expanded - node.path else ui.expanded + node.path
                            } else if (node.selectable) {
                                toggle(model, node)
                            }
                        }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        Modifier.weight(3.8f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Spacer(Modifier.width((depth * 20).dp))
                        Text(
                            if (!node.isFolder) {
                                ""
                            } else if (node.path in ui.expanded) {
                                "⌄"
                            } else {
                                "›"
                            },
                            Modifier.width(12.dp),
                        )
                        NodeCheck(model, node)
                        Text(
                            node.name,
                            fontWeight = if (node.isFolder) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                    }
                    Text(formatBytes(node.bytes), Modifier.weight(1f))
                    Row(
                        Modifier.weight(2f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Bar(share, colorOf(node.path, model.scan!!.root, colors).second, Modifier.weight(1f))
                        Text(
                            "${(share * 100).roundToInt()}%",
                            Modifier.width(38.dp),
                            color = Palette.muted,
                            textAlign = TextAlign.End,
                        )
                    }
                    Text(file?.let { daysText(model.rules.ageDays(it)) }.orEmpty(), Modifier.weight(1.4f))
                    Text(
                        if (file == null) {
                            ""
                        } else if (node.selectable) {
                            model.comparison.nasStatus(file).label.let(::text)
                        } else {
                            tr("space.stays")
                        },
                        Modifier.weight(1.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider(color = Palette.track)
            }
        }
    }
}

@Composable
private fun Review(model: AppModel, files: List<FileEntry>, modifier: Modifier) {
    val nas = model.settings.folders[Folder.Nas]
    LazyColumn(modifier.padding(horizontal = 24.dp)) {
        item {
            Column(Modifier.padding(vertical = 20.dp)) {
                Strong(tr("selection.check"), size = 20)
                Text(tr("selection.check.why"), color = Palette.muted)
            }
        }
        items(files, key = { it.path }) { file ->
            val on = file.path in model.selection
            val copy = model.comparison.nasCopies[file.path]
            val target = copy ?: nas?.let { it + file.path.removePrefix(model.scan!!.root) }
            HorizontalDivider(color = Palette.line)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TriStateCheckbox(
                    if (on) ToggleableState.On else ToggleableState.Off,
                    { model.select(listOf(file.path), !on) },
                    Modifier.size(24.dp).semantics { contentDescription = tr("selection.keep", file.name) },
                )
                Column(Modifier.weight(1f)) {
                    Small(tr("selection.from"))
                    Text(shortPath(file.path))
                }
                Column(Modifier.weight(1f)) {
                    Small(tr("selection.to"))
                    Text(target?.let(::shortPath) ?: tr("selection.no_nas"))
                }
                Text(
                    if (copy != null) tr("selection.copy_found") else tr("selection.to_copy"),
                    Modifier.width(150.dp),
                    color = Palette.muted,
                )
                Strong(formatBytes(file.allocated), Modifier.width(64.dp))
            }
        }
    }
}
