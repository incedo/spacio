package com.incedo.spacio.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.formatBytes
import com.incedo.spacio.app.text
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.Arc
import com.incedo.spacio.core.Comparison
import com.incedo.spacio.core.FileTree
import com.incedo.spacio.core.Message
import com.incedo.spacio.core.Node
import com.incedo.spacio.core.ScanResult
import com.incedo.spacio.core.ViewFilter
import com.incedo.spacio.core.msg
import com.incedo.spacio.core.rings
import com.incedo.spacio.core.treemap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.hypot

private const val FOLDERS = 14
private const val INSIDE = 12

/** Een groep kleine bestanden heeft geen echte naam op de schijf. */
val Node.shownName: String get() = if (isSmallFiles) tr("small_files") else name

enum class DiskView(val label: Message) { Map(msg("view.map")), Rings(msg("view.rings")), Tree(msg("view.list")) }

@Composable
fun ViewSwitch(ui: UiState) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    for (view in DiskView.entries) PlainButton(text(view.label), on = ui.view == view) { ui.view = view }
}

/** Op Overzicht staan de onderdelen voorop. De andere weergaven zijn dezelfde als in Schijfruimte. */
@Composable
fun OverviewSwitch(model: AppModel, ui: UiState) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    PlainButton(tr("view.items"), on = overviewView(model) == null) { model.changeOverviewView("") }
    for (view in DiskView.entries) {
        PlainButton(text(view.label), on = overviewView(model) == view) {
            model.changeOverviewView(
                view.name,
            )
            ui.view = view
        }
    }
}

fun overviewView(model: AppModel): DiskView? = DiskView.entries.find { it.name == model.overviewView }

/** De mappenboom met de gekozen filters. Overzicht en Schijfruimte gebruiken dezelfde. */
@Composable
fun rememberTree(model: AppModel, ui: UiState): Node? {
    val scan = model.scan ?: return null
    return ui.tree?.takeIf { it.key.scan.root == scan.root }?.root
}

/** Waar een boom van gemaakt is. De vergelijking telt alleen mee als er op NAS-status gefilterd wordt. */
class TreeKey(val scan: ScanResult, val comparison: Comparison?, val pins: Set<String>, val filter: ViewFilter) {
    fun matches(other: TreeKey) =
        scan === other.scan && comparison === other.comparison && pins == other.pins && filter == other.filter
}

class BuiltTree(val key: TreeKey, val root: Node)

/** Maakt de boom op de achtergrond, ook als een ander scherm open is. Zo staat hij er al als je de kaart opent, en blijft hij staan als je wisselt. */
@Composable
fun TreeBuilder(model: AppModel, ui: UiState) {
    val scan = model.scan
    val comparison = model.comparison.takeIf { ui.filter.nas != null }
    LaunchedEffect(scan, comparison, model.pins, ui.filter) {
        if (scan == null) {
            ui.tree = null
            ui.isDrawing = false
            return@LaunchedEffect
        }
        val key = TreeKey(scan, comparison, model.pins, ui.filter)
        val before = ui.tree
        ui.isDrawing = before == null || !before.key.matches(key)
        if (!ui.isDrawing) return@LaunchedEffect
        // Tijdens het typen pas rekenen als er even niets verandert.
        if (before != null && before.key.filter != key.filter) delay(120)
        ui.tree = BuiltTree(
            key,
            withContext(Dispatchers.Default) { FileTree.build(scan, model.comparison, model.rules, key.filter) },
        )
        ui.isDrawing = false
    }
}

typealias FolderColors = Map<String, Pair<Color, Color>>

/** Elke hoofdmap houdt overal dezelfde kleur, ook als je er dieper in kijkt. */
@Composable
fun folderColors(root: Node?): FolderColors {
    val palette = Palette
    return remember(root, palette) {
        root?.children.orEmpty().mapIndexed { i, node ->
            node.path to
                (
                    palette.folders.getOrNull(
                        i,
                    ) ?: palette.rest
                    )
        }.toMap()
    }
}

@Composable
fun colorOf(path: String, root: String, colors: FolderColors): Pair<Color, Color> {
    val top = root.trimEnd('/') + "/" + path.removePrefix(root.trimEnd('/') + "/").substringBefore('/')
    return colors[top] ?: Palette.rest
}

