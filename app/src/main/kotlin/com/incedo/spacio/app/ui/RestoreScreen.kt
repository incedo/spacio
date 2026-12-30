package com.incedo.spacio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.Language
import com.incedo.spacio.app.formatBytes
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.TaskState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.io.path.Path

fun dateText(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(
    DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Language.texts.locale),
)

@Composable
fun ColumnScope.RestoreScreen(model: AppModel, actions: FileActions) {
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<Long?>(null) }
    var other by remember { mutableStateOf<String?>(null) }
    val done = model.tasks.filter { it.state == TaskState.Done }.sortedByDescending { it.finishedAtMillis }
    Header(tr("screen.restore"), tr("restoring.subtitle")) {
        Input(query, tr("restoring.search"), Modifier.width(240.dp)) { query = it }
    }
    if (done.isEmpty()) return Empty(tr("restoring.none"), tr("restoring.none.why"))
    val shown = done.filter { it.source.contains(query.trim(), ignoreCase = true) }
    val task = shown.find { it.id == chosen }
    Row(Modifier.weight(1f).padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        LazyColumn(Modifier.weight(1.3f).fillMaxHeight()) {
            if (shown.isEmpty()) item { Text(tr("restoring.not_found"), color = Palette.muted) }
            items(shown, key = { it.id }) { item ->
                Row(
                    Modifier.fillMaxWidth().selectable(item.id == task?.id, role = Role.RadioButton) {
                        chosen = item.id
                        other =
                            null
                    }.padding(
                        vertical = 10.dp,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(item.id == task?.id, null)
                    Column(Modifier.weight(1f)) {
                        Strong(item.name, maxLines = 1)
                        Small(tr("restoring.was_in", shortPath(item.source.substringBeforeLast('/'))), maxLines = 1)
                        item.finishedAtMillis?.let { Small(tr("restoring.archived_on", dateText(it))) }
                    }
                    Text(formatBytes(item.size))
                }
                HorizontalDivider(color = Palette.line)
            }
        }
        Column(
            Modifier.weight(1f).fillMaxHeight().background(Palette.panel, RoundedCornerShape(10.dp)).verticalScroll(
                rememberScrollState(),
            ).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (task == null) {
                Text(tr("restoring.choose"), color = Palette.muted)
                return@Column
            }
            val original = task.source.substringBeforeLast('/')
            val target = other ?: original
            Strong(task.name, size = 18)
            Small(tr("restoring.nas_copy"))
            Text(shortPath(task.nasPath.orEmpty()))
            Strong(tr("restoring.where"))
            Target(tr("restoring.original"), shortPath(original), other == null) { other = null }
            Target(tr("restoring.other"), other?.let(::shortPath) ?: tr("restoring.choose_folder"), other != null) {
                actions.chooseFolder(
                    tr("restoring.choose_target"),
                )?.let { other = it }
            }
            HorizontalDivider(color = Palette.line)
            Text(tr("restoring.steps"))
            PrimaryButton(tr("button.bring_back"), enabled = !model.isBusy) { model.restore(task, Path(target)) }
        }
    }
}

@Composable
private fun Target(title: String, path: String, on: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    RadioButton(on, null)
    Column {
        Text(title)
        Small(path)
    }
}
