package com.incedo.spacio.core

/** De vijf controles uit het productvoorstel, in vaste volgorde. */
enum class ArchiveStep(val title: String) {
    Destination("Bestemming"), Copy("Kopie"), Verify("Verificatie"), Backup("Back-up"), Confirm("Bevestiging")
}

enum class TaskState(val label: String) {
    Waiting("Wacht op controle"),
    Running("Bezig"),
    WaitingForBackup("Wacht op back-up"),
    Ready("Klaar voor bevestiging"),
    Failed("Gestopt"),
    Done("In de prullenmand"),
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
    val message: String = "",
    val finishedAtMillis: Long? = null,
) {
    val name: String get() = source.substringAfterLast('/')
}
