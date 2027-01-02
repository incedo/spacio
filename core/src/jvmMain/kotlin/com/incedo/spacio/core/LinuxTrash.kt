package com.incedo.spacio.core

import java.io.IOException
import java.net.URLEncoder
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.io.path.Path

/**
 * De prullenmand zoals freedesktop.org die vastlegt, en dus dezelfde als in Bestanden, Dolphin en andere programma's.
 * In files staat het onderdeel en in info waar het vandaan kwam. Verplaatst alleen binnen dezelfde schijf: kopiëren
 * en daarna weghalen zou halverwege kunnen stoppen.
 */
internal class LinuxTrash(
    private val homeTrash: Path = homeTrash(System.getProperty("user.home"), System.getenv("XDG_DATA_HOME")),
    private val user: () -> Int = { Files.getAttribute(Path(System.getProperty("user.home")), "unix:uid") as Int },
) : Trash {
    override fun move(path: Path): Path? = try {
        place(path)?.let { (trash, top) -> put(path, trash, top) }
    } catch (_: IOException) {
        null
    }

    /** De prullenmand op dezelfde schijf als [path], en de bovenste map van die schijf als het niet de thuismap is. */
    private fun place(path: Path): Pair<Path, Path?>? {
        val disk = device(path)
        createPrivate(homeTrash)
        if (device(homeTrash) == disk) return homeTrash to null
        val top =
            generateSequence(path.parent) { it.parent }.takeWhile { device(it) == disk }.lastOrNull() ?: return null
        val own = top.resolve(".Trash-${user()}")
        // Iemand anders kan hier een koppeling hebben neergezet.
        if (Files.exists(own, LinkOption.NOFOLLOW_LINKS) && !isOwn(own)) return null
        createPrivate(own)
        return own to top
    }

    private fun isOwn(folder: Path): Boolean =
        folder.isPlainDirectory() && Files.getAttribute(folder, "unix:uid", LinkOption.NOFOLLOW_LINKS) == user()

    private fun createPrivate(folder: Path) {
        val private = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
        for (part in listOf("files", "info")) Files.createDirectories(folder.resolve(part), private)
    }

    private fun put(path: Path, trash: Path, top: Path?): Path? {
        val origin = (top?.relativize(path) ?: path.toAbsolutePath()).toString()
        val date = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        val text = "[Trash Info]\nPath=${encode(origin)}\nDeletionDate=$date\n"
        val name = path.fileName.toString()
        for (number in 1..MOST_NAMES) {
            val free = if (number == 1) name else numbered(name, number)
            val info = trash.resolve("info/$free.trashinfo")
            val target = trash.resolve("files/$free")
            // Het bestand in info houdt de naam vast, zodat twee programma's nooit dezelfde kiezen.
            try {
                Files.writeString(info, text, CREATE_NEW, WRITE)
            } catch (_: FileAlreadyExistsException) {
                continue
            }
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                Files.delete(info)
                continue
            }
            try {
                // Alleen hernoemen. Ligt het doel toch op een andere schijf, dan weigert het systeem.
                return Files.move(path, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            } catch (failure: IOException) {
                Files.deleteIfExists(info)
                throw failure
            }
        }
        return null
    }

    /** Na het terugzetten hoort ook de regel over de herkomst weg, anders toont de prullenmand een leeg onderdeel. */
    override fun restored(trashed: Path) {
        val files = trashed.parent ?: return
        if (files.fileName?.toString() != "files") return
        runCatching { Files.deleteIfExists(files.resolveSibling("info").resolve("${trashed.fileName}.trashinfo")) }
    }

    /** Van foto.jpg naar foto.2.jpg, zoals andere programma's dat ook doen. */
    private fun numbered(name: String, number: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) "${name.take(dot)}.$number${name.drop(dot)}" else "$name.$number"
    }

    private fun encode(path: String) = path.split('/').joinToString("/") {
        URLEncoder.encode(it, Charsets.UTF_8).replace("+", "%20")
    }

    private fun device(path: Path): Any = Files.getAttribute(path, "unix:dev", LinkOption.NOFOLLOW_LINKS)

    companion object {
        private const val MOST_NAMES = 10_000

        fun homeTrash(home: String, dataHome: String? = null): Path =
            (dataHome?.takeIf { it.startsWith("/") }?.let(::Path) ?: Path(home, ".local", "share")).resolve("Trash")
    }
}
