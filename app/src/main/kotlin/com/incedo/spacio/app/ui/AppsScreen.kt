package com.incedo.spacio.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.Folder
import com.incedo.spacio.core.AppUse
import com.incedo.spacio.core.AppsResult
import com.incedo.spacio.core.DAY_MILLIS
import com.incedo.spacio.core.Explain
import com.incedo.spacio.core.FrozenApp
import com.incedo.spacio.core.FrozenState
import com.incedo.spacio.core.InstalledApp
import com.incedo.spacio.core.LibraryFolder
import com.incedo.spacio.core.LibraryKind
import com.incedo.spacio.core.PartKind
import com.incedo.spacio.core.formatBytes

private fun color(kind: PartKind) = when (kind) {
    PartKind.App -> Color(0xFF3B7DED)
    PartKind.Data -> Color(0xFFE8913A)
    PartKind.Cache -> Color(0xFF12A682)
}

private fun color(kind: LibraryKind) = when (kind) {
    LibraryKind.Leftover -> Color(0xFFE0558C)
    LibraryKind.Shared -> Color(0xFFA070E6)
    LibraryKind.Unknown -> Color(0xFF8A8A90)
    LibraryKind.System -> Color(0xFFB9BBC2)
}

@Composable
fun ColumnScope.AppsScreen(model: AppModel, ui: UiState, actions: FileActions) {
    LaunchedEffect(Unit) { if (model.apps == null) model.countApps() }
    val result = model.apps
    Header("Apps en Bibliotheek", "Wat je apps innemen, met alles wat ze op de achtergrond bewaren.") {
        if (result != null && model.isCountingApps) Working()
        if (result != null) PlainButton(if (model.isCountingApps) "Wordt geteld…" else "Tel opnieuw", enabled = !model.isCountingApps) { model.countApps() }
    }
    if (result == null) {
        return if (model.isCountingApps) Waiting("Je apps worden opgeteld", text = model.countingApps ?: "Dit wijzigt niets.")
        else Empty("Tellen lukte niet", "Er is niets gewijzigd. Probeer het nog eens.") { PrimaryButton("Tel mijn apps") { model.countApps() } }
    }
    ui.deleting?.let { paths ->
        val chosen = result.apps.filter { it.path in paths }
        if (chosen.isNotEmpty()) return DeleteApps(chosen, result, model, ui)
    }
    val rare = result.apps(AppUse.Rare)
    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Max).padding(start = 24.dp, end = 24.dp, top = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            Strong(formatBytes(rare.sumOf { it.bytes }), size = 32, color = Palette.orange)
            Strong(if (rare.size == 1) "in 1 app die je weinig gebruikt" else "in ${rare.size} apps die je weinig gebruikt")
            Small("Minstens ${InstalledApp.RARE_DAYS} dagen geen teken van gebruik.")
        }
        Panel(Modifier.weight(1.7f).fillMaxHeight()) {
            Row { Strong("Je map Bibliotheek", Modifier.weight(1f)); Strong(formatBytes(result.libraryBytes)) }
            val shares = listOf(
                Triple("Cache", color(PartKind.Cache), result.libraryBytes(PartKind.Cache)), Triple("Gegevens van apps", color(PartKind.Data), result.libraryBytes(PartKind.Data)),
            ) + LibraryKind.entries.map { Triple(it.label, color(it), result.libraryBytes(it)) }
            Row(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(6.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for ((_, tint, bytes) in shares) if (bytes > 0) Box(Modifier.weight((bytes.toFloat() / result.libraryBytes).coerceAtLeast(.004f)).fillMaxHeight().background(tint))
            }
            for (row in shares.filter { it.third > 0 }.chunked(3)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((label, tint, bytes) in row) Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(9.dp).background(tint, CircleShape))
                    Small("$label ${formatBytes(bytes)}", color = Color.Unspecified)
                }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
    Tabs(listOf("Apps, ${result.apps.size}", "Bibliotheek"), ui.appsTab) { ui.appsTab = it }
    if (ui.appsTab != 0) return Library(result, ui, actions)
    Apps(result, model, ui, actions)
    val chosen = result.apps.filter { it.path in ui.chosenApps && deletable(it, model) }
    if (chosen.isNotEmpty()) Footer("${if (chosen.size == 1) "1 app" else "${chosen.size} apps"} gekozen, samen ${formatBytes(chosen.sumOf { it.bytes })}.") {
        PlainButton("Wis keuze") { ui.chosenApps = emptySet() }
        PrimaryButton("Verwijder…", enabled = !model.isBusy) { ui.deleting = chosen.map { it.path } }
    }
}

