package com.incedo.spacio.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.AppInfo
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.formatBytes
import com.incedo.spacio.app.text
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.CleanGroup
import com.incedo.spacio.core.CleanItem
import com.incedo.spacio.core.CleanupResult
import com.incedo.spacio.core.Size
import kotlin.math.roundToInt

private val safeColor = Color(0xFF12A682)
private val checkColor = Color(0xFFE8913A)

@Composable
fun ColumnScope.OverviewScreen(model: AppModel, ui: UiState, actions: FileActions) {
    val found = model.cleanup
    LaunchedEffect(found, model.scan, model.removals) { model.refreshSpace() }
    val (total, free) = model.space
    val full = if (total > 0) ((total - free) * 100.0 / total).roundToInt() else 0
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 36.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        model.searching?.let { return@Column Searching(it) }
        if (found == null && model.isOpening) return@Column Waiting(tr("opening.title"))
        if (found == null) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Strong(if (total > 0) tr("overview.full", full) else tr("overview.where"), size = 38)
                Text(
                    tr("overview.intro", AppInfo.name),
                    Modifier.widthIn(max = 700.dp),
                    color = Palette.muted,
                    fontSize = 16.sp,
                    lineHeight = 23.sp,
                )
            }
            FreeSpace(model, 0, 0)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PrimaryButton(tr("button.find"), enabled = !model.isBusy) { model.findCleanup() }
                Text(tr("overview.looking_is_safe"), color = Palette.muted)
            }
            Strong(tr("overview.places"), Modifier.padding(top = 6.dp), size = 20)
            Places(emptyMap(), live = false)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Promise(tr("promise.local"), tr("promise.local.why"), Modifier.weight(1f))
                Promise(tr("promise.plain"), tr("promise.plain.why"), Modifier.weight(1f))
                Promise(tr("promise.undo"), tr("promise.undo.why"), Modifier.weight(1f))
            }
            return@Column
        }

        // Bouwsel van een project waar je nu aan werkt kan veilig weg, maar hoort niet bij het voorstel.
        val check = found.items.sumOf { it.bytes } - found.easyBytes
        val cleaned = model.removals.sumOf { it.bytes }
        FreeSpace(model, found.easyBytes, check)
        if (found.easyBytes > 0) {
            Hero {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Strong(countUp(found.easyBytes, ui), size = 64, color = Palette.green)
                    Strong(tr("overview.safe"), size = 24)
                    val after = if (total > 0) ((total - free - found.easyBytes) * 100.0 / total).roundToInt() else full
                    Text(
                        listOfNotNull(
                            photos(found.easyBytes),
                            tr("overview.disk_after", full, after).takeIf { after < full },
                            tr("overview.can_remake"),
                        ).joinToString(" "),
                        Modifier.padding(top = 6.dp).widthIn(max = 560.dp),
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    )
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrimaryButton(tr("button.review_clean"), enabled = !model.isBusy) {
                        model.chooseCleanup(found.easy.map { it.id }, true)
                        ui.cleanupConfirm = true
                        ui.screen = Screen.Cleanup
                    }
                    Small(tr("overview.review_first"))
                    CopyLink(tr("button.share"), tr("share.copied")) {
                        actions.copy(
                            shareText(found, tr("share.found", Size(found.easyBytes), AppInfo.name)),
                        )
                    }
                }
            }
        } else {
            Hero {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Strong(
                        if (cleaned > 0) tr("overview.cleaned", Size(cleaned)) else tr("overview.tidy"),
                        size = 38,
                        color = Palette.green,
                    )
                    Text(if (cleaned > 0) tr("overview.cleaned.why") else tr("overview.tidy.why"))
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlainButton(tr("button.search_again"), enabled = !model.isBusy) { model.findCleanup() }
                    if (cleaned > 0) {
                        CopyLink(tr("button.share"), tr("share.copied")) {
                            actions.copy(
                                shareText(found, tr("share.cleaned", Size(cleaned), AppInfo.name)),
                            )
                        }
                    }
                }
            }
        }
        TrashNote(model, actions)

        val groups = found.items.groupBy { it.group }.toList().sortedByDescending { (_, items) ->
            items.sumOf { it.bytes }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Strong(tr("overview.what"), Modifier.weight(1f), size = 20)
            OverviewSwitch(model, ui)
        }
        val view = overviewView(model)
        if (view != null) {
            DiskOverview(model, ui, view)
        } else if (groups.isEmpty()) {
            Text(tr("overview.nothing"), color = Palette.muted)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for (row in groups.chunked(2)) {
                    Row(
                        Modifier.height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        for ((group, items) in row) {
                            GroupCard(
                                group,
                                items.sumOf { it.bytes },
                                items.count(),
                                items.filter { it in found.easy }.sumOf { it.bytes },
                                Modifier.weight(1f),
                            ) {
                                ui.openGroups = setOf(group)
                                ui.cleanupConfirm = false
                                ui.screen = Screen.Cleanup
                            }
                        }
                        if (row.size == 1) Box(Modifier.weight(1f))
                    }
                }
            }
        }
        More(model, ui)
    }
}

