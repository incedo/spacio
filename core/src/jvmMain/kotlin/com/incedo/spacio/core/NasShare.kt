package com.incedo.spacio.core

import java.io.IOException
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.UserDefinedFileAttributeView
import java.util.concurrent.TimeUnit
import kotlin.io.path.Path

/** Een gedeelde map op het netwerk die macOS nu verbonden heeft. */
data class NasShare(val server: String, val share: String, val path: String, val address: String)

object NasShares {
    /** De eigen map op een gedeelde map. Tot en met versie 1.9 had die een Nederlandse naam, en die blijft dan in gebruik. */
    fun archiveFolder(share: Path): Path =
        share.resolve("Spacio-archief").takeIf { Files.isDirectory(it) } ?: share.resolve(
            "Spacio archive",
        )

    /** Vraagt alleen aan macOS wat er verbonden is en raakt de NAS zelf niet aan, dus dit blijft nooit hangen op een weggevallen NAS. */
    fun connected(): List<NasShare> = try {
        val process = ProcessBuilder("/sbin/mount").redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor(5, TimeUnit.SECONDS)
        text.lines().mapNotNull(::parse)
    } catch (_: IOException) {
        emptyList()
    }

    private val line = Regex("""^//(?:([^@/]*)@)?([^/]+)/(.+?) on (/.+) \((smbfs|afpfs)\b.*\)$""")

    internal fun parse(text: String): NasShare? {
        val (user, server, share, path, type) = line.find(text)?.destructured ?: return null
        // Een wachtwoord hoort hier nooit te staan. Staat het er toch, dan neemt de app het niet over.
        val name = user.substringBefore(':')
        val scheme = if (type == "afpfs") "afp" else "smb"
        return NasShare(
            decode(server),
            decode(share),
            path,
            "$scheme://${if (name.isEmpty()) "" else "$name@"}$server/$share",
        )
    }

    private fun decode(text: String) =
        runCatching { URLDecoder.decode(text.replace("+", "%2B"), Charsets.UTF_8) }.getOrDefault(
            text,
        )

    /** Maakt van wat iemand intikt een adres dat Finder kan openen, of null als het geen servernaam is. */
    fun address(input: String): String? {
        val text = input.trim().replace('\\', '/').removePrefix("smb:").trim('/')
        return if (Regex("""(?:[A-Za-z0-9._-]+@)?[A-Za-z0-9][A-Za-z0-9._-]*(/[\p{L}0-9 ._-]+)*""").matches(text)) {
            "smb://" +
                text.replace(
                    " ",
                    "%20",
                )
        } else {
            null
        }
    }

    /** Waarom [folder] niet geschikt is voor het archief of de back-up, of null als er niets op tegen is. */
    fun syncProblem(folder: Path, home: String, shares: List<NasShare> = connected()): Message? {
        val path = folder.toString()
        if (SyncFolders.read(home).touching(path) != null) {
            return msg("sync.not_a_copy")
        }
        val share = shares.filter { isWithin(path, it.path) }.maxByOrNull { it.path.length } ?: return null
        val remote = "/" + share.share.trim('/') + path.removePrefix(share.path)
        // Hoofdletters maken voor een gedeelde map niet uit.
        if (Qsync.remoteFolders(home).any {
                isWithin(remote.lowercase(), it.lowercase()) || isWithin(
                    it.lowercase(),
                    remote.lowercase(),
                )
            }
        ) {
            return msg("sync.qsync_target")
        }
        return null
    }
}

object LastUse {
    private const val OPENED = "com.apple.lastuseddate#PS"

    /** De laatste keer dat het bestand geopend, gewijzigd of op deze schijf gezet werd. Leest de inhoud niet. */
    fun of(path: String): Long = runCatching {
        val file = Path(path)
        val times = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes::class.java)
        val opened = runCatching {
            val view = Files.getFileAttributeView(file, UserDefinedFileAttributeView::class.java)
            if (OPENED !in view.list()) return@runCatching 0L
            val buffer = ByteBuffer.allocate(view.size(OPENED)).order(ByteOrder.LITTLE_ENDIAN)
            view.read(OPENED, buffer)
            buffer.flip().getLong() * 1000
        }.getOrDefault(0L)
        maxOf(times.lastModifiedTime().toMillis(), times.creationTime().toMillis(), opened)
    }.getOrDefault(Long.MAX_VALUE / 2) // Niet te lezen betekent: niet voorstellen.
}
