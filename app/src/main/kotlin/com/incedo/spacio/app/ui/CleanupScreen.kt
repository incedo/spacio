package com.incedo.spacio.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.formatBytes
import com.incedo.spacio.app.text
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.CleanGroup
import com.incedo.spacio.core.CleanItem
import com.incedo.spacio.core.DAY_MILLIS
import com.incedo.spacio.core.Os
import com.incedo.spacio.core.Safety
import com.incedo.spacio.core.Size
import com.incedo.spacio.core.question
import kotlinx.coroutines.delay

@Composable
fun ColumnScope.CleanupScreen(model: AppModel, ui: UiState, actions: FileActions) {
    val found = model.cleaning.result
    Header(tr("screen.cleanup"), tr("cleanup.subtitle")) {
        if (found != null) PlainButton(tr("button.search_again"), enabled = !model.isBusy) { model.cleaning.find() }
    }
    if (found == null) {
        return Empty(tr("cleanup.not_yet"), tr("cleanup.not_yet.why")) {
            // Het Overzicht laat zien wat er tijdens het zoeken gevonden wordt.
            PrimaryButton(tr("button.find"), enabled = !model.isBusy) {
                model.cleaning.find()
                ui.screen = Screen.Overview
            }
        }
    }
    val chosen = model.cleaning.chosen()
    val bytes = chosen.sumOf { it.bytes }
    if (ui.cleanupConfirm && chosen.isNotEmpty()) {
        Confirm(chosen, model, Modifier.weight(1f))
        Footer(tr("cleanup.confirm")) {
            PlainButton(tr("button.back")) { ui.cleanupConfirm = false }
            PrimaryButton(tr("cleanup.move", Size(bytes)), enabled = !model.isBusy) {
                model.cleaning.trash(chosen)
                ui.cleanupConfirm = false
                ui.screen = Screen.Overview
            }
        }
        return
    }

    val groups = remember(found) {
        found.items.groupBy { it.group }.toList().sortedByDescending { (_, items) -> items.sumOf { it.bytes } }
    }
    if (groups.isEmpty()) {
        if (found.unreadable.isEmpty()) return Empty(tr("nothing_found"), tr("cleanup.nothing.why"))
        return Empty(tr("cleanup.denied"), deniedText(found.unreadable)) {
            if (model.access.granted ==
                false
            ) {
                PrimaryButton(tr("button.give_access")) { model.access.ask() }
            }
        }
    }
    // Wie vanaf het Overzicht één groep opent, begint bij die groep.
    val start = groups.indexOfFirst { (group, _) -> group == ui.openGroups.singleOrNull() }.coerceAtLeast(0)
    // Elke dichte groep bestaat uit een kop en een lijn, met soms de melding over de prullenmand ervoor.
    val scroll = rememberLazyListState(
        if (start ==
            0
        ) {
            0
        } else {
            start * 2 + listOf(model.cleaning.removals.isNotEmpty(), found.unreadable.isNotEmpty()).count { it }
        },
    )
    LazyColumn(Modifier.weight(1f).padding(horizontal = 24.dp), scroll) {
        if (model.cleaning.removals.isNotEmpty()) {
            item {
                Box(Modifier.padding(top = 16.dp)) { TrashNote(model, actions) }
            }
        }
        if (found.unreadable.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(deniedText(found.unreadable), Modifier.weight(1f), color = Palette.orange)
                    if (model.access.granted == false) LinkText(tr("button.give_access")) { model.access.ask() }
                }
            }
        }
        for ((group, items) in groups) {
            val open = group in ui.openGroups || groups.size == 1
            item(key = group) {
                GroupHeader(group, items, open, model) {
                    ui.openGroups =
                        if (open) ui.openGroups - group else ui.openGroups + group
                }
            }
            if (open) items(items, key = { it.id }) { item -> ItemRow(item, model, actions) }
            item(key = "$group-lijn") { HorizontalDivider(color = Palette.line) }
        }
    }
    Footer(if (chosen.isEmpty()) tr("nothing_chosen") else tr("items.chosen", chosen.size, Size(bytes))) {
        if (chosen.isEmpty()) {
            PlainButton(tr("cleanup.choose_safe"), enabled = found.easy.isNotEmpty()) {
                model.cleaning.choose(found.easy.map { it.id }, true)
            }
        } else {
            PlainButton(tr("button.clear_choice")) { model.cleaning.choose(chosen.map { it.id }, false) }
        }
        PrimaryButton(tr("button.review_clean"), enabled = chosen.isNotEmpty() && !model.isBusy) {
            ui.cleanupConfirm =
                true
        }
    }
}