/** Tijdens het zoeken: het totaal loopt op en elke plek licht op zodra daar iets gevonden is. */
@Composable
private fun Searching(items: List<CleanItem>) {
    val total by animateFloatAsState(items.sumOf { it.bytes }.toFloat(), tween(500))
    Hero {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Strong(if (items.isEmpty()) tr("checking") else formatBytes(total.toLong()), size = 64)
            Strong(tr("overview.found_so_far"), size = 24)
            val last = items.lastOrNull()
            Text(
                if (last == null) tr("overview.searching") else tr("overview.just_found", last.title, Size(last.bytes)),
                Modifier.padding(top = 6.dp),
                color = Palette.muted,
                fontSize = 15.sp,
                maxLines = 1,
            )
        }
    }
    Places(items.groupBy { it.group }.mapValues { (_, found) -> found.sumOf { it.bytes } }, live = true)
    Text(tr("overview.soon"), color = Palette.muted)
}

@Composable
private fun Hero(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().background(
        Brush.linearGradient(listOf(Palette.greenSoft, Palette.active)),
        RoundedCornerShape(18.dp),
    ).padding(horizontal = 28.dp, vertical = 24.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(20.dp),
    content = content,
)

/** Alle plekken waar de app kijkt, met wat daar al gevonden is. */
@Composable
private fun Places(found: Map<CleanGroup, Long>, live: Boolean) = Column(
    verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    for (row in CleanGroup.entries.chunked(5)) {
        Row(
            Modifier.height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (group in row) {
                val bytes = found[group]
                val shown by animateFloatAsState(if (live && bytes == null) .45f else 1f, tween(400))
                Column(
                    Modifier.weight(1f).fillMaxHeight().alpha(shown).border(
                        1.dp,
                        if (bytes != null) Palette.green else Palette.line,
                        RoundedCornerShape(12.dp),
                    ).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        GroupIcon(group)
                        Box(Modifier.weight(1f))
                        if (bytes != null) Strong(formatBytes(bytes), size = 15)
                    }
                    Text(text(group.label), lineHeight = 18.sp)
                }
            }
        }
    }
}

/** Een gewone telefoonfoto is ongeveer 3 MB. */
private fun photos(bytes: Long): String? = (bytes / 3_000_000).takeIf { it >= 100 }?.let {
    val round = if (it >= 1000) it / 100 * 100 else it / 10 * 10
    tr("overview.photos", round)
}

/** Alleen totalen, dus zonder namen van mappen, projecten of bestanden. */
private fun shareText(found: CleanupResult, result: String): String {
    val top =
        found.items.groupBy { it.group }.mapValues { (_, items) -> items.sumOf { it.bytes } }.entries.sortedByDescending {
            it.value
        }.take(
            3,
        )
    return if (top.isEmpty()) {
        result
    } else {
        result + " " + tr(
            "share.largest",
            top.joinToString(", ") { "${text(it.key.label)} ${formatBytes(it.value)}" },
        )
    }
}

