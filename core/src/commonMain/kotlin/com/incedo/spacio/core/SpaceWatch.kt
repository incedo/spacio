package com.incedo.spacio.core

/** Hoeveel er vrij is op de schijf. In [free] zit ook [purgeable]: wat macOS zelf vrijmaakt als dat nodig is. */
data class DiskSpace(val total: Long, val free: Long, val purgeable: Long = 0) {
    /** Alleen wat nu echt vrij is, zodat de waarschuwing niet te laat komt. */
    val freeShare: Double get() = if (total <= 0) 1.0 else (free - purgeable).toDouble() / total

    /** Onder de 10% kan een Mac trager worden en kunnen updates mislukken. */
    val isLow: Boolean get() = freeShare < LOW

    companion object {
        const val LOW = 0.10
    }
}

/** Waarschuwt één keer als de schijf vol raakt, en pas weer als er tussendoor echt ruimte is vrijgekomen. */
class SpaceWatch {
    private var warned = false

    fun shouldWarn(space: DiskSpace): Boolean {
        if (space.freeShare > DiskSpace.LOW + 0.02) warned = false
        if (!space.isLow || warned) return false
        warned = true
        return true
    }
}
