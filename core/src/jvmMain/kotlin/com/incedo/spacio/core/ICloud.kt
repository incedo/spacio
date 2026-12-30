package com.incedo.spacio.core

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.UserDefinedFileAttributeView
import kotlin.io.path.Path

/**
 * Staat een bestand alleen in iCloud, dan zou lezen het eerst downloaden. Op een volle schijf is dat precies wat je
 * niet wilt.
 */
class CloudOnlyException(name: String) :
    java.io.IOException(name),
    Explained {
    override val explanation = msg("only_in_cloud", name)
}

internal object ICloud {
    /**
     * Mappen als Documenten en Bureaublad die met iCloud gelijk lopen. Wat je daar weghaalt, verdwijnt ook op andere
     * apparaten.
     * Eén aanwijzing is genoeg, want ten onrechte beschermen kan geen kwaad.
     */
    fun syncedFolders(home: String): Set<String> = mapOf(
        "Desktop" to "FXICloudDriveDesktop",
        "Documents" to "FXICloudDriveDocuments",
    ).filter { (name, setting) ->
        Files.exists(Path(home, "Library/Mobile Documents/com~apple~CloudDocs", name), LinkOption.NOFOLLOW_LINKS) ||
            hasMark(Path(home, name)) || finderSetting(home, setting)
    }.keys.mapTo(HashSet()) { "$home/$it" }

    private fun hasMark(folder: java.nio.file.Path): Boolean = runCatching {
        Files.getFileAttributeView(folder, UserDefinedFileAttributeView::class.java).list().any {
            it ==
                "com.apple.icloud.desktop" ||
                it == "com.apple.file-provider-domain-id"
        }
    }.getOrDefault(false)

    private fun finderSetting(home: String, name: String): Boolean {
        val file = Path(home, "Library/Preferences/com.apple.finder.plist")
        if (!Files.isReadable(file)) return false
        return runCatching {
            val process =
                ProcessBuilder("/usr/bin/defaults", "read", file.toString().removeSuffix(".plist"), name).redirectError(
                    ProcessBuilder.Redirect.DISCARD,
                ).start()
            process.inputStream.bufferedReader().readText().trim() == "1"
        }.getOrDefault(false)
    }
}
