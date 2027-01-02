package com.incedo.spacio.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.name
import kotlin.io.path.writeBytes

/** De Nederlandse tekst van een melding. */
val Message?.nl: String get() = this?.let { dutch.text(it) }.orEmpty()

// Op elk systeem de tekst voor de Mac, zodat een test overal dezelfde woorden verwacht.
private val dutch by lazy { Translations.of("nl").let { Translation("nl", it.entries, null, Os.Mac) } }

/** Slaat de test over op een systeem waar dit onderdeel niet bestaat. */
fun onlyOn(vararg systems: Os) = org.junit.Assume.assumeTrue("Alleen op ${systems.toList()}", Os.current in systems)

/**
 * Losse mappen in een tijdelijke map. De tests raken nooit bestanden van de gebruiker en nooit de echte prullenmand.
 */
class TestFolders : AutoCloseable {
    val base: Path = Files.createTempDirectory("spacio-test").toRealPath()
    val mac = base.resolve("mac").createDirectory()
    val nas = base.resolve("nas").createDirectory()
    val backup = base.resolve("backup").createDirectory()
    val trashFolder = base.resolve("trash").createDirectory()
    val store = Store(base.resolve("db/index.sqlite"))
    val trash = Trash { Files.move(it, trashFolder.resolve(it.name)) }
    val places = Places(mac, nas, backup)
    val archiver = Archiver(store, trash, storageOf = { path -> base.relativize(path).getName(0).toString() })
    val rules = Rules(emptySet(), ArchiveFilter(minBytes = 1, minAgeDays = 180), System.currentTimeMillis())

    fun file(folder: Path, path: String, content: String = "inhoud van $path", ageDays: Long = 400): Path {
        val file = folder.resolve(path)
        file.parent.createDirectories()
        file.writeBytes(content.toByteArray())
        file.setAge(System.currentTimeMillis() - ageDays * DAY_MILLIS)
        return file
    }

    fun task(source: Path): ArchiveTask {
        store.addTask(source.slashed(), Fingerprint.of(source)!!)
        return store.tasks().last()
    }

    override fun close() {
        store.close()
        base.deleteTree()
    }
}

/** Maakt een bestand ouder. De Mac zet de aanmaakdatum dan zelf terug, maar Windows niet. */
fun Path.setAge(millis: Long) {
    val time = FileTime.fromMillis(millis)
    Files.getFileAttributeView(this, java.nio.file.attribute.BasicFileAttributeView::class.java)
        .setTimes(time, null, if (Os.current == Os.Windows) time else null)
}
