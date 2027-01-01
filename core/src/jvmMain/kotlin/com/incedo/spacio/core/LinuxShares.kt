package com.incedo.spacio.core

import java.nio.file.Files
import kotlin.io.path.Path

/** De gedeelde mappen die Linux nu verbonden heeft, via het systeem zelf of via de bestandsbeheerder. */
internal object LinuxShares {
    /** Null als het systeem geen antwoord geeft. */
    fun read(): List<NasShare>? = runCatching {
        Files.readAllLines(Path("/proc/self/mounts")).flatMap { listOfNotNull(parse(it)) + desktopShares(it) }
    }.getOrNull()

    /** Een regel uit /proc/self/mounts, zoals //nas/Mijn\040map /mnt/nas cifs rw,username=jan 0 0. */
    fun parse(text: String): NasShare? {
        val parts = text.split(' ')
        if (parts.size < 4) return null
        val (source, path) = parts.map(::octal)
        val (server, share, scheme) = when (parts[2]) {
            "cifs", "smb3", "smbfs" -> source.replace('\\', '/').removePrefix("//").let {
                Triple(it.substringBefore('/'), it.substringAfter('/', "").trim('/'), "smb")
            }

            "nfs", "nfs4" -> Triple(source.substringBefore(":/"), source.substringAfter(":/", ""), "nfs")

            else -> return null
        }
        if (server.isEmpty() || share.isEmpty()) return null
        val user =
            parts[3].split(',').find { it.startsWith("username=") && scheme == "smb" }?.substringAfter('=').orEmpty()
        val name = if (user.isEmpty()) "" else "$user@"
        return NasShare(server, share, path, "$scheme://$name$server/${share.replace(" ", "%20")}")
    }

    /** Wat iemand in de bestandsbeheerder opent, koppelt het bureaublad als mappen onder één eigen koppeling. */
    private fun desktopShares(text: String): List<NasShare> {
        val parts = text.split(' ')
        if (parts.size < 3 || parts[2] != "fuse.gvfsd-fuse") return emptyList()
        // Dit vraagt alleen welke mappen er zijn en raakt de NAS niet aan.
        return Path(octal(parts[1])).toFile().listFiles().orEmpty().mapNotNull { parseDesktop(it.path) }
    }

    /** Een map zoals /run/user/1000/gvfs/smb-share:server=nas,share=foto's,user=jan. */
    fun parseDesktop(path: String): NasShare? {
        val (kind, rest) = path.substringAfterLast('/').split(':', limit = 2).takeIf { it.size == 2 } ?: return null
        if (kind != "smb-share") return null
        val values = rest.split(',').associate {
            it.substringBefore('=') to NasShares.decode(it.substringAfter('=', ""))
        }
        val server = values["server"].orEmpty()
        val share = values["share"].orEmpty()
        if (server.isEmpty() || share.isEmpty()) return null
        val name = values["user"]?.let { "$it@" }.orEmpty()
        return NasShare(server, share, path, "smb://$name$server/${share.replace(" ", "%20")}")
    }

    private fun octal(text: String) = Regex("""\\([0-7]{3})""").replace(text) {
        it.groupValues[1].toInt(8).toChar().toString()
    }
}