@Composable
private fun ColumnScope.Apps(result: AppsResult, model: AppModel, ui: UiState, actions: FileActions) {
    Row(Modifier.padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PlainButton("Minst gebruikt", on = !ui.appsBySize) { ui.appsBySize = false }
        PlainButton("Grootste", on = ui.appsBySize) { ui.appsBySize = true }
        for (kind in PartKind.entries) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(9.dp).background(color(kind), CircleShape)); Small(kind.label)
        }
    }
    val groups = if (ui.appsBySize) listOf(null to result.apps) else AppUse.entries.map { use ->
        use to result.apps(use).let { apps -> if (use == AppUse.Unknown) apps else apps.sortedBy { if (it.isOpen) Long.MAX_VALUE else it.lastUsedMillis } }
    }
    // Van elke app telt alleen het nieuwste pakket.
    val frozen = model.frozen.distinctBy { it.id }
    val largest = result.apps.maxOfOrNull { it.bytes }?.coerceAtLeast(1) ?: 1
    val away = frozen.filter { it.state == FrozenState.Removed }
    val deleted = model.deletedApps
    if (model.folders[Folder.Nas] == null) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).background(Palette.panel, RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Apps parkeren kan zodra je een NAS-map hebt gekozen. Verwijderen kan nu al.", Modifier.weight(1f))
        LinkText("Koppel je NAS") { ui.screen = Screen.Proposal }
    }
    val scroll = rememberLazyListState()
    // Een lijst houdt zijn plek vast, waardoor een nieuwe kop erboven anders buiten beeld valt.
    LaunchedEffect(away.size, deleted.size, ui.appsBySize) { scroll.requestScrollToItem(0) }
    LazyColumn(Modifier.weight(1f).padding(horizontal = 24.dp), scroll) {
        if (away.isNotEmpty()) {
            item(key = "geparkeerd") { Strong("Geparkeerd op je NAS, ${formatBytes(away.sumOf { it.bytes })}", Modifier.padding(top = 16.dp, bottom = 6.dp), size = 16) }
            items(away, key = { "geparkeerd-${it.key}" }) { app -> FrozenRow(app, model) }
        }
        if (deleted.isNotEmpty()) {
            item(key = "verwijderd") {
                Column(Modifier.padding(top = 16.dp, bottom = 6.dp)) {
                    Strong("In de prullenmand, ${formatBytes(deleted.sumOf { group -> group.sumOf { it.bytes } })}", size = 16)
                    Text("De ruimte komt vrij als je de prullenmand leegt. Tot die tijd kan alles terug.", color = Palette.muted)
                }
            }
            items(deleted, key = { "verwijderd-${it[0].id}" }) { group ->
                StoredRow(group[0].title, "Verwijderd: ${momentText(group[0].atMillis).replaceFirstChar { it.lowercase() }}", group.sumOf { it.bytes }, !model.isBusy) { model.undeleteApp(group) }
            }
        }
        for ((use, apps) in groups) if (apps.isNotEmpty()) {
            if (use != null) item(key = use) {
                Column(Modifier.padding(top = 16.dp, bottom = 6.dp)) {
                    Strong("${use.label}, ${formatBytes(apps.sumOf { it.bytes })}", size = 16)
                    if (use == AppUse.Unknown) Text("macOS heeft hiervan geen datum bewaard. Dat betekent niet dat je ze nooit gebruikt.", color = Palette.muted)
                }
            }
            items(apps, key = { it.path }) { app -> AppRow(app, result, largest, app.path in ui.openApps, model, ui, actions, frozen.find { it.id == app.id }) { ui.openApps = if (app.path in ui.openApps) ui.openApps - app.path else ui.openApps + app.path } }
        }
        if (result.unreadable.isNotEmpty()) item {
            Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("macOS liet Spacio in ${result.unreadable.size} mappen niet kijken. Wat daar staat telt niet mee.", color = Palette.orange)
                if (model.access.granted == false) LinkText("Geef toegang") { model.access.ask() }
            }
        }
    }
}

private fun usedText(app: InstalledApp, now: Long): String = when {
    app.isOpen -> "Nu open"
    app.lastUsedMillis == null -> "Onbekend"
    now - app.lastUsedMillis!! < DAY_MILLIS -> "Vandaag"
    else -> "${daysText((now - app.lastUsedMillis!!) / DAY_MILLIS)} geleden"
}

