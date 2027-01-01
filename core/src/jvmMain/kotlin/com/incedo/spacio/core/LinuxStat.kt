package com.incedo.spacio.core

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Leest kenmerken met statx. Dat geeft op elke processor dezelfde indeling, ook met de toegewezen ruimte die java.nio
 * niet kent.
 */
internal object LinuxStat {
    private interface LibC : Library {
        fun statx(folder: Int, path: String, flags: Int, mask: Int, buffer: Pointer): Int
    }

    private val libC: LibC? = if (Os.current == Os.Linux) {
        runCatching {
            Native.load("c", LibC::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")).also {
                // Oude systemen kennen de functie niet, en dat blijkt pas bij de eerste aanroep.
                it.statx(CURRENT_FOLDER, "/", FLAGS, BASIC, Memory(STATX_BYTES))
            }
        }.getOrNull()
    } else {
        null
    }

    val available: Boolean get() = libC != null

    private val buffers = ThreadLocal.withInitial { Memory(STATX_BYTES) }

    /** Null als het onderdeel er niet (meer) is. Volgt geen koppelingen. */
    fun item(path: String, name: String): Item? {
        val stat = buffers.get()
        if (libC!!.statx(CURRENT_FOLDER, path, FLAGS, BASIC, stat) != 0) return null
        val type = when (stat.getShort(28).toInt() and 0xF000) {
            0x8000 -> Item.Type.File
            0x4000 -> Item.Type.Folder
            0xA000 -> Item.Type.Link
            else -> Item.Type.Other
        }
        return Item(
            name = name, type = type, device = device(stat.getInt(136), stat.getInt(140)), inode = stat.getLong(32),
            links = stat.getInt(16), size = stat.getLong(40), allocated = stat.getLong(48) * 512,
            modifiedMillis = stat.getLong(112) * 1000 + stat.getInt(120) / 1_000_000,
            cloudOnly = false,
        )
    }

    fun read(folder: String): List<Item> = try {
        Files.newDirectoryStream(Path.of(folder)).use { stream ->
            stream.mapNotNull { item(it.toString(), it.fileName.toString()) }
        }
    } catch (failure: DirectoryIteratorException) {
        // De lezer verwacht de fout van het bestandssysteem zelf, niet de verpakking van Java.
        throw failure.cause ?: IOException(folder, failure)
    }

    /** Hetzelfde getal als unix:dev in java.nio, want daar vergelijkt de app het mee. */
    private fun device(major: Int, minor: Int): Int =
        (major and 0xfff shl 8) or (minor and 0xff) or (minor and 0xff.inv() shl 12)

    private const val STATX_BYTES = 256L
    private const val CURRENT_FOLDER = -100

    // AT_SYMLINK_NOFOLLOW en AT_NO_AUTOMOUNT: kijken mag geen netwerkschijf laten koppelen.
    private const val FLAGS = 0x100 or 0x800
    private const val BASIC = 0x7ff
}
