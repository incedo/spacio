package com.incedo.spacio.app.ui

import com.incedo.spacio.core.Scanner
import com.incedo.spacio.core.formatBytes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.incedo.spacio.app.AppInfo
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.Folder

@Composable
fun ColumnScope.SettingsScreen(model: AppModel, actions: FileActions, onAskAccess: () -> Unit) {
    Header("Instellingen", "${AppInfo.name} ${AppInfo.version}. Alles blijft op deze Mac.")
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 820.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Strong("Locaties", size = 18)
        for ((folder, note) in listOf(
            Folder.Mac to "De map die de app scant, bijvoorbeeld je thuismap.",
            Folder.Nas to "Een gedeelde map op de NAS. Hier komen de kopieën. Een map van Qsync of een andere sync-app kan niet.",
            Folder.Backup to "Een tweede kopie van de NAS op andere opslag. Zonder deze map wordt niets opgeruimd na archiveren.",
        )) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f)) {
                    Strong(folder.label)
                    Text(model.folders[folder]?.let(::shortPath) ?: "Nog niet gekozen")
                    Small(note)
                }
                PlainButton(if (model.folders[folder] == null) "Kies map" else "Wijzig", enabled = !model.isBusy) {
                    actions.chooseFolder("Kies de ${folder.label}")?.let { model.chooseFolder(folder, it) }
                }
            }
            if (folder == Folder.Nas) NasLink(model, actions)
            HorizontalDivider(color = Palette.line)
        }

        Strong("Volle schijf", Modifier.padding(top = 12.dp), size = 18)
        Row(
            Modifier.fillMaxWidth().toggleable(model.watchSpace, role = Role.Switch) { model.changeWatchSpace(it) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Houd mijn vrije ruimte in de gaten")
                Small("${AppInfo.name} blijft in de menubalk staan en waarschuwt als er minder dan 10% vrij is, ook als het venster dicht is.")
            }
            Switch(model.watchSpace, null)
        }
        Strong("Startfilter voor archiveren", Modifier.padding(top = 12.dp), size = 18)
        Text("Bestanden die minstens zo groot en zo oud zijn, stelt de app voor in Bewaarkeuze. Het NAS-voorstel gebruikt dezelfde ouderdom, maar kijkt al vanaf 100 MB.", color = Palette.muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberField(model.filter.minBytes / 1e9, "Minimale grootte in GB") { model.changeFilter(model.filter.copy(minBytes = (it * 1e9).toLong())) }
            Text("GB en")
            NumberField(model.filter.minAgeDays.toDouble(), "Minimaal aantal dagen ongewijzigd") { model.changeFilter(model.filter.copy(minAgeDays = it.toInt())) }
            Text("dagen niet gewijzigd")
        }

        Strong("AI-advies", Modifier.padding(top = 12.dp), size = 18)
        Option("Lokaal model via Ollama", "Bestandsnamen en inhoud gaan nooit naar het model. Is er geen model, dan gelden de vaste regels.", model.useAi) { model.changeUseAi(true) }
        Option("Geen AI", "Alleen de vaste regels van de app.", !model.useAi) { model.changeUseAi(false) }

        Strong("Vastgezet", Modifier.padding(top = 12.dp), size = 18)
        if (model.pins.isEmpty()) Text("Niets vastgezet. In Schijfruimte kun je bestanden en mappen vastzetten.", color = Palette.muted)
        for (path in model.pins.sorted()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(shortPath(path), Modifier.weight(1f), maxLines = 1)
            LinkText("Maak los") { model.setPinned(path, false) }
        }

        Strong("Toegang tot je schijf", Modifier.padding(top = 12.dp), size = 18)
        if (model.access.granted == false) {
            Text("Nu vraagt macOS per map of ${AppInfo.name} erin mag kijken. Zonder toegang telt een map niet mee.")
            PlainButton("Regel het in één keer") { model.access.ask(); onAskAccess() }
        } else Text("${AppInfo.name} mag overal kijken. Je zet dat uit in Systeeminstellingen, bij Privacy en beveiliging en dan Volledige schijftoegang.")
        Strong("Kleine bestanden", Modifier.padding(top = 12.dp), size = 18)
        Text("Bestanden kleiner dan ${formatBytes(Scanner.SMALL_FILE_BYTES)} tellen mee in de grootte van hun map, maar worden niet los getoond of vergeleken. Voor foto's ligt die grens lager.")
        Strong("Altijd overslaan", Modifier.padding(top = 12.dp), size = 18)
        Text("Bij archiveren en dubbele bestanden blijven systeembestanden, apps, app-gegevens, fotobibliotheken en verborgen mappen altijd staan. Dat kun je niet uitzetten. Opruimen kijkt alleen op plekken waarvan bekend is wat er staat.")
        Panel { Text("De app verplaatst alleen naar de prullenmand en leegt die nooit. De ruimte komt pas vrij als jij de prullenmand leegt.") }
    }
}

@Composable
private fun NumberField(value: Double, label: String, onChange: (Double) -> Unit) {
    var text by remember { mutableStateOf(if (value % 1.0 == 0.0) value.toLong().toString() else value.toString().replace('.', ',')) }
    Input(text, label, Modifier.width(80.dp)) { next ->
        text = next.filter { it.isDigit() || it == ',' || it == '.' }.take(6)
        text.replace(',', '.').toDoubleOrNull()?.let(onChange)
    }
}

@Composable
private fun Option(title: String, note: String, on: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RadioButton(on, null)
        Column { Text(title); Small(note) }
    }
