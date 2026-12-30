package com.incedo.spacio.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.formatBytes
import com.incedo.spacio.app.text
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.Change
import com.incedo.spacio.core.Explain
import com.incedo.spacio.core.Growth
import com.incedo.spacio.core.Size
import com.incedo.spacio.core.Sort
import com.incedo.spacio.core.ViewFilter
import kotlin.math.abs

private fun difference(bytes: Long) = when {
    bytes == 0L -> tr("history.same")
    bytes > 0 -> "+ ${formatBytes(bytes)}"
    else -> "− ${formatBytes(-bytes)}"
}

private const val SHOWN = 15

@Composable
fun ColumnScope.HistoryScreen(model: AppModel, ui: UiState, actions: FileActions) {
    val growth = model.growth
    Header(tr("history.title"), tr("history.subtitle")) {
        if (model.isComparing) Working()
        if (growth != null) {
            Choice(
                model.measuredAt.map { it to tr("history.since", moment(it)) },
                growth.before.atMillis,
            ) { model.changeCompareWith(it) }
        }
        if (model.scan != null) PlainButton(tr("button.rescan"), enabled = !model.isBusy) { model.startScan() }
    }
    val scan = model.scan ?: return NeedsScan(model, ui)
    if (growth == null) {
        return if (model.isComparing) {
            Waiting(tr("history.comparing"))
        } else {
            Empty(tr("history.first"), tr("history.first.why"))
        }
    }

    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(start = 24.dp, end = 24.dp, top = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            Strong(difference(growth.bytes), size = 30, color = tint(growth.bytes))
            Strong(
                if (scan.root == System.getProperty("user.home")) {
                    tr("history.in_home")
                } else {
                    tr(
                        "history.in_folder",
                        shortPath(scan.root),
                    )
                },
            )
            Small(tr("history.from_to", Size(growth.before.folders[""] ?: 0), Size(growth.now.folders[""] ?: 0)))
        }
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            val elsewhere = growth.elsewhere
            Strong(
                elsewhere?.let(::difference) ?: tr("unknown"),
                size = 30,
                color = if (elsewhere == null) Palette.muted else tint(elsewhere),
            )
            Strong(tr("history.outside"))
            Small(if (elsewhere == null) tr("history.outside.unknown") else tr("history.outside.why"))
        }
    }
    Tabs(listOf(tr("history.folders"), tr("screen.apps"), tr("history.sorts")), ui.historyTab) { ui.historyTab = it }
    LazyColumn(Modifier.weight(1f).padding(horizontal = 24.dp)) {
        when (ui.historyTab) {
            0 -> {
                if (growth.before.onlyTop) item { Note(tr("history.only_top")) }
                changes(growth.folders, tr("history.no_folder")) { change ->
                    FolderChange(
                        change,
                        growth,
                        model,
                        ui,
                        actions,
                    )
                }
            }

            1 -> {
                val apps = growth.apps
                if (apps == null) {
                    item { Note(tr("history.no_apps_then")) }
                } else {
                    changes(apps, tr("history.no_app")) { change ->
                        val about = if (change.before == 0L) {
                            tr("history.app_new")
                        } else if (change.now == 0L) {
                            tr(
                                "history.app_gone",
                            )
                        } else {
                            tr("history.app_all")
                        }
                        Line(
                            change,
                            change.key.substringAfterLast('/').removeSuffix(".app"),
                            about,
                            apps,
                            if (change.now == 0L) null else tr("button.view_app"),
                        ) {
                            ui.openApps += change.key
                            ui.appsTab = 0
                            ui.screen = Screen.Apps
                        }
                    }
                }
            }

            else -> {
                if (growth.before.sorts.isEmpty()) {
                    item { Note(tr("history.no_sorts_then")) }
                } else {
                    changes(growth.sorts, tr("history.no_sort")) { change ->
                        val sort = Sort.valueOf(change.key)
                        Line(
                            change,
                            text(sort.label),
                            "",
                            growth.sorts,
                            if (sort == Sort.Small || change.now == 0L) null else tr("button.show_on_map"),
                        ) { show(ui, null, ViewFilter(sort = sort)) }
                    }
                }
            }
        }
    }
}

