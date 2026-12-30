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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.core.DuplicateGroup
import com.incedo.spacio.core.FileEntry
import com.incedo.spacio.core.FileKind
import com.incedo.spacio.core.MacImages
import com.incedo.spacio.core.MacVideos
import com.incedo.spacio.core.SimilarPair
import com.incedo.spacio.core.formatBytes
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
    Header("Dubbele bestanden", if (model.scan == null) "Vind kopieën met exact dezelfde inhoud." else if (!found.exactDone) "De app vergelijkt nog, of is daarbij gestopt." else if (extra == 0L) "Er staat niets dubbel dat ruimte kost." else "Er kan ongeveer ${formatBytes(extra)} vrijkomen als je van elke groep één exemplaar houdt.")
    if (model.scan == null) return NeedsScan(model, ui)
    if (!found.exactDone) return if (model.isBusy) Empty("Even geduld", "Bovenaan zie je hoe ver de app is. De kaart in Schijfruimte is al klaar.")
    else Empty("Nog niet alles vergeleken", "De app zoekt kopieën met exact dezelfde inhoud. Wat al vergeleken is, blijft bewaard.") { PrimaryButton("Zoek dubbele bestanden") { model.startScan() } }

    confirming?.let { extras ->
        ConfirmTrash(extras, sharing, Modifier.weight(1f))
        Footer(if (sharing) "Elk paar wordt eerst opnieuw vergeleken. Het oude exemplaar gaat naar de prullenmand." else "Elk paar wordt vlak voor het verplaatsen opnieuw vergeleken. De app leegt de prullenmand niet.") {
            PlainButton("Annuleren") { confirming = null }
            PrimaryButton(if (sharing) "Laat ${filesText(extras.size)} ruimte delen" else "Verplaats ${filesText(extras.size)} naar de prullenmand", enabled = !model.isBusy) {
                if (sharing) model.shareDuplicates(extras) else model.trashDuplicates(extras)
                confirming = null
            }
        }
        return
    }

    val review = found.similar.size + found.uncertain.size
    Tabs(listOf("Exact gelijk, ${duplicates.size} ${if (duplicates.size == 1) "groep" else "groepen"}", "Zelf beoordelen, $review"), ui.duplicateTab) { ui.duplicateTab = it }
    if (model.removals.isNotEmpty()) Box(Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp)) { TrashNote(model, actions) }
    if (!found.similarDone) Text(
        if (model.isBusy) "Dit zijn alle exacte kopieën. De app zoekt nog foto’s en video’s die op elkaar lijken. Niet nodig? Klik bovenaan op Stoppen, dan kun je hier meteen verder."
        else "Dit zijn alle exacte kopieën. Het zoeken naar foto’s en video’s die op elkaar lijken is gestopt.",
        Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp), color = Palette.muted,
    )
    if (ui.duplicateTab == 1) return Judge(model, actions)
    if (duplicates.isEmpty()) return Empty("Geen dubbele bestanden", if (shared == 0) "Er zijn geen bestanden met exact dezelfde inhoud gevonden." else "Er zijn $shared groepen met dezelfde inhoud, maar die delen hun ruimte op de schijf al. Opruimen levert niets op.")

    Row(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Kies per groep welk exemplaar blijft." + if (shared > 0) " Nog $shared groepen delen hun ruimte al en staan hier niet bij." else "", Modifier.weight(1f), color = Palette.muted)
        PlainButton("Kies overal het voorstel") { model.chooseSuggestedDuplicates() }
        PlainButton("Wis keuzes", enabled = model.duplicateChoices.isNotEmpty()) { model.clearDuplicateChoices() }
    }
    HorizontalDivider(color = Palette.line)
    Column(Modifier.weight(1f)) {
        TableHead("Bestand" to 1.6f, "Welk exemplaar blijft?" to 3.4f, "Komt vrij" to .7f)
        LazyColumn(Modifier.fillMaxSize()) {
            items(duplicates, key = { it.hash }) { group ->
                GroupRow(model, group, actions)
                HorizontalDivider(color = Palette.line)
            }
        }
    }
    val extras = model.chosenExtras()
    Footer(if (extras.isEmpty()) "Nog niets gekozen." else "${filesText(extras.size)} gekozen om op te ruimen, samen ${formatBytes(extras.sumOf { it.first.allocated })}.") {
        PlainButton("Houd alles, deel de ruimte", enabled = extras.isNotEmpty() && !model.isBusy) { sharing = true; confirming = extras }
        PrimaryButton("Zet klaar voor opruimen", enabled = extras.isNotEmpty() && !model.isBusy) { sharing = false; confirming = extras }
    }
}

@Composable
private fun GroupRow(model: AppModel, group: DuplicateGroup, actions: FileActions) {
    val chosen = model.duplicateChoices[group.hash]
    Row(Modifier.fillMaxWidth().background(if (chosen != null) Palette.selected.copy(alpha = .45f) else Palette.surface).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1.6f)) {
            Strong(group.suggestedKeep.name, maxLines = 2)
            Small("${group.files.size} kopieën van ${formatBytes(group.files.first().allocated)}")
            LinkText("Voorvertoning") { actions.preview(group.suggestedKeep.path) }
        }
        Column(Modifier.weight(3.4f)) {
            for (file in group.files) {
                val on = chosen == file.path
                val locked = model.rules.cleanupBlocker(file)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(RoundedCornerShape(6.dp)).selectable(on, role = Role.RadioButton) { model.chooseDuplicate(group, file.path) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RadioButton(on, null)
                    Column(Modifier.weight(1f)) {
                        Text(shortPath(file.path), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis)
                        if (file == group.suggestedKeep) Small("Voorstel: ${group.suggestionReason}", color = Palette.green)
                        locked?.let { Small("Blijft altijd staan: $it") }
                    }
                }
            }
        }
        Strong(if (chosen == null) "tot ${formatBytes(group.extraBytes)}" else formatBytes(model.chosenExtras().filter { (file, _) -> file in group.files }.sumOf { group.freed(it.first) }), Modifier.weight(.7f))
    }
}