/** De schijf op Overzicht, met dezelfde weergave, map, filters en selectie als Schijfruimte. */
@Composable
fun DiskOverview(model: AppModel, ui: UiState, view: DiskView) {
    val scan = model.scan
    if (scan == null) {
        Panel {
            Text(if (model.isBusy) tr("view.wait") else tr("view.count_first"))
            if (!model.isBusy) PlainButton(tr("button.count_files")) { model.startScan() }
        }
        return
    }
    val root = rememberTree(model, ui) ?: return Waiting(tr("space.drawing"), Modifier.height(400.dp))
    val folder = root.find(ui.folder ?: root.path) ?: root
    val colors = folderColors(root)
    val pick: (Node) -> Unit = { node ->
        if (node.isFolder && node.children.isNotEmpty()) {
            ui.folder = node.path
        } // Een los bestand kies je in Schijfruimte, waar je ook ziet wat ermee kan.
        else {
            ui.screen = Screen.Space
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Crumbs(root, folder, ui, Modifier)
            Text(
                tr("view.own_folders", Size(folder.bytes)).takeIf { folder === root } ?: formatBytes(folder.bytes),
                Modifier.weight(1f),
                color = Palette.muted,
                maxLines = 1,
            )
            if (ui.filter.isActive) LinkText(tr("button.clear_filters")) { ui.filter = ViewFilter() }
            val chosen = model.selection.size
            LinkText(
                if (chosen >
                    0
                ) {
                    tr("view.chosen", chosen)
                } else {
                    tr("button.open_in_space")
                },
            ) { ui.screen = Screen.Space }
        }
        when (view) {
            DiskView.Map -> NestedMap(model, folder, scan.root, colors, Modifier.fillMaxWidth().height(400.dp), pick)

            DiskView.Rings -> Row(
                Modifier.fillMaxWidth().height(440.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                Rings(model, folder, root, colors, Modifier.weight(1.15f).fillMaxHeight(), { ui.folder = it }, pick)
                Contents(model, folder, scan.totalAllocated, colors, Modifier.weight(1f), pick)
            }

            DiskView.Tree -> TreeList(model, ui, folder, colors, Modifier.fillMaxWidth().height(440.dp)) {}
        }
    }
}

/** Het pad naar de geopende map, om stap voor stap terug te gaan. */
@Composable
fun Crumbs(root: Node, folder: Node, ui: UiState, modifier: Modifier) = Row(
    modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    val home = if (root.path == System.getProperty("user.home")) tr("home_folder") else root.name
    if (folder !== root) {
        LinkText(home) { ui.folder = null }
        Text("›")
        val parent = folder.path.substringBeforeLast('/')
        if (parent != root.path) {
            LinkText(parent.substringAfterLast('/')) { ui.folder = parent }
            Text("›")
        }
    }
    Strong(if (folder === root) home else folder.name, size = 16, maxLines = 1)
    if (ui.isDrawing) Working()
}

/** Elke map een vlak, met daarin de grootste onderdelen. */
@Composable
fun NestedMap(
    model: AppModel,
    folder: Node,
    root: String,
    colors: FolderColors,
    modifier: Modifier,
    onPick: (Node) -> Unit,
) {
    var pointed by remember(folder) { mutableStateOf<Node?>(null) }
    val shown = remember(folder) { folder.children.filter { it.bytes > 0 }.take(FOLDERS) }
    val rest = folder.bytes - shown.sumOf { it.bytes }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).semantics { contentDescription = tr("view.map.label") }) {
            val areas = remember(folder, maxWidth, maxHeight) {
                treemap(
                    shown.map { it.bytes.toDouble() } + listOfNotNull(rest.takeIf { it > 0 }?.toDouble()),
                    maxWidth.value.toDouble(),
                    maxHeight.value.toDouble(),
                )
            }
            areas.forEachIndexed { i, area ->
                val node = shown.getOrNull(i)
                val width = maxWidth * area.width.toFloat()
                val height = maxHeight * area.height.toFloat()
                if (width >= 5.dp && height >= 5.dp) {
                    Box(
                        Modifier.offset(maxWidth * area.x.toFloat(), maxHeight * area.y.toFloat()).size(width, height).padding(
                            2.dp,
                        ),
                    ) {
                        FolderTile(
                            model,
                            node,
                            rest,
                            if (node == null) Palette.rest else colorOf(node.path, root, colors),
                            width - 4.dp,
                            height - 4.dp,
                            { pointed = it },
                            onPick,
                        )
                    }
                }
            }
            if (areas.isEmpty()) Text(tr("view.no_match"), color = Palette.muted)
        }
        Small(pointed?.let { "${shortPath(it.path)}, ${formatBytes(it.bytes)}" } ?: tr("view.map.hint"), maxLines = 2)
    }
}

