package com.incedo.spacio.core

import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Wist een map met alles erin, voorgoed. Alleen voor tijdelijke mappen die Spacio zelf maakte, nooit voor iets van de
 * gebruiker.
 *
 * Een koppeling wordt zelf verwijderd en nooit gevolgd. File.deleteRecursively volgt koppelingen wel en wist dan
 * bestanden buiten de map. Path.deleteRecursively struikelt over de ._-bestanden op een NAS, die tegelijk met hun
 * hoofdbestand verdwijnen.
 */
fun Path.deleteTree() {
    Files.walkFileTree(
        this,
        object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, failure: IOException): FileVisitResult =
                if (failure is java.nio.file.NoSuchFileException) FileVisitResult.CONTINUE else throw failure

            override fun postVisitDirectory(folder: Path, failure: IOException?): FileVisitResult {
                failure?.let { throw it }
                Files.deleteIfExists(folder)
                return FileVisitResult.CONTINUE
            }
        },
    )
}
