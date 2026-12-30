package com.incedo.spacio.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.DragAndDropTransferable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incedo.spacio.app.AccessModel
import com.incedo.spacio.app.AppInfo
import com.incedo.spacio.app.FileActions
import com.incedo.spacio.app.tr
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File

/** Vraagt in één keer toegang tot de hele schijf, voordat macOS er per map om gaat vragen. */
@Composable
fun ColumnScope.AccessScreen(access: AccessModel, actions: FileActions) {
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 36.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Strong(if (access.wasLost) tr("access.again", AppInfo.name) else tr("access.once"), size = 32)
            Text(
                if (access.wasLost) {
                    tr("access.lost")
                } else {
                    tr("access.why", AppInfo.name)
                },
                Modifier.widthIn(max = 700.dp),
                color = Palette.muted,
                fontSize = 16.sp,
                lineHeight = 23.sp,
            )
        }
        Panel {
            if (access.wasLost) Step(1, tr("access.remove_old", AppInfo.name))
            val first = if (access.wasLost) 2 else 1
            Step(first, tr("access.drag") + if (access.wasLost) "" else " " + tr("access.already", AppInfo.name))
            Step(first + 1, tr("access.switch", AppInfo.name))
            Step(first + 2, tr("access.done", AppInfo.name))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PrimaryButton(tr("button.open_page")) {
                access.startHelping()
                actions.openDiskAccess()
            }
            LinkText(tr("button.not_now")) { access.skip() }
        }
        if (access.isHelping) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(tr("access.stuck"), color = Palette.muted)
                LinkText(tr("button.reopen", AppInfo.name)) { actions.restart() }
            }
        }
        Text(tr("access.promise", AppInfo.name), Modifier.widthIn(max = 700.dp), color = Palette.muted)
    }
}

@Composable
private fun Step(number: Int, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Strong("$number", color = Palette.blue, size = 16)
    Text(text, fontSize = 15.sp, lineHeight = 21.sp)
}

/** Het kleine venster dat boven Systeeminstellingen blijft staan, met het icoon om in de lijst te slepen. */
@Composable
fun AccessHelper(app: File?, isDark: Boolean, onShowInFinder: () -> Unit) = SpacioTheme(isDark) {
    Row(
        Modifier.fillMaxSize().background(Palette.surface).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (app != null) AppIcon(app)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Strong(if (app != null) tr("access.drag_this") else tr("access.turn_on", AppInfo.name), size = 16)
            Text(tr("access.then_switch", AppInfo.name), color = Palette.muted)
            if (app != null) LinkText(tr("access.no_drag"), onClick = onShowInFinder)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AppIcon(app: File) {
    val icon = remember { AppInfo.icon.toComposeImageBitmap() }
    Image(
        icon,
        tr("access.icon", AppInfo.name),
        Modifier.size(84.dp).dragAndDropSource(
            drawDragDecoration = {
                drawImage(
                    icon,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                )
            },
        ) { start: Offset ->
            DragAndDropTransferData(
                DragAndDropTransferable(FileTransfer(app)),
                listOf(DragAndDropTransferAction.Copy, DragAndDropTransferAction.Link),
                dragDecorationOffset = start,
            )
        },
    )
}

private class FileTransfer(private val file: File) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
    override fun getTransferData(flavor: DataFlavor): Any = if (isDataFlavorSupported(flavor)) {
        listOf(file)
    } else {
        throw UnsupportedFlavorException(
            flavor,
        )
    }
}
