package com.incedo.spacio.core

/** Soorten bestanden die zonder veel last op een NAS kunnen staan. [sure] is false als alleen de gebruiker dat kan beoordelen. */
enum class MoveKind(val label: Message, val why: Message, val sure: Boolean = true) {
    Videos(msg("move.videos"), msg("move.videos.why")),
    Exports(msg("move.exports"), msg("move.exports.why")),
    Installers(msg("group.installers"), msg("move.installers.why")),
    Archives(msg("move.archives"), msg("move.archives.why")),
    Media(msg("move.media"), msg("move.media.why")),
    Documents(msg("move.documents"), msg("move.documents.why")),
    Other(msg("move.other"), msg("move.other.why"), sure = false),
}

/** Wat bewust op de Mac blijft. */
enum class StayReason(val label: Message, val why: Message) {
    Synced(msg("stay.synced"), msg("stay.synced.why")),
    Libraries(msg("stay.libraries"), msg("stay.libraries.why")),
    Projects(msg("stay.projects"), msg("stay.projects.why")),
    Databases(msg("stay.databases"), msg("stay.databases.why")),
}

data class MoveItem(val file: FileEntry, val kind: MoveKind, val lastUsedMillis: Long, val onNas: Boolean)

data class NasProposal(val items: List<MoveItem>, val stays: List<Pair<StayReason, Long>>) {
    val bytes: Long = items.filter { it.kind.sure }.sumOf { it.file.allocated }
    val groups: List<Pair<MoveKind, List<MoveItem>>> = items.groupBy { it.kind }.toList()
        .sortedWith(
            compareByDescending<Pair<MoveKind, List<MoveItem>>> { it.first.sure }.thenByDescending { (_, items) ->
                items.sumOf { it.file.allocated }
            },
        )

    companion object {
        /** Onder deze grootte levert verplaatsen te weinig op om je mee lastig te vallen. */
        const val MIN_BYTES = 100_000_000L

        private val databases = setOf(
            "db", "db3", "sqlite", "sqlite3", "realm", "mdb", "accdb", "mdf", "ldf", "ibd", "dbf", "duckdb", "pst", "ost", "olm", "mbox", "lrcat",
            "vmdk", "vdi", "vhd", "vhdx", "qcow", "qcow2", "hdd", "img", "raw", "sparseimage", "gguf", "ggml", "safetensors", "ckpt", "pt", "pth", "onnx",
        )
        private val unfinished =
            setOf("crdownload", "download", "part", "partial", "torrent", "tmp", "wal", "shm", "lock")
        private val installers = setOf("dmg", "pkg", "xip", "iso", "ipsw", "mpkg", "msi", "exe")
        private val exportFolders = setOf("export", "exports", "render", "renders", "rendered")

        private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

        private fun kindOf(file: FileEntry): MoveKind {
            val media = file.kind == FileKind.Video || file.kind == FileKind.Audio || file.kind == FileKind.Photo
            return when {
                extension(file.name) in installers -> MoveKind.Installers
                media && file.parent.split('/').any { it.lowercase() in exportFolders } -> MoveKind.Exports
                file.kind == FileKind.Video -> MoveKind.Videos
                media -> MoveKind.Media
                file.kind == FileKind.Archive || extension(file.name) in setOf("tbz", "txz", "zst") -> MoveKind.Archives
                file.kind == FileKind.Document -> MoveKind.Documents
                else -> MoveKind.Other
            }
        }

        /**
         * Maakt het voorstel. [lastUsed] geeft per bestand wanneer het voor het laatst geopend, gewijzigd of op deze Mac gezet is
         * en wordt alleen gevraagd voor bestanden die verder aan alles voldoen. Er wordt niets gekozen of verplaatst.
         */
        fun of(
            scan: ScanResult,
            comparison: Comparison,
            rules: Rules,
            home: String,
            lastUsed: (FileEntry) -> Long,
        ): NasProposal {
            val projects = HashMap<String, Boolean>()
            fun inProject(folder: String): Boolean = projects.getOrPut(folder) {
                folder in scan.projects || '/' in folder.drop(1) && inProject(folder.substringBeforeLast('/'))
            }
            // Mappen waarin Muziek en TV zelf hun bestanden beheren.
            val managed = listOf("Music/Music", "Music/iTunes", "Movies/TV", "Music/Audio Music Apps").map {
                "$home/$it"
            }
            val extras =
                comparison.duplicates.flatMap { group -> group.files.filter { it != group.suggestedKeep } }.mapTo(
                    HashSet(),
                ) { it.path }
            fun stay(path: String, protection: Protection?): StayReason? = when {
                protection == Protection.Synced || protection == Protection.CloudOnly -> StayReason.Synced

                protection == Protection.ManagedLibrary || protection == Protection.System || managed.any {
                    isWithin(
                        path,
                        it,
                    )
                } -> StayReason.Libraries

                protection == Protection.ProjectInternals || inProject(path.substringBeforeLast('/')) -> StayReason.Projects

                extension(path.substringAfterLast('/')) in databases -> StayReason.Databases

                else -> null
            }

            val stays = HashMap<StayReason, Long>()
            val items = ArrayList<MoveItem>()
            val minimum = minOf(rules.filter.minBytes, MIN_BYTES)
            for (file in scan.counted) {
                val reason = stay(file.path, file.protection)
                if (reason != null) {
                    stays.merge(reason, file.allocated, Long::plus)
                    continue
                }
                if (file.size < minimum || rules.ageDays(file) < rules.filter.minAgeDays ||
                    extension(file.name) in unfinished
                ) {
                    continue
                }
                // Een dubbel exemplaar hoef je niet te verplaatsen, dat kan weg. Alleen het exemplaar dat blijft telt mee.
                if (rules.selectionBlocker(file) != null || file.path in extras) continue
                val used = maxOf(lastUsed(file), file.modifiedMillis)
                if (rules.nowMillis - used < rules.filter.minAgeDays * DAY_MILLIS) continue
                items += MoveItem(file, kindOf(file), used, file.path in comparison.nasCopies)
            }
            for ((folder, small) in scan.small) {
                stay("$folder/x", scan.smallProtection(folder, home))?.let {
                    stays.merge(
                        it,
                        small.bytes,
                        Long::plus,
                    )
                }
            }
            return NasProposal(
                items.sortedByDescending { it.file.allocated },
                StayReason.entries.mapNotNull { reason -> stays[reason]?.let { reason to it } },
            )
        }

        private fun ScanResult.smallProtection(folder: String, home: String): Protection? =
            PathProtection.of("$folder/x", home) ?: if (synced.any { isWithin(folder, it) }) Protection.Synced else null
    }
}
