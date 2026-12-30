package com.incedo.spacio.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.formatBytes
import com.incedo.spacio.app.text
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.Plan
import com.incedo.spacio.core.PlanAction
import com.incedo.spacio.core.Size

@Composable
fun ColumnScope.GoalScreen(model: AppModel, ui: UiState) {
    val scan = model.scan
    Header(tr("goal.title"), tr("goal.subtitle"))
    if (scan == null) return NeedsScan(model, ui)
    // Wat programma's zelf opnieuw maken gaat voor je eigen bestanden.
    val easy = model.cleanup?.easy.orEmpty()
    val easyBytes = easy.sumOf { it.bytes }
    val items = remember(scan, model.comparison, model.groups, easy) {
        Plan.candidates(scan, model.comparison, model.groups).filter { item ->
            easy.none {
                item.file.path.startsWith(
                    it.path + "/",
                ) || item.file.path == it.path
            }
        }
    }
    if (items.isEmpty() && easy.isEmpty()) {
        return Empty(tr("goal.none"), tr("goal.none.why")) {
            PlainButton(tr("button.to_settings")) { ui.screen = Screen.Settings }
        }
    }
    val max = easyBytes + items.sumOf { it.file.allocated }
    val goal = ui.goal.coerceAtMost(max)
    val count = if (goal <= easyBytes) 0 else Plan.needed(items, goal - easyBytes)
    val chosen = items.take(count)

    Column(
        Modifier.weight(1f).padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Text(
                formatBytes(goal),
                Modifier.width(220.dp),
                fontSize = 46.sp,
                lineHeight = 52.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Column(Modifier.weight(1f)) {
                Slider(
                    (goal.toDouble() / max).toFloat(),
                    { ui.goal = (it.toDouble() * max).toLong().coerceAtLeast(1) },
                    Modifier.semantics { contentDescription = tr("goal.label") },
                )
                Row {
                    Small("0", Modifier.weight(1f))
                    Small(tr("goal.max", Size(max)))
                }
            }
        }
        Column {
            Strong(
                if (easy.isEmpty()) {
                    tr("goal.enough", count, Size(chosen.sumOf { it.file.allocated }))
                } else if (count == 0) {
                    tr("goal.easy")
                } else {
                    tr("goal.clean_then", count, Size(easyBytes + chosen.sumOf { it.file.allocated }))
                },
                size = 20,
            )
            Text(tr("goal.order"), color = Palette.muted)
        }
        if (model.cleanup == null) {
            Row(
                Modifier.fillMaxWidth().background(Palette.greenSoft, RoundedCornerShape(10.dp)).padding(
                    horizontal = 16.dp,
                    vertical = 10.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("goal.maybe"), Modifier.weight(1f))
                PlainButton(tr("button.find_first"), enabled = !model.isBusy) { model.findCleanup() }
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (easy.isNotEmpty()) {
                item(key = "opruimen") {
                    HorizontalDivider(color = Palette.line)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Box(
                            Modifier.size(26.dp).background(Palette.green, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { Strong("1", color = Palette.surface, size = 12) }
                        Column(Modifier.weight(1.4f)) {
                            Strong(tr("goal.clean"))
                            Small(tr("items", easy.size))
                        }
                        LinkText(tr("button.review_clean"), Modifier.weight(1f)) {
                            model.chooseCleanup(easy.map { it.id }, true)
                            ui.cleanupConfirm = true
                            ui.screen = Screen.Cleanup
                        }
                        Text(formatBytes(easyBytes), Modifier.width(70.dp), textAlign = TextAlign.End)
                        Text(
                            tr("together", Size(easyBytes)),
                            Modifier.width(110.dp),
                            color = Palette.muted,
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
            itemsIndexed(items, key = { _, item -> item.file.path }) { i, item ->
                val needed = i < count
                HorizontalDivider(color = Palette.line)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Box(
                        Modifier.size(26.dp).background(if (needed) Palette.blue else Palette.track, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Strong(
                            "${i + if (easy.isEmpty()) 1 else 2}",
                            color = if (needed) Palette.onBlue else Palette.text,
                            size = 12,
                        )
                    }
                    Column(Modifier.weight(1.4f)) {
                        Strong(item.file.name, maxLines = 1)
                        Small(
                            shortPath(item.file.parent),
                            maxLines = 1,
                        )
                    }
                    Text(text(item.action.label), Modifier.weight(1f))
                    Text(formatBytes(item.file.allocated), Modifier.width(70.dp), textAlign = TextAlign.End)
                    Text(
                        if (needed) {
                            tr("together", Size(easyBytes + items.take(i + 1).sumOf { it.file.allocated }))
                        } else {
                            tr(
                                "goal.not_needed",
                            )
                        },
                        Modifier.width(110.dp),
                        color = Palette.muted,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
    Footer(tr("goal.footer")) {
        if (chosen.any { it.action == PlanAction.Duplicate }) {
            PlainButton(tr("button.choose_duplicates")) {
                ui.duplicateTab =
                    0
                ui.screen = Screen.Duplicates
            }
        }
        val archive = chosen.filter { it.action != PlanAction.Duplicate }.map { it.file.path }
        PrimaryButton(tr("button.check_proposal"), enabled = archive.isNotEmpty()) {
            model.replaceSelection(archive)
            ui.archiveTab = 0
            ui.screen = Screen.Archive
        }
    }
}
