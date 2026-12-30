package com.incedo.spacio.core

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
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

    class Info(val allocated: Long, val cloudOnly: Boolean)

    private val libC: LibC? =
        if (System.getProperty("os.name").startsWith("Mac") && System.getProperty("os.arch") == "aarch64") {
            Native.load("c", LibC::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
        } else {
            null
        }
    private val buffer = ThreadLocal.withInitial { Memory(STAT_BYTES) }

    fun read(path: Path, size: Long): Info {
        val stat = buffer.get()
        if (libC == null || libC.lstat(path.toString(), stat) != 0) return Info(size, cloudOnly = false)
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
        /** Null als er geen gewoon bestand op dit pad staat. Volgt geen symbolische links. */
        fun of(path: Path): Fingerprint? {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null
            val values = Files.readAttributes(path, "unix:size,lastModifiedTime,ino", LinkOption.NOFOLLOW_LINKS)
            return Fingerprint(
                values["size"] as Long,
                (values["lastModifiedTime"] as FileTime).to(TimeUnit.NANOSECONDS),
                // Zonder schijfnummer, want dat kan na een herstart veranderen.
                values["ino"].toString(),
            )
        }
    }
}
