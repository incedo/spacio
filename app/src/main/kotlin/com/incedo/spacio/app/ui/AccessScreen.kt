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
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File

/** Vraagt in één keer toegang tot de hele schijf, voordat macOS er per map om gaat vragen. */
@Composable
fun ColumnScope.AccessScreen(access: AccessModel, actions: FileActions) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Strong(if (access.wasLost) "Geef ${AppInfo.name} opnieuw toegang" else "Eén keer toegang geven, daarna geen vragen meer", size = 32)
            Text(
                if (access.wasLost) "Door een nieuwe versie is de toegang tot je schijf vervallen. Je regelt het zo weer."
                else "Anders vraagt macOS per map of ${AppInfo.name} erin mag kijken. Alleen jij kunt dit aanzetten, geen enkele app kan dat zelf.",
                Modifier.widthIn(max = 700.dp), color = Palette.muted, fontSize = 16.sp, lineHeight = 23.sp,
            )
        }
        Panel {
            if (access.wasLost) Step(1, "Klik in de lijst op de oude ${AppInfo.name} en haal hem weg met het minteken.")
            val first = if (access.wasLost) 2 else 1
            Step(first, "Sleep het icoon uit het kleine venster naar de lijst." + if (access.wasLost) "" else " Staat ${AppInfo.name} er al, sla dit dan over.")
            Step(first + 1, "Zet de schakelaar achter ${AppInfo.name} aan. macOS vraagt om je wachtwoord of vingerafdruk.")
            Step(first + 2, "Klaar. ${AppInfo.name} merkt het zelf en opent zo nodig opnieuw.")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PrimaryButton("Open de juiste pagina") { access.startHelping(); actions.openDiskAccess() }
            LinkText("Nu niet") { access.skip() }
        }
        if (access.isHelping) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Staat de schakelaar aan en gebeurt er niets?", color = Palette.muted)
            LinkText("Open ${AppInfo.name} opnieuw") { actions.restart() }
        }
        Text("Ook met toegang ruimt ${AppInfo.name} niets op zonder jouw akkoord en gaat er niets naar internet. Sla je dit over, dan werkt alles nog, maar vraagt macOS het per map. Je kunt het later regelen in Instellingen.", Modifier.widthIn(max = 700.dp), color = Palette.muted)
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
    Row(Modifier.fillMaxSize().background(Palette.surface).padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (app != null) AppIcon(app)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Strong(if (app != null) "Sleep dit icoon in de lijst" else "Zet ${AppInfo.name} aan in de lijst", size = 16)
            Text("Zet daarna de schakelaar achter ${AppInfo.name} aan.", color = Palette.muted)
            if (app != null) LinkText("Lukt slepen niet? Toon in Finder", onClick = onShowInFinder)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AppIcon(app: File) {
    val icon = remember { AppInfo.icon.toComposeImageBitmap() }
    Image(
        icon, "${AppInfo.name}, sleep dit in de lijst",
        Modifier.size(84.dp).dragAndDropSource(drawDragDecoration = { drawImage(icon, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt())) }) { start: Offset ->
            DragAndDropTransferData(DragAndDropTransferable(FileTransfer(app)), listOf(DragAndDropTransferAction.Copy, DragAndDropTransferAction.Link), dragDecorationOffset = start)
        },
    )
}

private class FileTransfer(private val file: File) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
    override fun getTransferData(flavor: DataFlavor): Any = if (isDataFlavorSupported(flavor)) listOf(file) else throw UnsupportedFlavorException(flavor)
}
