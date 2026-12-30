package com.incedo.spacio.core

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.name

/** Waarom iets niet kan: [label] past in een regel, [reason] is de hele uitleg. */
data class Limit(val label: Message, val reason: Message)

data class AppLimits(val park: Limit?, val delete: Limit?)

/** Zoekt uit wat er met een app kan, zonder iets te veranderen. */
internal class AppLimiter(
    private val home: String,
    private val appFolders: List<Path>,
    private val serviceFolders: List<Path>,
) {
    /** Wat er met deze app kan. Staat er een reden, dan biedt Spacio het niet aan. */
    fun of(app: InstalledApp): AppLimits {
        val path = Path(app.path)
        val system = hasSystemPart(path)
        val service = AppNames.maker(app.id).let { maker ->
            serviceFolders.any { folder ->
                names(folder).any {
                    AppNames.maker(it) == maker
                }
            }
        }
        val foreign = runCatching { Files.getOwner(path).name != Files.getOwner(Path(home)).name }.getOrDefault(true)
        val parts = app.parts.map { it.path }
        val synced = SyncFolders.read(home).let { folders -> parts.firstNotNullOfOrNull(folders::touching) }
        val both = when {
            app.id == "com.incedo.spacio" -> Limit(msg("limit.self"), msg("limit.self.why"))

            appFolders.none { path.startsWith(it) } || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) -> Limit(
                msg("limit.place"),
                msg("limit.place.why"),
            )

            app.id in syncApps -> Limit(msg("limit.sync_app"), msg("limit.sync_app.why"))

            synced != null -> Limit(msg("limit.synced"), msg("limit.synced.why"))

            else -> null
        }
        return AppLimits(
            park = both ?: when {
                app.id.startsWith("com.apple.", ignoreCase = true) -> Limit(msg("limit.apple"), msg("limit.apple.why"))

                system -> Limit(msg("limit.system"), msg("limit.system.why"))

                service -> Limit(msg("limit.service"), msg("limit.service.why"))

                parts.any { isWithin(it, "$home/Library/Containers") || isWithin(it, "$home/Library/Group Containers") } ||
                    Files.exists(Path(home, "Library/Containers", app.id)) ->
                    Limit(msg("limit.shielded"), msg("limit.shielded.why"))

                foreign -> Limit(msg("limit.app_store"), msg("limit.app_store.why"))

                else -> null
            },
            delete = both ?: when {
                system || service -> Limit(msg("limit.maker"), msg("limit.maker.why"))

                foreign -> Limit(msg("limit.finder"), msg("limit.finder.why"))

                app.id.startsWith("com.apple.", ignoreCase = true) -> Limit(
                    msg("limit.finder"),
                    msg("limit.finder_apple.why"),
                )

                else -> null
            },
        )
    }

    private fun hasSystemPart(app: Path): Boolean {
        if (listOf("SystemExtensions", "LaunchDaemons", "Extensions").any {
                names(app.resolve("Contents/Library/$it")).isNotEmpty()
            }
        ) {
            return true
        }
        val points = names(app.resolve("Contents/PlugIns")).filter { it.endsWith(".appex") }.map {
            app.resolve("Contents/PlugIns/$it/Contents/Info.plist")
        }
        if (points.any(::isSystemPoint)) return true
        // Zonder antwoord is niet te zeggen wat de app mag, en dan blijft hij staan.
        val question = arrayOf("/usr/bin/codesign", "-d", "--entitlements", "-", "--xml", app.toString())
        val rights = Command.run(*question, seconds = 60)?.output?.decodeToString() ?: return true
        return listOf("networkextension", "endpoint-security", "system-extension", "driverkit").any { it in rights }
    }

    /** Is de beschrijving er wel maar niet te lezen, dan telt het onderdeel mee. Ten onrechte laten staan kan geen kwaad. */
    private fun isSystemPoint(description: Path): Boolean {
        if (Files.notExists(description)) return false
        val text = runCatching { readPlistText(description).decodeToString() }.getOrNull() ?: return true
        return "com.apple.fileprovider" in text || "com.apple.networkextension" in text
    }

    private fun names(folder: Path): List<String> = runCatching {
        Files.list(folder).use { stream -> stream.map { it.name }.toList() }
    }.getOrDefault(emptyList())

    private companion object {
        val syncApps = setOf(
            "com.qnap.qsync",
            "com.google.drivefs",
            "com.microsoft.OneDrive",
            "com.microsoft.OneDrive-mac",
            "com.getdropbox.dropbox",
            "com.github.xor-gate.syncthing-macosx",
            "com.nextcloud.desktopclient",
            "com.synology.CloudStationUI",
        )
    }
}