@Composable
private fun AppRow(app: InstalledApp, result: AppsResult, largest: Long, open: Boolean, model: AppModel, ui: UiState, actions: FileActions, frozen: FrozenApp?, onToggle: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (open) Palette.panel else Palette.surface)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).heightIn(min = 50.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val limits = model.appLimits[app.path]
            Box(Modifier.size(24.dp)) {
                if (limits != null && limits.delete == null) Checkbox(app.path in ui.chosenApps, { ui.chosenApps = if (it) ui.chosenApps + app.path else ui.chosenApps - app.path }, Modifier.size(24.dp).semantics { contentDescription = "Kies ${app.name}" })
            }
            Strong(app.name, Modifier.weight(1.3f), maxLines = 1)
            Text(usedText(app, result.atMillis), Modifier.weight(.8f), color = Palette.muted, maxLines = 1)
            Row(Modifier.weight(.8f).height(8.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                for (kind in PartKind.entries) if (app.bytes(kind) > 0) Box(Modifier.weight((app.bytes(kind).toFloat() / largest).coerceAtLeast(.002f)).fillMaxHeight().background(color(kind), RoundedCornerShape(2.dp)))
                val rest = 1f - app.bytes.toFloat() / largest
                if (rest > 0) Box(Modifier.weight(rest))
            }
            Strong(formatBytes(app.bytes), Modifier.width(80.dp))
            Box(Modifier.width(132.dp)) {
                when {
                    limits == null -> Unit
                    limits.park != null -> Small("Niet te parkeren: ${limits.park!!.label}", maxLines = 2)
                    frozen?.state == FrozenState.Stored -> Small("Pakket staat op je NAS", color = Palette.green)
                    else -> LinkText("Parkeer op NAS") { if (!open) onToggle(); ui.parking = app.path }
                }
            }
            Box(Modifier.width(76.dp)) {
                if (limits != null) if (limits.delete == null) LinkText("Verwijder") { ui.deleting = listOf(app.path) } else Small(limits.delete!!.label.replaceFirstChar { it.uppercase() }, maxLines = 2)
            }
            Text(if (open) "⌄" else "›", Modifier.width(14.dp), color = Palette.muted, textAlign = TextAlign.Center)
        }
        if (open) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (kind in PartKind.entries) {
                val parts = app.parts.filter { it.kind == kind && it.bytes > 0 }
                if (parts.isNotEmpty()) Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(9.dp).background(color(kind), CircleShape)); Strong("${kind.label}, ${formatBytes(parts.sumOf { it.bytes })}"); Text(kind.explanation, color = Palette.muted)
                    }
                    for (part in parts) PlaceRow(part.path, part.bytes, actions)
                }
            }
            Freeze(app, model, ui, actions, frozen?.takeIf { it.state == FrozenState.Stored })
        }
    }
    HorizontalDivider(color = Palette.line)
}

private fun deletable(app: InstalledApp, model: AppModel) = model.appLimits[app.path]?.let { it.delete == null } == true

