package com.incedo.spacio.core

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlin.io.path.createDirectories
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DiskAccessTest {
    private val home = Files.createTempDirectory("spacio-access")
    private fun place(name: String, open: Boolean) = home.resolve("Library/$name").createDirectories().also {
        Files.setPosixFilePermissions(it, if (open) PosixFilePermission.entries.toSet() else emptySet())
    }

    @AfterTest
    fun cleanUp() {
        home.toFile().walkTopDown().forEach {
            it.setReadable(true)
            it.setExecutable(true)
        }
        home.deleteTree()
    }

    @kotlin.test.BeforeTest
    fun alleenOpDeMac() = onlyOn(Os.Mac)

    @Test
    fun eenLeesbarePlekIsGenoeg() {
        assertEquals(null, DiskAccess.granted(home))
        place("Application Support/com.apple.TCC", open = false)
        assertEquals(false, DiskAccess.granted(home))
        assertEquals(false, DiskAccess.grantedAfterRestart(home))
        place("Safari", open = true)
        assertEquals(true, DiskAccess.granted(home))
        assertEquals(true, DiskAccess.grantedAfterRestart(home))
    }
}