/** Telt bij een nieuw getal kort op, zodat opvalt dat er iets gevonden of opgeruimd is. Een getal dat je al zag, staat er meteen. */
@Composable
private fun countUp(bytes: Long, ui: UiState): String {
    val from = remember(bytes) { ui.shownBytes }
    val part = remember(bytes) { Animatable(if (from == bytes) 1f else 0f) }
    LaunchedEffect(bytes) {
        ui.shownBytes = bytes
        part.animateTo(1f, tween(700))
    }
    return formatBytes(if (part.value == 1f) bytes else from + ((bytes - from) * part.value).toLong())
}

/** Wat er in je eigen bestanden te vinden is, pas na een volledige scan. */
@Composable
private fun More(model: AppModel, ui: UiState) {
    Strong(tr("own_files.title"), Modifier.padding(top = 6.dp), size = 20)
    val scan = model.scan
    if (scan == null) {
        Panel {
            Text(tr("own_files.why"))
            PlainButton(tr("button.scan_files"), enabled = !model.isBusy) { model.startScan() }
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Finding(
            if (model.comparison.exactDone) {
                formatBytes(model.comparison.duplicates.sumOf { it.extraBytes })
            } else if (model.isBusy) {
                tr(
                    "checking",
                )
            } else {
                tr("own_files.search")
            },
            tr("own_files.duplicates"),
            tr("own_files.duplicates.why"),
            Modifier.weight(1f),
        ) {
            ui.duplicateTab = 0
            ui.screen = Screen.Duplicates
        }
        Finding(
            model.proposal?.let { formatBytes(it.bytes) } ?: tr("checking"),
            tr("own_files.nas"),
            tr("own_files.nas.why"),
            Modifier.weight(1f),
        ) { ui.screen = Screen.Proposal }
        val grown = model.growth?.folders?.filter { it.bytes > 0 && it.key.isNotEmpty() }?.maxByOrNull { it.bytes }
        if (grown != null) {
            Finding(
                "+ ${formatBytes(grown.bytes)}",
                tr("own_files.grown", grown.key.substringAfterLast('/')),
                tr("own_files.grown.why", moment(model.growth!!.before.atMillis)),
                Modifier.weight(1f),
            ) { ui.screen = Screen.History }
        } else {
            Finding(
                formatBytes(scan.totalAllocated),
                tr("own_files.map"),
                tr("own_files.map.why"),
                Modifier.weight(1f),
            ) { ui.screen = Screen.Space }
        }
    }
}

@Composable
private fun Finding(value: String, title: String, text: String, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, Palette.line, RoundedCornerShape(12.dp)).clickable(
        onClick = onClick,
    ).padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    Strong(value, size = 24)
    Strong("$title ›")
    Small(text)
}

@Composable
private fun Promise(title: String, text: String, modifier: Modifier) = Column(
    modifier.background(Palette.panel, RoundedCornerShape(12.dp)).padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    Strong(title, size = 15)
    Text(text, color = Palette.muted)
}

@Composable
private fun GroupCard(group: CleanGroup, bytes: Long, count: Int, safe: Long, modifier: Modifier, onClick: () -> Unit) =
    Row(
        modifier.fillMaxHeight().heightIn(min = 112.dp).clip(RoundedCornerShape(12.dp)).border(
            1.dp,
            Palette.line,
            RoundedCornerShape(12.dp),
        ).clickable(onClick = onClick).padding(18.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GroupIcon(group)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row {
                Strong(text(group.label) + " ›", Modifier.weight(1f), size = 15)
                Strong(
                    formatBytes(bytes),
                    size = 15,
                )
            }
            Text(text(group.explanation), color = Palette.muted)
            Small(
                tr("items", count).let { if (safe > 0) tr("items.safe", it, Size(safe)) else it },
                color = if (safe > 0) Palette.green else Palette.muted,
            )
        }
    }