/** Parkeren in twee stappen: eerst een gecontroleerd pakket, en pas na een tweede vraag van de Mac af. */
@Composable
private fun Freeze(app: InstalledApp, model: AppModel, ui: UiState, actions: FileActions, stored: FrozenApp?) {
    val limits = model.appLimits[app.path] ?: return
    var asking by remember(app, stored) { mutableStateOf(false) }
    HorizontalDivider(color = Palette.line)
    limits.delete?.let { Column { Strong("Verwijderen kan hier niet"); Text(it.reason, color = Palette.muted) } }
    limits.park?.let { if (it != limits.delete) Column { Strong("Parkeren kan bij deze app niet"); Text(it.reason, color = Palette.muted) }; return }
    val hasNas = model.folders[Folder.Nas] != null
    val making = stored == null && hasNas && ui.parking == app.path
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            when {
                making -> {
                    Strong("Dit gaat mee: de app, zijn gegevens en zijn instellingen")
                    Text("Niet mee gaan cache, wachtwoorden in de Sleutelhanger en mappen die hij met andere apps deelt. Na het terugzetten moet je misschien opnieuw inloggen of je licentie invullen. Er gaat nu nog niets van je Mac af.", color = Palette.muted)
                }
                stored == null -> { Strong("Even niet nodig? Parkeer hem op je NAS"); Text("De app en zijn gegevens gaan samen in één pakket. Later zet je alles met één klik terug.", color = Palette.muted) }
                asking -> {
                    Strong("${app.name} van je Mac halen?")
                    Text(
                        "Spacio leest eerst het pakket na. Daarna gaan de app, zijn gegevens en zijn cache naar de prullenmand." +
                            if (stored.backupFolder == null) " Als je die leegt, is je NAS de enige plek waar dit nog staat." else " Er staat ook een tweede kopie op je back-upschijf.",
                        color = Palette.orange,
                    )
                }
                else -> {
                    Strong("Het pakket staat gecontroleerd op je NAS" + if (stored.backupFolder != null) ", met een tweede kopie" else "")
                    Text("Je kunt de app en zijn gegevens nu van je Mac halen." + if (stored.backupFolder == null) " Zitten er gegevens in die je niet kwijt mag raken, maak dan eerst een tweede kopie op andere opslag." else "", color = Palette.muted)
                }
            }
        }
        when {
            stored == null && !hasNas -> PlainButton("Koppel je NAS") { ui.screen = Screen.Proposal }
            making -> { PlainButton("Annuleer") { ui.parking = null }; PrimaryButton("Maak pakket", enabled = !model.isBusy) { ui.parking = null; model.freeze(app) } }
            stored == null -> PlainButton("Parkeer op NAS", enabled = !model.isBusy) { ui.parking = app.path }
            asking -> { PlainButton("Annuleer") { asking = false }; PrimaryButton("Haal van je Mac", enabled = !model.isBusy) { model.removeFrozen(stored) } }
            else -> {
                if (stored.backupFolder == null) {
                    if (model.folders[Folder.Backup] == null) LinkText("Kies back-upmap") { actions.chooseFolder("Kies de ${Folder.Backup.label}")?.let { model.chooseFolder(Folder.Backup, it) } }
                    else PlainButton("Maak tweede kopie", enabled = !model.isBusy) { model.addFrozenBackup(stored) }
                }
                PlainButton("Haal van je Mac", enabled = !model.isBusy) { asking = true }
            }
        }
    }
}

/** Precies laten zien wat er weggaat. Gegevens staan uit, want daar kunnen projecten of berichten in zitten. */
@Composable
private fun ColumnScope.DeleteApps(chosen: List<InstalledApp>, result: AppsResult, model: AppModel, ui: UiState) {
    var withCache by remember { mutableStateOf(true) }
    var withData by remember { mutableStateOf(emptySet<String>()) }
    fun cache(app: InstalledApp) = app.looseCaches(result.library).sumOf { it.bytes }
    fun data(app: InstalledApp) = app.bytes - app.bytes(PartKind.App) - cache(app)
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Strong(if (chosen.size == 1) "${chosen[0].name} verwijderen?" else "${chosen.size} apps verwijderen?", size = 22)
        Text("Alles wat aangevinkt is, gaat naar de prullenmand. Zolang je die niet leegt, zet je het hier met één klik terug. Mappen die een app met andere apps deelt, blijven staan.", color = Palette.muted)
    }
    LazyColumn(Modifier.weight(1f).padding(horizontal = 24.dp)) {
        items(chosen, key = { it.path }) { app ->
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row { Strong(app.name + if (app.isOpen) ", staat nu open" else "", Modifier.weight(1f), size = 16); Text(usedText(app, result.atMillis), color = Palette.muted) }
                DeletePart("De app zelf", if (app.isOpen) "Sluit de app eerst af, anders blijft hij staan." else "Opnieuw te installeren.", app.bytes(PartKind.App), true, null)
                if (cache(app) > 0) DeletePart("Cache", PartKind.Cache.explanation, cache(app), withCache) { withCache = it }
                if (data(app) > 0) DeletePart(
                    "Gegevens en instellingen", "Hier kunnen projecten, berichten of licenties in zitten. Laat je dit uit, dan vindt een nieuwe installatie alles terug.",
                    data(app), app.path in withData,
                ) { withData = if (it) withData + app.path else withData - app.path }
            }
            HorizontalDivider(color = Palette.line)
        }
    }
    val bytes = chosen.sumOf { app -> app.bytes(PartKind.App) + (if (withCache) cache(app) else 0) + (if (app.path in withData) data(app) else 0) }
    Footer("Samen ${formatBytes(bytes)}. De ruimte komt vrij als je de prullenmand leegt.") {
        PlainButton("Annuleer") { ui.deleting = null }
        PrimaryButton("Naar de prullenmand", enabled = !model.isBusy) {
            model.deleteApps(chosen, withCache, withData)
            ui.deleting = null
            ui.chosenApps = emptySet()
        }
    }
}