private fun show(ui: UiState, folder: String?, filter: ViewFilter = ViewFilter()) {
    ui.filter = filter
    ui.folder = folder
    if (ui.view == DiskView.Tree) ui.view = DiskView.Map
    ui.screen = Screen.Space
}

@Composable
private fun tint(bytes: Long) = if (bytes > 0) {
    Palette.orange
} else if (bytes < 0) {
    Palette.green
} else {
    Palette.muted
}

private fun LazyListScope.changes(all: List<Change>, nothing: String, row: @Composable (Change) -> Unit) {
    if (all.isEmpty()) item { Note(nothing) }
    for ((title, part) in listOf(
        tr("history.larger") to all.filter { it.bytes > 0 },
        tr("history.smaller") to all.filter { it.bytes < 0 },
    )) {
        if (part.isNotEmpty()) {
            item(key = title) {
                Strong(
                    "$title, ${difference(part.sumOf { it.bytes })}",
                    Modifier.padding(top = 16.dp, bottom = 6.dp),
                    size = 16,
                )
            }
            items(part.take(SHOWN), key = { "$title ${it.rest} ${it.key}" }) { row(it) }
            if (part.size > SHOWN) {
                item {
                    Note(
                        tr("history.more", part.size - SHOWN, difference(part.drop(SHOWN).sumOf { it.bytes })),
                    )
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(vertical = 14.dp), color = Palette.muted)

@Composable
private fun FolderChange(change: Change, growth: Growth, model: AppModel, ui: UiState, actions: FileActions) {
    val root = model.scan!!.root.trimEnd('/')
    val path = if (change.key.isEmpty()) root else "$root/${change.key}"
    val name = when {
        change.key.isEmpty() -> tr("history.loose")
        change.rest -> tr("history.elsewhere", change.key.substringAfterLast('/'))
        else -> change.key.substringAfterLast('/')
    }
    val gone = change.now == 0L
    val about = listOfNotNull(
        shortPath(path),
        Explain.of(path, System.getProperty("user.home"))?.let(::text),
        tr("history.gone").takeIf { gone },
    ).joinToString("  ")
    Line(
        change,
        name,
        about,
        growth.folders,
        if (gone) null else tr("button.show_on_map"),
        if (gone) null else ({ actions.reveal(path) }),
    ) { show(ui, path) }
}

@Composable
private fun Line(
    change: Change,
    name: String,
    about: String,
    all: List<Change>,
    action: String?,
    onReveal: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val largest = all.maxOf { abs(it.bytes) }.coerceAtLeast(1)
    val row = Modifier.fillMaxWidth().let { if (action != null) it.clickable(onClick = onClick) else it }.heightIn(
        min = 54.dp,
    ).padding(horizontal = 12.dp)
    Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1.8f)) {
            Strong(name, maxLines = 1)
            if (about.isNotEmpty()) Small(about)
        }
        // Bij een deel van een map zou de grootte van de hele map verwarren.
        Text(
            if (change.rest) {
                ""
            } else if (change.before == 0L) {
                tr("history.new")
            } else if (change.now == 0L) {
                tr(
                    "history.was",
                    Size(change.before),
                )
            } else {
                "${formatBytes(change.before)} → ${formatBytes(change.now)}"
            },
            Modifier.width(150.dp),
            color = Palette.muted,
            maxLines = 1,
        )
        Bar(
            abs(change.bytes).toFloat() / largest,
            if (change.bytes > 0) Color(0xFFE8913A) else Color(0xFF12A682),
            Modifier.weight(.7f),
        )
        Strong(difference(change.bytes), Modifier.width(84.dp), color = tint(change.bytes), maxLines = 1)
        Row(Modifier.width(200.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (action != null) LinkText(action, onClick = onClick)
            onReveal?.let { LinkText(tr("button.in_finder"), onClick = it) }
        }
    }
    HorizontalDivider(color = Palette.line)
}