@Composable
fun GroupIcon(group: CleanGroup) {
    val (soft, strong) = Palette.folders[group.ordinal % Palette.folders.size]
    Box(Modifier.size(38.dp).background(soft, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.of(group), null, Modifier.size(20.dp), tint = if (Palette.dark) strong else strong.darker())
    }
}

private fun Color.darker() = Color(red * .62f, green * .62f, blue * .62f)

@Composable
fun TrashNote(model: AppModel, actions: FileActions) {
    val items = model.removals
    if (items.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().background(Palette.greenSoft, RoundedCornerShape(12.dp)).padding(
            horizontal = 18.dp,
            vertical = 12.dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Strong(tr("trash.waiting", Size(items.sumOf { it.bytes })), color = Palette.green)
            Text(tr("trash.waiting.why"))
        }
        PlainButton(tr("button.put_all_back"), enabled = !model.isBusy) { model.undoCleanup(items) }
        PlainButton(tr("button.open_trash")) { actions.openTrash() }
    }
}

/** Hoeveel er vrij is, groot bovenaan bij elke weergave. */
@Composable
private fun FreeSpace(model: AppModel, safe: Long, check: Long) {
    val space = model.space
    if (space.total <= 0) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Strong(
                tr("space.free", Size(space.free)),
                size = 30,
                color = if (space.isLow) Palette.orange else Color.Unspecified,
            )
            Text(
                tr("space.of", Size(space.total)),
                Modifier.weight(1f).padding(bottom = 6.dp),
                color = Palette.muted,
                fontSize = 16.sp,
            )
            val notes = listOfNotNull(
                model.trashBytes?.takeIf { it >= 1_000_000 }?.let { tr("space.trash_not_free", Size(it)) },
                space.purgeable.takeIf { it >= 1_000_000_000 }?.let { tr("space.purgeable", Size(it)) },
            )
            Column(Modifier.widthIn(max = 430.dp).padding(bottom = 4.dp), horizontalAlignment = Alignment.End) {
                for (note in notes) {
                    Small(
                        note,
                    )
                }
            }
        }
        DiskBar(space.total, space.free, safe, check)
    }
}

@Composable
private fun DiskBar(total: Long, free: Long, safe: Long, check: Long) {
    if (total <= 0) return
    val grow by animateFloatAsState(1f, tween(600))
    val used = (total - free).coerceAtLeast(0)
    // Ruimte die van meerdere onderdelen samen wordt geteld, mag de balk nooit langer maken dan wat er echt in gebruik is.
    val shownSafe = safe.coerceAtMost(used)
    val shownCheck = check.coerceAtMost(used - shownSafe)
    val parts = listOf(
        Triple(
            if (safe + check >
                0
            ) {
                tr("disk.other")
            } else {
                tr("disk.used")
            },
            used - shownSafe - shownCheck,
            Palette.used,
        ),
        Triple(tr("safety.check"), shownCheck, checkColor),
        Triple(tr("disk.safe"), shownSafe, safeColor),
        Triple(tr("disk.free"), free, Palette.track),
    ).filter { it.second > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth(grow).height(26.dp).clip(RoundedCornerShape(8.dp)).semantics {
                contentDescription =
                    tr(
                        "disk.label",
                        parts.joinToString { "${it.first} ${formatBytes(it.second)}" },
                    )
            },
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for ((_, bytes, color) in parts) {
                Box(
                    Modifier.weight((bytes.toFloat() / total).coerceAtLeast(.004f)).fillMaxHeight().background(color),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            for ((label, bytes, color) in parts) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(Modifier.size(10.dp).background(color, CircleShape))
                    Small("$label ${formatBytes(bytes)}", color = Palette.text)
                }
            }
        }
    }
}
