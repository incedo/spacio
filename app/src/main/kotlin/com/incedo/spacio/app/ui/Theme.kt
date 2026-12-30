package com.incedo.spacio.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

/** Kleuren uit het gekozen ontwerp, met een donkere variant. De kleuren volgen de weergave van macOS. */
class Colors(
    val dark: Boolean,
    val surface: Color,
    val text: Color,
    val muted: Color,
    val line: Color,
    val inputLine: Color,
    val panel: Color,
    val sidebar: Color,
    val track: Color,
    val blue: Color,
    val onBlue: Color,
    val active: Color,
    val selected: Color,
    val green: Color,
    val greenSoft: Color,
    val orange: Color,
    val red: Color,
    val redSoft: Color,
    val used: Color,
    /** Vlakkleur en sterke kleur per map op het hoogste niveau. */
    val folders: List<Pair<Color, Color>>,
    val rest: Pair<Color, Color>,
)

private val light = Colors(
    dark = false,
    surface = Color.White, text = Color(0xFF1D1D1F), muted = Color(0xFF5F5F65), line = Color(0xFFDCDCE0),
    inputLine = Color(
        0xFFB5B5BC,
    ),
    panel = Color(0xFFF5F5F7), sidebar = Color(0xFFF3F3F5), track = Color(0xFFECECEF), blue = Color(0xFF0A63C7), onBlue = Color.White,
    active = Color(0xFFD6E4FA), selected = Color(0xFFE6EEFB), green = Color(0xFF0B6B50), greenSoft = Color(0xFFE3F4EE),
    orange = Color(
        0xFF8F4A12,
    ),
    red = Color(0xFFA02020), redSoft = Color(0xFFFBEAEA), used = Color(0xFF7FA6DE),
    folders = listOf(
        Color(0xFFD2E1FB) to Color(0xFF3B7DED),
        Color(0xFFC9ECE3) to Color(0xFF12A682),
        Color(0xFFE7DCF8) to Color(0xFFA070E6),
        Color(0xFFFBE4CE) to Color(0xFFE8913A),
        Color(0xFFF8D7E4) to Color(0xFFE0558C),
    ),
    rest = Color(0xFFE6E6EA) to Color(0xFF8A8A92),
)

private val dark = Colors(
    dark = true,
    surface = Color(0xFF1E1E21), text = Color(0xFFF2F2F4), muted = Color(0xFFA9A9B1), line = Color(0xFF3A3A40),
    inputLine = Color(
        0xFF5C5C65,
    ),
    panel = Color(0xFF28282C), sidebar = Color(0xFF26262A), track = Color(0xFF3A3A40), blue = Color(0xFF6AABFF),
    onBlue = Color(
        0xFF07203F,
    ),
    active = Color(0xFF2C4467), selected = Color(0xFF26364E), green = Color(0xFF55CFA8), greenSoft = Color(0xFF1D3A32),
    orange = Color(
        0xFFF0A868,
    ),
    red = Color(0xFFFF8F8A), redSoft = Color(0xFF452526), used = Color(0xFF4C6FA3),
    folders = listOf(
        Color(0xFF274069) to Color(0xFF6AA0FA),
        Color(0xFF1D4A3F) to Color(0xFF35C49C),
        Color(0xFF42315F) to Color(0xFFB794F0),
        Color(0xFF57391F) to Color(0xFFF0A050),
        Color(0xFF572A3D) to Color(0xFFEE7AA8),
    ),
    rest = Color(0xFF3A3A40) to Color(0xFF9A9AA3),
)

private val LocalColors = staticCompositionLocalOf { light }
val Palette: Colors
    @Composable @ReadOnlyComposable
    get() = LocalColors.current

@Composable
fun SpacioTheme(isDark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (isDark) dark else light
    val scheme = (if (isDark) darkColorScheme() else lightColorScheme()).copy(
        primary = colors.blue, onPrimary = colors.onBlue, surface = colors.surface, onSurface = colors.text,
        background = colors.surface, onBackground = colors.text, outline = colors.inputLine, onSurfaceVariant = colors.muted,
        surfaceContainer = colors.panel, secondaryContainer = colors.active, onSecondaryContainer = colors.text,
        surfaceContainerHighest = colors.track,
    )
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalColors provides colors,
            LocalContentColor provides colors.text,
            LocalTextStyle provides TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
            content = content,
        )
    }
}
