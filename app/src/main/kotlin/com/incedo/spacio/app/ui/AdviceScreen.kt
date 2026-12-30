package com.incedo.spacio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.AppModel
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.formatBytes
import com.incedo.spacio.app.text
import com.incedo.spacio.app.tr
import com.incedo.spacio.core.Proposal
import com.incedo.spacio.core.Verification

private val example get() = tr("advice.example")

@Composable
fun ColumnScope.AdviceScreen(model: AppModel, ui: UiState, actions: FileActions) {
    var asked by remember { mutableStateOf<String?>(null) }
    var modelView by remember { mutableStateOf(false) }
    var ignored by remember(model.factSheet) { mutableStateOf<Set<String>>(emptySet()) }
    Header(tr("advice.title"), tr("advice.subtitle")) {
        PlainButton(tr("advice.local"), on = model.useAi) { model.changeUseAi(true) }
        PlainButton(tr("settings.no_ai"), on = !model.useAi) { model.changeUseAi(false) }
    }
    if (model.scan == null) return NeedsScan(model, ui)

    fun ask(question: String) {
        if (question.isBlank() || model.isBusy) return
        asked = question
        model.askAdvice(question)
        ui.question = ""
    }

    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        asked?.let {
            Text(
                it,
                Modifier.align(Alignment.End).widthIn(max = 560.dp).background(
                    Palette.selected,
                    RoundedCornerShape(14.dp),
                ).padding(horizontal = 16.dp, vertical = 12.dp),
                fontSize = 16.sp,
                lineHeight = 22.sp,
            )
        }
        val advice = model.advice
        val sheet = model.factSheet
        if (advice == null || sheet == null) {
            Text(tr("advice.ask"), color = Palette.muted)
            LinkText(example) { ask(example) }
            LinkText(tr("advice.example_installers")) { ask(tr("advice.example_installers")) }
            return@Column
        }
        val facts = sheet.facts.associateBy { it.code }
        val current = advice.suggestions.filter { it.code !in ignored }
        fun paths(proposal: Proposal) = current.filter { it.proposal == proposal }.mapNotNull { sheet.pathOf(it.code) }
        fun bytes(proposal: Proposal) = formatBytes(
            current.filter { it.proposal == proposal }.sumOf { facts.getValue(it.code).bytes },
        )

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Strong(text(advice.summary), Modifier.widthIn(max = 760.dp), size = 20)
            Small(
                tr("advice.source", advice.source) + if (advice.rejected > 0) {
                    " " + tr(
                        "advice.rejected",
                        advice.rejected,
                    )
                } else {
                    ""
                },
            )
        }
        Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(
                bytes(Proposal.ArchiveNow),
                tr("advice.on_nas"),
                tr("advice.on_nas.why"),
                Palette.green,
                Modifier.weight(1f),
            ) {
                PrimaryButton(tr("button.prepare_archive"), paths(Proposal.ArchiveNow).isNotEmpty()) {
                    toArchive(
                        model,
                        ui,
                        paths(Proposal.ArchiveNow),
                    )
                }
            }
            Card(
                bytes(Proposal.CopyFirst),
                tr("advice.copy_first_title"),
                tr("advice.copy_first.why"),
                Palette.orange,
                Modifier.weight(1f),
            ) {
                PlainButton(tr("button.prepare_copy"), paths(Proposal.CopyFirst).isNotEmpty()) {
                    toArchive(
                        model,
                        ui,
                        paths(Proposal.CopyFirst),
                    )
                }
            }
            Card(bytes(Proposal.Keep), tr("advice.stays"), tr("advice.stays.why"), Palette.blue, Modifier.weight(1f)) {}
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Strong(tr("advice.facts"), Modifier.weight(1f), size = 16)
            PlainButton(if (modelView) tr("advice.show_names") else tr("advice.show_model")) { modelView = !modelView }
        }
        Column(Modifier.border(1.dp, Palette.line, RoundedCornerShape(10.dp))) {
            TableHead(
                tr("column.file") to 3f,
                tr("column.type") to 1f,
                tr("column.size") to 1f,
                tr("column.unchanged") to 1.2f,
                tr("column.project") to 1.2f,
                tr("column.nas_copy") to 1.4f,
                "" to 2.4f,
            )
            for (fact in sheet.facts) {
                val path = sheet.pathOf(fact.code) ?: continue
                val suggestion = advice.suggestions.find { it.code == fact.code }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(3f)) {
                        Strong(if (modelView) fact.code else path.substringAfterLast('/'), maxLines = 1)
                        if (fact.code in ignored) {
                            Small(tr("advice.ignored"))
                        } else {
                            suggestion?.let {
                                Small(
                                    text(it.reason) + if (it.uncertain) " " + tr("advice.uncertain") else "",
                                )
                            }
                        }
                    }
                    Text(text(fact.kind.label), Modifier.weight(1f))
                    Text(formatBytes(fact.bytes), Modifier.weight(1f))
                    Text(daysText(fact.ageDays), Modifier.weight(1.2f))
                    Text(text(fact.project.label), Modifier.weight(1.2f))
                    Strong(
                        text(fact.nasCopy.label),
                        Modifier.weight(1.4f),
                        color = if (fact.nasCopy == Verification.Identical) Palette.green else Palette.orange,
                    )
                    Row(Modifier.weight(2.4f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinkText(
                            if (fact.code in
                                ignored
                            ) {
                                tr("button.put_back")
                            } else {
                                tr("button.ignore")
                            },
                        ) {
                            ignored =
                                if (fact.code in ignored) ignored - fact.code else ignored + fact.code
                        }
                        LinkText(if (path in model.pins) tr("button.unpin") else tr("button.pin")) {
                            model.setPinned(
                                path,
                                path !in model.pins,
                            )
                        }
                        LinkText("Finder") { actions.reveal(path) }
                    }
                }
                HorizontalDivider(color = Palette.track)
            }
        }
        Small(if (modelView) tr("advice.model_sees") else tr("advice.app_fills"))
    }
    Footer2 {
        Input(ui.question, tr("advice.placeholder"), Modifier.weight(1f), onSubmit = { ask(ui.question) }) {
            ui.question =
                it
        }
        PrimaryButton(tr("button.ask"), enabled = ui.question.isNotBlank() && !model.isBusy) { ask(ui.question) }
    }
}

private fun toArchive(model: AppModel, ui: UiState, paths: List<String>) {
    model.replaceSelection(paths)
    ui.archiveTab = 0
    ui.screen = Screen.Archive
}

@Composable
private fun Footer2(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    HorizontalDivider(color = Palette.line)
    Row(
        Modifier.fillMaxWidth().background(Palette.panel).padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun Card(
    value: String,
    title: String,
    text: String,
    color: Color,
    modifier: Modifier,
    action: @Composable () -> Unit,
) = Column(
    modifier.fillMaxHeight().border(1.dp, Palette.line, RoundedCornerShape(10.dp)).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    Strong(value, color = color, size = 24)
    Strong(title)
    Text(text, color = Palette.muted)
    Spacer(Modifier.weight(1f))
    action()
}
