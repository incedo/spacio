package com.incedo.spacio.core

/** De vijf controles uit het productvoorstel, in vaste volgorde. */
enum class ArchiveStep(val title: Message) {
    Destination(msg("step.destination")),
    Copy(msg("step.copy")),
    Verify(msg("step.verify")),
    Backup(msg("step.backup")),
    Confirm(
        msg("step.confirm"),
    ),
}

enum class TaskState(val label: Message) {
    Waiting(msg("task.waiting")),
    Running(msg("task.running")),
    WaitingForBackup(msg("task.waiting_for_backup")),
    Ready(msg("task.ready")),
    Failed(msg("task.failed")),
    Done(msg("task.done")),
}

data class ArchiveTask(
    val id: Long,
    val source: String,
    val size: Long,
    val modifiedNanos: Long,
    val fileId: String,
    val nasPath: String? = null,
    val hash: String? = null,
    val backupPath: String? = null,
    /** Aantal afgeronde stappen, 0 tot en met 5. */
    val stepsDone: Int = 0,
    val state: TaskState = TaskState.Waiting,
    val message: Message? = null,
    val finishedAtMillis: Long? = null,
) {
    val name: String get() = source.substringAfterLast('/')
}
