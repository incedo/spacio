package com.incedo.spacio.core

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.Path

/** Wat de app in de prullenmand legde: het overzicht daarvan, en het terugzetten. */
internal class TrashLog(
    private val store: Store,
    private val trash: Trash,
    private val openFiles: () -> List<OpenFile>,
) {
    /**
     * Zet iets terug uit de prullenmand. Overschrijft nooit wat er intussen staat. Alleen een bestand met precies
     * dezelfde inhoud, zoals na ruimte delen, wisselt van plek: dat gaat dan zelf naar de prullenmand.
     */
    suspend fun undo(removal: Removal) {
        val source = Path(removal.trashedPath)
        val target = Path(removal.path)
        val inTheWay = Files.exists(target, LinkOption.NOFOLLOW_LINKS)
        if (inTheWay && !sameFile(source, target)) throw CheckFailed(msg("undo.occupied", removal.title))
        try {
            Files.createDirectories(target.parent)
            val aside = if (inTheWay) trash.move(target) ?: throw IOException("De prullenmand weigerde $target") else null
            try {
                Files.move(source, target)
            } catch (failure: IOException) {
                aside?.let {
                    Files.move(it, target)
                    trash.restored(it)
                }
                throw failure
            }
        } catch (_: java.nio.file.NoSuchFileException) {
            throw CheckFailed(msg("undo.gone", removal.title))
        } catch (_: IOException) {
            throw CheckFailed(msg("undo.refused", source.fileName))
        }
        trash.restored(source)
        store.deleteRemoval(removal.id)
    }

    /** Gewone bestanden met dezelfde inhoud, waar op dit moment niemand in schrijft. */
    private suspend fun sameFile(source: Path, target: Path): Boolean {
        val before = Fingerprint.of(target) ?: return false
        if (Fingerprint.of(source) == null || OpenFiles.writer(target.toString(), openFiles()) != null) return false
        val same = try {
            Content.sameBytes(source, target)
        } catch (_: IOException) {
            false
        }
        return same && Fingerprint.of(target) == before
    }

    /** Alleen wat nog in de prullenmand ligt. Wat daar weg is, kan niet meer terug en verdwijnt uit het overzicht. */
    fun removals(): List<Removal> = store.removals().filter { removal ->
        val trashed = Path(removal.trashedPath)
        // Alleen vergeten wat zeker weg is. Zonder toegang, of met de schijf los, blijft het onthouden.
        if (Files.notExists(trashed, LinkOption.NOFOLLOW_LINKS) &&
            Files.isReadable(trashed.parent)
        ) {
            store.deleteRemoval(removal.id)
        }
        Files.exists(trashed, LinkOption.NOFOLLOW_LINKS)
    }
}