private fun deniedText(folders: List<String>): String {
    val names = folders.take(2).joinToString(", ", transform = ::shortPath)
    return tr("cleanup.denied.one", if (folders.size > 2) tr("and_more", names, folders.size - 2) else names)
}

private fun partsText(count: Int) = tr("items", count)

@Composable
private fun GroupHeader(
    group: CleanGroup,
    items: List<CleanItem>,
    open: Boolean,
    model: AppModel,
    onToggle: () -> Unit,
) {
    val safe = items.filter { it.safety == Safety.Safe }
    val chosen = safe.count { it.id in model.cleaning.choice }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (safe.isEmpty()) {
            Box(Modifier.width(24.dp))
        } else {
            TriStateCheckbox(
                if (chosen ==
                    0
                ) {
                    ToggleableState.Off
                } else if (chosen ==
                    safe.size
                ) {
                    ToggleableState.On
                } else {
                    ToggleableState.Indeterminate
                },
                { model.cleaning.choose(safe.map { it.id }, chosen != safe.size) },
                Modifier.size(24.dp).semantics { contentDescription = tr("cleanup.choose_safe_in", group.label) },
            )
        }
        GroupIcon(group)
        Column(Modifier.weight(1f)) {
            Strong(text(group.label), size = 16)
            Text(text(group.explanation), color = Palette.muted)
        }
        Column(horizontalAlignment = Alignment.End) {
            Strong(formatBytes(items.sumOf { it.bytes }), size = 16)
            Small(partsText(items.size))
        }
        Text(if (open) "⌄" else "›", Modifier.width(14.dp), fontSize = 18.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ItemRow(item: CleanItem, model: AppModel, actions: FileActions) {
    var open by remember { mutableStateOf(false) }
    val chosen = item.id in model.cleaning.choice
    val now = model.cleaning.result?.atMillis ?: 0
    Column(
        Modifier.fillMaxWidth().animateContentSize().padding(start = 38.dp, bottom = 4.dp).clip(
            RoundedCornerShape(10.dp),
        ).background(
            if (chosen) {
                Palette.selected
            } else if (open) {
                Palette.panel
            } else {
                Palette.surface
            },
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.heightIn(min = 50.dp).padding(
                horizontal = 12.dp,
                vertical = 6.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (item.safety == Safety.Tool) {
                Box(Modifier.width(24.dp))
            } else {
                TriStateCheckbox(
                    if (chosen) ToggleableState.On else ToggleableState.Off,
                    { model.cleaning.choose(listOf(item.id), !chosen) },
                    Modifier.size(24.dp).semantics { contentDescription = tr("choose_item", item.title) },
                )
            }
            Column(Modifier.weight(1f)) {
                Strong(text(item.title), maxLines = 1)
                Small(text(item.what), maxLines = 1)
            }
            SafetyMark(item, now)
            Text(formatBytes(item.bytes), Modifier.width(76.dp), textAlign = TextAlign.End)
            Text(if (open) "⌄" else "›", Modifier.width(14.dp), color = Palette.muted, textAlign = TextAlign.Center)
        }
        if (open) {
            Column(
                Modifier.padding(start = 48.dp, end = 16.dp, top = 8.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Fact(tr("item.what"), text(item.what))
                Fact(tr("item.effect"), text(item.effect))
                item.caution?.let { Fact(tr("item.caution"), text(it), Palette.orange) }
                item.lastUsedMillis?.let {
                    Fact(
                        if (item.group == CleanGroup.Projects || item.group == CleanGroup.QuietProjects) {
                            tr("item.project_changed")
                        } else {
                            tr("item.changed")
                        },
                        ago(now - it),
                    )
                }
                Fact(tr("item.where"), shortPath(item.path))
                item.toolCommand?.let { Command(tr("item.command"), it, actions) { actions.openTerminal() } }
                if (item.toolCommand == null) {
                    item.comeBack?.let {
                        Command(
                            if (item.group == CleanGroup.Projects) {
                                tr("item.come_back_project")
                            } else {
                                tr("item.come_back")
                            },
                            it,
                            actions,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    LinkText(tr("button.show_in_finder")) { actions.reveal(item.path) }
                    CopyLink(tr("item.ask")) { actions.copy(item.question(Os.home, ::text)) }
                    if (item.safety != Safety.Tool) {
                        LinkText(
                            if (item.path in model.settings.pins) tr("button.unpin") else tr("button.never"),
                        ) { model.setPinned(item.path, item.path !in model.settings.pins) }
                    }
                }
            }
        }
    }
}

private fun ago(millis: Long): String {
    val days = millis / DAY_MILLIS
    return agoText(days)
}

@Composable
private fun SafetyMark(item: CleanItem, now: Long) {
    val recent = item.usedRecently(now)
    val color = when {
        item.safety == Safety.Safe && !recent -> Palette.green
        item.safety == Safety.Tool -> Palette.muted
        else -> Palette.orange
    }
    val label = if (item.safety == Safety.Safe && recent) tr("item.recent") else text(item.safety.label)
    Text(
        label,
        Modifier.background(color.copy(alpha = .1f), RoundedCornerShape(20.dp)).padding(
            horizontal = 10.dp,
            vertical = 2.dp,
        ),
        color = color,
        fontSize = 12.sp,
        maxLines = 1,
    )
}

@Composable
private fun Fact(label: String, text: String, color: Color = Color.Unspecified) = Row(
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(label, Modifier.width(150.dp), color = Palette.muted)
    Text(text, Modifier.weight(1f), color = color)
}

/** Een link die iets kopieert en dat even laat zien. */
@Composable
fun CopyLink(label: String, done: String = tr("item.copied"), onCopy: () -> Unit) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    LinkText(if (copied) done else label) {
        onCopy()
        copied = true
    }
}

@Composable
private fun Command(label: String, command: String, actions: FileActions, onOpen: (() -> Unit)? = null) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = Palette.muted)
        Row(
            Modifier.fillMaxWidth().background(Palette.surface, RoundedCornerShape(8.dp)).border(
                1.dp,
                Palette.line,
                RoundedCornerShape(8.dp),
            ).padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SelectionContainer(Modifier.weight(1f)) {
                Text(command, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            }
            if (onOpen != null) LinkText(tr("button.open_terminal")) { onOpen() }
            LinkText(if (copied) tr("copied") else tr("button.copy")) {
                actions.copy(command)
                copied = true
            }
        }
    }
}

@Composable
private fun Confirm(items: List<CleanItem>, model: AppModel, modifier: Modifier) {
    LazyColumn(modifier.padding(horizontal = 24.dp)) {
        item {
            Column(Modifier.padding(vertical = 20.dp)) {
                Strong(tr("cleanup.goes"), size = 20)
                Text(tr("cleanup.goes.why", items.size, Size(items.sumOf { it.bytes })), color = Palette.muted)
            }
        }
        items(items, key = { it.id }) { item ->
            HorizontalDivider(color = Palette.line)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                TriStateCheckbox(
                    ToggleableState.On,
                    { model.cleaning.choose(listOf(item.id), false) },
                    Modifier.size(24.dp).semantics { contentDescription = tr("keep_item", item.title) },
                )
                Column(Modifier.weight(1f)) {
                    Strong(text(item.title), maxLines = 1)
                    Small(shortPath(item.path), maxLines = 1)
                }
                Column(Modifier.weight(1.1f)) {
                    Text(
                        text(item.caution ?: item.effect),
                        color = if (item.safety == Safety.Safe) Color.Unspecified else Palette.orange,
                    )
                    item.comeBack?.let { Small(tr("item.comeback_short", it)) }
                }
                Strong(formatBytes(item.bytes), Modifier.width(76.dp))
            }
        }
    }
}
