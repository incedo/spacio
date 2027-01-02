package com.incedo.spacio.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermissions
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Wat de app de vorige keer zag. */
data class SavedState(
    val scan: ScanResult,
    val comparison: Comparison,
    val cleanup: CleanupResult?,
    val apps: AppsResult? = null,
) {
    /** Of dit precies dezelfde resultaten zijn. Vergelijkt geen inhoud, want dat duurt bij een volle schijf te lang. */
    fun sameAs(other: SavedState): Boolean =
        scan === other.scan && comparison === other.comparison && cleanup === other.cleanup && apps === other.apps
}

/**
 * Bewaart het laatste resultaat, zodat de app het bij een volgende start meteen kan tonen. Het is alleen om te
 * bekijken:
 * vlak voordat er iets verandert, controleert de app elk bestand opnieuw op de schijf.
 */
class LastScan(private val file: Path) {
    val exists: Boolean get() = Files.exists(file)

    /** Het vorige resultaat, of null als het er niet is, van een andere versie is of beschadigd raakte. */
    fun load(): SavedState? = try {
        if (!exists) {
            null
        } else {
            DataInputStream(GZIPInputStream(Files.newInputStream(file), BUFFER).buffered(BUFFER)).use {
                Reader(it).state()
            }
        }
    } catch (_: Exception) {
        null
    }

    @Synchronized
    fun save(state: SavedState) {
        val part = file.resolveSibling("${file.fileName}.deel")
        Files.createDirectories(file.parent)
        Files.deleteIfExists(part)
        // Er staan bestandsnamen in, dus alleen deze gebruiker mag het lezen.
        // Op Windows is de map met gegevens van apps al afgeschermd.
        val private = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
        if (Os.current == Os.Windows) Files.createFile(part) else Files.createFile(part, private)
        val zip = object : GZIPOutputStream(Files.newOutputStream(part), BUFFER) {
            init {
                def.setLevel(Deflater.BEST_SPEED)
            }
        }
        DataOutputStream(zip.buffered(BUFFER)).use { Writer(it).state(state) }
        Files.move(part, file, REPLACE_EXISTING, ATOMIC_MOVE)
    }

    private class Writer(private val out: DataOutputStream) {
        fun state(state: SavedState) {
            out.writeInt(FORMAT)
            scan(state.scan)
            comparison(state.comparison)
            optional(state.cleanup) { cleanup(it) }
            out.writeInt(FORMAT)
            // Kwam er later bij en staat daarom achteraan. Zo blijft een resultaat van een oudere versie leesbaar.
            optional(state.apps) { apps(it) }
        }

        private fun apps(it: AppsResult) {
            out.writeInt(APPS_FORMAT)
            text(it.library)
            out.writeLong(it.atMillis)
            list(it.unreadable, ::text)
            list(it.apps) { app ->
                text(app.id)
                text(app.name)
                text(app.path)
                optional(app.lastUsedMillis, out::writeLong)
                list(app.parts) { part ->
                    text(part.path)
                    text(part.kind.name)
                    out.writeLong(part.bytes)
                }
            }
            list(it.folders) { folder ->
                text(folder.path)
                text(folder.kind.name)
                out.writeLong(folder.bytes)
                optional(folder.changedMillis, out::writeLong)
                list(folder.users, ::text)
            }
        }

        private fun text(value: String) = value.toByteArray().let {
            out.writeInt(it.size)
            out.write(it)
        }
        private fun message(value: Message) = text(MessageFormat.write(value))
        private fun <T> list(items: Collection<T>, write: (T) -> Unit) {
            out.writeInt(items.size)
            items.forEach(write)
        }
        private fun <T : Any> optional(value: T?, write: (T) -> Unit) {
            out.writeBoolean(value != null)
            value?.let(write)
        }

        private fun entry(it: FileEntry) {
            text(it.path)
            out.writeLong(it.size)
            out.writeLong(it.allocated)
            out.writeLong(it.modifiedMillis)
            text(it.fileId)
            out.writeBoolean(it.primaryLink)
            out.writeBoolean(it.inActiveProject)
            optional(it.protection) { p ->
                text(p.name)
            }
        }

        private fun scan(it: ScanResult) {
            text(it.root)
            list(it.files, ::entry)
            list(it.small.entries) { (path, small) ->
                text(path)
                out.writeLong(small.bytes)
                out.writeInt(small.count)
            }
            list(it.unreadable, ::text)
            out.writeInt(it.skippedLinks)
            list(it.changedDuringScan, ::text)
            out.writeLong(it.finishedAtMillis)
            out.writeLong(it.freeBytes)
            list(it.projects, ::text)
            list(it.synced, ::text)
        }

        private fun comparison(it: Comparison) {
            list(it.duplicates) { group ->
                text(group.hash)
                list(group.files, ::entry)
                out.writeInt(group.files.indexOf(group.suggestedKeep))
                message(group.suggestionReason)
                list(group.ownBytes.entries) { (path, bytes) ->
                    text(path)
                    out.writeLong(bytes)
                }
            }
            list(it.similar) { pair ->
                entry(pair.first)
                entry(pair.second)
                text(pair.firstLabel)
                text(pair.secondLabel)
            }
            list(it.uncertain) { item ->
                text(item.path)
                message(item.reason)
            }
            list(it.nasCopies.entries) { (mac, nas) ->
                text(mac)
                text(nas)
            }
            out.writeBoolean(it.nasChecked)
            list(it.nasFiles, ::entry)
            out.writeBoolean(it.exactDone)
            out.writeBoolean(it.similarDone)
        }

