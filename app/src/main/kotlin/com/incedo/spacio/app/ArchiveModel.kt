package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.ArchiveTask
import com.incedo.spacio.core.Archiver
import com.incedo.spacio.core.CheckFailed
import com.incedo.spacio.core.FileEntry
import com.incedo.spacio.core.Fingerprint
import com.incedo.spacio.core.NoAnswerException
import com.incedo.spacio.core.Places
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.TaskState
import com.incedo.spacio.core.TimeLimit
import com.incedo.spacio.core.msg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path

/** De wachtrij van bestanden die gecontroleerd naar de NAS gaan, en het terughalen daarvan. */
class ArchiveModel(
    private val scope: CoroutineScope,
    private val tasks: Tasks,
    private val settings: Settings,
    private val store: Store,
    private val archiver: Archiver,
    private val knownCopy: (String) -> String?,
    private val onQueued: (List<FileEntry>) -> Unit,
    private val onArchived: (String) -> Unit,
) {
    var list by mutableStateOf(store.tasks())
        private set

    /** Leest de wachtrij opnieuw uit het register. */
    internal fun reload() {
        list = store.tasks()
    }

    /** Zet bestanden in de wachtrij en begint met kopiëren en controleren. De bronnen blijven staan. */
    fun prepare(chosen: List<FileEntry>) {
        if (chosen.isEmpty()) return
        tasks.start(msg("button.prepare_archive")) {
            withContext(Dispatchers.IO) {
                for (file in chosen) {
                    val current = Fingerprint.of(Path(file.path))
                    if (current == null || !current.matches(file)) {
                        throw CheckFailed(msg("changed_since_scan", file.name))
                    }
                    store.addTask(file.path, current)
                }
            }
            onQueued(chosen)
            runQueue()
        }
    }

    /** Controleert alle open taken opnieuw, bijvoorbeeld nadat de back-up gedraaid heeft. */
    fun recheck() = tasks.start(msg("task.recheck")) { runQueue() }

    /** De laatste stap, na toestemming van de gebruiker voor precies deze taak. */
    fun confirm(task: ArchiveTask) = tasks.start(msg("task.last_check", task.name)) {
        val result = archiver.confirm(task, places(), settings.rules)
        list = store.tasks()
        if (result.state == TaskState.Done) onArchived(task.source) else tasks.message = result.message
    }

    fun remove(task: ArchiveTask) {
        if (tasks.isBusy) return
        store.removeTask(task.id)
        list = store.tasks()
    }

    fun restore(task: ArchiveTask, folder: Path) = tasks.start(msg("task.bring_back", task.name)) {
        val target = archiver.restore(task, folder)
        tasks.message = msg("task.brought_back", target.toString())
    }

    private suspend fun runQueue() {
        list = store.tasks()
        for (task in list.filter { it.state != TaskState.Done }) {
            tasks.report(msg("task.check", task.name))
            val result = archiver.prepare(task, places(), knownCopy(task.source)) { update ->
                scope.launch {
                    show(update)
                }
            }
            // Is de NAS weg, dan heeft de rest proberen geen zin. Die taken blijven klaarstaan.
            val nas = settings.folders[Folder.Nas]
            if (result.state == TaskState.Failed && nas != null && !answers(nas)) {
                list = store.tasks()
                throw CheckFailed(msg("task.nas_lost"))
            }
        }
        list = store.tasks()
    }

    private fun show(update: ArchiveTask) {
        list = list.map { if (it.id == update.id) update else it }
    }

    private suspend fun answers(folder: String): Boolean = try {
        TimeLimit.run(folder, 8_000) { Files.isDirectory(Path(folder)) }
    } catch (_: NoAnswerException) {
        false
    }

    private fun places() = Places(
        mac = Path(settings.folders[Folder.Mac] ?: throw CheckFailed(msg("scan.need_mac"))),
        nas = settings.folders[Folder.Nas]?.let(::Path),
        backup = settings.folders[Folder.Backup]?.let(::Path),
    )
}
