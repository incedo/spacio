package com.incedo.spacio.core

enum class NasStatus(val label: Message) {
    Copy(msg("nas.copy")),
    NoCopy(msg("nas.no_copy")),
    Unknown(
        msg("nas.unknown"),
    ),
}

fun Comparison.nasStatus(file: FileEntry): NasStatus = when {
    file.path in nasCopies -> NasStatus.Copy
    !nasChecked || file.path in uncertainPaths -> NasStatus.Unknown
    else -> NasStatus.NoCopy
}

data class ViewFilter(
    val query: String = "",
    val minBytes: Long = 0,
    val minAgeDays: Int = 0,
    val nas: NasStatus? = null,
    val sort: Sort? = null,
) {
    val isActive: Boolean get() = this != ViewFilter()
}

/**
 * Een map of bestand met alles eronder opgeteld. De tegelkaart en de lijst tekenen allebei deze boom,
 * zodat ze altijd dezelfde bestanden en groottes tonen.
 */
class Node internal constructor(
    val path: String,
    val file: FileEntry?,
    val lockedReason: Message?,
    children: List<Node>,
    /** Gevuld als dit de kleine bestanden van een map samen zijn. */
    private val small: SmallFiles? = null,
) {
    val name: String get() = path.substringAfterLast('/')
    val isFolder: Boolean get() = file == null && small == null
    val isSmallFiles: Boolean get() = small != null
    val children: List<Node> = children.sortedWith(compareByDescending<Node> { it.bytes }.thenBy { it.name })
    val bytes: Long = file?.allocated ?: small?.bytes ?: children.sumOf { it.bytes }
    val fileCount: Int = if (file != null) 1 else small?.count ?: children.sumOf { it.fileCount }

    /** Of de gebruiker (een deel van) deze tak mag kiezen om te archiveren. */
    val selectable: Boolean = if (file != null) lockedReason == null else children.any { it.selectable }

    fun selectableFiles(): List<FileEntry> = when {
        !selectable -> emptyList()
        file != null -> listOf(file)
        else -> children.flatMap { it.selectableFiles() }
    }

    /** Hoeveel bestanden de gebruiker hier kan kiezen. */
    val selectableCount: Int = if (!selectable) {
        0
    } else if (file != null) {
        1
    } else {
        children.sumOf { it.selectableCount }
    }

    private var countedFor: Set<String>? = null
    private var counted = 0

    /** Hoeveel daarvan gekozen zijn. Onthoudt het antwoord, want elke tegel vraagt dit bij elke tekening. Alleen voor het scherm. */
    fun chosenCount(selection: Set<String>): Int {
        if (selectableCount == 0 || selection.isEmpty()) return 0
        if (file != null) return if (path in selection) 1 else 0
        if (countedFor !== selection) {
            counted = children.sumOf { it.chosenCount(selection) }
            countedFor = selection
        }
        return counted
    }

    fun find(target: String): Node? {
        var node = this
        while (node.path != target) {
            val start = node.path.trimEnd('/').length
            if (!target.startsWith(node.path) || target.length <= start || target[start] != '/') return null
            val end = target.indexOf('/', start + 1).let { if (it < 0) target.length else it }
            node = node.children.find { it.path.length == end && target.startsWith(it.path) } ?: return null
        }
        return node
    }
}

object FileTree {
    /** Het laatste deel van het pad van zo'n groep. Het scherm toont er een vertaalde naam voor. */
    const val SMALL_FILES = "*"

    private class Folder(val path: String) {
        val folders = ArrayList<Folder>()
        val files = ArrayList<FileEntry>()
        var small: SmallFiles? = null
    }

