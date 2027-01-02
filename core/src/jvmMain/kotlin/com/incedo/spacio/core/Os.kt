package com.incedo.spacio.core

import kotlin.io.path.Path
import kotlin.io.path.invariantSeparatorsPathString

/** Het systeem waar de app op draait. Alles wat per systeem anders is, kijkt hier. */
enum class Os {
    Mac,
    Windows,
    Linux,
    ;

    /** Apps met hun gegevens tellen, verwijderen en parkeren kan de app alleen nog op de Mac. */
    val countsApps: Boolean get() = this == Mac

    /** Ruimte delen gebruikt klonen van APFS. */
    val sharesSpace: Boolean get() = this == Mac

    companion object {
        val current: Os = of(System.getProperty("os.name"))

        /** De thuismap, met schuine strepen zoals de app alle paden bewaart. */
        val home: String get() = Path(System.getProperty("user.home")).slashed()

        internal fun of(name: String): Os = when {
            name.startsWith("Mac") -> Mac
            name.startsWith("Windows") -> Windows
            else -> Linux
        }

        /** De map waar de app zijn eigen gegevens bewaart. */
        fun dataFolder(
            home: String,
            os: Os = current,
            setting: (String) -> String? = System::getenv,
        ): java.nio.file.Path {
            val base = when (os) {
                Mac -> Path(home, "Library", "Application Support")

                Windows -> setting("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(::Path)
                    ?: Path(home, "AppData", "Local")

                // Een relatief pad telt volgens de afspraak van freedesktop.org niet.
                Linux -> setting("XDG_DATA_HOME")?.takeIf { it.startsWith("/") }?.let(::Path)
                    ?: Path(home, ".local", "share")
            }
            return base.resolve("com.incedo.spacio")
        }
    }
}

/** Het pad zoals de app het overal bewaart en vergelijkt: met / tussen de mappen, ook op Windows. */
fun java.nio.file.Path.slashed(): String = invariantSeparatorsPathString
