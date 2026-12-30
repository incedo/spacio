package com.incedo.spacio.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.mutableStateOf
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
import com.incedo.spacio.app.Folder
import com.incedo.spacio.core.CleanGroup
import com.incedo.spacio.core.CleanItem
import com.incedo.spacio.core.CleanupResult
import com.incedo.spacio.core.formatBytes
import kotlin.math.roundToInt

private val safeColor = Color(0xFF12A682)
private val checkColor = Color(0xFFE8913A)

@Composable
fun ColumnScope.OverviewScreen(model: AppModel, ui: UiState, actions: FileActions) {
    val found = model.cleanup
    LaunchedEffect(found, model.scan, model.removals) { model.refreshSpace() }
    val (total, free) = model.space
    val full = if (total > 0) ((total - free) * 100.0 / total).roundToInt() else 0
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(26.dp)) {
        model.searching?.let { return@Column Searching(it) }
        if (found == null && model.isOpening) return@Column Waiting("Je laatste resultaat wordt geopend")
        if (found == null) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Strong(if (total > 0) "Je schijf is $full% vol. Waarmee?" else "Waar is je schijfruimte gebleven?", size = 38)
                Text("${AppInfo.name} zoekt uit wat er op je Mac staat, vertelt in gewone taal wat het is en ruimt op wat veilig weg kan. Vaak zijn het niet je eigen bestanden, maar resten van programma’s, projecten en AI-modellen.", Modifier.widthIn(max = 700.dp), color = Palette.muted, fontSize = 16.sp, lineHeight = 23.sp)
            }
            FreeSpace(model, 0, 0)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PrimaryButton("Kijk wat er weg kan", enabled = !model.isBusy) { model.findCleanup() }
                Text("Kijken wijzigt niets.", color = Palette.muted)
            }
            Strong("Hier kijkt de app", Modifier.padding(top = 6.dp), size = 20)
            Places(emptyMap(), live = false)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Promise("Alles blijft op je Mac", "De app leest mappen en stuurt niets naar internet.", Modifier.weight(1f))
                Promise("Uitleg in gewone taal", "Bij elk onderdeel lees je wat het is en wat je merkt als het weg is.", Modifier.weight(1f))
                Promise("Altijd terug te zetten", "Alles gaat naar de prullenmand. Bedenk je je, dan staat het met één klik terug.", Modifier.weight(1f))
            }
            return@Column
        }

        // Bouwsel van een project waar je nu aan werkt kan veilig weg, maar hoort niet bij het voorstel.
        val check = found.items.sumOf { it.bytes } - found.easyBytes
        val cleaned = model.removals.sumOf { it.bytes }
        FreeSpace(model, found.easyBytes, check)
        if (found.easyBytes > 0) Hero {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Strong(countUp(found.easyBytes, ui), size = 64, color = Palette.green)
                Strong("kan veilig weg", size = 24)
                val after = if (total > 0) ((total - free - found.easyBytes) * 100.0 / total).roundToInt() else full
                Text(
                    listOfNotNull(photos(found.easyBytes), "Je schijf gaat dan van $full% naar $after% vol.".takeIf { after < full }, "Alles hiervan is opnieuw te maken of te downloaden.").joinToString(" "),
                    Modifier.padding(top = 6.dp).widthIn(max = 560.dp), fontSize = 15.sp, lineHeight = 22.sp,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PrimaryButton("Bekijk en ruim op", enabled = !model.isBusy) {
                    model.chooseCleanup(found.easy.map { it.id }, true)
                    ui.cleanupConfirm = true
                    ui.screen = Screen.Cleanup
                }
                Small("Je ziet eerst precies wat er weggaat.")
                CopyLink("Deel dit resultaat", "Gekopieerd, plak het in een bericht") { actions.copy(shareText(found, "kan veilig weg", found.easyBytes)) }
            }
        } else Hero {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Strong(if (cleaned > 0) "Mooi, ${formatBytes(cleaned)} opgeruimd" else "Je Mac is hier al netjes", size = 38, color = Palette.green)
                Text(if (cleaned > 0) "Alles wat veilig weg kon, is weg. Hieronder staat wat je zelf nog kunt bekijken." else "Er is niets wat zonder nadenken weg kan. Hieronder staat wat je zelf kunt bekijken.")
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PlainButton("Opnieuw zoeken", enabled = !model.isBusy) { model.findCleanup() }
                if (cleaned > 0) CopyLink("Deel dit resultaat", "Gekopieerd, plak het in een bericht") { actions.copy(shareText(found, "opgeruimd", cleaned)) }
            }
        }
        TrashNote(model, actions)

        val groups = found.items.groupBy { it.group }.toList().sortedByDescending { (_, items) -> items.sumOf { it.bytes } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Strong("Wat neemt die ruimte in?", Modifier.weight(1f), size = 20)
            OverviewSwitch(model, ui)
        }
        val view = overviewView(model)
        if (view != null) DiskOverview(model, ui, view)
        else if (groups.isEmpty()) Text("Er is niets gevonden om op te ruimen. Kies Kaart, Ringen of Lijst om te zien waar je ruimte zit.", color = Palette.muted)
        else Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { for (row in groups.chunked(2)) Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for ((group, items) in row) GroupCard(group, items.sumOf { it.bytes }, items.count(), items.filter { it in found.easy }.sumOf { it.bytes }, Modifier.weight(1f)) {
                ui.openGroups = setOf(group)
                ui.cleanupConfirm = false
                ui.screen = Screen.Cleanup
            }
            if (row.size == 1) Box(Modifier.weight(1f))
        } }
        More(model, ui)
    }
}

