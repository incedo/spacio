package com.incedo.spacio.app.ui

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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.incedo.spacio.app.Language
import com.incedo.spacio.app.text
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.Os
import com.incedo.spacio.core.Scanner
import com.incedo.spacio.core.Size
import com.incedo.spacio.core.Translations

@Composable
fun ColumnScope.SettingsScreen(model: AppModel, actions: FileActions, onAskAccess: () -> Unit) {
    Header(tr("screen.settings"), tr("settings.subtitle", AppInfo.name, AppInfo.version))
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 820.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Strong(tr("settings.language"), size = 18)
        Choice(
            listOf<Pair<String?, String>>(null to tr("settings.language.system", Language.nameOf(Language.ofMac))) +
                Translations.languages.map {
                    it to Language.nameOf(it)
                }.sortedBy { it.second },
            Language.chosen,
        ) { model.settings.changeLanguage(it) }
        Small(tr("settings.language.why"))

        Strong(tr("settings.locations"), Modifier.padding(top = 12.dp), size = 18)
        for ((folder, note) in listOf(
            Folder.Mac to tr("settings.mac.why"),
            Folder.Nas to tr("settings.nas.why"),
            Folder.Backup to tr("settings.backup.why"),
        )) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Strong(text(folder.label))
                    Text(model.settings.folders[folder]?.let(::shortPath) ?: tr("not_chosen"))
                    Small(note)
                }
                PlainButton(
                    if (model.settings.folders[folder] == null) tr("button.choose_folder") else tr("button.change"),
                    enabled = !model.isBusy,
                ) {
                    actions.chooseFolder(text(folder.choose))?.let { model.chooseFolder(folder, it) }
                }
            }
            if (folder == Folder.Nas) NasLink(model, actions)
            HorizontalDivider(color = Palette.line)
        }

        Strong(tr("settings.full_disk"), Modifier.padding(top = 12.dp), size = 18)
        Row(
            Modifier.fillMaxWidth().toggleable(model.settings.watchSpace, role = Role.Switch) {
                model.settings.changeWatchSpace(
                    it,
                )
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(tr("settings.watch"))
                Small(tr("settings.watch.why", AppInfo.name))
            }
            Switch(model.settings.watchSpace, null)
        }
        Strong(tr("settings.filter"), Modifier.padding(top = 12.dp), size = 18)
        Text(tr("settings.filter.why"), color = Palette.muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberField(model.settings.filter.minBytes / 1e9, tr("settings.min_size")) {
                model.changeFilter(model.settings.filter.copy(minBytes = (it * 1e9).toLong()))
            }
            Text(tr("settings.gb_and"))
            NumberField(model.settings.filter.minAgeDays.toDouble(), tr("settings.min_days")) {
                model.changeFilter(model.settings.filter.copy(minAgeDays = it.toInt()))
            }
            Text(tr("settings.days"))
        }

        Strong(tr("screen.advice"), Modifier.padding(top = 12.dp), size = 18)
        Option(tr("settings.local_model"), tr("settings.local_model.why"), model.settings.useAi) {
            model.settings.changeUseAi(
                true,
            )
        }
        Option(tr("settings.no_ai"), tr("settings.no_ai.why"), !model.settings.useAi) {
            model.settings.changeUseAi(
                false,
            )
        }

        Strong(tr("project.pinned"), Modifier.padding(top = 12.dp), size = 18)
        if (model.settings.pins.isEmpty()) Text(tr("settings.no_pins"), color = Palette.muted)
        for (path in model.settings.pins.sorted()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(shortPath(path), Modifier.weight(1f), maxLines = 1)
                LinkText(tr("button.unpin")) { model.setPinned(path, false) }
            }
        }

        // Alleen macOS heeft een schakelaar voor toegang tot de schijf.
        if (Os.current == Os.Mac) Strong(tr("settings.access"), Modifier.padding(top = 12.dp), size = 18)
        if (model.access.granted == false) {
            Text(tr("settings.access.per_folder", AppInfo.name))
            PlainButton(tr("button.arrange_access")) {
                model.access.ask()
                onAskAccess()
            }
        } else if (Os.current == Os.Mac) {
            Text(tr("settings.access.full", AppInfo.name))
        }
        Strong(tr("small_files"), Modifier.padding(top = 12.dp), size = 18)
        Text(tr("settings.small_files.why", Size(Scanner.SMALL_FILE_BYTES)))
        Strong(tr("settings.always_skip"), Modifier.padding(top = 12.dp), size = 18)
        Text(tr("settings.always_skip.why"))
        Panel { Text(tr("settings.trash_only")) }
    }
}

@Composable
private fun NumberField(value: Double, label: String, onChange: (Double) -> Unit) {
    var text by remember {
        mutableStateOf(if (value % 1.0 == 0.0) value.toLong().toString() else value.toString().replace('.', ','))
    }
    Input(text, label, Modifier.width(80.dp)) { next ->
        text = next.filter { it.isDigit() || it == ',' || it == '.' }.take(6)
        text.replace(',', '.').toDoubleOrNull()?.let(onChange)
    }
}

@Composable
private fun Option(title: String, note: String, on: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    RadioButton(on, null)
    Column {
        Text(title)
        Small(note)
    }
}
