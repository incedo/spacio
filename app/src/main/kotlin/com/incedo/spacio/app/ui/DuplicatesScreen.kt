package com.incedo.spacio.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.formatBytes
import com.incedo.spacio.app.text
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.DuplicateGroup
import com.incedo.spacio.core.FileEntry
import com.incedo.spacio.core.FileKind
import com.incedo.spacio.core.MacImages
import com.incedo.spacio.core.MacVideos
import com.incedo.spacio.core.SimilarPair
import com.incedo.spacio.core.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ColumnScope.DuplicatesScreen(model: AppModel, ui: UiState, actions: FileActions) {
    val found = model.comparison
    var confirming by remember { mutableStateOf<List<Pair<FileEntry, FileEntry>>?>(null) }
    var sharing by remember { mutableStateOf(false) }
    // Groepen die hun ruimte al delen, leveren bij opruimen niets op en staan dus niet in de lijst.
    val duplicates = found.duplicates.filter { it.extraBytes > 0 }
    val shared = found.duplicates.size - duplicates.size
    val extra = duplicates.sumOf { it.extraBytes }
    Header(
        tr("duplicates.title"),
        if (model.scan ==
            null
        ) {
            tr("duplicates.subtitle")
        } else if (!found.exactDone) {
            tr("duplicates.unfinished")
        } else if (extra ==
            0L
        ) {
            tr(
                "duplicates.none_cost",
            )
        } else {
            tr("duplicates.can_free", Size(extra))
        },
    )
    if (model.scan == null) return NeedsScan(model, ui)
    if (!found.exactDone) {
        return if (model.isBusy) {
            Empty(tr("scan.busy"), tr("duplicates.busy.why"))
        } else {
            Empty(tr("duplicates.not_all"), tr("duplicates.not_all.why")) {
                PrimaryButton(tr("button.find_duplicates")) { model.startScan() }
            }
        }
    }

    confirming?.let { extras ->
        ConfirmTrash(extras, sharing, Modifier.weight(1f))
        Footer(if (sharing) tr("duplicates.confirm_share") else tr("duplicates.confirm_trash")) {
            PlainButton(tr("button.cancel")) { confirming = null }
            PrimaryButton(
                if (sharing) tr("duplicates.share_button", extras.size) else tr("duplicates.trash_button", extras.size),
                enabled = !model.isBusy,
            ) {
                if (sharing) model.shareDuplicates(extras) else model.trashDuplicates(extras)
                confirming = null
            }
        }
        return
    }

    val review = found.similar.size + found.uncertain.size
    Tabs(listOf(tr("duplicates.tab", duplicates.size), tr("duplicates.review", review)), ui.duplicateTab) {
        ui.duplicateTab =
            it
    }
    if (model.removals.isNotEmpty()) {
        Box(Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp)) {
            TrashNote(
                model,
                actions,
            )
        }
    }
    if (!found.similarDone) {
        Text(
            if (model.isBusy) {
                tr("duplicates.still_similar")
            } else {
                tr("duplicates.similar_stopped")
            },
            Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
            color = Palette.muted,
        )
    }
    if (ui.duplicateTab == 1) return Judge(model, actions)
    if (duplicates.isEmpty()) {
        return Empty(
            tr("duplicates.none"),
            if (shared == 0) tr("duplicates.none.why") else tr("duplicates.shared_only", shared),
        )
    }

    Row(
        Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            tr("duplicates.choose") + if (shared > 0) " " + tr("duplicates.shared_too", shared) else "",
            Modifier.weight(1f),
            color = Palette.muted,
        )
        PlainButton(tr("button.choose_suggested")) { model.chooseSuggestedDuplicates() }
        PlainButton(tr("button.clear_choices"), enabled = model.duplicateChoices.isNotEmpty()) {
            model.clearDuplicateChoices()
        }
    }
    HorizontalDivider(color = Palette.line)
    Column(Modifier.weight(1f)) {
        TableHead(tr("column.file") to 1.6f, tr("column.which_stays") to 3.4f, tr("column.freed") to .7f)
        LazyColumn(Modifier.fillMaxSize()) {
            items(duplicates, key = { it.hash }) { group ->
                GroupRow(model, group, actions)
                HorizontalDivider(color = Palette.line)
            }
        }
    }
    val extras = model.chosenExtras()
    Footer(
        if (extras.isEmpty()) {
            tr("nothing_chosen")
        } else {
            tr(
                "duplicates.chosen",
                extras.size,
                Size(extras.sumOf { it.first.allocated }),
            )
        },
    ) {
        PlainButton(tr("button.share_space"), enabled = extras.isNotEmpty() && !model.isBusy) {
            sharing = true
            confirming =
                extras
        }
        PrimaryButton(tr("button.prepare_clean"), enabled = extras.isNotEmpty() && !model.isBusy) {
            sharing = false
            confirming =
                extras
        }
    }
}

@Composable
private fun GroupRow(model: AppModel, group: DuplicateGroup, actions: FileActions) {
    val chosen = model.duplicateChoices[group.hash]
    Row(
        Modifier.fillMaxWidth().background(
            if (chosen !=
                null
            ) {
                Palette.selected.copy(alpha = .45f)
            } else {
                Palette.surface
            },
        ).padding(
            12.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1.6f)) {
            Strong(group.suggestedKeep.name, maxLines = 2)
            Small(tr("duplicates.copies", group.files.size, Size(group.files.first().allocated)))
            LinkText(tr("button.preview")) { actions.preview(group.suggestedKeep.path) }
        }
        Column(Modifier.weight(3.4f)) {
            for (file in group.files) {
                val on = chosen == file.path
                val locked = model.rules.cleanupBlocker(file)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(RoundedCornerShape(6.dp)).selectable(
                        on,
                        role = Role.RadioButton,
                    ) { model.chooseDuplicate(group, file.path) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RadioButton(on, null)
                    Column(Modifier.weight(1f)) {
                        Text(
                            shortPath(file.path),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis,
                        )
                        if (file == group.suggestedKeep) {
                            Small(
                                tr("duplicates.suggestion", group.suggestionReason),
                                color = Palette.green,
                            )
                        }
                        locked?.let { Small(tr("duplicates.always_stays", it)) }
                    }
                }
            }
        }
        Strong(
            if (chosen == null) {
                tr("duplicates.up_to", Size(group.extraBytes))
            } else {
                formatBytes(
                    model.chosenExtras().filter { (file, _) -> file in group.files }.sumOf { group.freed(it.first) },
                )
            },
            Modifier.weight(.7f),
        )
    }
}

