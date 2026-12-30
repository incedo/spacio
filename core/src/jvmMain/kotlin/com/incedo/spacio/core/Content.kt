package com.incedo.spacio.core

import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Het bestand veranderde terwijl het gelezen werd, dus de uitkomst zegt niets. */
class FileChangedException(path: Path) :
    Exception("$path"),
    Explained {
    override val explanation = msg("changed_during_check", path.fileName)
}

object Content {
    private const val CHUNK = 1 shl 20
    private const val SAMPLE = 8 * 1024

    /** SHA-256 van de inhoud. Gooit [FileChangedException] als het bestand intussen wijzigde. */
    suspend fun hash(path: Path): String {
        val context = coroutineContext
        val pulse = context[Pulse]
        return digest(path) {
            context.ensureActive()
            pulse?.beat()
        }
    }

    /** Leest het hele bestand en meldt elk gelezen stuk aan [onRead]. */
    fun digest(path: Path, onRead: (Int) -> Unit): String {
        val before = Fingerprint.of(path) ?: throw FileChangedException(path)
        val digest = MessageDigest.getInstance("SHA-256")
        open(path).use { input ->
            val buffer = ByteArray(before.size.coerceIn(1, CHUNK.toLong()).toInt())
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
                onRead(read)
            }
        }
        if (Fingerprint.of(path) != before) throw FileChangedException(path)
        return digest.digest().toHex()
    }

    /**
     * Vingerafdruk van begin, midden en eind. Verschilt die, dan zijn de bestanden zeker anders. Gelijk zegt nog niets.
     */
    fun sample(path: Path): String {
        requireLocal(path)
        val digest = MessageDigest.getInstance("SHA-256")
        FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { file ->
            val size = file.size()
            for (start in longArrayOf(0, size / 2, size - SAMPLE)) {
                val buffer = ByteBuffer.allocate(SAMPLE)
                var at = start.coerceAtLeast(0)
                while (buffer.hasRemaining()) {
                    val read = file.read(buffer, at)
                    if (read < 0) break
                    at += read
                }
                digest.update(buffer.flip())
            }
        }
        return digest.digest().toHex()
    }

    suspend fun sameBytes(first: Path, second: Path): Boolean {
        if (Files.size(first) != Files.size(second)) return false
        open(first).use { a ->
            open(second).use { b ->
                val left = ByteArray(CHUNK)
                val right = ByteArray(CHUNK)
                while (true) {
                    coroutineContext.ensureActive()
                    coroutineContext[Pulse]?.beat()
                    val n = a.readNBytes(left, 0, CHUNK)
                    val m = b.readNBytes(right, 0, CHUNK)
                    if (n != m || !java.util.Arrays.equals(left, 0, n, right, 0, m)) return false
                    if (n < CHUNK) return true
                }
            }
        }
    }

    fun requireLocal(path: Path) {
        if (MacStat.read(path, 0).cloudOnly) throw CloudOnlyException(path.fileName.toString())
    }

    fun open(path: Path): InputStream {
        requireLocal(path)
        return Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)
    }

    fun ByteArray.toHex(): String = java.util.HexFormat.of().formatHex(this)
}
