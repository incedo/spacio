package com.incedo.spacio.core

import com.incedo.spacio.core.Content.toHex
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.coroutineContext
import kotlin.io.path.Path
import kotlin.io.path.name

/**
 * Maakt, leest en controleert één pakket met Apple Archive van macOS. Dat bewaart rechten, koppelingen, datums en
 * kenmerken, en kan alles daarna ook weer met de bron vergelijken.
 */
internal object AppPackage {
    private const val AA = "/usr/bin/aa"

    /** Een onderdeel van een app: de map om in te pakken, en bij een los bestand de naam daarin. */
    class Source(val path: String, val isFile: Boolean, val keepCaches: Boolean) {
        val base: String get() = if (isFile) path.substringBeforeLast('/') else path
        val only: String? get() = path.substringAfterLast('/').takeIf { isFile }
    }

    class Listing(val paths: List<String>, val skipped: List<String>, val bytes: Long, val mark: String)

    suspend fun list(source: Source, pulse: Pulse): Listing {
        val paths = ArrayList<String>()
        val skipped = ArrayList<String>()
        val lines = ArrayList<String>()
        var bytes = 0L
        suspend fun walk(folder: String, relative: String) {
            coroutineContext.ensureActive()
            pulse.beat()
            for (item in FolderReader.read(folder)) {
                if (source.only != null && item.name != source.only) continue
                val path = if (relative.isEmpty()) item.name else "$relative/${item.name}"
                if (item.cloudOnly) throw CheckFailed(msg("only_in_cloud_download", path))
                if (item.type == Item.Type.Folder && !source.keepCaches &&
                    item.name in AppFinder.cacheNames
                ) {
                    skipped += path
                    continue
                }
                // Een aansluitpunt van een programma dat gesloten is, heeft geen inhoud.
                if (item.type == Item.Type.Other) continue
                paths += path
                lines += "$path|${item.type}|${item.size}|${item.modifiedMillis}|${item.inode}"
                if (item.type == Item.Type.File) bytes += item.allocated
                if (item.type == Item.Type.Folder) walk("$folder/${item.name}", path)
            }
        }
        walk(source.base, "")
        if (source.isFile && paths.isEmpty()) throw CheckFailed(msg("gone", source.path))
        val digest = MessageDigest.getInstance("SHA-256")
        for (line in lines.sorted()) digest.update((line + "\n").toByteArray())
        return Listing(paths, skipped, bytes, digest.digest().toHex())
    }

    private fun options(source: Source, seen: Listing, lists: Path): List<String> = buildList {
        add("-exclude-type")
        add("sp")
        source.only?.let {
            add("-include-path")
            add(it)
        }
        if (seen.skipped.isNotEmpty()) {
            add("-exclude-path-list")
            add(Files.writeString(lists, seen.skipped.joinToString("\n")).toString())
        }
    }

    suspend fun pack(source: Source, seen: Listing, target: Path, pulse: Pulse): String {
        if (seen.skipped.any { '\n' in it }) throw CheckFailed(msg("park.odd_name", source.path))
        val lists = Files.createTempFile("spacio", ".txt")
        val process =
            ProcessBuilder(listOf(AA, "archive", "-d", source.base) + options(source, seen, lists)).redirectError(
                ProcessBuilder.Redirect.DISCARD,
            ).start()
        try {
            process.outputStream.close()
            val hash = Files.newOutputStream(target, CREATE_NEW, WRITE).use { copy(process.inputStream, it, pulse) }
            finish(process, pulse, msg("park.failed"))
            return hash
        } finally {
            process.destroyForcibly()
            Files.deleteIfExists(lists)
        }
    }

    /** Leest het pakket terug: staat alles erin wat er op de Mac staat, en is elk bestand gelijk? */
    suspend fun check(archive: Path, hash: String, source: Source, seen: Listing, pulse: Pulse) {
        val lists = Files.createTempFile("spacio", ".txt")
        try {
            if (feed(archive, pulse, "verify", "-d", source.base, *options(source, seen, lists).toTypedArray()) !=
                hash
            ) {
                throw CheckFailed(msg("park.differs"))
            }
            val names = ArrayList<String>()
            if (feed(archive, pulse, "list", onLine = { names += it }) != hash) {
                throw CheckFailed(msg("park.unreadable"))
            }
            // Een naam kan een regeleinde bevatten, dus vergelijk per regel.
            if (names.filter { it.isNotEmpty() }.sorted() !=
                seen.paths.flatMap { it.split('\n') }.filter { it.isNotEmpty() }.sorted()
            ) {
                throw CheckFailed(msg("park.incomplete"))
            }
        } finally {
            Files.deleteIfExists(lists)
        }
    }

    /**
     * Geeft het pakket aan Apple Archive en telt ondertussen de inhoudshash. Null als Apple Archive een fout of
     * verschil meldt.
     */
    suspend fun feed(
        archive: Path,
        pulse: Pulse,
        vararg command: String,
        onLine: ((String) -> Unit)? = null,
    ): String? {
        val process = ProcessBuilder(AA, *command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val reader = thread(isDaemon = true) {
            runCatching {
                process.inputStream.bufferedReader().forEachLine {
                    onLine?.invoke(it)
                }
            }
        }
        try {
            // Leest Apple Archive niet verder, dan telt de hash wel door. De uitkomst hangt dan af van zijn antwoord.
            val sink = object : OutputStream() {
                private var open = true
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (open) {
                        try {
                            process.outputStream.write(
                                b,
                                off,
                                len,
                            )
                        } catch (_: IOException) {
                            open = false
                        }
                    }
                }
            }
            val hash = Content.open(archive).use { copy(it, sink, pulse) }
            runCatching { process.outputStream.close() }
            while (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
                coroutineContext.ensureActive()
            }
            reader.join(5_000)
            return hash.takeIf { process.exitValue() == 0 && !reader.isAlive }
        } finally {
            process.destroyForcibly()
        }
    }

    private suspend fun finish(process: Process, pulse: Pulse, problem: Message) {
        while (!process.waitFor(200, TimeUnit.MILLISECONDS)) coroutineContext.ensureActive()
        pulse.beat()
        if (process.exitValue() != 0) throw CheckFailed(problem)
    }

    private suspend fun copy(from: InputStream, to: OutputStream, pulse: Pulse): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 20)
        while (true) {
            coroutineContext.ensureActive()
            val read = from.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
            to.write(buffer, 0, read)
            pulse.beat()
        }
        return digest.digest().toHex()
    }

    suspend fun copyChecked(from: Path, to: Path, hash: String, pulse: Pulse) {
        val written = Content.open(from).use { input ->
            Files.newOutputStream(to, CREATE_NEW, WRITE).use {
                copy(
                    input,
                    it,
                    pulse,
                )
            }
        }
        if (written != hash || Content.hash(to) != hash) throw CheckFailed(msg("park.second_copy_wrong"))
    }
}