/** Tijdens het zoeken: het totaal loopt op en elke plek licht op zodra daar iets gevonden is. */
@Composable
private fun Searching(items: List<CleanItem>) {
    val total by animateFloatAsState(items.sumOf { it.bytes }.toFloat(), tween(500))
    Hero {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Strong(if (items.isEmpty()) "Even kijken…" else formatBytes(total.toLong()), size = 64)
            Strong("gevonden tot nu toe", size = 24)
            val last = items.lastOrNull()
            Text(if (last == null) "De app loopt langs de plekken hieronder." else "Net gevonden: ${last.title}, ${formatBytes(last.bytes)}.", Modifier.padding(top = 6.dp), color = Palette.muted, fontSize = 15.sp, maxLines = 1)
        }
    }
    Places(items.groupBy { it.group }.mapValues { (_, found) -> found.sumOf { it.bytes } }, live = true)
    Text("Straks zie je per onderdeel wat het is en of het veilig weg kan. Er is nog niets gewijzigd.", color = Palette.muted)
}

@Composable
private fun Hero(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Palette.greenSoft, Palette.active)), RoundedCornerShape(18.dp)).padding(horizontal = 28.dp, vertical = 24.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp), content = content,
)

/** Alle plekken waar de app kijkt, met wat daar al gevonden is. */
@Composable
private fun Places(found: Map<CleanGroup, Long>, live: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    for (row in CleanGroup.entries.chunked(5)) Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (group in row) {
            val bytes = found[group]
            val shown by animateFloatAsState(if (live && bytes == null) .45f else 1f, tween(400))
            Column(
                Modifier.weight(1f).fillMaxHeight().alpha(shown).border(1.dp, if (bytes != null) Palette.green else Palette.line, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    GroupIcon(group)
                    Box(Modifier.weight(1f))
                    if (bytes != null) Strong(formatBytes(bytes), size = 15)
                }
                Text(group.label, lineHeight = 18.sp)
            }
        }
    }
}

/** Een gewone telefoonfoto is ongeveer 3 MB. */
private fun photos(bytes: Long): String? = (bytes / 3_000_000).takeIf { it >= 100 }?.let {
    val round = if (it >= 1000) it / 100 * 100 else it / 10 * 10
    "Dat is de ruimte van ongeveer ${String.format(java.util.Locale.of("nl"), "%,d", round)} telefoonfoto’s."
}

