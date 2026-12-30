package com.incedo.spacio.app.ui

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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.incedo.spacio.app.AppInfo
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.Folder
import com.incedo.spacio.app.formatBytes
import com.incedo.spacio.app.text
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.CleanGroup
import com.incedo.spacio.core.DAY_MILLIS
import com.incedo.spacio.core.MoveItem
import com.incedo.spacio.core.MoveKind
import com.incedo.spacio.core.NasShares
import com.incedo.spacio.core.Size
import kotlinx.coroutines.delay
import kotlin.io.path.Path

private val moving = Color(0xFFE8913A)

/** Wat er zonder veel last naar de NAS kan. Er is niets vooraf gekozen en deze pagina verplaatst zelf niets. */
@Composable
fun ColumnScope.ProposalScreen(model: AppModel, ui: UiState, actions: FileActions) {
    Header(tr("proposal.title"), tr("proposal.subtitle", model.filter.minAgeDays))
    if (model.scan == null) {
        LazyColumn(Modifier.weight(1f)) {
            item { NeedsScan(model, ui) }
            item { Column(Modifier.padding(horizontal = 24.dp)) { NasLink(model, actions) } }
        }
        return
    }
    val proposal = model.proposal ?: return Empty(tr("checking"), tr("proposal.searching"))
    val chosen = proposal.items.filter { it.file.path in model.selection }
    val sure = proposal.items.filter { it.kind.sure }
    var open by remember { mutableStateOf<Set<MoveKind>>(emptySet()) }
    val quiet = model.cleanup?.items.orEmpty().filter { it.group == CleanGroup.QuietProjects }

    LazyColumn(
        Modifier.weight(1f),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "beeld") { MacAndNas(model, proposal.bytes, chosen.sumOf { it.file.allocated }) }
        item(key = "koppelen") { NasLink(model, actions) }
        if (model.folders[Folder.Backup] == null) {
            item(key = "back-up") {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Strong(tr("proposal.backup"))
                            Text(tr("proposal.backup.why"))
                        }
                        PlainButton(tr("button.choose_backup"), enabled = !model.isBusy) {
                            actions.chooseFolder(
                                text(Folder.Backup.choose),
                            )?.let { model.chooseFolder(Folder.Backup, it) }
                        }
                    }
                }
            }
        }
        if (proposal.items.isEmpty()) {
            item(key = "leeg") {
                Panel {
                    Strong(tr("proposal.none"))
                    Text(tr("proposal.none.why"))
                }
            }
        } else {
            item(key = "kop") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Strong(tr("proposal.can_go"), Modifier.weight(1f), size = 20)
                    if (sure.isNotEmpty()) {
                        val all = sure.all { it.file.path in model.selection }
                        PlainButton(if (all) tr("button.clear_choice") else tr("button.choose_all", Size(proposal.bytes))) {
                            model.select(
                                sure.map { it.file.path },
                                !all,
                            )
                        }
                    }
                }
            }
        }
        for ((kind, found) in proposal.groups) {
            item(key = kind) {
                KindCard(model, actions, kind, found, kind in open) {
                    open = if (kind in
                        open
                    ) {
                        open - kind
                    } else {
                        open + kind
                    }
                }
            }
        }
        if (quiet.isNotEmpty()) {
            item(key = "projecten") {
                Row(
                    Modifier.fillMaxWidth().border(1.dp, Palette.line, RoundedCornerShape(12.dp)).padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Strong(tr("proposal.quiet", Size(quiet.sumOf { it.bytes })), size = 15)
                        Text(tr("proposal.quiet.why", quiet.size), color = Palette.muted)
                    }
                    PlainButton(tr("button.view")) {
                        ui.openGroups = setOf(CleanGroup.QuietProjects)
                        ui.cleanupConfirm =
                            false
                        ui.screen = Screen.Cleanup
                    }
                }
            }
        }
        if (proposal.stays.isNotEmpty()) {
            item(key = "blijft") {
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Strong(tr("proposal.stays"), size = 20)
                    for ((reason, bytes) in proposal.stays) {
                        HorizontalDivider(color = Palette.line)
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.weight(1f)) {
                                Strong(text(reason.label))
                                Text(
                                    text(reason.why),
                                    color = Palette.muted,
                                )
                            }
                            Text(formatBytes(bytes), textAlign = TextAlign.End)
                        }
                    }
                }
            }
        }
    }
    val size = formatBytes(chosen.sumOf { it.file.allocated })
    Footer(if (chosen.isEmpty()) tr("proposal.nothing_chosen") else tr("proposal.chosen", chosen.size, size)) {
        PrimaryButton(
            if (chosen.isEmpty()) tr("button.continue") else tr("button.continue_with", size),
            enabled = chosen.isNotEmpty(),
        ) {
            model.replaceSelection(chosen.map { it.file.path })
            ui.archiveTab = 0
            ui.screen = Screen.Archive
        }
    }
}