@Composable
private fun DeletePart(title: String, text: String, bytes: Long, on: Boolean, onChange: ((Boolean) -> Unit)?) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Checkbox(on, onChange, Modifier.size(24.dp).semantics { contentDescription = title }, enabled = onChange != null)
    Column(Modifier.weight(1f)) { Text(title); Small(text) }
    Text(formatBytes(bytes))
}

@Composable
private fun FrozenRow(app: FrozenApp, model: AppModel) = StoredRow(app.name, "${momentText(app.atMillis)}, in ${shortPath(app.nasFolder)}", app.bytes, !model.isBusy) { model.restoreFrozen(app) }

@Composable
private fun StoredRow(name: String, text: String, bytes: Long, enabled: Boolean, onRestore: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f)) { Strong(name, maxLines = 1); Small(text, maxLines = 1) }
        Strong(formatBytes(bytes))
        PlainButton("Zet terug", enabled = enabled, onClick = onRestore)
    }
    HorizontalDivider(color = Palette.line)
}

@Composable
private fun PlaceRow(path: String, bytes: Long, actions: FileActions) = Row(Modifier.fillMaxWidth().padding(start = 17.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(shortPath(path), Modifier.weight(1f), maxLines = 1)
    Text(formatBytes(bytes))
    LinkText("Toon in Finder") { actions.reveal(path) }
}

@Composable
private fun ColumnScope.Library(result: AppsResult, ui: UiState, actions: FileActions) {
    LazyColumn(Modifier.weight(1f).padding(horizontal = 24.dp)) {
        item(key = "cache") {
            LibraryHead("Cache van je apps", PartKind.Cache.explanation, result.libraryBytes(PartKind.Cache), color(PartKind.Cache)) { LinkText("Bekijk in Opruimen") { ui.screen = Screen.Cleanup } }
        }
        item(key = "gegevens") {
            LibraryHead("Gegevens van je apps", PartKind.Data.explanation, result.libraryBytes(PartKind.Data), color(PartKind.Data)) { LinkText("Bekijk per app") { ui.appsBySize = true; ui.appsTab = 0 } }
        }
        for (kind in LibraryKind.entries) {
            val folders = result.folders.filter { it.kind == kind }
            if (folders.isEmpty()) continue
            val open = kind in ui.openLibrary
            item(key = kind) {
                Box(Modifier.clickable { ui.openLibrary = if (open) ui.openLibrary - kind else ui.openLibrary + kind }) {
                    LibraryHead(kind.label, kind.explanation, folders.sumOf { it.bytes }, color(kind)) { Text(if (open) "⌄" else "›", Modifier.width(14.dp), color = Palette.muted, textAlign = TextAlign.Center) }
                }
            }
            if (open) items(folders.take(60), key = { it.path }) { FolderRow(it, result, actions) }
        }
    }
}

@Composable
private fun LibraryHead(title: String, text: String, bytes: Long, tint: Color, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(12.dp).background(tint, CircleShape))
        Column(Modifier.weight(1f)) { Strong(title, size = 16); Text(text, color = Palette.muted) }
        action()
        Strong(formatBytes(bytes), size = 16)
    }
    HorizontalDivider(color = Palette.line)
}

@Composable
private fun FolderRow(folder: LibraryFolder, result: AppsResult, actions: FileActions) {
    val home = result.library.removeSuffix("/Library")
    val about = when {
        folder.users.isNotEmpty() -> "Van ${folder.users.take(4).joinToString(", ")}${if (folder.users.size > 4) " en nog ${folder.users.size - 4}" else ""}"
        else -> Explain.of(folder.path, home) ?: folder.changedMillis?.let { "Laatst veranderd: ${daysText(((result.atMillis - it) / DAY_MILLIS).coerceAtLeast(0))} geleden" }.orEmpty()
    }
    Row(Modifier.fillMaxWidth().padding(start = 26.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { Text(shortPath(folder.path, home), maxLines = 1); if (about.isNotEmpty()) Small(about, maxLines = 1) }
        LinkText("Toon in Finder") { actions.reveal(folder.path) }
        Strong(formatBytes(folder.bytes), Modifier.width(80.dp))
    }
}
