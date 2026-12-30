package com.incedo.spacio.app

import java.io.File
import java.util.Properties

/** Naam en versie komen uit gradle.properties, zodat ze op één plek te wijzigen zijn. */
object AppInfo {
    private val properties = Properties().apply {
        AppInfo::class.java.getResourceAsStream("/app.properties")!!.reader().use(::load)
    }
    val name: String = properties.getProperty("name")
    val version: String = properties.getProperty("version")
    val icon: java.awt.image.BufferedImage by lazy {
        javax.imageio.ImageIO.read(
            AppInfo::class.java.getResource("/icon.png"),
        )
    }

    /** De app zoals die in Finder staat. Null als hij vanuit de broncode draait. */
    val bundle: File? = ProcessHandle.current().info().command().orElse(null)?.let(::File)
        ?.let { program ->
            generateSequence(program) { it.parentFile }.find {
                it.name.endsWith(".app") && File(
                    it,
                    "Contents/MacOS/${program.name}",
                ) == program
            }
        }
}