/** De Mac naast de NAS, met het deel dat verhuist in dezelfde kleur aan beide kanten. */
@Composable
private fun MacAndNas(model: AppModel, possible: Long, chosen: Long) {
    LaunchedEffect(model.scan) { model.refreshSpace() }
    val move = if (chosen > 0) chosen else possible
    val (total, free) = model.space
    val nas = model.nasLink.space
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Max),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Place(
            tr("place.mac"),
            tr("place.mac.free", Size(free), Size(free + move)),
            total,
            (total - free - move).coerceAtLeast(0),
            move,
            Modifier.weight(1f),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Strong(formatBytes(move), size = 26, color = Palette.orange)
            Strong("→", size = 26, color = Palette.orange)
            Small(if (chosen > 0) tr("place.chosen") else tr("place.can_go"))
        }
        if (nas == null) {
            Place(
                tr("place.nas"),
                if (model.folders[Folder.Nas] ==
                    null
                ) {
                    tr("place.nas.none")
                } else if (model.nasLink.reachable == false) {
                    tr(
                        "place.nas.offline",
                    )
                } else {
                    tr("checking")
                },
                0,
                0,
                move,
                Modifier.weight(1f),
            )
        } else {
            Place(
                tr("place.nas"),
                if (nas.free > move) tr("place.nas.fits", Size(nas.free)) else tr("place.nas.too_small", Size(nas.free)),
                nas.total,
                nas.total - nas.free,
                move,
                Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun Place(name: String, text: String, total: Long, used: Long, move: Long, modifier: Modifier) = Column(
    modifier.fillMaxHeight().background(Palette.panel, RoundedCornerShape(14.dp)).padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Strong(name, size = 18)
    val part by animateFloatAsState(if (total > 0) (move.toFloat() / total).coerceIn(.012f, 1f) else 0f, tween(500))
    val before by animateFloatAsState(if (total > 0) (used.toFloat() / total).coerceIn(0f, 1f) else 0f, tween(500))
    val left = (1f - before - part).coerceAtLeast(0f)
    Row(
        Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(8.dp)).background(Palette.track).semantics {
            contentDescription =
                "$name: $text"
        },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (before > 0f) Box(Modifier.weight(before).fillMaxHeight().background(Palette.used))
        if (part > 0f && move > 0) Box(Modifier.weight(part).fillMaxHeight().background(moving))
        if (left > 0f && total > 0) Box(Modifier.weight(left))
    }
    Text(text)
}

@Composable
private fun KindCard(
    model: AppModel,
    actions: FileActions,
    kind: MoveKind,
    found: List<MoveItem>,
    open: Boolean,
    onOpen: () -> Unit,
) {
    val count = found.count { it.file.path in model.selection }
    val now = System.currentTimeMillis()
    Column(
        Modifier.fillMaxWidth().border(
            1.dp,
            if (count >
                0
            ) {
                Palette.blue
            } else {
                Palette.line
            },
            RoundedCornerShape(12.dp),
        ).clip(
            RoundedCornerShape(12.dp),
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TriStateCheckbox(
                if (count ==
                    0
                ) {
                    ToggleableState.Off
                } else if (count ==
                    found.size
                ) {
                    ToggleableState.On
                } else {
                    ToggleableState.Indeterminate
                },
                { model.select(found.map { it.file.path }, count < found.size) },
                Modifier.size(24.dp).semantics { contentDescription = tr("choose_item", kind.label) },
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Strong(text(kind.label), size = 15)
                Text(text(kind.why), color = if (kind.sure) Palette.muted else Palette.orange)
            }
            Column(horizontalAlignment = Alignment.End) {
                Strong(
                    formatBytes(found.sumOf { it.file.allocated }),
                    size = 18,
                )
                Small(filesText(found.size))
            }
            Text(if (open) "⌄" else "›", Modifier.width(14.dp), color = Palette.muted, textAlign = TextAlign.Center)
        }
        if (open) {
            for (item in found) {
                HorizontalDivider(color = Palette.track)
                val on = item.file.path in model.selection
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    TriStateCheckbox(
                        if (on) ToggleableState.On else ToggleableState.Off,
                        { model.select(listOf(item.file.path), !on) },
                        Modifier.size(24.dp).semantics { contentDescription = tr("choose_item", item.file.name) },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(item.file.name, maxLines = 1)
                        Small(
                            shortPath(item.file.parent),
                            maxLines = 1,
                        )
                    }
                    Column(Modifier.width(190.dp)) {
                        Text(unusedText((now - item.lastUsedMillis) / DAY_MILLIS))
                        if (item.onNas) Small(tr("proposal.on_nas"), color = Palette.green)
                    }
                    LinkText(tr("button.show")) { actions.reveal(item.file.path) }
                    LinkText(tr("button.stays_on_mac")) { model.setPinned(item.file.path, true) }
                    Strong(formatBytes(item.file.allocated), Modifier.width(66.dp))
                }
            }
        }
    }
}

