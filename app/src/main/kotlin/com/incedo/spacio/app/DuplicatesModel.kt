package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.Archiver
import com.incedo.spacio.core.CheckFailed
import com.incedo.spacio.core.Comparison
import com.incedo.spacio.core.DuplicateGroup
import com.incedo.spacio.core.FileEntry
import com.incedo.spacio.core.msg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path

/** Dubbele en gelijkende bestanden: wat de gebruiker koos en wat daarmee gebeurt. */
class DuplicatesModel(
    private val tasks: Tasks,
    private val settings: Settings,
    private val archiver: Archiver,
    private val cleaning: CleanupModel,
    private val comparison: () -> Comparison,
    private val forget: (String) -> Unit,
    private val onShared: (FileEntry) -> Unit,
) {
    /** Per groep dubbele bestanden het pad dat blijft, zodra de gebruiker gekozen heeft. */
    var choices by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    fun choose(group: DuplicateGroup, keepPath: String?) {
        choices =
            if (keepPath == null) choices - group.hash else choices + (group.hash to keepPath)
    }

    fun chooseSuggested() {
        choices =
            comparison().duplicates.filter { it.extraBytes > 0 }.associate { it.hash to it.suggestedKeep.path }
    }

    fun clear() {
        choices = emptyMap()
    }

    /** De kopieën die weg zouden gaan bij de gemaakte keuzes, met het exemplaar dat blijft. */
    fun chosen(): List<Pair<FileEntry, FileEntry>> = comparison().duplicates.flatMap { group ->
        val keep = group.files.find { it.path == choices[group.hash] } ?: return@flatMap emptyList()
        group.files.filter { it != keep && settings.rules.cleanupBlocker(it) == null }.map { it to keep }
    }

    /** Verplaatst na toestemming de getoonde [extras] naar de prullenmand. Elk paar wordt eerst opnieuw vergeleken. */
    fun trash(extras: List<Pair<FileEntry, FileEntry>>) = tasks.start(msg("task.compare_copies")) {
        val problems = tasks.each(extras) { (extra, keep) ->
            tasks.report(msg("task.compare_again", extra.name))
            archiver.trashDuplicate(extra, keep, settings.rules)
            forget(extra.path)
        }
        tasks.message = problems ?: msg("task.duplicates_done")
    }

    /** Verplaatst één van twee gelijkende foto's of video's, op verzoek van de gebruiker. */
    fun trashSimilar(file: FileEntry) = tasks.start(msg("to_trash", file.name)) {
        // Het getoonde paar kan van een vorige keer zijn. Verdween de andere intussen, dan is dit misschien de laatste.
        val others = comparison().similar.mapNotNull { pair ->
            when (file.path) {
                pair.first.path -> pair.second
                pair.second.path -> pair.first
                else -> null
            }
        }
        if (others.isNotEmpty() &&
            !withContext(Dispatchers.IO) { others.any { Files.exists(Path(it.path)) } }
        ) {
            throw CheckFailed(msg("task.other_gone", file.name))
        }
        cleaning.trashFile(file)
        forget(file.path)
        cleaning.readRemovals()
    }

    /** Laat de getoonde [extras] hun inhoud delen met het exemplaar ernaast. Alle bestanden blijven op hun plek. */
    fun share(extras: List<Pair<FileEntry, FileEntry>>) = tasks.start(msg("task.sharing")) {
        val problems = tasks.each(extras) { (extra, keep) ->
            tasks.report(msg("task.share_one", extra.name))
            archiver.shareDuplicate(extra, keep, settings.rules)
            onShared(extra)
        }
        tasks.message = problems ?: msg("task.shared")
    }

    /** Laat keuzes vallen voor groepen die er niet meer zijn. */
    internal fun prune() {
        choices = choices.filterKeys { hash -> comparison().duplicates.any { it.hash == hash } }
    }
}
