package com.incedo.spacio.core

import com.incedo.spacio.core.Content.toHex
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.UserDefinedFileAttributeView
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.io.path.Path
import kotlin.math.abs

fun interface Trash {
    /**
     * Verplaatst een bestand of map naar de prullenmand en geeft de nieuwe plek terug. De app leegt de prullenmand
     * nooit.
     */
    fun move(path: Path): Path?

    /** Het onderdeel op [trashed] staat weer op zijn oude plek. */
    fun restored(trashed: Path) = Unit

    companion object {
        val system: Trash by lazy {
            when (Os.current) {
                Os.Mac -> Trash(MacTrash::move)

                Os.Linux -> LinuxTrash()

                // Nog niet gemaakt. Weigeren is beter dan iets echt verwijderen.
                Os.Windows -> Trash { null }
            }
        }
    }
}

/** De mappen waarmee de archiefstappen werken. */
data class Places(val mac: Path, val nas: Path?, val backup: Path?)

/** Een controle klopt niet, en [explanation] vertelt de gebruiker waarom. */
class CheckFailed(override val explanation: Message, cause: Throwable? = null) :
    Exception(explanation.toString(), cause),
    Explained

private class BackupMissing(val explanation: Message) : Exception(explanation.toString())

/**
 * Doorloopt de vijf stappen voordat een lokale kopie weg mag. Bij elke fout, wijziging of verbroken verbinding
 * blijft de bron op de Mac staan.
 */
