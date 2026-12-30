package com.incedo.spacio.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Draait op drie echte volumes en met de echte prullenmand, en alleen via scripts/test-volumes.sh.
 * Dat script maakt de volumes als schijfkopie aan en ruimt ze weer op.
 */
class RealVolumesTest {
    @Test
    fun archiverenEnVerbrekenOpEchteVolumes() = runBlocking {
        val volumes = Path(System.getenv("SPACIO_TEST_VOLUMES") ?: return@runBlocking)
        val places = Places(volumes.resolve("mac"), volumes.resolve("nas"), volumes.resolve("backup"))
        val folder = Files.createTempDirectory("spacio-volumes")
        val store = Store(folder.resolve("index.sqlite"))
        val archiver = Archiver(store)
        val rules = Rules(emptySet(), ArchiveFilter(1, 1), System.currentTimeMillis())
        fun task(source: Path): ArchiveTask {
            store.addTask(source.toString(), Fingerprint.of(source)!!)
            return store.tasks().last()
        }
        fun source(name: String, bytes: Int) = places.mac.resolve(name).also {
            it.writeBytes(ByteArray(bytes) { i -> (i * 31).toByte() })
            Files.setLastModifiedTime(it, FileTime.fromMillis(System.currentTimeMillis() - 400 * DAY_MILLIS))
        }

        val first = source("eerste.mov", 3_000_000)
        Files.copy(first, places.backup!!.resolve("eerste.mov"))
        val ready = archiver.prepare(task(first), places)
        assertEquals(TaskState.Ready, ready.state, ready.message.nl)
        val done = archiver.confirm(ready, places, rules)
        assertEquals(TaskState.Done, done.state, done.message.nl)
        assertTrue(!first.exists())
        val uid = Files.getAttribute(places.mac, "unix:uid")
        val trashed = places.mac.resolve(".Trashes/$uid/eerste.mov").exists()
        assertTrue(trashed, "Het bestand ligt niet in de prullenmand van het volume.")

        val second = source("tweede.mov", 20_000_000)
        val stopped = archiver.prepare(task(second), places) { update ->
            if (update.stepsDone == 1) {
                ProcessBuilder("hdiutil", "detach", "-force", places.nas.toString()).start().waitFor()
            }
        }
        assertEquals(TaskState.Failed, stopped.state)
        assertEquals(20_000_000, Files.size(second))
        store.close()
        volleSchijf(places.mac)
        folder.deleteTree()
        Unit
    }

    /** Vult het testvolume tot de laatste byte. Opruimen lukt dan helemaal, of er verandert niets. */
    private suspend fun volleSchijf(volume: Path) {
        val home = Files.createDirectories(volume.resolve("thuis"))
        for (name in listOf("package.json", "package-lock.json", "node_modules/a.js")) {
            home.resolve("app/$name").also {
                Files.createDirectories(
                    it.parent,
                )
            }.writeBytes(ByteArray(100_000))
        }
        val store = Store(volume.resolve("gegevens/index.sqlite"))
        val cleaner = Cleaner(store, home, runningApps = { emptySet() })
        val item = cleaner.find(minimumBytes = 1).items.single()
        for (size in listOf(1_000_000, 4096, 1)) {
            try {
                Files.newOutputStream(volume.resolve("vulling-$size")).use { output ->
                    repeat(100_000) {
                        output.write(
                            ByteArray(size),
                        )
                    }
                }
            } catch (_: java.io.IOException) {
            }
        }
        println("Vrij op het volle volume: ${Files.getFileStore(volume).usableSpace} bytes")
        val problem = runCatching { cleaner.trash(item) }.exceptionOrNull()
        println("Opruimen op een volle schijf: ${problem?.message ?: "gelukt"}")
        val kept = home.resolve("app/node_modules/a.js").exists()
        if (problem == null) {
            cleaner.undo(cleaner.removals().single())
            assertTrue(home.resolve("app/node_modules/a.js").exists())
        } else {
            assertTrue(
                problem is CheckFailed && kept && "schijf is zo vol" in problem.explanation.nl,
                problem.toString(),
            )
        }
        store.close()
    }
}
