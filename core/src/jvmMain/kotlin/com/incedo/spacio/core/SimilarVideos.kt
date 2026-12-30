package com.incedo.spacio.core

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlin.math.abs

/** Zoekt video's met hetzelfde beeld, bijvoorbeeld een opname en een kleinere export. Bedoeld om zelf te beoordelen. */
object SimilarVideos {
    private const val MAX_VIDEOS = 2000
    private const val MAX_PAIRS = 200
    private const val MAX_DISTANCE = 8
    private const val EMPTY = "leeg"

    // macOS heeft maar een paar videodecoders. Meer tegelijk maakt het trager en kan een aanroep laten hangen.
    private const val PARALLEL = 3
    private val moments = listOf(.12, .31, .5, .69, .88)
    private val readable = setOf("mov", "mp4", "m4v")

    /** Wat er van een video nodig is. Tests vervangen dit door een video die blijft hangen. */
    interface Answer {
        fun seconds(path: String): Double?
        fun frames(path: String): List<Long?>?
    }

    object Mac : Answer {
        override fun seconds(path: String): Double? = MacVideos.duration(path)
        override fun frames(path: String): List<Long?>? = MacVideos.read(path, moments, 72)?.frames?.map(
            SimilarImages::hash,
        )
    }

    private class Video(val file: FileEntry, val seconds: Double)

    internal suspend fun find(
        files: List<FileEntry>,
        duplicates: List<DuplicateGroup>,
        media: Media,
        answer: Answer = Mac,
    ): List<SimilarPair> = coroutineScope {
        // De aanroepen naar AVFoundation gaan uit van Apple Silicon.
        if (System.getProperty("os.arch") != "aarch64") return@coroutineScope emptyList()
        val extras = duplicates.flatMapTo(HashSet()) { group -> group.files.drop(1).map { it.path } }
        val chosen = files
            .filter { it.name.substringAfterLast('.', "").lowercase() in readable && it.path !in extras }
            .sortedByDescending { it.size }.take(MAX_VIDEOS)
        val videos =
            media.read(chosen, "duur", "compare.videos", PARALLEL) { answer.seconds(it)?.toString() }.map { (file, seconds) ->
            Video(
                file,
                seconds.toDouble(),
            )
        }.sortedBy { it.seconds }

        // Beelden lezen kost het meest, dus dat gebeurt alleen bij video's die even lang zijn.
        val candidates = ArrayList<Pair<Video, Video>>()
        for (i in videos.indices) {
            for (j in i + 1 until videos.size) {
                if (videos[j].seconds - videos[i].seconds > .6) break
                candidates += videos[i] to videos[j]
            }
        }
        val hashes = media.read(
            candidates.flatMapTo(LinkedHashSet()) { listOf(it.first.file, it.second.file) }.toList(),
            "beelden",
            "compare.videos",
            PARALLEL,
        ) { path ->
            answer.frames(path)?.joinToString(" ") { it?.toString() ?: EMPTY }
        }.mapValues { (_, text) -> text.split(' ').map { it.toLongOrNull() } }
        ensureActive()
        candidates.filter { (a, b) ->
            alike(
                hashes[a.file] ?: return@filter false,
                hashes[b.file] ?: return@filter false,
            )
        }.take(MAX_PAIRS).map { (a, b) ->
            val (large, small) = if (a.file.size >= b.file.size) a to b else b to a
            SimilarPair(large.file, small.file, length(large.seconds), length(small.seconds))
        }
    }

    /** Minstens drie beelden moeten iets laten zien, en elk beeld moet kloppen. Een egaal beeld telt alleen als het dat in beide is. */
    private fun alike(a: List<Long?>, b: List<Long?>): Boolean = a.count { it != null } >= 3 && a.zip(b).all { (x, y) ->
        if (x == null || y == null) x == y else java.lang.Long.bitCount(x xor y) <= MAX_DISTANCE
    }

    private fun length(seconds: Double): String = abs(seconds).toLong().let {
        if (it >= 3600) {
            "%d:%02d:%02d".format(
                it / 3600,
                it / 60 % 60,
                it % 60,
            )
        } else {
            "%d:%02d".format(it / 60, it % 60)
        }
    }
}