class Archiver(
    private val store: Store,
    private val trash: Trash = Trash.system,
    private val now: () -> Long = System::currentTimeMillis,
    /** Herkent of twee mappen op dezelfde opslag staan. Twee shares van dezelfde server gelden als één opslag. */
    private val storageOf: (Path) -> String = ::storageId,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val openFiles: () -> List<OpenFile> = OpenFiles::now,
    private val freeSpace: (Path) -> Long = { Files.getFileStore(it).usableSpace },
    private val home: String = System.getProperty("user.home"),
    /** Zo lang mag een NAS niets van zich laten horen. Een schijf in rust heeft soms een halve minuut nodig. */
    private val patienceMillis: Long = 120_000,
    private val shares: () -> List<NasShare> = NasShares::connectedForSure,
) {
    /** Stap 1 tot en met 4. Deze stappen wijzigen of verplaatsen de bron nooit. */
    suspend fun prepare(
        task: ArchiveTask,
        places: Places,
        nasCopy: String? = null,
        onUpdate: (ArchiveTask) -> Unit = {},
    ): ArchiveTask = withContext(dispatcher) {
        var current = task
        fun save(next: ArchiveTask) {
            current = next
            store.saveTask(next)
            onUpdate(next)
        }
        if (task.state == TaskState.Done) return@withContext task
        try {
            watched(dispatcher, patienceMillis) { pulse ->
                fun record(next: ArchiveTask) = pulse.alive {
                    pulse.beat()
                    save(next)
                }
                record(
                    task.copy(
                        stepsDone = 0,
                        state = TaskState.Running,
                        message = msg("archive.checking_destination"),
                        backupPath = null,
                    ),
                )
                val source = Path(task.source)
                requireUnchanged(source, task)
                requireNotSynced(source)
                val nas = checkDestination(places, task.size, creating = true)
                record(current.copy(stepsDone = 1, message = msg("archive.copying")))

                val knownCopy = (task.nasPath ?: nasCopy)?.let(::Path)?.takeIf {
                    it.startsWith(nas) &&
                        Files.isRegularFile(it)
                }
                val target = nas.resolve(places.mac.relativize(source).toString())
                val existing = knownCopy ?: target.takeIf { Files.exists(it) }
                if (existing != null) {
                    record(current.copy(stepsDone = 2, message = msg("archive.checking_copy")))
                    val hash = Content.hash(source)
                    if (Content.hash(existing) != hash || !Content.sameBytes(source, existing)) {
                        throw CheckFailed(msg("archive.other_file"))
                    }
                    requireRequiredAttributes(source, existing)
                    record(current.copy(nasPath = existing.toString(), hash = hash))
                } else {
                    val hash = copyVerified(
                        source,
                        target,
                        task,
                        places,
                        onCopied = { record(current.copy(stepsDone = 2, message = msg("archive.checking_copy"))) },
                    )
                    record(current.copy(nasPath = target.toString(), hash = hash))
                }
                requireUnchanged(source, task)
                checkDestination(places, bytes = 0, creating = false)
                record(current.copy(stepsDone = 3, message = msg("archive.checking_backup")))

                val backup = findBackup(current, places)
                record(
                    current.copy(stepsDone = 4, state = TaskState.Ready, backupPath = backup.toString(), message = null),
                )
            }
        } catch (missing: BackupMissing) {
            save(current.copy(state = TaskState.WaitingForBackup, message = missing.explanation))
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) {
                withContext(NonCancellable) {
                    save(current.copy(state = TaskState.Waiting, message = msg("archive.interrupted")))
                }
                throw failure
            }
            save(current.copy(state = TaskState.Failed, message = describe(failure)))
        }
        current
    }

    /**
     * Stap 5, pas na toestemming. Leest bron, NAS-kopie en back-up opnieuw voordat er iets naar de prullenmand gaat.
     */
    suspend fun confirm(task: ArchiveTask, places: Places, rules: Rules): ArchiveTask = withContext(dispatcher) {
        val result = try {
            watched(dispatcher, patienceMillis) { pulse ->
                if (task.state != TaskState.Ready) throw CheckFailed(msg("archive.not_checked"))
                if (rules.isPinned(task.source)) throw CheckFailed(msg("archive.pinned"))
                val source = Path(task.source)
                requireUnchanged(source, task)
                requireNotSynced(source)
                checkDestination(places, bytes = 0, creating = false)
                if (Content.hash(Path(task.nasPath!!)) != task.hash) throw CheckFailed(msg("archive.copy_changed"))
                findBackup(task, places)
                if (Content.hash(source) != task.hash) throw CheckFailed(msg("archive.source_changed"))
                requireNoWriter(source)
                requireUnchanged(source, task)
                pulse.commit {
                    // Eerst het register, zodat terughalen ook lukt als de app hierna stopt.
                    store.saveTask(
                        task.copy(stepsDone = 5, state = TaskState.Done, message = null, finishedAtMillis = now()),
                    )
                    if (!moveToTrash(source)) throw CheckFailed(msg("archive.trash_failed"))
                }
                task.copy(stepsDone = 5, state = TaskState.Done, message = null, finishedAtMillis = now())
            }
        } catch (missing: BackupMissing) {
            task.copy(stepsDone = 3, state = TaskState.WaitingForBackup, message = missing.explanation)
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            task.copy(stepsDone = 0, state = TaskState.Failed, message = describe(failure))
        }
        store.saveTask(result)
        result
    }

    /** Zet een gearchiveerd bestand terug in [folder]. Het archief op de NAS blijft staan. */
    suspend fun restore(task: ArchiveTask, folder: Path): Path = withContext(dispatcher) {
        val archived = Path(task.nasPath ?: throw CheckFailed(msg("archive.no_copy")))
        if (!Files.isRegularFile(archived)) throw CheckFailed(msg("archive.copy_unreachable"))
        val target = folder.resolve(task.name)
        // Een Mac zonder vrije ruimte loopt vast, dus er moet altijd wat overblijven.
        val left = freeSpace(folder) - Files.size(archived)
        if (left < SPARE_BYTES) throw CheckFailed(msg("restore.no_space", task.name, Size(SPARE_BYTES - left)))
        try {
            copyTo(archived, target, expectedHash = task.hash)
        } catch (failure: IOException) {
            throw CheckFailed(describe(failure))
        }
        target
    }

    /** Ruimt één extra kopie op, nadat beide bestanden opnieuw byte voor byte vergeleken zijn. */
    suspend fun trashDuplicate(extra: FileEntry, keep: FileEntry, rules: Rules): Unit = withContext(dispatcher) {
        rules.cleanupBlocker(extra)?.let { throw CheckFailed(it) }
        val extraPath = Path(extra.path)
        requireNotSynced(extraPath)
        val keepPath = Path(keep.path)
        val before = Fingerprint.of(extraPath)
        val keepBefore = Fingerprint.of(keepPath)
        if (before == null || keepBefore == null) throw CheckFailed(msg("duplicate.one_gone"))
        if (before.size != extra.size || before.modifiedNanos / 1_000_000 != extra.modifiedMillis) {
            throw CheckFailed(msg("changed_since_scan", extra.name))
        }
        if (Files.isSameFile(extraPath, keepPath)) throw CheckFailed(msg("duplicate.same_file"))
        if (!Content.sameBytes(extraPath, keepPath)) throw CheckFailed(msg("duplicate.not_equal"))
        if (Fingerprint.of(extraPath) != before || Fingerprint.of(keepPath) != keepBefore) {
            throw FileChangedException(extraPath)
        }
        requireNoWriter(extraPath)
        store.moveToTrash(trash, plain(extra.name), extraPath, extra.allocated, now())
    }

    /**
     * Vervangt een extra kopie door een APFS-kloon van [keep]. Beide bestanden blijven op hun plek en werken als
     * voorheen, maar de inhoud staat nog maar één keer op de schijf. Het oude exemplaar gaat naar de prullenmand.
     */
    suspend fun shareDuplicate(extra: FileEntry, keep: FileEntry, rules: Rules): Unit = withContext(dispatcher) {
        rules.cleanupBlocker(extra)?.let { throw CheckFailed(it) }
        val extraPath = Path(extra.path)
        requireNotSynced(extraPath)
        val keepPath = Path(keep.path)
        val temporary = extraPath.resolveSibling(".${extraPath.fileName}.${UUID.randomUUID().toString().take(8)}.deel")
        val before = Fingerprint.of(extraPath) ?: throw CheckFailed(msg("gone", extra.name))
        if (before.size != extra.size || before.modifiedNanos / 1_000_000 != extra.modifiedMillis) {
            throw CheckFailed(msg("changed_since_scan", extra.name))
        }
        if (Files.isSameFile(extraPath, keepPath)) throw CheckFailed(msg("duplicate.same_file"))
        Content.requireLocal(extraPath)
        Content.requireLocal(keepPath)
        try {
            if (!Os.current.sharesSpace || !MacClone.clone(keepPath, temporary)) {
                throw CheckFailed(msg("duplicate.only_apfs"))
            }
            // De kloon krijgt de datum, rechten en kenmerken van het bestand dat hij vervangt, niet die van het
            // origineel.
            attributeView(temporary)?.let { view -> view.list().forEach { name -> runCatching { view.delete(name) } } }
            copyAttributes(extraPath, temporary)
            requireRequiredAttributes(extraPath, temporary)
            Files.setPosixFilePermissions(temporary, Files.getPosixFilePermissions(extraPath))
            // De kloon wordt vergeleken met het bestand dat hij vervangt, dus dit vangt ook een intussen gewijzigd
            // origineel.
            if (!Content.sameBytes(extraPath, temporary)) throw CheckFailed(msg("duplicate.not_equal"))
            requireNoWriter(extraPath)
            if (Fingerprint.of(extraPath) != before) throw FileChangedException(extraPath)
            // Eerst onthouden waar het oude exemplaar ligt. Stopt de app hierna, dan is het nog terug te zetten.
            val removal = store.moveToTrash(trash, plain(extra.name), extraPath, extra.allocated, now())
            try {
                Files.move(temporary, extraPath)
            } catch (failure: IOException) {
                Files.move(Path(removal.trashedPath), extraPath)
                trash.restored(Path(removal.trashedPath))
                store.deleteRemoval(removal.id)
                throw failure
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /** Een programma dat het bestand nog kan wijzigen, zou daarna in de prullenmand verder schrijven. */
    private fun requireNoWriter(path: Path) {
        OpenFiles.writer(path.toString(), openFiles())?.let { throw CheckFailed(msg("in_use_by", path.fileName, it)) }
    }

    private fun moveToTrash(path: Path): Boolean = trash.move(path) != null && !Files.exists(path)

    /** Een map kan na de scan nog aan een andere plek gekoppeld zijn. Dan verdwijnt het bestand daar misschien ook. */
    private fun requireNotSynced(source: Path) {
        SyncFolders.read(home).serviceOf(source.toString())?.let {
            throw CheckFailed(msg("stays", source.fileName, it.caution))
        }
    }

    private fun requireUnchanged(source: Path, task: ArchiveTask) {
        val now = Fingerprint.of(source) ?: throw CheckFailed(msg("archive.source_gone"))
        if (now != Fingerprint(task.size, task.modifiedNanos, task.fileId)) {
            throw CheckFailed(msg("archive.source_changed_rescan"))
        }
    }

    internal fun checkDestination(places: Places, bytes: Long, creating: Boolean): Path {
        val nas = places.nas ?: throw CheckFailed(msg("archive.choose_nas"))
        if (!nas.isPlainDirectory()) throw CheckFailed(msg("archive.nas_unreachable"))
        if (nas.startsWith(places.mac) || places.mac.startsWith(nas)) throw CheckFailed(msg("archive.overlap"))
        if (storageOf(nas) == storageOf(places.mac)) throw CheckFailed(msg("archive.same_disk"))
        NasShares.syncProblem(nas, home, shares())?.let { throw CheckFailed(it) }

        val marker = nas.resolve(MARKER)
        val setting = "nas-id:$nas"
        val known = store.setting(setting)
        val found = if (Files.isRegularFile(marker)) Files.readString(marker).trim() else null
        when {
            known != null && known != found -> throw CheckFailed(msg("archive.other_nas"))

            known == null && found != null -> store.saveSetting(setting, found)

            known == null && creating -> {
                val id = UUID.randomUUID().toString()
                Files.writeString(marker, id, CREATE_NEW, WRITE)
                store.saveSetting(setting, id)
            }
        }
        if (creating) {
            // Een echte schrijftest, want rechten op een netwerkschijf zeggen niet altijd alles.
            val probe = nas.resolve(".schrijftest-${UUID.randomUUID()}")
            Files.write(probe, byteArrayOf(1), CREATE_NEW, WRITE)
            Files.delete(probe)
            if (Files.getFileStore(nas).usableSpace < bytes + bytes / 20) throw CheckFailed(msg("archive.nas_full"))
        }
        return nas
    }

    private suspend fun copyVerified(
        source: Path,
        target: Path,
        task: ArchiveTask,
        places: Places,
        onCopied: () -> Unit,
    ): String = copyTo(source, target, expectedHash = null, onCopied = onCopied, beforeRename = {
        requireUnchanged(source, task)
        // Valt de NAS weg, dan kan er een lege map op de Mac overblijven waar de kopie in terechtkomt.
        checkDestination(places, bytes = 0, creating = false)
    })

    /** Schrijft een tijdelijk bestand, leest dat terug en geeft het pas daarna de definitieve naam. */
    private suspend fun copyTo(
        source: Path,
        target: Path,
        expectedHash: String?,
        onCopied: () -> Unit = {},
        beforeRename: () -> Unit = {},
    ): String {
        if (Files.exists(target)) throw CheckFailed(msg("already_there", target))
        Files.createDirectories(target.parent)
        val part = target.resolveSibling(".${UUID.randomUUID()}.deel")
        try {
            val hash = write(source, part)
            copyAttributes(source, part)
            onCopied()
            if (expectedHash != null && hash != expectedHash) throw CheckFailed(msg("archive.hash_mismatch"))
            if (Content.hash(part) != hash) throw CheckFailed(msg("archive.read_back_differs"))
            requireRequiredAttributes(source, part)
            beforeRename()
            coroutineContext.ensureActive()
            coroutineContext[Pulse]?.alive { }
            Files.move(part, target)
            return hash
        } finally {
            // Bij een verbroken verbinding lukt opruimen niet. De bron blijft hoe dan ook staan.
            runCatching { Files.deleteIfExists(part) }
        }
    }

    /** Kopieert de inhoud tot die echt op de schijf staat, en geeft de hash van wat er gelezen is. */
    private suspend fun write(source: Path, part: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Content.requireLocal(source)
        FileChannel.open(source, READ).use { input ->
            FileChannel.open(part, CREATE_NEW, WRITE).use { output ->
                val buffer = ByteBuffer.allocate(1 shl 20)
                while (input.read(buffer) >= 0) {
                    coroutineContext.ensureActive()
                    coroutineContext[Pulse]?.beat()
                    buffer.flip()
                    digest.update(buffer.duplicate())
                    while (buffer.hasRemaining()) output.write(buffer)
                    buffer.clear()
                }
                output.force(true)
            }
        }
        return digest.digest().toHex()
    }

    private suspend fun findBackup(task: ArchiveTask, places: Places): Path {
        val backup = backupFolder(places)
        val likely = backup.resolve(places.mac.relativize(Path(task.source)).toString())
        val candidates =
            listOf(likely) + sameSizeFiles(backup, task.size, coroutineContext[Pulse]).filter { it != likely }
        for (candidate in candidates) {
            coroutineContext.ensureActive()
            val fingerprint = Fingerprint.of(candidate) ?: continue
            if (fingerprint.size == task.size &&
                runCatching { Content.hash(candidate) }.getOrNull() == task.hash
            ) {
                return candidate
            }
        }
        coroutineContext.ensureActive()
        throw BackupMissing(msg("backup.none_yet"))
    }

    /** De back-upmap, als die echt op andere opslag staat dan de NAS. */
    internal fun requireBackup(places: Places): Path = try {
        backupFolder(places)
    } catch (missing: BackupMissing) {
        throw CheckFailed(missing.explanation, missing)
    }

    private fun backupFolder(places: Places): Path {
        val backup = places.backup ?: throw BackupMissing(msg("backup.choose"))
        if (!backup.isPlainDirectory()) throw BackupMissing(msg("backup.unreachable"))
        val nas = places.nas!!
        if (listOf(nas, places.mac).any { backup.startsWith(it) || it.startsWith(backup) }) {
            throw BackupMissing(msg("backup.overlap"))
        }
        if (storageOf(backup) == storageOf(nas)) throw BackupMissing(msg("backup.same_storage"))
        NasShares.syncProblem(backup, home, shares())?.let { throw BackupMissing(it) }
        return backup
    }

    private fun sameSizeFiles(folder: Path, size: Long, pulse: Pulse?): List<Path> {
        val found = ArrayList<Path>()
        Files.walkFileTree(
            folder,
            object : java.nio.file.SimpleFileVisitor<Path>() {
                override fun visitFile(
                    file: Path,
                    attrs: java.nio.file.attribute.BasicFileAttributes,
                ): java.nio.file.FileVisitResult {
                    pulse?.beat()
                    if (attrs.isRegularFile && attrs.size() == size) found.add(file)
                    return java.nio.file.FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException) = java.nio.file.FileVisitResult.CONTINUE
                override fun postVisitDirectory(dir: Path, exc: IOException?) = java.nio.file.FileVisitResult.CONTINUE
            },
        )
        return found
    }

    private fun copyAttributes(source: Path, target: Path) {
        val from = attributeView(source)
        val to = attributeView(target)
        if (from != null && to != null) {
            for (name in from.list().filterNot { it in skippedAttributes }) {
                runCatching { to.write(name, ByteBuffer.wrap(from.bytes(name))) }
            }
        }
        Files.setLastModifiedTime(target, Files.getLastModifiedTime(source))
    }

    /** Wijzigingstijd, Finder-info, labels en resource fork moeten mee. Sommige netwerkschijven kunnen dat niet. */
    private fun requireRequiredAttributes(source: Path, copy: Path) {
        val difference = abs(
            Files.getLastModifiedTime(source).to(TimeUnit.MILLISECONDS) - Files.getLastModifiedTime(copy).to(
                TimeUnit.MILLISECONDS,
            ),
        )
        if (difference > 2_000) throw CheckFailed(msg("archive.date_differs"))
        val from = attributeView(source) ?: return
        val required = from.list().filter { it in requiredAttributes }
        if (required.isEmpty()) return
        val to = attributeView(copy)
        val present = to?.list().orEmpty()
        for (name in required) {
            if (name !in present || !from.bytes(name).contentEquals(to!!.bytes(name))) {
                throw CheckFailed(msg("archive.attribute_missing", name))
            }
        }
    }

    private fun attributeView(path: Path): UserDefinedFileAttributeView? =
        Files.getFileAttributeView(path, UserDefinedFileAttributeView::class.java)

    private fun UserDefinedFileAttributeView.bytes(name: String): ByteArray {
        val buffer = ByteBuffer.allocate(size(name))
        read(name, buffer)
        return buffer.array()
    }

    private fun describe(failure: Exception): Message = when (failure) {
        is Explained -> failure.explanation
        is java.nio.file.AccessDeniedException -> msg("no_access", failure.file)
        is java.nio.file.FileAlreadyExistsException -> msg("already_there", failure.file)
        else -> msg("archive.connection_lost")
    }

    companion object {
        private const val SPARE_BYTES = 1_000_000_000L
        const val MARKER = ".archiefmap-id"
        private val requiredAttributes = setOf(
            "com.apple.ResourceFork",
            "com.apple.FinderInfo",
            "com.apple.metadata:_kMDItemUserTags",
        )
        private val skippedAttributes = setOf(
            "com.apple.provenance",
            "com.apple.quarantine",
            "com.apple.lastuseddate#PS",
        )

        fun storageId(path: Path): String {
            val name = Files.getFileStore(path).name()
            // Netwerkschijven heten //gebruiker@server/share of server:/pad.
            return when {
                name.startsWith("//") -> name.removePrefix("//").substringBefore('/').substringAfterLast('@').lowercase()
                ":/" in name -> name.substringBefore(":/").lowercase()
                else -> name
            }
        }
    }
}

private fun storageId(path: Path) = Archiver.storageId(path)
