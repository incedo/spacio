package com.incedo.spacio.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.Language
import com.incedo.spacio.app.tr
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val corner = RoundedCornerShape(8.dp)

@Composable
fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick,
    enabled = enabled,
    shape = corner,
    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
    modifier = Modifier.heightIn(min = 40.dp),
) { Text(text, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }

/** Een gewone knop, of een schakelaar als [on] gegeven is. */
@Composable
fun PlainButton(text: String, enabled: Boolean = true, on: Boolean = false, onClick: () -> Unit) = OutlinedButton(
    onClick,
    enabled = enabled,
    shape = corner,
    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
    modifier = Modifier.heightIn(min = 40.dp),
    border = BorderStroke(1.dp, Palette.inputLine),
    colors = ButtonDefaults.outlinedButtonColors(
        containerColor = if (on) Palette.active else Palette.surface,
        contentColor = Palette.text,
    ),
) { Text(text, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }

@Composable
fun LinkText(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Text(
    text,
    modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick).padding(vertical = 6.dp, horizontal = 2.dp),
    color = Palette.blue,
)

@Composable
fun Header(title: String, subtitle: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                Modifier.semantics { heading() },
                fontSize = 22.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(subtitle, color = Palette.muted)
        }
        actions()
    }
    HorizontalDivider(color = Palette.line)
}

@Composable
fun Footer(text: String, actions: @Composable RowScope.() -> Unit) {
    HorizontalDivider(color = Palette.line)
    Row(
        Modifier.fillMaxWidth().background(Palette.panel).padding(horizontal = 24.dp, vertical = 14.dp).heightIn(
            min = 40.dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text, Modifier.weight(1f))
        actions()
    }
}

/** Tabbladen onder de kop, zoals bij Dubbel en Archiveren. */
@Composable
fun Tabs(labels: List<String>, current: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label -> PlainButton(label, on = i == current) { onSelect(i) } }
    }
    HorizontalDivider(color = Palette.line)
}

@Composable
fun Input(
    value: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSubmit: (() -> Unit)? = null,
    onChange: (String) -> Unit,
) {
    BasicTextField(
        value,
        onChange,
        modifier.semantics { contentDescription = placeholder },
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(color = Palette.text),
        cursorBrush = SolidColor(Palette.blue),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions { onSubmit?.invoke() },
        decorationBox = { field ->
            Box(
                Modifier.height(40.dp).border(1.dp, Palette.inputLine, corner).background(Palette.surface, corner).padding(
                    horizontal = 10.dp,
                ),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(placeholder, color = Palette.muted, maxLines = 1)
                field()
            }
        },
    )
}

@Composable
fun <T> Choice(options: List<Pair<T, String>>, value: T, modifier: Modifier = Modifier, onChange: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            { open = true },
            shape = corner,
            border = BorderStroke(1.dp, Palette.inputLine),
            contentPadding = PaddingValues(horizontal = 12.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.text),
            modifier = modifier.heightIn(min = 40.dp),
        ) {
            Text(
                options.firstOrNull { it.first == value }?.second.orEmpty() + "  ▾",
                maxLines = 1,
                fontWeight = FontWeight.Normal,
            )
        }
        DropdownMenu(open, { open = false }) {
            for ((option, label) in options) {
                DropdownMenuItem({ Text(label) }, {
                open = false
                onChange(option)
            })
            }
        }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, color: Color = Palette.panel, content: @Composable ColumnScope.() -> Unit) =
    Column(
        modifier.fillMaxWidth().background(color, RoundedCornerShape(10.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )

@Composable
fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Int = 6) {
    Box(modifier.height(height.dp).background(Palette.track, RoundedCornerShape(4.dp))) {
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(color, RoundedCornerShape(4.dp)),
        )
    }
}

@Composable
fun Small(text: String, modifier: Modifier = Modifier, color: Color = Palette.muted, maxLines: Int = Int.MAX_VALUE) =
    Text(
        text,
        modifier,
        color = color,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        maxLines = maxLines,
        overflow = TextOverflow.MiddleEllipsis,
    )

