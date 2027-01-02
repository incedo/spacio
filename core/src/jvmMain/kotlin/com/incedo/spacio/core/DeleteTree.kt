package com.incedo.spacio.core

import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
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
            /** Een junction van Windows telt voor Java als map, maar wijst naar iets anders. */
            override fun preVisitDirectory(folder: Path, attributes: BasicFileAttributes): FileVisitResult {
                if (!attributes.isOther) return FileVisitResult.CONTINUE
                Files.deleteIfExists(folder)
                return FileVisitResult.SKIP_SUBTREE
            }

            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                // Windows weigert een bestand te wissen dat alleen-lezen is, zoals alles wat git bewaart.
                if (Os.current == Os.Windows && !attributes.isSymbolicLink) {
                    Files.setAttribute(file, "dos:readonly", false, LinkOption.NOFOLLOW_LINKS)
                }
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
