package com.incedo.spacio.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path

/** Vindt projecten waar al maanden niet aan gewerkt is, en zegt of alles daaruit ook online staat. */
internal class QuietProjects(private val home: String, private val meter: FolderMeter, private val now: () -> Long) {
    /**
     * Projecten met een eigen git-map waar al maanden niets gebeurde. Zit er nog een project of werkkopie in, dan
     * blijft de map buiten beeld.
     */
    suspend fun find(walk: ProjectFinder.Walk, parts: List<CleanItem>): List<CleanItem> = coroutineScope {
        if (!GitCheck.available) return@coroutineScope emptyList()
        val roots = (walk.repositories + walk.worktrees).map { it.path }
        val general = listOf("Desktop", "Documents", "Downloads").map { "$home/$it" }
        walk.repositories.filter { project ->
            project.path !in general && roots.none {
                it != project.path && isWithin(it, project.path)
            }
        }.map { project ->
            async {
                val last = maxOf(project.newest.get(), GitCheck.lastAction(Path(project.path)))
                if (last == 0L || now() - last < QUIET_DAYS * DAY_MILLIS) return@async null
                val size = meter.measure(project.path)
                // Pakketten en bouwresultaten staan al apart in de lijst en tellen maar één keer mee.
                val apart = parts.filter { isWithin(it.path, project.path) }.sumOf { it.bytes }
                quietItem(project.path, (size.bytes - apart).coerceAtLeast(0), size.files, last, size.inCloud)
            }
        }.awaitAll().filterNotNull()
    }

    /** Beoordeelt een project opnieuw met de gegevens van een eerdere keer. */
    suspend fun recognize(item: CleanItem): CleanItem? = quietItem(
        item.path,
        item.bytes,
        item.fileCount,
        maxOf(item.lastUsedMillis ?: 0, GitCheck.lastAction(Path(item.path))),
        meter.measure(item.path).inCloud,
    )

    private fun quietItem(path: String, bytes: Long, files: Int, last: Long, inCloud: Boolean): CleanItem? {
        val days = (now() - last) / DAY_MILLIS
        if (days < QUIET_DAYS || !Path(path, ".git").isPlainDirectory()) return null
        // Git zou de inhoud van bestanden in iCloud eerst downloaden.
        val state = if (inCloud) null else GitCheck.of(Path(path))
        val onlyHere = state?.let {
            listOfNotNull(
                msg("quiet.files", it.openFiles).takeIf { _ -> it.openFiles > 0 },
                msg("quiet.commits", it.unpushed).takeIf { _ -> it.unpushed > 0 },
                msg("quiet.stashes", it.stashes).takeIf { _ -> it.stashes > 0 },
            )
        }.orEmpty()
        val forgotten = state?.ignored.orEmpty()
        val first = forgotten.take(3).joinToString(", ")
        val names = if (forgotten.size > 3) msg("and_more", first, forgotten.size - 3) else plain(first)
        return CleanItem(
            path = path, group = CleanGroup.QuietProjects, title = plain(path.substringAfterLast('/')),
            what = when {
                state == null -> msg("quiet.unknown")
                state.online == null -> msg("quiet.only_here")
                state.complete -> msg("quiet.online", state.online)
                else -> msg("quiet.not_all_online", state.online)
            },
            effect = if (state?.complete == true) {
                msg("quiet.effect.online")
            } else {
                msg("quiet.effect.only_here")
            },
            safety = Safety.Check, bytes = bytes, fileCount = files, lastUsedMillis = last,
            comeBack = state?.takeIf { it.complete }?.cloneUrl?.let { "git clone $it" },
            caution = listOfNotNull(
                msg("partly_in_cloud").takeIf { inCloud },
                msg("quiet.submodules").takeIf { Files.exists(Path(path, ".gitmodules")) },
                joined(onlyHere, ", ")?.let { msg("quiet.here", it) },
                msg("quiet.ignored", names).takeIf { forgotten.isNotEmpty() },
            ).let(::joined),
        )
    }

    private companion object {
        const val QUIET_DAYS = 90L
    }
}