@Composable
fun Strong(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    size: Int = 14,
    maxLines: Int = Int.MAX_VALUE,
) = Text(
    text,
    modifier,
    color = color,
    fontSize = size.sp,
    lineHeight = (size * 1.35).sp,
    fontWeight = FontWeight.SemiBold,
    maxLines = maxLines,
    overflow = TextOverflow.MiddleEllipsis,
)

/** Een lege toestand met uitleg en eventueel een vervolgstap. */
@Composable
fun Empty(title: String, text: String, action: @Composable () -> Unit = {}) =
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Strong(title, size = 18)
        Text(text, color = Palette.muted)
        action()
    }

/** Een klein draaiend rondje, pas als het werk merkbaar duurt. Zo flitst er niets bij iets wat meteen klaar is. */
@Composable
fun Working(size: Int = 16) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(200)
        visible = true
    }
    if (visible) {
        CircularProgressIndicator(
            Modifier.size(size.dp).semantics { contentDescription = tr("busy") },
            strokeWidth = (size / 8).coerceAtLeast(2).dp,
        )
    }
}

/** Op de plek waar straks iets verschijnt. De rest van de app blijft te gebruiken. */
@Composable
fun Waiting(title: String, modifier: Modifier = Modifier, text: String = tr("waiting.why")) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(200)
        visible = true
    }
    Box(modifier.fillMaxWidth().heightIn(min = 260.dp), contentAlignment = Alignment.Center) {
        if (visible) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    Modifier.size(40.dp).semantics { contentDescription = tr("busy") },
                    strokeWidth = 4.dp,
                )
                Strong(title, Modifier.padding(top = 10.dp), size = 18)
                Text(text, color = Palette.muted, maxLines = 1)
            }
        }
    }
}

@Composable
fun TableHead(vararg columns: Pair<String, Float>) {
    Row(
        Modifier.fillMaxWidth().background(Palette.panel).padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        for ((label, weight) in columns) Small(label, Modifier.weight(weight), color = Palette.text)
    }
    HorizontalDivider(color = Palette.line)
}

fun shortPath(path: String, home: String = System.getProperty("user.home")): String =
    if (path == home) {
        tr("home_folder")
    } else if (path.startsWith("$home/")) {
        "~" + path.removePrefix(home)
    } else {
        path
    }

/** Lange tijden in maanden of jaren, want dan zegt een aantal dagen weinig. */
private fun period(days: Long, daysKey: String, monthsKey: String, yearsKey: String): String =
    if (days >= 730) {
        tr(yearsKey, days / 365)
    } else if (days >= 90) {
        tr(monthsKey, days / 30)
    } else {
        tr(daysKey, days)
    }

fun daysText(days: Long): String = period(days, "days", "months", "years")
fun agoText(days: Long): String = if (days <= 0) tr("today") else period(days, "ago.days", "ago.months", "ago.years")
fun unchangedText(days: Long): String = if (days <= 0) {
    tr("unchanged.today")
} else {
    period(
        days,
        "unchanged.days",
        "unchanged.months",
        "unchanged.years",
    )
}
fun unusedText(days: Long): String = period(days, "unused.days", "unused.months", "unused.years")

fun filesText(count: Int): String = tr("files", count)

/** Een dag en tijd voor midden in een zin. */
fun moment(millis: Long): String {
    val at = java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault())
    val locale = Language.texts.locale
    val time = at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
    return when (java.time.temporal.ChronoUnit.DAYS.between(at.toLocalDate(), java.time.LocalDate.now())) {
        0L -> tr("moment.today", time)
        1L -> tr("moment.yesterday", time)
        else -> tr("moment.date", at.format(DateTimeFormatter.ofLocalizedPattern("MMMMd").withLocale(locale)), time)
    }
}

/** Een dag en tijd die op zichzelf staan. */
fun momentText(millis: Long): String = moment(millis).replaceFirstChar { it.titlecase(Language.texts.locale) }
