package com.incedo.spacio.core

import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/** De lokale index in SQLite: instellingen, vastgezette mappen, inhoudshashes en het archiefregister. */
class Store(file: Path) :
    HashCache,
    AutoCloseable {
    private val db: Connection

    /** Of dit register bij deze start gemaakt is. Anders heeft iemand de app al eerder gebruikt. */
    val isNew: Boolean

    init {
        Files.createDirectories(file.parent)
        db = DriverManager.getConnection("jdbc:sqlite:$file")
        isNew = db.metaData.getTables(null, null, "setting", null).use { !it.next() }
        db.createStatement().use {
            it.execute("PRAGMA journal_mode=WAL")
            it.execute("CREATE TABLE IF NOT EXISTS setting (name TEXT PRIMARY KEY, value TEXT NOT NULL)")
            it.execute("CREATE TABLE IF NOT EXISTS pin (path TEXT PRIMARY KEY)")
            it.execute(
                "CREATE TABLE IF NOT EXISTS frozen (id TEXT PRIMARY KEY, at INTEGER NOT NULL, content TEXT NOT NULL)",
            )
            it.execute(
                "CREATE TABLE IF NOT EXISTS hash (path TEXT PRIMARY KEY, size INTEGER, modified INTEGER, file_id TEXT, hash TEXT)",
            )
            it.execute(
                "CREATE TABLE IF NOT EXISTS snapshot (root TEXT, at INTEGER, folder TEXT, bytes INTEGER, PRIMARY KEY (root, at, folder))",
            )
            it.execute(
                "CREATE TABLE IF NOT EXISTS sizes (root TEXT, at INTEGER, content BLOB NOT NULL, PRIMARY KEY (root, at))",
            )
            it.execute(
                """CREATE TABLE IF NOT EXISTS removal (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, path TEXT NOT NULL, trashed TEXT NOT NULL,
                    bytes INTEGER NOT NULL, at INTEGER NOT NULL)""",
            )
            it.execute(
                """CREATE TABLE IF NOT EXISTS task (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, source TEXT NOT NULL, size INTEGER NOT NULL, modified INTEGER NOT NULL,
                    file_id TEXT NOT NULL, nas_path TEXT, hash TEXT, backup_path TEXT, steps INTEGER NOT NULL, state TEXT NOT NULL,
                    message TEXT NOT NULL, finished INTEGER)""",
            )
        }
    }

    init {
        // Stopte de app midden in een kopie, dan begint die taak straks gewoon opnieuw. De bron is nooit aangeraakt.
        ifPossible {
            update(
                "UPDATE task SET state = ?, steps = 0, message = ? WHERE state = ?",
                TaskState.Waiting.name,
                MessageFormat.write(msg("archive.interrupted")),
                TaskState.Running.name,
            )
        }
    }

    fun setting(name: String): String? =
        query("SELECT value FROM setting WHERE name = ?", name) { it.getString(1) }.firstOrNull()

    fun saveSetting(name: String, value: String) =
        update("INSERT INTO setting VALUES (?, ?) ON CONFLICT(name) DO UPDATE SET value = excluded.value", name, value)

    fun pins(): Set<String> = query("SELECT path FROM pin") { it.getString(1) }.toSet()

    fun setPinned(path: String, pinned: Boolean) =
        update(if (pinned) "INSERT OR IGNORE INTO pin VALUES (?)" else "DELETE FROM pin WHERE path = ?", path)

    /** Bewaart hoe groot alles was, om later te zien waar groei vandaan komt. */
    fun saveSizes(root: String, sizes: Sizes) = ifPossible {
        update("INSERT OR REPLACE INTO sizes VALUES (?, ?, ?)", root, sizes.atMillis, SizesFile.write(sizes))
        // Van eerdere dagen blijft de laatste meting over, een jaar lang.
        update(
            """DELETE FROM sizes WHERE root = ?1 AND (at < ?2 - 366 * 86400000 OR at < ?2 - 2 * 86400000
               AND at NOT IN (SELECT MAX(at) FROM sizes WHERE root = ?1 GROUP BY at / 86400000))""",
            root,
            sizes.atMillis,
        )
    }

    private fun ifPossible(block: () -> Unit) {
        try {
            block()
        } catch (_: java.sql.SQLException) {
        }
    }

    /** Wanneer deze map gemeten is, nieuwste eerst. Van oude scans staat alleen het bovenste niveau in snapshot. */
    fun measuredAt(root: String): List<Long> = query(
        "SELECT at FROM sizes WHERE root = ? UNION SELECT at FROM snapshot WHERE root = ? ORDER BY at DESC",
        root,
        root,
    ) { it.getLong(1) }

    fun sizes(root: String, at: Long): Sizes? =
        query("SELECT content FROM sizes WHERE root = ? AND at = ?", root, at) { it.getBytes(1) }.firstOrNull()?.let {
            runCatching {
                SizesFile.read(it)
            }.getOrNull()
        }
            ?: query("SELECT folder, bytes FROM snapshot WHERE root = ? AND at = ?", root, at) {
                it.getString(1) to
                    it.getLong(2)
            }.takeIf { it.isNotEmpty() }?.let { rows ->
                Sizes(at, rows.toMap() - "Losse bestanden" + ("" to rows.sumOf { it.second }), onlyTop = true)
            }

    override fun find(path: String, fingerprint: Fingerprint): String? = query(
        "SELECT hash FROM hash WHERE path = ? AND size = ? AND modified = ? AND file_id = ?",
        path,
        fingerprint.size,
        fingerprint.modifiedNanos,
        fingerprint.fileId,
    ) { it.getString(1) }.firstOrNull()

    private val unsaved = ArrayList<Array<Any?>>()

    /**
     * Alleen om een volgende scan sneller te maken. Gaat per groep naar de schijf, want per bestand kost dat meer tijd
     * dan het lezen.
     */
    override fun save(path: String, fingerprint: Fingerprint, hash: String): Unit = synchronized(db) {
        unsaved += arrayOf(path, fingerprint.size, fingerprint.modifiedNanos, fingerprint.fileId, hash)
        if (unsaved.size >= 500) flush()
    }

    /** Is de schijf vol, dan gaat de scan gewoon door. */
    override fun flush(): Unit = synchronized(db) {
        if (unsaved.isEmpty()) return@synchronized
        ifPossible {
            db.autoCommit = false
            try {
                db.prepareStatement("INSERT OR REPLACE INTO hash VALUES (?, ?, ?, ?, ?)").use { statement ->
                    for (row in unsaved) {
                        statement.bind(row)
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
                db.commit()
            } catch (failure: java.sql.SQLException) {
                db.rollback()
                throw failure
            } finally {
                db.autoCommit = true
            }
        }
        unsaved.clear()
    }

    fun tasks(): List<ArchiveTask> = query("SELECT * FROM task ORDER BY id", read = ::readTask)

    /** Voegt een taak toe. Staat het pad al in de wachtrij, dan blijft die taak staan. */
    fun addTask(source: String, fingerprint: Fingerprint): Unit = synchronized(db) {
        val open = query(
            "SELECT * FROM task WHERE source = ? AND state <> ?",
            source,
            TaskState.Done.name,
            read = ::readTask,
        )
        if (open.isEmpty()) {
            update(
                "INSERT INTO task (source, size, modified, file_id, steps, state, message) VALUES (?, ?, ?, ?, 0, ?, '')",
                source,
                fingerprint.size,
                fingerprint.modifiedNanos,
                fingerprint.fileId,
                TaskState.Waiting.name,
            )
        }
    }

    fun saveTask(task: ArchiveTask) = update(
        """UPDATE task SET size = ?, modified = ?, file_id = ?, nas_path = ?, hash = ?, backup_path = ?, steps = ?, state = ?,
           message = ?, finished = ? WHERE id = ?""",
        task.size, task.modifiedNanos, task.fileId, task.nasPath, task.hash, task.backupPath, task.stepsDone, task.state.name,
        task.message?.let(MessageFormat::write).orEmpty(), task.finishedAtMillis, task.id,
    )

    /** Haalt een taak uit de wachtrij. Afgeronde taken blijven, want die vormen het register voor terughalen. */
    fun removeTask(id: Long) = update("DELETE FROM task WHERE id = ? AND state <> ?", id, TaskState.Done.name)

    fun addRemoval(title: Message, path: String, trashed: String, bytes: Long, atMillis: Long) = update(
        "INSERT INTO removal (title, path, trashed, bytes, at) VALUES (?, ?, ?, ?, ?)",
        MessageFormat.write(title),
        path,
        trashed,
        bytes,
        atMillis,
    )

    /**
     * Verplaatst naar de prullenmand en onthoudt waar het ligt. Lukt onthouden niet, bijvoorbeeld op een volle schijf,
     * dan gaat het meteen terug.
     */
    fun moveToTrash(trash: Trash, title: Message, path: java.nio.file.Path, bytes: Long, atMillis: Long): Removal {
        val trashed = trash.move(path)
        if (trashed == null || java.nio.file.Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            if (java.nio.file.Files.getFileStore(path.parent).usableSpace < FULL_BYTES) {
                throw CheckFailed(msg("trash.disk_full", title))
            }
            throw CheckFailed(msg("trash.refused", title))
        }
        try {
            addRemoval(title, path.toString(), trashed.toString(), bytes, atMillis)
            return removals().first { it.trashedPath == trashed.toString() }
        } catch (_: java.sql.SQLException) {
            val back = runCatching { java.nio.file.Files.move(trashed, path) }.isSuccess
            if (back) trash.restored(trashed)
            throw CheckFailed(
                if (back) {
                    msg("trash.no_register", title)
                } else {
                    msg("trash.put_back_yourself", title)
                },
            )
        }
    }

    /** Wat de app naar de prullenmand verplaatste, nieuwste eerst. */
    fun removals(): List<Removal> = query("SELECT * FROM removal ORDER BY id DESC") {
        Removal(
            it.getLong("id"),
            MessageFormat.read(it.getString("title")),
            it.getString("path"),
            it.getString("trashed"),
            it.getLong("bytes"),
            it.getLong("at"),
        )
    }

    fun saveFrozen(app: FrozenApp) = update(
        "INSERT INTO frozen VALUES (?, ?, ?) ON CONFLICT(id) DO UPDATE SET content = excluded.content",
        app.key,
        app.atMillis,
        FrozenJson.toJson(app).toString(),
    )

    /** De apps die op de NAS geparkeerd zijn, nieuwste eerst. */
    fun frozen(): List<FrozenApp> = query("SELECT content FROM frozen ORDER BY at DESC") {
        FrozenJson.fromJson(it.getString(1))
    }

    fun deleteRemoval(id: Long) = update("DELETE FROM removal WHERE id = ?", id)

    override fun close() = synchronized(db) {
        flush()
        db.close()
    }

    private fun readTask(row: ResultSet) = ArchiveTask(
        id = row.getLong("id"),
        source = row.getString("source"),
        size = row.getLong("size"),
        modifiedNanos = row.getLong("modified"),
        fileId = row.getString("file_id"),
        nasPath = row.getString("nas_path"),
        hash = row.getString("hash"),
        backupPath = row.getString("backup_path"),
        stepsDone = row.getInt("steps"),
        state = TaskState.valueOf(row.getString("state")),
        message = row.getString("message").ifEmpty { null }?.let(MessageFormat::read),
        finishedAtMillis = row.getLong("finished").takeUnless { row.wasNull() },
    )

    private companion object {
        const val FULL_BYTES = 100_000_000L
    }

    private fun <T> query(sql: String, vararg values: Any?, read: (ResultSet) -> T): List<T> = synchronized(db) {
        db.prepareStatement(sql).use { statement ->
            statement.bind(values)
            statement.executeQuery().use { rows -> buildList { while (rows.next()) add(read(rows)) } }
        }
    }

    private fun update(sql: String, vararg values: Any?): Unit = synchronized(db) {
        db.prepareStatement(sql).use { statement ->
            statement.bind(values)
            statement.executeUpdate()
        }
    }

    private fun PreparedStatement.bind(values: Array<out Any?>) = values.forEachIndexed { i, value ->
        setObject(i + 1, value)
    }
}
