package com.incedo.spacio.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.Path

/** Leest mappen in de thuismap en telt wat er vrijkomt als ze weggaan. */
internal class FolderMeter(home: String, private val dispatcher: CoroutineDispatcher) {
    /** Vervangbaar in tests, want bestanden die alleen in iCloud staan zijn niet na te maken. */
    var reader: (String) -> List<Item> = FolderReader::read

    /** Schijven die ergens in de thuismap gekoppeld zijn, zoals een NAS of de map van OrbStack, horen er niet bij. */
    private val device = runCatching { (Files.getAttribute(Path(home), "unix:dev") as Number).toInt() }.getOrNull()

    /** De mappen waar de app niet in mocht kijken. */
    val unreadable: MutableSet<String> = ConcurrentHashMap.newKeySet()

    class Size(val bytes: Long, val files: Int, val newestMillis: Long, val inCloud: Boolean, val complete: Boolean)

    /** Telt een harde koppeling alleen mee als alle koppelingen binnen deze map liggen. Anders komt er niets vrij. */
    suspend fun measure(root: String): Size {
        val bytes = AtomicLong()
        val files = AtomicInteger()
        val newest = AtomicLong()
        val inCloud = java.util.concurrent.atomic.AtomicBoolean()
        val complete = java.util.concurrent.atomic.AtomicBoolean(true)
        val shared = ConcurrentHashMap<Long, AtomicInteger>()
        coroutineScope {
            fun walk(folder: String) {
                launch(dispatcher) {
                    ensureActive()
                    for (item in list(folder) { complete.set(false) }) {
                        when (item.type) {
                            Item.Type.Folder -> if (item.cloudOnly) inCloud.set(true) else walk("$folder/${item.name}")

                            Item.Type.File -> {
                                files.incrementAndGet()
                                if (item.cloudOnly) inCloud.set(true)
                                newest.accumulateAndGet(item.modifiedMillis, ::maxOf)
                                if (item.links <= 1 ||
                                    shared.getOrPut(item.inode) { AtomicInteger() }.incrementAndGet() == item.links
                                ) {
                                    bytes.addAndGet(item.allocated)
                                }
                            }

                            else -> Unit
                        }
                    }
                }
            }
            walk(root)
        }
        return Size(bytes.get(), files.get(), newest.get(), inCloud.get(), complete.get())
    }

    fun list(folder: String, onDenied: () -> Unit = {}): List<Item> = try {
        reader(folder).filter { it.type != Item.Type.Folder || device == null || it.device == device }
    } catch (_: IOException) {
        if (Files.isDirectory(Path(folder), LinkOption.NOFOLLOW_LINKS)) {
            unreadable += folder
            onDenied()
        }
        emptyList()
    }
}