/** Dezelfde mappen als ringen: van binnen naar buiten steeds een map dieper. Een klik in het midden gaat een map terug. */
@Composable
fun Rings(
    model: AppModel,
    folder: Node,
    root: Node,
    colors: FolderColors,
    modifier: Modifier,
    onUp: (String?) -> Unit,
    onPick: (Node) -> Unit,
) {
    val arcs = remember(folder) { rings(folder) }
    var pointed by remember(folder) { mutableStateOf<Arc?>(null) }
    val palette = Palette
    val fills = arcs.map { arc ->
        val (soft, strong) = if (arc.node == null) palette.rest else colorOf(arc.node!!.path, root.path, colors)
        // Binnen één hoofdmap heeft alles dezelfde kleur. Dan maakt de sterkte het verschil tussen buren.
        val shade = if (folder === root) 0f else (arc.rank % 4) * .16f
        when {
            arc.node == null -> soft
            arc.level == 0 -> lerp(strong, soft, shade)
            arc.level == 1 -> lerp(strong, soft, .45f + shade / 2)
            else -> lerp(strong, soft, .75f + shade / 3)
        }
    }
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            fun arcAt(at: Offset, size: IntSize): Arc? {
                val x = at.x - size.width / 2f
                val y = at.y - size.height / 2f
                val part = hypot(x, y) / (minOf(size.width, size.height) / 2f)
                val level = RINGS.indexOfFirst { part in it }
                val angle = (Math.toDegrees(atan2(x.toDouble(), -y.toDouble())) + 360) % 360
                return arcs.find { it.level == level && angle >= it.start && angle < it.start + it.sweep }
            }
            fun isMiddle(at: Offset, size: IntSize) = hypot(at.x - size.width / 2f, at.y - size.height / 2f) < minOf(
                size.width,
                size.height,
            ) / 2f * RINGS[0].start
            Canvas(
                Modifier.fillMaxSize().semantics {
                    contentDescription = tr(
                        "view.rings.label",
                        folder.name,
                        Size(folder.bytes),
                    )
                }
                    .pointerInput(folder) {
                        detectTapGestures { at ->
                            if (isMiddle(at, size)) {
                                if (folder !== root) {
                                    onUp(
                                        folder.path.substringBeforeLast('/').takeIf { it != root.path },
                                    )
                                }
                            } else {
                                arcAt(at, size)?.node?.let(onPick)
                            }
                        }
                    }
                    .pointerInput(folder) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                pointed =
                                    if (event.type ==
                                        PointerEventType.Exit
                                    ) {
                                        null
                                    } else {
                                        event.changes.firstOrNull()?.let {
                                            arcAt(
                                                it.position,
                                                size,
                                            )
                                        }
                                    }
                            }
                        }
                    },
            ) {
                val radius = size.minDimension / 2
                val chosen = pointed
                arcs.forEachIndexed { i, arc ->
                    val ring = RINGS[arc.level]
                    val width = (ring.endInclusive - ring.start) * radius
                    val middle = (ring.start + ring.endInclusive) / 2 * radius
                    // Een vaste tussenruimte in beeldpunten, zodat smalle bogen ook buiten nog los te zien zijn.
                    val gap = Math.toDegrees(1.5 * density / middle.toDouble()).coerceAtMost(arc.sweep / 3)
                    val inside =
                        chosen == null ||
                            arc.start < chosen.start + chosen.sweep && chosen.start < arc.start + arc.sweep
                    drawArc(
                        fills[i],
                        (arc.start - 90 + gap / 2).toFloat(),
                        (arc.sweep - gap).toFloat(),
                        false,
                        topLeft = Offset(center.x - middle, center.y - middle),
                        size = Size(middle * 2, middle * 2),
                        alpha = if (inside) 1f else .35f,
                        style = Stroke(width - 2 * density),
                    )
                }
            }
            val shown = pointed
            Column(Modifier.width(130.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Strong(formatBytes(shown?.bytes ?: folder.bytes), size = 24, maxLines = 1)
                Small(
                    if (shown != null) {
                        shown.node?.shownName ?: tr("view.other")
                    } else if (folder === root) {
                        shortPath(
                            root.path,
                        )
                    } else {
                        folder.name
                    },
                    maxLines = 1,
                )
                if (shown == null && folder !== root) Small(tr("view.up"), color = palette.blue)
            }
        }
        Small(pointed?.node?.let { shortPath(it.path) } ?: tr("view.rings.hint"), maxLines = 2)
    }
}

