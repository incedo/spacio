package com.incedo.spacio.core

import kotlin.math.abs

/** Een soort bestand, zoals de gebruiker die zou noemen. */
enum class Sort(val label: Message) {
    Video(msg("sort.video")),
    Photo(msg("sort.photo")),
    Audio(msg("sort.audio")),
    Archive(msg("sort.archive")),
    Document(
        msg("sort.document"),
    ),
    Project(msg("sort.project")),
    AppData(msg("sort.app_data")),
    Small(msg("small_files")),
    Other(msg("sort.other")),
    ;

    companion object {
        private val projectFolders =
            setOf("node_modules", ".git", ".venv", "venv", "build", "target", ".gradle", "Pods", ".next", "dist")

        fun of(file: FileEntry): Sort = when (file.protection) {
            Protection.ProjectInternals -> Project

            Protection.System, Protection.ManagedLibrary -> AppData

            else -> when (file.kind) {
                FileKind.Video -> Video
                FileKind.Photo -> Photo
                FileKind.Audio -> Audio
                FileKind.Archive -> Archive
                FileKind.Document -> Document
                FileKind.Other -> Other
            }
        }

        /** Kleine bestanden hebben geen eigen regel, dus alleen hun map zegt iets. */
        fun ofSmall(relative: String): Sort {
            val parts = relative.split('/')
            return if (parts.any { it in projectFolders }) {
                Project
            } else if (parts[0] == "Library") {
                AppData
            } else {
                Small
            }
        }
    }
}

/** Hoe groot alles was op één moment. Compact genoeg om van elke dag te bewaren. */
data class Sizes(
    val atMillis: Long,
    /** Per map vanaf de gescande map, die zelf een lege naam heeft. */
    val folders: Map<String, Long>,
    val sorts: Map<Sort, Long> = emptyMap(),
    /** Per pad van een app, met zijn gegevens en cache. Leeg als de apps toen niet geteld zijn. */
    val apps: Map<String, Long> = emptyMap(),
    val freeBytes: Long? = null,
    /** Van scans vóór versie 1.9 is alleen het bovenste niveau bewaard. */
    val onlyTop: Boolean = false,
) {
    companion object {
        const val SMALLEST = 5_000_000L
        const val DEPTH = 8

        fun of(scan: ScanResult, apps: AppsResult? = null): Sizes {
            val prefix = scan.root.trimEnd('/') + "/"
            val own = HashMap<String, Long>()
            val sorts = HashMap<Sort, Long>()
            for (file in scan.counted) {
                val folder = file.path.removePrefix(prefix).substringBeforeLast('/', "")
                own[folder] = (own[folder] ?: 0) + file.allocated
                val sort = Sort.of(file)
                sorts[sort] = (sorts[sort] ?: 0) + file.allocated
            }
            for ((path, small) in scan.small) {
                val folder = if (path == scan.root) "" else path.removePrefix(prefix)
                own[folder] = (own[folder] ?: 0) + small.bytes
                val sort = Sort.ofSmall(folder)
                sorts[sort] = (sorts[sort] ?: 0) + small.bytes
            }
            val totals = HashMap<String, Long>()
            for ((folder, bytes) in own) {
                var at = folder
                while (true) {
                    totals[at] = (totals[at] ?: 0) + bytes
                    if (at.isEmpty()) break
                    at = at.substringBeforeLast('/', "")
                }
            }
            val kept = totals.filter { (folder, bytes) ->
                '/' !in folder ||
                    bytes >= SMALLEST && folder.count { it == '/' } < DEPTH
            }
            return Sizes(scan.finishedAtMillis, kept, sorts, apps?.sizes().orEmpty(), scan.freeBytes)
        }
    }
}

fun AppsResult.sizes(): Map<String, Long> = apps.associate { it.path to it.bytes }

/** Eén oorzaak van groei of krimp. Bij [rest] gaat het om wat er los of in kleinere mappen in deze map veranderde. */
data class Change(
    val key: String,
    val before: Long,
    val now: Long,
    val bytes: Long = now - before,
    val rest: Boolean = false,
)

