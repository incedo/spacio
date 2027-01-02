package com.incedo.spacio.core

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.FileTime

/** Eén onderdeel van een map, met alles wat een scan nodig heeft. */
internal class Item(
    val name: String,
    val type: Type,
    val device: Int,
    val inode: Long,
    val links: Int,
    val size: Long,
    val allocated: Long,
    val modifiedMillis: Long,
    val cloudOnly: Boolean,
) {
    enum class Type { File, Folder, Link, Other }
}

/**
 * Leest een map met getattrlistbulk. macOS geeft daarmee honderden bestanden met alle kenmerken in één aanroep,
 * waar java.nio en lstat per bestand een eigen aanroep nodig hebben.
 */
internal object FolderReader {
    private interface LibC : Library {
        fun open(path: String, flags: Int): Int
        fun close(descriptor: Int): Int
        fun getattrlistbulk(descriptor: Int, attributes: Pointer, buffer: Pointer, size: Long, options: Long): Int
    }

    private val libC: LibC? =
        if (Os.current == Os.Mac) {
            Native.load(
                "c",
                LibC::class.java,
                mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"),
            )
        } else {
            null
        }

    private val wanted = Memory(24).apply {
        clear()
        setShort(0, 5)
        setInt(4, RETURNED or NAME or DEVICE or TYPE or MODIFIED or FLAGS or FILE_ID or ERROR)
        setInt(16, LINK_COUNT or ALLOCATED or DATA_LENGTH)
    }
    private val buffers = ThreadLocal.withInitial { Memory(BUFFER_BYTES) }

    /** Gooit een [IOException] als de map niet leesbaar is. Volgt geen symbolische links. */
    fun read(folder: String): List<Item> {
        val c = libC ?: return when {
            Os.current == Os.Windows -> WindowsStat.read(folder)
            LinuxStat.available -> LinuxStat.read(folder)
            else -> readSlowly(folder)
        }
        val descriptor = c.open(folder, OPEN_FLAGS)
        if (descriptor < 0) throw IOException(folder)
        try {
            val buffer = buffers.get()
            val items = ArrayList<Item>()
            while (true) {
                val count = c.getattrlistbulk(descriptor, wanted, buffer, BUFFER_BYTES, 0)
                if (count == 0) return items
                if (count < 0) return if (items.isEmpty()) readSlowly(folder) else throw IOException(folder)
                var offset = 0L
                repeat(count) {
                    parse(buffer, offset)?.let(items::add)
                    offset += buffer.getInt(offset)
                }
            }
        } finally {
            c.close(descriptor)
        }
    }

    /** Het nummer van de schijf waar [folder] op staat, zoals het ook in [Item.device] komt. */
    fun device(folder: String): Int? = when (Os.current) {
        Os.Windows -> WindowsStat.item(folder)?.device
        else -> runCatching { (Files.getAttribute(Path.of(folder), "unix:dev") as Number).toInt() }.getOrNull()
    }

    private fun parse(buffer: Memory, start: Long): Item? {
        val common = buffer.getInt(start + 4)
        val file = buffer.getInt(start + 16)
        var at = start + 24
        fun int(present: Boolean): Int = if (present) buffer.getInt(at).also { at += 4 } else 0
        fun long(present: Boolean): Long = if (present) buffer.getLong(at).also { at += 8 } else 0

        if (int(common and ERROR != 0) != 0 || common and NAME == 0) return null
        val name = buffer.getString(at + buffer.getInt(at), "UTF-8")
        at += 8
        val device = int(common and DEVICE != 0)
        val type = int(common and TYPE != 0)
        val seconds = long(common and MODIFIED != 0)
        val nanos = long(common and MODIFIED != 0)
        val flags = int(common and FLAGS != 0)
        val inode = long(common and FILE_ID != 0)
        val links = int(file and LINK_COUNT != 0)
        val allocated = long(file and ALLOCATED != 0)
        val size = long(file and DATA_LENGTH != 0)
        val kind = when (type) {
            1 -> Item.Type.File
            2 -> Item.Type.Folder
            5 -> Item.Type.Link
            else -> Item.Type.Other
        }
        return Item(
            name, kind, device, inode, links, size, allocated, seconds * 1000 + nanos / 1_000_000,
            flags and SF_DATALESS != 0,
        )
    }

    /** Voor bestandssystemen zonder getattrlistbulk. */
    private fun readSlowly(folder: String): List<Item> = Files.newDirectoryStream(Path.of(folder)).use { stream ->
        stream.mapNotNull { path ->
            try {
                val values = Files.readAttributes(
                    path,
                    "unix:size,lastModifiedTime,ino,dev,nlink,isRegularFile,isDirectory,isSymbolicLink",
                    LinkOption.NOFOLLOW_LINKS,
                )
                val size = values["size"] as Long
                val stat = MacStat.read(path, size)
                val type = when {
                    values["isRegularFile"] == true -> Item.Type.File
                    values["isDirectory"] == true -> Item.Type.Folder
                    values["isSymbolicLink"] == true -> Item.Type.Link
                    else -> Item.Type.Other
                }
                Item(
                    path.fileName.toString(), type, (values["dev"] as Number).toInt(),
                    (values["ino"] as Number).toLong(), (values["nlink"] as Number).toInt(),
                    size, stat.allocated, (values["lastModifiedTime"] as FileTime).toMillis(), stat.cloudOnly,
                )
            } catch (_: IOException) {
                null
            }
        }
    }

    private const val BUFFER_BYTES = 256L * 1024

    // O_DIRECTORY, O_NOFOLLOW en O_CLOEXEC
    private const val OPEN_FLAGS = 0x100000 or 0x100 or 0x1000000
    private const val RETURNED = 1 shl 31
    private const val NAME = 0x1
    private const val DEVICE = 0x2
    private const val TYPE = 0x8
    private const val MODIFIED = 0x400
    private const val FLAGS = 0x40000
    private const val FILE_ID = 0x02000000
    private const val ERROR = 0x20000000
    private const val LINK_COUNT = 0x1
    private const val ALLOCATED = 0x4
    private const val DATA_LENGTH = 0x200
    private const val SF_DATALESS = 0x40000000
}
