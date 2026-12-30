package com.incedo.spacio.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.rememberTrayState
import com.incedo.spacio.core.DiskSpace
import com.incedo.spacio.core.SpaceWatch
import com.incedo.spacio.core.formatBytes

/** Een schijfje dat zich vult naarmate de schijf voller is. Bij weinig ruimte staat er een uitroepteken in. */
private class DiskPainter(private val space: DiskSpace) : Painter() {
    override val intrinsicSize = Size(44f, 44f)

    override fun DrawScope.onDraw() {
        val unit = size.width / 22f
        drawRoundRect(Color.Black, Offset(3 * unit, 4 * unit), Size(16 * unit, 14 * unit), CornerRadius(3 * unit), Stroke(1.6f * unit))
        if (space.isLow) {
            drawLine(Color.Black, Offset(11 * unit, 7 * unit), Offset(11 * unit, 11.5f * unit), 2 * unit)
            drawCircle(Color.Black, 1.2f * unit, Offset(11 * unit, 14.4f * unit))
        } else {
            val width = 12 * unit * (1 - space.freeShare).toFloat()
            drawRoundRect(Color.Black, Offset(5 * unit, 6 * unit), Size(width, 10 * unit), CornerRadius(1.4f * unit))
        }
    }
}

@Composable
fun ApplicationScope.MenuBar(space: DiskSpace, onOpen: () -> Unit) {
    val state = rememberTrayState()
    val watch = remember { SpaceWatch() }
    androidx.compose.runtime.LaunchedEffect(space) {
        if (space.total > 0 && watch.shouldWarn(space)) {
            state.sendNotification(Notification("Je schijf raakt vol", "Er is nog ${formatBytes(space.free)} vrij. Open ${AppInfo.name} om te zien wat weg kan.", Notification.Type.Warning))
        }
    }
    Tray(remember(space) { DiskPainter(space) }, state, "${formatBytes(space.free)} vrij", onAction = onOpen) {
        Item("${formatBytes(space.free)} vrij van ${formatBytes(space.total)}", enabled = false) {}
        Separator()
        Item("Open ${AppInfo.name}", onClick = onOpen)
        Item("Stop ${AppInfo.name}", onClick = ::exitApplication)
    }
}