/** Alleen totalen, dus zonder namen van mappen, projecten of bestanden. */
private fun shareText(found: CleanupResult, result: String, bytes: Long): String {
    val top = found.items.groupBy { it.group }.mapValues { (_, items) -> items.sumOf { it.bytes } }.entries.sortedByDescending { it.value }.take(3)
    return "${formatBytes(bytes)} $result op mijn Mac, zegt ${AppInfo.name}." + if (top.isEmpty()) "" else " De grootste plekken: " + top.joinToString(", ") { "${it.key.label} ${formatBytes(it.value)}" } + "."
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
    Strong("En je eigen bestanden?", Modifier.padding(top = 6.dp), size = 20)
    val scan = model.scan
    if (scan == null) {
        Panel {
            Text("Zoek dubbele bestanden en grote bestanden die je al lang niet hebt gewijzigd. Dit duurt langer, omdat de app de inhoud vergelijkt.")
            PlainButton("Scan mijn bestanden", enabled = !model.isBusy) { model.startScan() }
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Finding(if (model.comparison.exactDone) formatBytes(model.comparison.duplicates.sumOf { it.extraBytes }) else if (model.isBusy) "Even kijken…" else "Zoek nu", "aan dubbele bestanden", "Bestanden met exact dezelfde inhoud.", Modifier.weight(1f)) { ui.duplicateTab = 0; ui.screen = Screen.Duplicates }
        Finding(model.proposal?.let { formatBytes(it.bytes) } ?: "Even kijken…", "kan naar je NAS", "Lang niet gebruikt en waarschijnlijk mis je het niet.", Modifier.weight(1f)) { ui.screen = Screen.Proposal }
        val grown = model.growth?.folders?.filter { it.bytes > 0 && it.key.isNotEmpty() }?.maxByOrNull { it.bytes }
        if (grown != null) Finding("+ ${formatBytes(grown.bytes)}", "erbij in ${grown.key.substringAfterLast('/')}", "Het meest gegroeid sinds ${momentText(model.growth!!.before.atMillis).replaceFirstChar { it.lowercase() }}.", Modifier.weight(1f)) { ui.screen = Screen.History }
        else Finding(formatBytes(scan.totalAllocated), "op de kaart", "Loop door je mappen en zie wat er groot is.", Modifier.weight(1f)) { ui.screen = Screen.Space }
    }
}

@Composable
private fun Finding(value: String, title: String, text: String, modifier: Modifier, onClick: () -> Unit) =
    Column(modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, Palette.line, RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Strong(value, size = 24)
        Strong("$title ›")
        Small(text)
    }

@Composable
private fun Promise(title: String, text: String, modifier: Modifier) =
    Column(modifier.background(Palette.panel, RoundedCornerShape(12.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Strong(title, size = 15)
        Text(text, color = Palette.muted)
    }

@Composable
private fun GroupCard(group: CleanGroup, bytes: Long, count: Int, safe: Long, modifier: Modifier, onClick: () -> Unit) =
    Row(
        modifier.fillMaxHeight().heightIn(min = 112.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, Palette.line, RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(18.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GroupIcon(group)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row { Strong(group.label + " ›", Modifier.weight(1f), size = 15); Strong(formatBytes(bytes), size = 15) }
            Text(group.explanation, color = Palette.muted)
            Small(if (count == 1) "1 onderdeel" else "$count onderdelen" + if (safe > 0) ", waarvan ${formatBytes(safe)} veilig weg kan" else "", color = if (safe > 0) Palette.green else Palette.muted)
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
        Modifier.fillMaxWidth().background(Palette.greenSoft, RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Strong("${formatBytes(items.sumOf { it.bytes })} ligt klaar in de prullenmand", color = Palette.green)
            Text("De ruimte komt pas vrij als jij de prullenmand leegt. Tot die tijd kun je alles terugzetten.")
        }
        PlainButton("Zet alles terug", enabled = !model.isBusy) { model.undoCleanup(items) }
        PlainButton("Open prullenmand") { actions.openTrash() }
    }
}

/** Hoeveel er vrij is, groot bovenaan bij elke weergave. */
@Composable
private fun FreeSpace(model: AppModel, safe: Long, check: Long) {
    val space = model.space
    if (space.total <= 0) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Strong("${formatBytes(space.free)} vrij", size = 30, color = if (space.isLow) Palette.orange else Color.Unspecified)
            Text("van ${formatBytes(space.total)}", Modifier.weight(1f).padding(bottom = 6.dp), color = Palette.muted, fontSize = 16.sp)
            val notes = listOfNotNull(
                model.trashBytes?.takeIf { it >= 1_000_000 }?.let { "${formatBytes(it)} in de prullenmand is nog niet vrij." },
                space.purgeable.takeIf { it >= 1_000_000_000 }?.let { "Van de vrije ruimte houdt macOS nu ${formatBytes(it)} zelf bezet. Dat komt vanzelf vrij als het nodig is." },
            )
            Column(Modifier.widthIn(max = 430.dp).padding(bottom = 4.dp), horizontalAlignment = Alignment.End) { for (note in notes) Small(note) }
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
        Triple(if (safe + check > 0) "Overig in gebruik" else "In gebruik", used - shownSafe - shownCheck, Palette.used),
        Triple("Eerst kijken", shownCheck, checkColor),
        Triple("Veilig weg", shownSafe, safeColor),
        Triple("Vrij", free, Palette.track),
    ).filter { it.second > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(grow).height(26.dp).clip(RoundedCornerShape(8.dp)).semantics { contentDescription = "Schijf: " + parts.joinToString { "${it.first} ${formatBytes(it.second)}" } }, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for ((_, bytes, color) in parts) Box(Modifier.weight((bytes.toFloat() / total).coerceAtLeast(.004f)).fillMaxHeight().background(color))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            for ((label, bytes, color) in parts) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(10.dp).background(color, CircleShape))
                Small("$label ${formatBytes(bytes)}", color = Palette.text)
            }
        }
    }
}
