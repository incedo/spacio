package com.incedo.spacio.core

import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import java.io.IOException

/** Leest kenmerken rechtstreeks uit Windows: toegewezen ruimte, harde koppelingen en of iets alleen in de cloud staat. */
internal object WindowsStat {
    private val buffers = ThreadLocal.withInitial { Memory(BUFFER_BYTES) }
    private val details = ThreadLocal.withInitial { Memory(DETAIL_BYTES) }

    /** Gooit een [IOException] als de map niet leesbaar is. Volgt geen koppelingen. */
    fun read(folder: String): List<Item> = WindowsApi.open(folder, WindowsApi.LIST_FOLDER) { handle ->
        val device = detail(handle)?.getInt(VOLUME) ?: throw IOException(folder)
        val buffer = buffers.get()
        val items = ArrayList<Item>()
        val prefix = folder.trimEnd('/') + "/"
        // Meldt geen fout als er niets meer is, alleen false. Een lege map geeft altijd nog . en .. terug.
        while (WindowsApi.kernel.GetFileInformationByHandleEx(handle, FOLDER_ENTRIES, buffer, BUFFER_BYTES.toInt())) {
            var at = 0L
            while (true) {
                entry(buffer, at, prefix, device)?.let(items::add)
                val next = buffer.getInt(at)
                if (next == 0) break
                at += next
            }
        }
        if (com.sun.jna.Native.getLastError() != NO_MORE_FILES) throw IOException(folder)
        items
    } ?: throw IOException(folder)

    private fun entry(buffer: Memory, at: Long, prefix: String, device: Int): Item? {
        val name = String(buffer.getCharArray(at + 104, buffer.getInt(at + 60) / 2))
        if (name == "." || name == "..") return null
        val flags = buffer.getInt(at + 56)
        // Bij een koppeling staat op deze plek welke soort het is.
        val type = typeOf(flags, buffer.getInt(at + 64))
        val cloudOnly = isCloudOnly(flags)
        val path = prefix + name
        return Item(
            name = name, type = type, device = device, inode = buffer.getLong(at + 96),
            links = if (type == Item.Type.File && !cloudOnly) links(path) else 1,
            size = buffer.getLong(at + 40), allocated = allocated(path, flags, type, buffer.getLong(at + 48)) ?: 0,
            modifiedMillis = millis(buffer.getLong(at + 24)), cloudOnly = cloudOnly,
        )
    }

    /** Eén onderdeel, of null als het er niet is of niet te bekijken valt. */
    fun item(path: String): Item? = WindowsApi.open(path) { handle ->
        val detail = detail(handle) ?: return@open null
        val flags = detail.getInt(0)
        val type = typeOf(flags, if (flags and REPARSE != 0) tag(handle) else 0)
        val size = (detail.getInt(32).toLong() shl 32) or (detail.getInt(36).toLong() and LOW)
        Item(
            name = path.substringAfterLast('/'), type = type, device = detail.getInt(VOLUME),
            inode = (detail.getInt(44).toLong() shl 32) or (detail.getInt(48).toLong() and LOW),
            links = detail.getInt(40), size = size, allocated = allocated(path, flags, type, reserved(handle)) ?: size,
            modifiedMillis = millis((detail.getInt(24).toLong() shl 32) or (detail.getInt(20).toLong() and LOW)),
            cloudOnly = isCloudOnly(flags),
        )
    }

    private fun links(path: String): Int = WindowsApi.open(path) { detail(it)?.getInt(40) } ?: 1

    private fun detail(handle: Pointer): Memory? =
        details.get().takeIf { WindowsApi.kernel.GetFileInformationByHandle(handle, it) }

    /** De ruimte die een gewoon bestand op de schijf inneemt. */
    private fun reserved(handle: Pointer): Long? {
        val answer = Memory(24)
        return if (WindowsApi.kernel.GetFileInformationByHandleEx(handle, SIZES, answer, 24)) answer.getLong(0) else null
    }

    private fun tag(handle: Pointer): Int {
        val answer = Memory(8)
        return if (WindowsApi.kernel.GetFileInformationByHandleEx(handle, TAG, answer, 8)) answer.getInt(4) else LINK_TAG
    }

    /** Bij een samengedrukt of deels leeg bestand weet alleen Windows hoeveel schijfruimte het echt kost. */
    private fun allocated(path: String, flags: Int, type: Item.Type, known: Long?): Long? {
        if (type != Item.Type.File) return 0
        if (known != null && flags and (COMPRESSED or SPARSE or REPARSE) == 0) return known
        val high = IntByReference()
        val low = WindowsApi.kernel.GetCompressedFileSizeW(WString(WindowsApi.extended(path)), high)
        return if (low == -1 && com.sun.jna.Native.getLastError() != 0) {
            known
        } else {
            (high.value.toLong() shl 32) or (low.toLong() and LOW)
        }
    }

    /**
     * Een junction of symbolische link wijst naar iets anders. Mappen van OneDrive en samengedrukte bestanden gebruiken
     * hetzelfde mechanisme, maar zijn gewoon zichzelf.
     */
    internal fun typeOf(flags: Int, tag: Int): Item.Type = when {
        flags and REPARSE != 0 && tag and LINK_TAG != 0 -> Item.Type.Link
        flags and REPARSE != 0 && tag == APP_LINK -> Item.Type.Other
        flags and FOLDER != 0 -> Item.Type.Folder
        else -> Item.Type.File
    }

    internal fun isCloudOnly(flags: Int): Boolean = flags and (OFFLINE or RECALL_ON_OPEN or RECALL_ON_READ) != 0

    /** Windows telt in stappen van 100 nanoseconden vanaf 1601. */
    internal fun millis(windows: Long): Long = Math.floorDiv(windows - EPOCH, 10_000L)

    private const val BUFFER_BYTES = 64L * 1024
    private const val DETAIL_BYTES = 52L
    private const val VOLUME = 28L
    private const val LOW = 0xffffffffL
    private const val EPOCH = 116_444_736_000_000_000L

    // FileStandardInfo, FileIdBothDirectoryInfo en FileAttributeTagInfo
    private const val SIZES = 1
    private const val FOLDER_ENTRIES = 10
    private const val TAG = 9
    private const val NO_MORE_FILES = 18

    private const val FOLDER = 0x10
    private const val SPARSE = 0x200
    private const val REPARSE = 0x400
    private const val COMPRESSED = 0x800
    private const val OFFLINE = 0x1000
    private const val RECALL_ON_OPEN = 0x40000
    private const val RECALL_ON_READ = 0x400000
    private const val LINK_TAG = 0x20000000
    private const val APP_LINK = 0x8000001B.toInt()
}
