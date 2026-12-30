package com.incedo.spacio.core

enum class PlanAction(val label: Message) {
    OnNas(msg("plan.on_nas")),
    CopyFirst(msg("plan.copy_first")),
    Duplicate(msg("plan.duplicate")),
}

data class PlanItem(val file: FileEntry, val action: PlanAction)

object Plan {
    /** Eerst wat al op de NAS staat, dan wat nog gekopieerd moet worden, dan dubbele bestanden. Elk van groot naar klein. */
    fun candidates(scan: ScanResult, comparison: Comparison, groups: Map<String, Group>): List<PlanItem> =
        scan.counted.mapNotNull { file ->
            when (groups[file.path]) {
                Group.Nas -> PlanItem(
                    file,
                    if (file.path in comparison.nasCopies) PlanAction.OnNas else PlanAction.CopyFirst,
                )

                Group.Duplicate -> PlanItem(file, PlanAction.Duplicate)

                else -> null
            }
        }.sortedWith(compareBy<PlanItem> { it.action }.thenByDescending { it.file.allocated })

    /** Hoeveel bestanden van boven af genoeg zijn voor [goal]. */
    fun needed(items: List<PlanItem>, goal: Long): Int {
        var sum = 0L
        items.forEachIndexed { i, item ->
            if (sum >= goal) return i
            sum += item.file.allocated
        }
        return items.size
    }
}

enum class SideState(val sign: String, val label: Message) {
    Identical("=", msg("verification.identical")),
    OnlyMac("→", msg("side.only_mac")),
    Different(
        "≠",
        msg("side.different"),
    ),
    OnlyNas("←", msg("side.only_nas")),
}

data class SideRow(val state: SideState, val mac: FileEntry?, val nas: FileEntry?)

object SideBySide {
    /** Zet de gekozen Mac-bestanden naast de NAS, plus wat in dezelfde NAS-mappen staat en op de Mac ontbreekt. */
    fun rows(files: List<FileEntry>, scan: ScanResult, comparison: Comparison, nasRoot: String?): List<SideRow> {
        val nasByPath = comparison.nasFiles.associateBy { it.path }
        fun onNas(path: String) = nasRoot?.let { it.trimEnd('/') + path.removePrefix(scan.root.trimEnd('/')) }
        val rows = files.map { file ->
            val copy = comparison.nasCopies[file.path]?.let { nasByPath[it] }
            val samePlace = onNas(file.path)?.let { nasByPath[it] }
            when {
                copy != null -> SideRow(SideState.Identical, file, copy)
                samePlace != null -> SideRow(SideState.Different, file, samePlace)
                else -> SideRow(SideState.OnlyMac, file, null)
            }
        }
        val used = rows.mapNotNullTo(HashSet()) { it.nas?.path }
        val local = scan.files.mapTo(HashSet()) { onNas(it.path) }
        val folders = files.mapNotNullTo(HashSet()) { onNas(it.parent) }
        val missing = comparison.nasFiles.filter {
            it.parent in folders && it.path !in used && it.path !in local &&
                !it.name.startsWith(
                    ".",
                )
        }
        return rows.sortedByDescending { it.mac!!.allocated } + missing.map { SideRow(SideState.OnlyNas, null, it) }
    }
}
