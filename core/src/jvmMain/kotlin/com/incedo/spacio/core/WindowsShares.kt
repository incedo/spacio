package com.incedo.spacio.core

import com.sun.jna.Memory
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference

/** Gedeelde mappen op Windows: als schijfletter, of rechtstreeks als //nas/map. */
internal object WindowsShares {
    /** De verbonden schijfletters. Vraagt alleen aan Windows wat het weet en raakt de NAS niet aan. */
    fun read(): List<NasShare>? = runCatching {
        ('A'..'Z').mapNotNull { letter ->
            if (WindowsApi.kernel.GetDriveTypeW(WString("$letter:\\")) != REMOTE) return@mapNotNull null
            val length = IntByReference(LONGEST)
            val address = Memory(LONGEST * 2L)
            if (WindowsApi.mpr.WNetGetConnectionW(WString("$letter:"), address, length) != 0) return@mapNotNull null
            parse(address.getWideString(0), "$letter:/")
        }
    }.getOrNull()

    /** De gedeelde map waar //nas/map/foto.jpg in staat, of null bij een gewoon pad. */
    fun of(path: String): NasShare? {
        if (!path.startsWith("//")) return null
        val (server, share) = path.removePrefix("//").split('/').takeIf { it.size >= 2 } ?: return null
        return parse(path, "//$server/$share")
    }

    internal fun parse(address: String, path: String): NasShare? {
        val parts = address.replace('\\', '/').removePrefix("//").split('/').filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        return NasShare(parts[0], parts[1], path, "smb://${parts[0]}/${parts[1].replace(" ", "%20")}")
    }

    /** Waaraan te zien is of twee mappen op dezelfde opslag staan: de server, of het nummer van de schijf. */
    fun storageId(path: java.nio.file.Path): String {
        val text = path.toAbsolutePath().slashed()
        (of(text) ?: read().orEmpty().find { isWithin(text, it.path) })?.let { return it.server.lowercase() }
        return "schijf " + java.nio.file.Files.getFileStore(path).getAttribute("volume:vsn")
    }

    private const val REMOTE = 4
    private const val LONGEST = 1024
}