/** Wat er veranderde tussen twee momenten, met de grootste oorzaken eerst. */
data class Growth(
    val before: Sizes,
    val now: Sizes,
    val folders: List<Change>,
    val sorts: List<Change>,
    /** Null als de apps op een van beide momenten niet geteld zijn. */
    val apps: List<Change>?,
) {
    /** Verschil binnen de gescande map. */
    val bytes: Long get() = (now.folders[""] ?: 0) - (before.folders[""] ?: 0)

    /** Verschil op de hele schijf dat niet uit de gescande map komt. Null als de vrije ruimte toen niet bewaard is. */
    val elsewhere: Long? get() = if (before.freeBytes == null ||
        now.freeBytes == null
    ) {
        null
    } else {
        before.freeBytes - now.freeBytes - bytes
    }

    companion object {
        fun between(before: Sizes, now: Sizes): Growth {
            fun <K> changes(old: Map<K, Long>, new: Map<K, Long>, name: (K) -> String) =
                (old.keys + new.keys).map { Change(name(it), old[it] ?: 0, new[it] ?: 0) }.filter {
                    abs(it.bytes) >=
                        SHOWN
                }.sortedByDescending {
                    abs(
                        it.bytes,
                    )
                }
            return Growth(
                before,
                now,
                if (before.onlyTop) top(before.folders, now.folders) else causes(before.folders, now.folders),
                if (before.sorts.isEmpty()) emptyList() else changes(before.sorts, now.sorts) { it.name },
                if (before.apps.isEmpty() || now.apps.isEmpty()) null else changes(before.apps, now.apps) { it },
            )
        }

        private const val SHOWN = 1_000_000L

        private fun top(before: Map<String, Long>, now: Map<String, Long>): List<Change> {
            val folders = (before.keys + now.keys).filter { it.isNotEmpty() && '/' !in it }.map {
                Change(
                    it,
                    before[it] ?: 0,
                    now[it] ?: 0,
                )
            }
            val old = before[""] ?: 0
            val new = now[""] ?: 0
            return (folders + Change("", old, new, new - old - folders.sumOf { it.bytes }, rest = true)).filter {
                abs(
                    it.bytes,
                ) >= SHOWN
            }.sortedByDescending { abs(it.bytes) }
        }

        /**
         * Zoekt zo diep mogelijk welke mappen het verschil maken. Zit de groei verspreid over veel kleine plekken in een map,
         * dan staat die map er zelf. Alles telt precies één keer.
         */
        fun causes(before: Map<String, Long>, now: Map<String, Long>, smallest: Long = Sizes.SMALLEST): List<Change> {
            val inside = HashMap<String, MutableList<String>>()
            for (folder in before.keys + now.keys) {
                if (folder.isNotEmpty()) {
                    inside.getOrPut(
                        folder.substringBeforeLast('/', ""),
                    ) { ArrayList() }.add(folder)
                }
            }
            fun find(folder: String): List<Change> {
                val old = before[folder] ?: 0
                val new = now[folder] ?: 0
                val change = Change(folder, old, new)
                // Van een map die op één moment ontbreekt, is alleen bekend dat hij toen kleiner was dan de ondergrens.
                if ('/' in folder && (folder !in before || folder !in now) &&
                    maxOf(old, new) < 2 * smallest
                ) {
                    return emptyList()
                }
                val deeper = inside[folder].orEmpty().flatMap(::find)
                if (folder.isNotEmpty() && abs(change.bytes) >= smallest && deeper.none {
                        abs(it.bytes) >= abs(
                            change.bytes,
                        ) * .3
                    }
                ) {
                    return listOf(change)
                }
                val rest = change.bytes - deeper.sumOf { it.bytes }
                return if (abs(rest) >= smallest) deeper + Change(folder, old, new, rest, rest = true) else deeper
            }
            return find("").sortedByDescending { abs(it.bytes) }
        }
    }
}
