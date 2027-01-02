package com.incedo.spacio.core

import com.sun.jna.FunctionMapper
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit

/** Toegewezen schijfruimte en de cloudvlag staan niet in java.nio, dus die komen rechtstreeks uit lstat. */
internal object MacStat {
    private interface LibC : Library {
        fun lstat(path: String, buffer: Pointer): Int
    }

    /**
     * Op een Intel-Mac heet de functie met dezelfde indeling anders. De gewone naam geeft daar nog de indeling van voor
     * 2007.
     */
    internal fun functionName(architecture: String): String = if (architecture ==
        "aarch64"
    ) {
        "lstat"
    } else {
        "lstat\$INODE64"
    }

    class Info(val allocated: Long, val cloudOnly: Boolean)

    private val libC: LibC? =
        if (Os.current == Os.Mac) {
            val names = FunctionMapper { _, _ -> functionName(System.getProperty("os.arch")) }
            Native.load(
                "c",
                LibC::class.java,
                mapOf(Library.OPTION_STRING_ENCODING to "UTF-8", Library.OPTION_FUNCTION_MAPPER to names),
            )
        } else {
            null
        }
    private val buffer = ThreadLocal.withInitial { Memory(STAT_BYTES) }

    fun read(path: Path, size: Long): Info {
        if (Os.current == Os.Windows) {
            val item = WindowsStat.item(path.slashed()) ?: throw IOException("Geen kenmerken van $path")
            return Info(item.allocated, item.cloudOnly)
        }
        if (libC == null) {
            val item = if (LinuxStat.available) LinuxStat.item(path.toString(), "") else null
            return Info(item?.allocated ?: size, cloudOnly = false)
        }
        val stat = buffer.get()
        // Niet te zien of het bestand op de Mac staat? Dan stopt het hier, want lezen kan een download starten.
        if (libC.lstat(path.toString(), stat) != 0) throw IOException("Geen kenmerken van $path")
        return Info(stat.getLong(BLOCKS_OFFSET) * 512, stat.getInt(FLAGS_OFFSET) and SF_DATALESS != 0)
    }

    private const val STAT_BYTES = 144L
    private const val BLOCKS_OFFSET = 104L
    private const val FLAGS_OFFSET = 116L
    private const val SF_DATALESS = 0x40000000
}

/** Kenmerken waaraan te zien is of een bestand op dit pad nog hetzelfde bestand is. */
data class Fingerprint(val size: Long, val modifiedNanos: Long, val fileId: String) {
    fun matches(file: FileEntry): Boolean = size == file.size && modifiedNanos / 1_000_000 == file.modifiedMillis

    companion object {
        private val wanted = if (Os.current == Os.Windows) "size,lastModifiedTime" else "unix:size,lastModifiedTime,ino"

        /** Null als er geen gewoon bestand op dit pad staat. Volgt geen symbolische links. */
        fun of(path: Path): Fingerprint? {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null
            val values = Files.readAttributes(path, wanted, LinkOption.NOFOLLOW_LINKS)
            return Fingerprint(
                values["size"] as Long,
                (values["lastModifiedTime"] as FileTime).to(TimeUnit.NANOSECONDS),
                // Zonder schijfnummer, want dat kan na een herstart veranderen.
                (if (Os.current == Os.Windows) WindowsStat.item(path.slashed())?.inode else values["ino"]).toString(),
            )
        }
    }
}