@Composable
private fun ConfirmTrash(extras: List<Pair<FileEntry, FileEntry>>, sharing: Boolean, modifier: Modifier) {
    LazyColumn(modifier.padding(horizontal = 24.dp)) {
        item {
            Column(Modifier.padding(vertical = 20.dp)) {
                Strong(if (sharing) "Alle bestanden blijven staan" else "Klopt dit?", size = 20)
                Text(
                    if (sharing) "macOS kan de inhoud van gelijke bestanden één keer bewaren. Je merkt er niets van: pas je er later een aan, dan verandert het andere niet mee."
                    else "Links staat wat naar de prullenmand gaat, rechts wat blijft.",
                    color = Palette.muted,
                )
            }
        }
        items(extras, key = { it.first.path }) { (extra, keep) ->
            HorizontalDivider(color = Palette.line)
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f)) { Small(if (sharing) "Blijft staan" else "Naar de prullenmand", color = if (sharing) Palette.green else Palette.red); Text(shortPath(extra.path)) }
                Column(Modifier.weight(1f)) { Small(if (sharing) "Deelt de ruimte met" else "Blijft staan", color = Palette.green); Text(shortPath(keep.path)) }
                Strong(formatBytes(extra.allocated), Modifier.width(70.dp))
            }
        }
    }
}

@Composable
private fun ColumnScope.Judge(model: AppModel, actions: FileActions) {
    val found = model.comparison
    if (found.similar.isEmpty() && found.uncertain.isEmpty()) return Empty("Niets om te beoordelen", if (found.similarDone) "Er zijn geen foto’s of video’s gevonden die op elkaar lijken en alle bestanden konden worden vergeleken." else "Tot nu toe is er niets gevonden.")
    var chosen by remember { mutableStateOf(0) }
    // Na het opruimen schuift de lijst op en blijft de keuze binnen de lijst.
    val index = chosen.coerceIn(0, found.similar.size + found.uncertain.size - 1)
    Row(Modifier.weight(1f)) {
        LazyColumn(Modifier.width(270.dp).fillMaxHeight().padding(8.dp)) {
            val names = found.similar.map { it.first.name to "Lijkt op ${it.second.name}" } + found.uncertain.map { it.path.substringAfterLast('/') to "Niet te vergelijken" }
            items(names.size) { i ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (i == index) Palette.selected else Palette.surface).clickable { chosen = i }.padding(12.dp)) {
                    Strong(names[i].first, maxLines = 1)
                    Small(names[i].second, maxLines = 1)
                }
            }
        }
        VerticalDivider(color = Palette.line)
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val pair = found.similar.getOrNull(index)
            if (pair != null) Pair(pair, model, actions) else found.uncertain.getOrNull(index - found.similar.size)?.let { file ->
                Strong(file.path.substringAfterLast('/'), size = 20)
                Text(shortPath(file.path), color = Palette.muted)
                Panel { Strong("Waarom is dit onzeker?"); Text(file.reason) }
                Text("De app stelt niets voor zolang het bestand niet volledig vergeleken is.")
                PrimaryButton("Opnieuw scannen", enabled = !model.isBusy) { model.startScan() }
            }
        }
    }
}

@Composable
private fun Pair(pair: SimilarPair, model: AppModel, actions: FileActions) {
    val video = pair.first.kind == FileKind.Video
    Strong(if (video) "Deze video’s lijken op elkaar" else "Deze foto’s lijken op elkaar", size = 20)
    Text(if (video) "Ze zijn even lang en tonen op vijf momenten hetzelfde beeld. Het geluid is niet vergeleken. Bekijk ze zelf voordat je kiest." else "De inhoud is niet exact gelijk. Bekijk ze zelf voordat je kiest.", color = Palette.muted)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for ((file, label) in listOf(pair.first to pair.firstLabel, pair.second to pair.secondLabel)) {
            Column(Modifier.weight(1f).border(1.dp, Palette.line, RoundedCornerShape(10.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Thumbnail(file)
                Strong(file.name, maxLines = 1)
                Text("$label, ${formatBytes(file.size)}")
                Small(shortPath(file.parent), maxLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinkText("Voorvertoning") { actions.preview(file.path) }
                    LinkText("Toon in Finder") { actions.reveal(file.path) }
                }
                PlainButton("Deze naar de prullenmand", enabled = !model.isBusy && model.rules.cleanupBlocker(file) == null) { model.trashFile(file) }
            }
        }
    }
}

@Composable
private fun Thumbnail(file: FileEntry) {
    var loading by remember(file.path) { mutableStateOf(true) }
    val image by produceState<ImageBitmap?>(null, file.path) {
        value = withContext(Dispatchers.IO) { (if (file.kind == FileKind.Video) MacVideos.read(file.path, listOf(.31), 900)?.frames?.first() else MacImages.read(file.path, 900)?.image)?.toComposeImageBitmap() }
        loading = false
    }
    Box(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(8.dp)).background(Palette.track), contentAlignment = Alignment.Center) {
        image?.let { Image(it, file.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: Small(if (loading) "" else "Geen beeld beschikbaar")
    }
}
