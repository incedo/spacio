package com.incedo.spacio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.Folder
import com.incedo.spacio.core.CleanGroup
import com.incedo.spacio.core.LibraryKind
import com.incedo.spacio.core.TaskState
import com.incedo.spacio.core.ViewFilter
import com.incedo.spacio.core.DiskSpace
import com.incedo.spacio.core.formatBytes

enum class Screen(val label: String, val section: String) {
    Overview("Overzicht", "Bekijken"),
    Space("Schijfruimte", "Bekijken"),
    History("Historie", "Bekijken"),
    Apps("Apps", "Bekijken"),
    Cleanup("Opruimen", "Ruimte vrijmaken"),
    Duplicates("Dubbel", "Ruimte vrijmaken"),
    Goal("Bewaarkeuze", "Ruimte vrijmaken"),
    Proposal("Voorstel", "Naar je NAS"),
    Advice("AI-advies", "Naar je NAS"),
    Archive("Archiveren", "Naar je NAS"),
    Restore("Terughalen", "Naar je NAS"),
    Settings("Instellingen", "Spacio"),
}

/** Wat de gebruiker bekijkt. Dit blijft staan bij het wisselen van scherm. */
class UiState(start: Screen = Screen.Overview) {
    /** Het getal dat het Overzicht het laatst toonde. */
    var shownBytes = 0L
    var screen by mutableStateOf(start)
    var tree by mutableStateOf<BuiltTree?>(null)
    var isDrawing by mutableStateOf(false)
    var view by mutableStateOf(DiskView.Map)
    var filter by mutableStateOf(ViewFilter())
    var folder by mutableStateOf<String?>(null)
    var expanded by mutableStateOf<Set<String>>(emptySet())
    var archiveTab by mutableStateOf(0)
    var duplicateTab by mutableStateOf(0)
    var goal by mutableStateOf(30_000_000_000L)
    var openGroups by mutableStateOf<Set<CleanGroup>>(emptySet())
    var cleanupConfirm by mutableStateOf(false)
    var question by mutableStateOf("")
    var appsTab by mutableStateOf(0)
    var appsBySize by mutableStateOf(false)
    var openApps by mutableStateOf<Set<String>>(emptySet())
    var chosenApps by mutableStateOf<Set<String>>(emptySet())

    /** De apps waarvan gevraagd wordt of ze weg mogen. */
    var deleting by mutableStateOf<List<String>?>(null)
    var parking by mutableStateOf<String?>(null)
    var historyTab by mutableStateOf(0)
    var openLibrary by mutableStateOf(setOf(LibraryKind.Leftover))
}

@Composable
fun AppScreen(model: AppModel, actions: FileActions, ui: UiState = remember { UiState() }, isDark: Boolean = isSystemInDarkTheme()) = SpacioTheme(isDark) {
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (focused) model.refreshIfOld() }
    LaunchedEffect(focused, model.folders) { if (focused) model.refreshAllSpace() }
    TreeBuilder(model, ui)
    Row(Modifier.fillMaxSize().background(Palette.surface)) {
        Sidebar(model, ui)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Status(model)
            Column(Modifier.weight(1f)) {
                if (model.access.isAsking && ui.screen != Screen.Settings) AccessScreen(model.access, actions) else when (ui.screen) {
                    Screen.Space -> SpaceScreen(model, ui, actions)
                    Screen.Overview -> OverviewScreen(model, ui, actions)
                    Screen.Cleanup -> CleanupScreen(model, ui, actions)
                    Screen.History -> HistoryScreen(model, ui, actions)
                    Screen.Apps -> AppsScreen(model, ui, actions)
                    Screen.Goal -> GoalScreen(model, ui)
                    Screen.Proposal -> ProposalScreen(model, ui, actions)
                    Screen.Advice -> AdviceScreen(model, ui, actions)
                    Screen.Duplicates -> DuplicatesScreen(model, ui, actions)
                    Screen.Archive -> ArchiveScreen(model, ui)
                    Screen.Restore -> RestoreScreen(model, actions)
                    Screen.Settings -> SettingsScreen(model, actions) { ui.screen = Screen.Overview }
                }
            }
        }
    }
}

