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
import com.incedo.spacio.core.Change
import com.incedo.spacio.core.Explain
import com.incedo.spacio.core.Growth
import com.incedo.spacio.core.Sort
import com.incedo.spacio.core.ViewFilter
import com.incedo.spacio.core.formatBytes
import kotlin.math.abs

private fun difference(bytes: Long) = when {
    bytes == 0L -> "gelijk"
    bytes > 0 -> "+ ${formatBytes(bytes)}"
    else -> "− ${formatBytes(-bytes)}"
}

private const val SHOWN = 15

@Composable
fun ColumnScope.HistoryScreen(model: AppModel, ui: UiState, actions: FileActions) {
    val growth = model.growth
    Header("Waar komt de groei vandaan?", "Zie welke mappen, apps en bestanden groter of kleiner werden.") {
        if (model.isComparing) Working()
        if (growth != null) Choice(model.measuredAt.map { it to "Sinds ${momentText(it).replaceFirstChar { first -> first.lowercase() }}" }, growth.before.atMillis) { model.changeCompareWith(it) }
        if (model.scan != null) PlainButton("Opnieuw scannen", enabled = !model.isBusy) { model.startScan() }
    }
    val scan = model.scan ?: return NeedsScan(model, ui)
    if (growth == null) return if (model.isComparing) Waiting("De metingen worden vergeleken")
    else Empty("Dit is de eerste meting", "Spacio onthoudt vanaf nu elke dag hoe groot alles is. Na een volgende scan zie je hier wat erbij kwam of verdween.")

    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(start = 24.dp, end = 24.dp, top = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            Strong(difference(growth.bytes), size = 30, color = tint(growth.bytes))
            Strong("in ${shortPath(scan.root).let { if (it == "Thuismap") "je thuismap" else it }}")
            Small("Van ${formatBytes(growth.before.folders[""] ?: 0)} naar ${formatBytes(growth.now.folders[""] ?: 0)}.")
        }
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            val elsewhere = growth.elsewhere
            Strong(elsewhere?.let(::difference) ?: "Onbekend", size = 30, color = if (elsewhere == null) Palette.muted else tint(elsewhere))
            Strong("buiten je gescande map")
            Small(if (elsewhere == null) "Bij de vorige meting is de vrije ruimte niet bewaard." else "Dit kan Spacio niet verder uitsplitsen. Denk aan macOS zelf, updates, reservekopieën van Time Machine en andere gebruikers.")
        }
    }
    Tabs(listOf("Mappen", "Apps", "Soorten"), ui.historyTab) { ui.historyTab = it }
    LazyColumn(Modifier.weight(1f).padding(horizontal = 24.dp)) {
        when (ui.historyTab) {
            0 -> {
                if (growth.before.onlyTop) item { Note("Van deze scan is alleen de grootte per hoofdmap bewaard. Vanaf nu onthoudt Spacio ook wat daarin zit.") }
                changes(growth.folders, "Geen map werd merkbaar groter of kleiner.") { change -> FolderChange(change, growth, model, ui, actions) }
            }
            1 -> {
                val apps = growth.apps
                if (apps == null) item { Note("Je apps zijn toen niet geteld. Bij een volgende vergelijking staan ze hier wel.") }
                else changes(apps, "Geen app werd merkbaar groter of kleiner.") { change ->
                    val about = if (change.before == 0L) "Nieuw op je Mac" else if (change.now == 0L) "Staat niet meer op je Mac" else "App met zijn gegevens en cache"
                    Line(change, change.key.substringAfterLast('/').removeSuffix(".app"), about, apps, if (change.now == 0L) null else "Bekijk app") { ui.openApps += change.key; ui.appsTab = 0; ui.screen = Screen.Apps }
                }
            }
            else -> {
                if (growth.before.sorts.isEmpty()) item { Note("Van deze scan is de verdeling per soort niet bewaard.") }
                else changes(growth.sorts, "Geen soort werd merkbaar groter of kleiner.") { change ->
                    val sort = Sort.valueOf(change.key)
                    Line(change, sort.label, "", growth.sorts, if (sort == Sort.Small || change.now == 0L) null else "Toon op kaart") { show(ui, null, ViewFilter(sort = sort)) }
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
private fun tint(bytes: Long) = if (bytes > 0) Palette.orange else if (bytes < 0) Palette.green else Palette.muted

private fun LazyListScope.changes(all: List<Change>, nothing: String, row: @Composable (Change) -> Unit) {
    if (all.isEmpty()) item { Note(nothing) }
    for ((title, part) in listOf("Groter geworden" to all.filter { it.bytes > 0 }, "Kleiner geworden" to all.filter { it.bytes < 0 })) if (part.isNotEmpty()) {
        item(key = title) { Strong("$title, ${difference(part.sumOf { it.bytes })}", Modifier.padding(top = 16.dp, bottom = 6.dp), size = 16) }
        items(part.take(SHOWN), key = { "${title[0]}${it.rest}${it.key}" }) { row(it) }
        if (part.size > SHOWN) item { Note("En nog ${part.size - SHOWN} kleinere, samen ${difference(part.drop(SHOWN).sumOf { it.bytes })}.") }
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(vertical = 14.dp), color = Palette.muted)

@Composable
private fun FolderChange(change: Change, growth: Growth, model: AppModel, ui: UiState, actions: FileActions) {
    val root = model.scan!!.root.trimEnd('/')
    val path = if (change.key.isEmpty()) root else "$root/${change.key}"
    val name = when {
        change.key.isEmpty() -> "Losse bestanden en kleine mappen"
        change.rest -> "Elders in ${change.key.substringAfterLast('/')}"
        else -> change.key.substringAfterLast('/')
    }
    val gone = change.now == 0L
    val about = listOfNotNull(shortPath(path), Explain.of(path, System.getProperty("user.home")), "Staat er niet meer.".takeIf { gone }).joinToString("  ")
    Line(change, name, about, growth.folders, if (gone) null else "Toon op kaart", if (gone) null else ({ actions.reveal(path) })) { show(ui, path) }
}

@Composable
private fun Line(change: Change, name: String, about: String, all: List<Change>, action: String?, onReveal: (() -> Unit)? = null, onClick: () -> Unit) {
    val largest = all.maxOf { abs(it.bytes) }.coerceAtLeast(1)
    val row = Modifier.fillMaxWidth().let { if (action != null) it.clickable(onClick = onClick) else it }.heightIn(min = 54.dp).padding(horizontal = 12.dp)
    Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1.8f)) { Strong(name, maxLines = 1); if (about.isNotEmpty()) Small(about, maxLines = 1) }
        // Bij een deel van een map zou de grootte van de hele map verwarren.
        Text(if (change.rest) "" else if (change.before == 0L) "Nieuw" else if (change.now == 0L) "Was ${formatBytes(change.before)}" else "${formatBytes(change.before)} → ${formatBytes(change.now)}", Modifier.width(150.dp), color = Palette.muted, maxLines = 1)
        Bar(abs(change.bytes).toFloat() / largest, if (change.bytes > 0) Color(0xFFE8913A) else Color(0xFF12A682), Modifier.weight(.7f))
        Strong(difference(change.bytes), Modifier.width(84.dp), color = tint(change.bytes), maxLines = 1)
        Row(Modifier.width(200.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (action != null) LinkText(action, onClick = onClick)
            onReveal?.let { LinkText("In Finder", onClick = it) }
        }
    }
    HorizontalDivider(color = Palette.line)
}
