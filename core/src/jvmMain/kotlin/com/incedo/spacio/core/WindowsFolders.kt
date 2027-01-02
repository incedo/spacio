package com.incedo.spacio.core

import com.sun.jna.ptr.PointerByReference
import kotlin.io.path.Path

/** Waar de vaste mappen van de gebruiker op Windows echt staan, bijvoorbeeld op een tweede schijf of in OneDrive. */
internal object WindowsFolders {
    private val ids = mapOf(
        "DOWNLOAD" to "374DE290-123F-4565-9164-39C4925E467B",
        "DESKTOP" to "B4BFCC3A-DB2C-424C-B029-7FE99A87C641",
        "DOCUMENTS" to "FDD39AD0-238F-46AF-ADB4-6C85480369C7",
        "PICTURES" to "33E28130-4E1E-4676-835A-98395C3BC3BB",
        "MUSIC" to "4BD8D571-6D19-48D3-BE97-422220080E43",
        "VIDEOS" to "18989B1D-99B5-455B-841C-AB7C74E4DDFC",
    )

    fun read(): Map<String, String> = ids.mapNotNull { (name, id) -> folder(id)?.let { name to it } }.toMap()

    private fun folder(id: String): String? {
        val path = PointerByReference()
        val answer = WindowsApi.shell.SHGetKnownFolderPath(WindowsApi.id(id), 0, null, path)
        return try {
            if (answer == 0) Path(path.value.getWideString(0)).slashed() else null
        } finally {
            WindowsApi.ole.CoTaskMemFree(path.value)
        }
    }
}