@Composable
private fun Sidebar(model: AppModel, ui: UiState) {
    Column(Modifier.width(224.dp).fillMaxHeight().background(Palette.sidebar).padding(start = 12.dp, end = 12.dp, top = 34.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((section, screens) in Screen.entries.groupBy { it.section }) {
            Strong(section, Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), color = Palette.muted, size = 12)
            for (screen in screens) {
                val on = ui.screen == screen
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(RoundedCornerShape(8.dp)).background(if (on) Palette.active else Color.Transparent)
                        .clickable { ui.screen = screen; model.dismissMessage() }.semantics { selected = on }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.screens.getValue(screen), null, Modifier.size(18.dp), tint = if (on) Palette.blue else Palette.muted)
                    Text(screen.label, Modifier.weight(1f).padding(start = 10.dp), fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                    Small(badge(model, screen))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        model.scan?.let { scan ->
            Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Strong(if (model.isRefreshing) "Wordt bijgewerkt…" else "Laatst bijgewerkt", size = 12)
                Small(momentText(scan.finishedAtMillis))
                if (!model.isRefreshing && !model.isBusy) Text("Werk nu bij", Modifier.clip(RoundedCornerShape(4.dp)).clickable { model.refresh() }.padding(vertical = 2.dp), color = Palette.blue, fontSize = 12.sp)
            }
        }
        if (model.space.total > 0) SpaceNote(formatBytes(model.space.free) + " vrij", model.space, model.trashBytes?.takeIf { it >= 1_000_000 }?.let { "${formatBytes(it)} in de prullenmand" })
        if (model.folders[Folder.Nas] != null) {
            val nas = model.nasLink.space
            if (nas != null && nas.total > 0) SpaceNote("NAS: ${formatBytes(nas.free)} vrij", nas, null)
            else Small(if (model.nasLink.reachable == false) "NAS: nu niet verbonden" else "NAS: even kijken…", Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }
    }
}

/** Altijd in beeld, want hier gaat het om. */
@Composable
private fun SpaceNote(title: String, space: DiskSpace, note: String?) = Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { Strong(title, Modifier.weight(1f), size = 14, maxLines = 1); Small("van ${formatBytes(space.total)}") }
    Bar(1f - space.free.toFloat() / space.total, if (space.isLow) Palette.orange else Palette.blue, Modifier.fillMaxWidth())
    note?.let { Small(it, maxLines = 1) }
}

private fun badge(model: AppModel, screen: Screen): String = when (screen) {
    Screen.Space -> model.scan?.let { formatBytes(it.totalAllocated) }
    Screen.Apps -> model.apps?.apps?.sumOf { it.bytes }?.let(::formatBytes)
    Screen.Cleanup -> model.cleanup?.easyBytes?.takeIf { it > 0 }?.let(::formatBytes)
    Screen.Duplicates -> model.comparison.duplicates.sumOf { it.extraBytes }.takeIf { it > 0 }?.let(::formatBytes)
    Screen.Proposal -> model.proposal?.bytes?.takeIf { it > 0 }?.let(::formatBytes)
    Screen.Archive -> model.tasks.count { it.state != TaskState.Done }.takeIf { it > 0 }?.toString()
    else -> null
}.orEmpty()

/** Voortgang met een knop om te stoppen, of de laatste melding. */
@Composable
private fun Status(model: AppModel) {
    val progress = model.progress
    val message = model.message
    if (progress == null && message == null) return
    Row(
        Modifier.fillMaxWidth().background(if (progress != null) Palette.selected else Palette.panel).padding(horizontal = 24.dp, vertical = 8.dp).heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (progress != null) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(progress, Modifier.weight(1f), maxLines = 1)
            PlainButton("Stoppen") { model.cancel() }
        } else {
            Text(message.orEmpty(), Modifier.weight(1f))
            PlainButton("Sluiten") { model.dismissMessage() }
        }
    }
}

/** Voor schermen die pas na een scan iets te tonen hebben. */
@Composable
fun NeedsScan(model: AppModel, ui: UiState) {
    if (model.isOpening) Waiting("Je laatste resultaat wordt geopend") else if (model.folders[Folder.Mac] == null) {
        Empty("Kies eerst een map", "Daarna leest de app welke bestanden daar ruimte innemen. Scannen wijzigt niets.") {
            PrimaryButton("Naar instellingen") { ui.screen = Screen.Settings }
        }
    } else if (model.isBusy) {
        Empty("Even geduld", "Bovenaan zie je hoe ver de app is. Je kunt ondertussen gewoon andere schermen bekijken.") {}
    } else {
        Empty("Nog niet gescand", "Scannen leest alleen en wijzigt niets aan je bestanden.") {
            PrimaryButton("Scannen", enabled = !model.isBusy) { model.startScan() }
        }
    }
}