/** De ringen als deel van de straal. Het midden is leeg voor de naam en grootte. */
private val RINGS = listOf(0.36f..0.60f, 0.60f..0.80f, 0.80f..0.98f)

@Composable
private fun FolderTile(
    model: AppModel,
    node: Node?,
    rest: Long,
    colors: Pair<Color, Color>,
    width: Dp,
    height: Dp,
    onPoint: (Node) -> Unit,
    onOpen: (Node) -> Unit,
) {
    val named = width > 70.dp && height > 34.dp
    val shape = RoundedCornerShape(if (named) 10.dp else 3.dp)
    val label = node?.let { tr("view.folder", it.shownName, Size(it.bytes)) } ?: tr("view.other_folders", Size(rest))
    Column(
        Modifier.size(width, height).clip(shape).background(colors.first).pointed(node, onPoint).clickable(
            enabled = node != null,
        ) { onOpen(node!!) }.semantics { contentDescription = label },
    ) {
        if (!named) return@Column
        if (node != null && node.children.isEmpty()) {
            Column(
                Modifier.fillMaxSize().background(lerp(colors.first, colors.second, .3f)).chosen(model, node, shape).padding(
                    horizontal = 9.dp,
                ),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    node.name,
                    fontSize = 13.sp,
                    maxLines = if (height > 70.dp) 2 else 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                if (height > 50.dp) Strong(formatBytes(node.bytes), maxLines = 1)
            }
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                node?.shownName ?: tr("view.other"),
                Modifier.weight(1f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (width > 130.dp) Strong(formatBytes(node?.bytes ?: rest), size = 13, maxLines = 1)
        }
        val parts = node?.children.orEmpty().filter { it.bytes > 0 }
        val top = parts.take(INSIDE)
        val inside = height - 34.dp
        if (top.isEmpty() || inside < 24.dp) return@Column
        val left = parts.sumOf { it.bytes } - top.sumOf { it.bytes }
        val wide = width - 10.dp
        val areas = remember(node, width, height) {
            treemap(
                top.map { it.bytes.toDouble() } + listOfNotNull(left.takeIf { it > 0 }?.toDouble()),
                wide.value.toDouble(),
                inside.value.toDouble(),
            )
        }
        Box(Modifier.padding(start = 5.dp).size(wide, inside)) {
            areas.forEachIndexed { i, area ->
                val part = top.getOrNull(i)
                val w = wide * area.width.toFloat()
                val h = inside * area.height.toFloat()
                if (w < 4.dp || h < 4.dp) return@forEachIndexed
                // Het grootste onderdeel is het diepst van kleur, zodat je oog daar het eerst naartoe gaat.
                val fill = lerp(
                    colors.first,
                    colors.second,
                    if (part == null) .12f else (.55f - i * .035f).coerceAtLeast(.18f),
                )
                Column(
                    Modifier.offset(wide * area.x.toFloat(), inside * area.y.toFloat()).size(w, h).padding(1.5.dp).clip(
                        RoundedCornerShape(5.dp),
                    ).background(fill).chosen(model, part, RoundedCornerShape(5.dp))
                        .pointed(part, onPoint).clickable(enabled = part != null) { onOpen(part!!) }.padding(
                            horizontal = 6.dp,
                            vertical = 3.dp,
                        ),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (part != null && w > 62.dp && h > 26.dp) {
                        Text(
                            part.name,
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                        if (h > 42.dp) Strong(formatBytes(part.bytes), size = 12, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Een blauwe rand om wat helemaal gekozen is. */
@Composable
private fun Modifier.chosen(model: AppModel, node: Node?, shape: Shape): Modifier =
    if (node != null && node.selectable &&
        state(model, node) == ToggleableState.On
    ) {
        border(3.dp, Palette.blue, shape)
    } else {
        this
    }

@Composable
private fun Modifier.pointed(node: Node?, onPoint: (Node) -> Unit): Modifier {
    if (node == null) return this
    val source = remember { MutableInteractionSource() }
    val on by source.collectIsHoveredAsState()
    LaunchedEffect(on) { if (on) onPoint(node) }
    return hoverable(source)
}
