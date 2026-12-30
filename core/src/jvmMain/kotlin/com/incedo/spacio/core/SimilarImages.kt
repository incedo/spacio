package com.incedo.spacio.core

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import java.awt.image.BufferedImage
import kotlin.math.abs

/** Zoekt foto's die op elkaar lijken. De uitkomst is alleen bedoeld om zelf te beoordelen. */
internal object SimilarImages {
    private const val MAX_IMAGES = 10_000
    private const val MAX_PAIRS = 500
    private const val MAX_DISTANCE = 5
    val readable =
        setOf("jpg", "jpeg", "png", "gif", "bmp", "heic", "tif", "tiff", "webp", "dng", "cr2", "cr3", "nef", "arw")

    private class Picture(val file: FileEntry, val width: Int, val height: Int, val hash: Long)

    suspend fun find(files: List<FileEntry>, duplicates: List<DuplicateGroup>, media: Media): List<SimilarPair> =
        coroutineScope {
            val extras = duplicates.flatMapTo(HashSet()) { group -> group.files.drop(1).map { it.path } }
            val chosen = files
                .filter { it.name.substringAfterLast('.', "").lowercase() in readable && it.path !in extras }
                .sortedByDescending { it.size }
                .take(MAX_IMAGES)
            val pictures =
                media.read(chosen, "beeld", "compare.photos", Scanner.PARALLEL, ::read).map { (file, answer) ->
                    val (width, height, hash) = answer.split(' ')
                    Picture(file, width.toInt(), height.toInt(), hash.toLong())
                }
            val pairs = ArrayList<SimilarPair>()
            for (i in pictures.indices) {
                ensureActive()
                for (j in i + 1 until pictures.size) {
                    val a = pictures[i]
                    val b = pictures[j]
                    if (java.lang.Long.bitCount(a.hash xor b.hash) > MAX_DISTANCE) continue
                    val sameShape = abs(a.width.toDouble() / a.height - b.width.toDouble() / b.height) < 0.03
                    if (sameShape) {
                        pairs += SimilarPair(
                            a.file,
                            b.file,
                            "${a.width} × ${a.height}",
                            "${b.width} × ${b.height}",
                        )
                    }
                    if (pairs.size == MAX_PAIRS) return@coroutineScope pairs
                }
            }
            pairs
        }

    private fun read(path: String): String? {
        val picture = MacImages.read(path, 72) ?: return null
        return "${picture.width} ${picture.height} ${hash(picture.image) ?: return null}"
    }

    /**
     * Vergelijkt per rij de gemiddelde helderheid van buurvlakken. Egale beelden vallen af, die lijken anders allemaal
     * op elkaar.
     */
    fun hash(image: BufferedImage): Long? {
        val gray = average(image, 9, 8)
        if (gray.max() - gray.min() < 16) return null
        var hash = 0L
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                hash = hash shl 1 or (if (gray[y * 9 + x] > gray[y * 9 + x + 1]) 1L else 0L)
            }
        }
        return hash
    }

    private fun average(image: BufferedImage, columns: Int, rows: Int): DoubleArray {
        val sums = DoubleArray(columns * rows)
        val counts = IntArray(columns * rows)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val rgb = image.getRGB(x, y)
                val cell = y * rows / image.height * columns + x * columns / image.width
                sums[cell] += 0.299 * (rgb shr 16 and 255) + 0.587 * (rgb shr 8 and 255) + 0.114 * (rgb and 255)
                counts[cell]++
            }
        }
        return DoubleArray(sums.size) { sums[it] / counts[it].coerceAtLeast(1) }
    }
}