    fun build(scan: ScanResult, comparison: Comparison, rules: Rules, filter: ViewFilter = ViewFilter()): Node {
        val root = Folder(scan.root)
        val prefix = scan.root.trimEnd('/') + "/"
        val query = filter.query.trim()
        val known = HashMap<String, Folder>()
        fun folder(relative: String): Folder = if (relative.isEmpty()) {
            root
        } else {
            known[relative] ?: Folder(
                root.path.trimEnd('/') + "/" + relative,
            ).also {
                known[relative] = it
                folder(relative.substringBeforeLast('/', "")).folders += it
            }
        }
        for (file in scan.counted) {
            val relative = file.path.removePrefix(prefix)
            if (query.isNotEmpty() && !relative.contains(query, ignoreCase = true)) continue
            if (file.allocated < filter.minBytes || rules.ageDays(file) < filter.minAgeDays) continue
            if (filter.sort != null && Sort.of(file) != filter.sort) continue
            if (filter.nas != null && comparison.nasStatus(file) != filter.nas) continue
            folder(relative.substringBeforeLast('/', "")).files += file
        }
        // Van kleine bestanden is niet bekend hoe ze heten of hoe oud ze zijn, dus een filter laat ze weg.
        if (!filter.isActive) {
            for ((path, small) in scan.small) {
                folder(if (path == scan.root) "" else path.removePrefix(prefix)).small =
                    small
            }
        }
        return node(root, rules)
    }

    private fun node(folder: Folder, rules: Rules): Node {
        val children = folder.folders.map { node(it, rules) } +
            folder.files.map { Node(it.path, it, rules.selectionBlocker(it), emptyList()) } +
            listOfNotNull(
                folder.small?.let {
                    Node(
                        folder.path + "/" + SMALL_FILES,
                        null,
                        msg("small_files.locked"),
                        emptyList(),
                        it,
                    )
                },
            )
        val reasons = children.mapTo(HashSet()) { it.lockedReason }
        return Node(folder.path, null, reasons.singleOrNull(), children)
    }
}

/** Een rechthoek op de kaart, met waarden van 0 tot 1. */
data class Area(val x: Double, val y: Double, val width: Double, val height: Double)

/** Verdeelt een vlak naar verhouding van [weights] in zo vierkant mogelijke tegels. De gewichten lopen af. */
fun treemap(weights: List<Double>, width: Double, height: Double): List<Area> {
    val total = weights.sum()
    if (total <= 0 || width <= 0 || height <= 0) return emptyList()
    val scaled = weights.map { it / total * width * height }
    val result = ArrayList<Area>(weights.size)
    var x = 0.0
    var y = 0.0
    var w = width
    var h = height
    var start = 0
    while (start < scaled.size) {
        val side = minOf(w, h)
        fun worst(end: Int): Double {
            val sum = scaled.subList(start, end).sum()
            val thickness = sum / side
            return (start until end).maxOf {
                maxOf(
                    thickness * thickness / scaled[it],
                    scaled[it] / (thickness * thickness),
                )
            }
        }
        var end = start + 1
        while (end < scaled.size && worst(end + 1) <= worst(end)) end++
        val thickness = scaled.subList(start, end).sum() / side
        var offset = 0.0
        for (i in start until end) {
            val length = scaled[i] / thickness
            result += if (w >= h) Area(x, y + offset, thickness, length) else Area(x + offset, y, length, thickness)
            offset += length
        }
        if (w >= h) {
            x += thickness
            w -= thickness
        } else {
            y += thickness
            h -= thickness
        }
        start = end
    }
    return result.map { Area(it.x / width, it.y / height, it.width / width, it.height / height) }
}

/** Een stuk van een ring, in graden vanaf boven. [node] is null voor wat te klein is om los te tonen. [rank] is de plek van zijn map in de binnenste ring. */
data class Arc(val node: Node?, val level: Int, val start: Double, val sweep: Double, val rank: Int, val bytes: Long)

/** De onderdelen van [folder] als ringen: binnenin zijn mappen, daarbuiten wat daar weer in zit. Smalle stukjes gaan samen in één boog. */
fun rings(folder: Node, levels: Int = 3, minimumDegrees: Double = 1.5): List<Arc> = buildList {
    if (folder.bytes <= 0) return@buildList
    val perByte = 360.0 / folder.bytes
    fun add(parent: Node, level: Int, from: Double, rank: Int) {
        var at = from
        val (shown, tiny) = parent.children.filter { it.bytes > 0 }.partition { it.bytes * perByte >= minimumDegrees }
        shown.forEachIndexed { i, child ->
            val sweep = child.bytes * perByte
            val top = if (level == 0) i else rank
            add(Arc(child, level, at, sweep, top, child.bytes))
            if (level + 1 < levels) add(child, level + 1, at, top)
            at += sweep
        }
        val rest = tiny.sumOf { it.bytes }
        if (rest > 0) add(Arc(null, level, at, rest * perByte, if (level == 0) shown.size else rank, rest))
    }
    add(folder, 0, 0.0, 0)
}
