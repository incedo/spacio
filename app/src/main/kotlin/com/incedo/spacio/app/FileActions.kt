package com.incedo.spacio.app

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

    override fun openTrash() = run("/usr/bin/open", System.getProperty("user.home") + "/.Trash")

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