/** Een NAS koppelen via een gedeelde map. Naam en wachtwoord vraagt en bewaart macOS, niet deze app. */
@Composable
fun NasLink(model: AppModel, actions: FileActions) {
    val folder = model.folders[Folder.Nas]
    LaunchedEffect(folder) {
        while (true) {
            model.nasLink.refresh(folder)
            delay(4_000)
        }
    }
    val nas = model.nasLink
    if (folder != null && nas.reachable != false) return
    if (folder != null) {
        return Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Strong(tr("link.lost"))
                    Text(tr("link.lost.why", shortPath(folder)))
                }
                nas.address?.let { address -> PrimaryButton(tr("button.reconnect")) { actions.connect(address) } }
            }
        }
    }
    Panel {
        Strong(tr("button.connect_nas"), size = 16)
        Text(tr("link.why"))
        for (share in nas.shares) {
            val problem = remember(share, nas.shares) { nas.problem(share) }
            HorizontalDivider(color = Palette.line)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(9.dp).background(if (problem == null) Palette.green else Palette.orange, CircleShape))
                Column(Modifier.weight(1f)) {
                    Strong(tr("link.share", share.share, share.server))
                    Small(
                        problem?.let(::text) ?: tr(
                            "link.connected",
                            NasShares.archiveFolder(Path(share.path)).fileName.toString(),
                        ),
                        color = if (problem == null) Palette.muted else Palette.orange,
                    )
                }
                if (problem == null) {
                    PrimaryButton(tr("button.use_this"), enabled = !model.isBusy) {
                        model.useShare(
                            share,
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = Palette.line)
        var input by remember { mutableStateOf("") }
        val address = NasShares.address(input)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (nas.shares.isEmpty()) tr("link.address") else tr("link.other"), Modifier.weight(1f))
            Input(input, tr("link.example"), Modifier.width(230.dp), onSubmit = { address?.let(actions::connect) }) {
                input =
                    it
            }
            PlainButton(tr("button.connect"), enabled = address != null) { address?.let(actions::connect) }
        }
        Small(tr("link.password", AppInfo.name))
    }
}
