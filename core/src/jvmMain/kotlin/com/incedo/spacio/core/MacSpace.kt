package com.incedo.spacio.core

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlin.io.path.Path

/** De ruimte op de schijf zoals Finder die toont, en wat er in de prullenmand ligt. */
object MacSpace {
    /**
     * Finder telt ruimte die macOS zelf kan vrijmaken als vrij. Weet macOS het niet, dan telt alleen wat nu echt vrij
     * is.
     */
    fun of(folder: String): DiskSpace {
        val direct = File(folder).let { DiskSpace(it.totalSpace, it.usableSpace) }
        val shown = runCatching { MacTrash.shownAsFree(folder) }.getOrNull() ?: 0
        return if (shown in direct.free..direct.total) DiskSpace(direct.total, shown, shown - direct.free) else direct
    }

    /** Null als macOS de app niet in de prullenmand laat kijken. */
    fun trashBytes(home: String): Long? {
        val trash = Path(home, ".Trash")
        if (!Files.isDirectory(trash, LinkOption.NOFOLLOW_LINKS)) return 0
        var bytes = 0L
        val folders = ArrayDeque(listOf(trash.toString()))
        while (folders.isNotEmpty()) {
            if (Thread.interrupted()) throw InterruptedException()
            val folder = folders.removeLast()
            val items =
                runCatching { FolderReader.read(folder) }.getOrNull()
                    ?: if (folder == trash.toString()) return null else continue
            for (item in items) {
                if (item.type ==
                    Item.Type.Folder
                ) {
                    folders.add("$folder/${item.name}")
                } else if (item.type ==
                    Item.Type.File
                ) {
                    bytes += item.allocated
                }
            }
        }
        return bytes
    }
}