@Composable
private fun ConfirmTrash(extras: List<Pair<FileEntry, FileEntry>>, sharing: Boolean, modifier: Modifier) {
    LazyColumn(modifier.padding(horizontal = 24.dp)) {
        item {
            Column(Modifier.padding(vertical = 20.dp)) {
                Strong(if (sharing) tr("duplicates.all_stay") else tr("duplicates.correct"), size = 20)
                Text(
                    if (sharing) {
                        tr("duplicates.share.why")
                    } else {
                        tr("duplicates.trash.why")
                    },
                    color = Palette.muted,
                )
            }
        }
        items(extras, key = { it.first.path }) { (extra, keep) ->
            HorizontalDivider(color = Palette.line)
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f)) {
                    Small(
                        if (sharing) tr("space.stays") else tr("to_trash_label"),
                        color = if (sharing) Palette.green else Palette.red,
                    )
                    Text(shortPath(extra.path))
                }
                Column(Modifier.weight(1f)) {
                    Small(
                        if (sharing) tr("duplicates.shares_with") else tr("space.stays"),
                        color = Palette.green,
                    )
                    Text(shortPath(keep.path))
                }
                Strong(formatBytes(extra.allocated), Modifier.width(70.dp))
            }
        }
    }
}

@Composable
private fun ColumnScope.Judge(model: AppModel, actions: FileActions) {
    val found = model.comparison
    if (found.similar.isEmpty() && found.uncertain.isEmpty()) {
        return Empty(
            tr("review.none"),
            if (found.similarDone) tr("review.none.why") else tr("review.none_yet"),
        )
    }
    var chosen by remember { mutableStateOf(0) }
    // Na het opruimen schuift de lijst op en blijft de keuze binnen de lijst.
    val index = chosen.coerceIn(0, found.similar.size + found.uncertain.size - 1)
    Row(Modifier.weight(1f)) {
        LazyColumn(Modifier.width(270.dp).fillMaxHeight().padding(8.dp)) {
            val names =
                found.similar.map { it.first.name to tr("review.resembles", it.second.name) } +
                    found.uncertain.map {
                        it.path.substringAfterLast(
                            '/',
                        ) to tr("review.not_comparable")
                    }
            items(names.size) { i ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(
                        if (i == index) Palette.selected else Palette.surface,
                    ).clickable { chosen = i }.padding(12.dp),
                ) {
                    Strong(names[i].first, maxLines = 1)
                    Small(names[i].second, maxLines = 1)
                }
            }
        }
        VerticalDivider(color = Palette.line)
        Column(
            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val pair = found.similar.getOrNull(index)
            if (pair !=
                null
            ) {
                Pair(pair, model, actions)
            } else {
                found.uncertain.getOrNull(index - found.similar.size)?.let { file ->
                    Strong(file.path.substringAfterLast('/'), size = 20)
                    Text(shortPath(file.path), color = Palette.muted)
                    Panel {
                        Strong(tr("review.why"))
                        Text(text(file.reason))
                    }
                    Text(tr("review.no_suggestion"))
                    PrimaryButton(tr("button.rescan"), enabled = !model.isBusy) { model.startScan() }
                }
            }
        }
    }
}

@Composable
private fun Pair(pair: SimilarPair, model: AppModel, actions: FileActions) {
    val video = pair.first.kind == FileKind.Video
    Strong(if (video) tr("review.videos") else tr("review.photos"), size = 20)
    Text(if (video) tr("review.videos.why") else tr("review.photos.why"), color = Palette.muted)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for ((file, label) in listOf(pair.first to pair.firstLabel, pair.second to pair.secondLabel)) {
            Column(
                Modifier.weight(1f).border(1.dp, Palette.line, RoundedCornerShape(10.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Thumbnail(file)
                Strong(file.name, maxLines = 1)
                Text("$label, ${formatBytes(file.size)}")
                Small(shortPath(file.parent), maxLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinkText(tr("button.preview")) { actions.preview(file.path) }
                    LinkText(tr("button.show_in_finder")) { actions.reveal(file.path) }
                }
                PlainButton(
                    tr("button.trash_this"),
                    enabled = !model.isBusy && model.rules.cleanupBlocker(file) == null,
                ) { model.trashFile(file) }
            }
        }
    }
}

@Composable
private fun Thumbnail(file: FileEntry) {
    var loading by remember(file.path) { mutableStateOf(true) }
    val image by produceState<ImageBitmap?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            (
                if (file.kind == FileKind.Video) {
                    MacVideos.read(
                        file.path,
                        listOf(.31),
                        900,
                    )?.frames?.first()
                } else {
                    MacImages.read(file.path, 900)?.image
                }
                )?.toComposeImageBitmap()
        }
        loading = false
    }
    Box(
        Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(8.dp)).background(Palette.track),
        contentAlignment = Alignment.Center,
    ) {
        image?.let { Image(it, file.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: Small(
            if (loading) "" else tr("review.no_picture"),
        )
    }
}
