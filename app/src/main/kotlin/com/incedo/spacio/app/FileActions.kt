package com.incedo.spacio.app

import com.incedo.spacio.core.Os
import java.io.IOException

/** Wat de schermen aan macOS vragen. Tests vervangen dit door een nagemaakte versie. */
interface FileActions {
    fun chooseFolder(title: String): String?
    fun preview(path: String)
    fun reveal(path: String)
    fun copy(text: String)
    fun openTrash()
    fun openDiskAccess()
    fun openTerminal()

    /**
     * Laat macOS verbinden met een gedeelde map. macOS vraagt zelf om naam en wachtwoord en bewaart die in de
     * Sleutelhanger.
     */
    fun connect(address: String)

    /** Sluit de app netjes af en opent hem weer. */
    fun restart()
}

class MacFileActions(private val onRestart: () -> Unit = {}, private val pickFolder: (String) -> String?) :
    FileActions {
    override fun chooseFolder(title: String): String? = pickFolder(title)

    override fun preview(path: String) = run("/usr/bin/qlmanage", "-p", path)

    override fun reveal(path: String) = run("/usr/bin/open", "-R", path)

    override fun copy(text: String) = java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(
        java.awt.datatransfer.StringSelection(text),
        null,
    )

    override fun openTrash() = run("/usr/bin/open", Os.home + "/.Trash")

    override fun openTerminal() = run("/usr/bin/open", "-a", "Terminal")

    override fun connect(address: String) = run("/usr/bin/open", address)

    override fun restart() = onRestart()

    override fun openDiskAccess() = run(
        "/usr/bin/open",
        "x-apple.systempreferences:com.apple.preference.security?Privacy_AllFiles",
    )

    private fun run(vararg command: String) {
        ProcessBuilder(*command)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    }
}

/** Via xdg-open, zodat het programma opent dat de gebruiker daar zelf voor koos. */
class LinuxFileActions(private val onRestart: () -> Unit = {}, private val pickFolder: (String) -> String?) :
    FileActions {
    override fun chooseFolder(title: String): String? = pickFolder(title)

    override fun preview(path: String) = if (isViewable(path)) run("xdg-open", path) else reveal(path)

    /** Elke bestandsbeheerder die het bestand kan aanwijzen, luistert hiernaar. Anders opent alleen de map. */
    override fun reveal(path: String) {
        val file = java.io.File(path)
        val address = file.toURI().toASCIIString().replace("'", "%27")
        val folder = file.parent ?: path
        val shown = start(
            "gdbus", "call", "--session", "--timeout", "3", "--dest", "org.freedesktop.FileManager1",
            "--object-path", "/org/freedesktop/FileManager1",
            "--method", "org.freedesktop.FileManager1.ShowItems", "['$address']", "",
        ) ?: return run("xdg-open", folder)
        shown.onExit().thenAccept { if (it.exitValue() != 0) run("xdg-open", folder) }
    }

    override fun copy(text: String) = copyText(text)

    override fun openTrash() = run("xdg-open", "trash:///")

    /** Er is geen vaste naam voor het programma, dus het eerste dat er is. */
    override fun openTerminal() {
        listOf("x-terminal-emulator", "gnome-terminal", "konsole", "xfce4-terminal", "xterm").any { start(it) != null }
    }

    override fun connect(address: String) = run("xdg-open", address)

    override fun restart() = onRestart()

    /** Linux heeft geen schakelaar voor schijftoegang. */
    override fun openDiskAccess() = Unit

    private fun run(vararg command: String) {
        start(*command)
    }

    private fun start(vararg command: String): Process? = try {
        ProcessBuilder(*command)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    } catch (_: IOException) {
        null
    }
}

private fun copyText(text: String) = java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(
    java.awt.datatransfer.StringSelection(text),
    null,
)

/** Via Verkenner, zodat het programma opent dat de gebruiker daar zelf voor koos. */
class WindowsFileActions(private val onRestart: () -> Unit = {}, private val pickFolder: (String) -> String?) :
    FileActions {
    private val windows = System.getenv("SystemRoot") ?: "C:\\Windows"

    override fun chooseFolder(title: String): String? = pickFolder(title)

    override fun preview(path: String) = if (isViewable(path)) explorer(path.replace('/', '\\')) else reveal(path)

    override fun reveal(path: String) = explorer("/select," + path.replace('/', '\\'))

    override fun copy(text: String) = copyText(text)

    override fun openTrash() = explorer("shell:RecycleBinFolder")

    override fun openTerminal() = run("$windows\\System32\\cmd.exe", "/c", "start", "$windows\\System32\\cmd.exe")

    /** Van smb://jan@nas/Mijn%20map naar \\\\nas\\Mijn map. Windows vraagt zelf om naam en wachtwoord. */
    override fun connect(address: String) = explorer(windowsAddress(address))

    override fun restart() = onRestart()

    /** Windows heeft geen schakelaar voor schijftoegang. */
    override fun openDiskAccess() = Unit

    private fun explorer(target: String) = run("$windows\\explorer.exe", target)

    private fun run(vararg command: String) {
        try {
            ProcessBuilder(*command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
        } catch (_: IOException) {
            // Zonder Verkenner valt er niets te tonen.
        }
    }
}

internal fun windowsAddress(address: String): String =
    "\\\\" + address.substringAfter("://").substringAfter('@').replace("%20", " ").replace('/', '\\')

/**
 * Buiten de Mac is er geen voorbeeld dat alleen toont. Een programma of script zou dan starten, dus alleen soorten
 * waarvan zeker is dat ze alleen iets laten zien, gaan open.
 */
internal fun isViewable(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in setOf(
    "jpg", "jpeg", "png", "gif", "bmp", "webp", "tif", "tiff", "heic", "heif", "avif",
    "mp4", "mov", "m4v", "avi", "mkv", "webm", "mpg", "mpeg", "wmv",
    "mp3", "m4a", "wav", "flac", "aac", "ogg", "pdf", "txt",
)

fun fileActions(onRestart: () -> Unit, pickFolder: (String) -> String?): FileActions = when (Os.current) {
    Os.Mac -> MacFileActions(onRestart, pickFolder)
    Os.Linux -> LinuxFileActions(onRestart, pickFolder)
    Os.Windows -> WindowsFileActions(onRestart, pickFolder)
}
