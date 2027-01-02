package com.incedo.spacio.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.toPainter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import com.incedo.spacio.app.ui.AccessHelper
import com.incedo.spacio.app.ui.AppScreen
import com.incedo.spacio.core.Cleaner
import com.incedo.spacio.core.DiskAccess
import com.incedo.spacio.core.LastScan
import com.incedo.spacio.core.Os
import com.incedo.spacio.core.Scanner
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.slashed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Path
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import kotlin.io.path.Path

fun main() {
    // De map heet naar het project en niet naar de app, zodat een andere app-naam geen gegevens kwijtmaakt.
    val data = System.getenv("SPACIO_DATA_DIR")?.let(::Path)
        ?: Os.dataFolder(Os.home)
    // Met SPACIO_HOME kijkt de app in een nagebootste thuismap, zodat testen eigen bestanden nooit raakt.
    val home = System.getenv("SPACIO_HOME")?.let(::Path) ?: Path(Os.home)
    // De toegang hoort bij de app zelf, dus die controle gaat ook bij testen over de echte thuismap. Er wordt niets
    // gelezen.
    val userHome = Path(Os.home)
    val store = openStore(data.resolve("index.sqlite")) ?: return
    Language.load(store)
    application {
        val model = remember {
            AppModel(
                store,
                CoroutineScope(SupervisorJob() + Dispatchers.Main),
                scanner = Scanner(home.slashed(), Scanner.SMALL_FILE_BYTES),
                cleaner = Cleaner(store, home),
                homeFolder = home.slashed(),
                lastScan = LastScan(data.resolve("last-scan.bin")),
                access = AccessModel(
                    store,
                    { DiskAccess.granted(userHome) },
                    { DiskAccess.grantedAfterRestart(userHome) },
                ),
            )
        }
        var open by remember { mutableStateOf(true) }
        DisposableEffect(Unit) {
            // Een klik op het icoon in het Dock opent een gesloten venster weer.
            val desktop = java.awt.Desktop.getDesktop()
            val reopen = java.awt.desktop.AppReopenedListener { open = true }
            // Windows en Linux kennen deze twee niet. Daar sluit de app via het venster of het icoon in de balk.
            val reopens = desktop.isSupported(java.awt.Desktop.Action.APP_EVENT_REOPENED)
            if (reopens) desktop.addAppEventListener(reopen)
            // Stoppen midden in een kopie of verplaatsing wacht tot dat ene onderdeel netjes is afgerond.
            if (desktop.isSupported(java.awt.Desktop.Action.APP_QUIT_HANDLER)) {
                desktop.setQuitHandler { _, response -> model.stop { response.performQuit() } }
            }
            onDispose { if (reopens) desktop.removeAppEventListener(reopen) }
        }
        LaunchedEffect(Unit) {
            while (true) {
                model.refreshSpace()
                delay(5 * 60_000)
            }
        }
        fun restart() = model.stop {
            AppInfo.bundle?.let(::openAfterExit)
            exitApplication()
        }
        LaunchedEffect(model.access.isAsking) {
            while (model.access.isAsking) {
                if (model.access.refresh()) restart()
                delay(1_500)
            }
        }
        val mainWindow = rememberWindowState(size = DpSize(1280.dp, 820.dp))
        // Vlak onder de knop, want op een groot scherm valt een venster in de hoek niet op.
        val helperPosition = mainWindow.position.takeIf { it.isSpecified }?.let {
            WindowPosition(it.x + 264.dp, it.y + 400.dp)
        } ?: WindowPosition(Alignment.Center)
        if (model.access.isHelping) AccessWindow(model.access, helperPosition)
        // In de menubalk blijft de app ook na het sluiten van het venster draaien.
        val inMenuBar = model.settings.watchSpace && isTraySupported
        if (inMenuBar) MenuBar(model.space) { open = true }
        if (open) {
            Window(
                onCloseRequest = { if (inMenuBar) open = false else model.stop(::exitApplication) },
                title = AppInfo.name,
                // Op de Mac komt het icoon uit de app zelf.
                icon = remember { if (Os.current == Os.Mac) null else AppInfo.icon.toPainter() },
                state = mainWindow,
            ) {
                LaunchedEffect(Unit) { window.toFront() }
                // De zijbalk loopt door tot de bovenrand. De knoppen van macOS staan er gewoon overheen.
                window.rootPane.putClientProperty("apple.awt.fullWindowContent", true)
                window.rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
                window.rootPane.putClientProperty("apple.awt.windowTitleVisible", false)
                window.minimumSize = java.awt.Dimension(1080, 680)
                AppScreen(model, remember { fileActions(::restart) { title -> pickFolder(window, title) } })
            }
        }
    }
    store.close()
}

/** Het kleine venster dat naast Systeeminstellingen blijft staan terwijl de gebruiker toegang geeft. */
@Composable
private fun AccessWindow(access: AccessModel, position: WindowPosition) = Window(
    onCloseRequest = access::stopHelping,
    title = tr("access.window", AppInfo.name),
    alwaysOnTop = true,
    resizable = false,
    state = rememberWindowState(size = DpSize(420.dp, 170.dp), position = position),
) {
    AccessHelper(AppInfo.bundle, isSystemInDarkTheme()) {
        AppInfo.bundle?.let { MacFileActions { null }.reveal(it.path) }
    }
}

/** Zonder register kan de app niets veilig verplaatsen. Dan legt hij uit wat er mis is en stopt. */
private fun openStore(file: Path): Store? = try {
    Store(file)
} catch (failure: Exception) {
    System.err.println("Register niet te openen: $failure")
    JOptionPane.showMessageDialog(null, tr("store.failed", AppInfo.name), AppInfo.name, JOptionPane.WARNING_MESSAGE)
    null
}

/** Opent de app zodra dit proces weg is. Via open, zodat macOS hem als een gewone start ziet. */
private fun openAfterExit(app: File) {
    ProcessBuilder(
        "/bin/sh",
        "-c",
        "while kill -0 \$1 2>/dev/null; do sleep 0.2; done; exec /usr/bin/open \"\$2\"",
        "sh",
        ProcessHandle.current().pid().toString(),
        app.path,
    )
        .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
}

/** De gewone kiezer van het systeem, ingesteld op mappen. */
private fun pickFolder(parent: Frame, title: String): String? {
    // Alleen op de Mac kan dat venster mappen kiezen.
    if (Os.current != Os.Mac) {
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        }
        return if (chooser.showOpenDialog(parent) ==
            JFileChooser.APPROVE_OPTION
        ) {
            chooser.selectedFile.toPath().slashed()
        } else {
            null
        }
    }
    System.setProperty("apple.awt.fileDialogForDirectories", "true")
    try {
        val dialog = FileDialog(parent, title, FileDialog.LOAD)
        dialog.isVisible = true
        return dialog.file?.let { Path(dialog.directory, it).slashed() }
    } finally {
        System.setProperty("apple.awt.fileDialogForDirectories", "false")
    }
}