        private fun cleanup(it: CleanupResult) {
            list(it.items) { item ->
                text(item.path)
                text(item.group.name)
                message(item.title)
                message(item.what)
                message(item.effect)
                text(item.safety.name)
                out.writeLong(item.bytes)
                out.writeInt(item.fileCount)
                optional(item.lastUsedMillis, out::writeLong)
                for (extra in listOf(item.comeBack, item.toolCommand, item.app)) optional(extra, ::text)
                optional(item.caution, ::message)
            }
            out.writeLong(it.diskBytes)
            out.writeLong(it.freeBytes)
            out.writeLong(it.atMillis)
            list(it.unreadable, ::text)
        }
    }

    private class Reader(private val input: DataInputStream) {
        fun state(): SavedState? {
            val format = input.readInt()
            // Tot en met versie 1.9 stonden er gewone zinnen in plaats van berichten. Die blijven leesbaar tot de app
            // het resultaat heeft bijgewerkt, zodat een nieuwe versie niet om een hele scan vraagt.
            if (format != FORMAT && format != FORMAT_1_9) return null
            val state = SavedState(scan(), comparison(), optional { cleanup() })
            check(input.readInt() == format)
            return state.copy(apps = runCatching { optional { apps() } }.getOrNull())
        }

        private fun apps(): AppsResult {
            check(input.readInt() == APPS_FORMAT)
            val library = text()
            val at = input.readLong()
            val unreadable = list(::text)
            val apps = list {
                val id = text()
                val name = text()
                val path = text()
                val used = optional(input::readLong)
                InstalledApp(id, name, path, list { AppPart(text(), PartKind.valueOf(text()), input.readLong()) }, used)
            }
            return AppsResult(
                apps,
                list {
                    LibraryFolder(
                        text(),
                        LibraryKind.valueOf(text()),
                        input.readLong(),
                        optional(input::readLong),
                        list(::text),
                    )
                },
                library,
                at,
                unreadable,
            )
        }

        private fun text() = String(input.readNBytes(input.readInt()))
        private fun message() = MessageFormat.read(text())
        private fun <T> list(read: () -> T): List<T> {
            val size = input.readInt()
            return ArrayList<T>(size.coerceIn(0, 1_000_000)).apply { repeat(size) { add(read()) } }
        }
        private fun <T> optional(read: () -> T): T? = if (input.readBoolean()) read() else null

        private fun entry(): FileEntry {
            val path = text()
            val size = input.readLong()
            val allocated = input.readLong()
            val modified = input.readLong()
            val id = text()
            val primary = input.readBoolean()
            val active = input.readBoolean()
            return FileEntry(
                path,
                size,
                allocated,
                modified,
                id,
                primary,
                optional { Protection.valueOf(text()) },
                active,
            )
        }

        private fun scan() = ScanResult(
            root = text(), files = list(::entry),
            small = list {
                text() to SmallFiles(input.readLong(), input.readInt())
            }.toMap(),
            unreadable = list(::text), skippedLinks = input.readInt(), changedDuringScan = list(::text),
            finishedAtMillis = input.readLong(), freeBytes = input.readLong(), projects = list(::text).toSet(),
            synced = list(::text).toSet(),
        )

        private fun comparison() = Comparison(
            duplicates = list {
                val hash = text()
                val files = list(::entry)
                DuplicateGroup(
                    hash,
                    files,
                    files[input.readInt()],
                    message(),
                    list { text() to input.readLong() }.toMap(),
                )
            },
            similar = list { SimilarPair(entry(), entry(), text(), text()) },
            uncertain = list { UncertainFile(text(), message()) },
            nasCopies = list { text() to text() }.toMap(),
            nasChecked = input.readBoolean(),
            nasFiles = list(::entry),
            exactDone = input.readBoolean(),
            similarDone = input.readBoolean(),
        )

        private fun cleanup() = CleanupResult(
            items = list {
                CleanItem(
                    path = text(), group = CleanGroup.valueOf(text()), title = message(), what = message(), effect = message(),
                    safety = Safety.valueOf(text()),
                    bytes = input.readLong(), fileCount = input.readInt(), lastUsedMillis = optional(input::readLong),
                    comeBack = optional(::text), toolCommand = optional(::text), app = optional(::text),
                    caution = optional(::message),
                )
            },
            diskBytes = input.readLong(),
            freeBytes = input.readLong(),
            atMillis = input.readLong(),
            unreadable = list(::text),
        )
    }

    private companion object {
        /** Ophogen als de vorm of de betekenis van de gegevens verandert. Een oud bestand telt dan niet meer. */
        const val FORMAT = 0x53500002
        const val FORMAT_1_9 = 0x53500001
        const val APPS_FORMAT = 1
        const val BUFFER = 1 shl 16
    }
}
