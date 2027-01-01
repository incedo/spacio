package com.incedo.spacio.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.Path

/** Vindt wat op vaste plekken staat: caches, downloads van apps en AI-modellen. */
internal class CleanPlaces(private val home: String, private val meter: FolderMeter) {
    suspend fun known(place: KnownPlace): List<CleanItem> {
        val folder = "$home/${place.path}"
        // Staat deze plek via een koppeling ergens anders, dan is niet zeker wat er staat.
        if (!Path(folder).isPlainDirectory() ||
            runCatching { Path(folder).toRealPath().toString() }.getOrNull() != folder
        ) {
            return emptyList()
        }
        var paths = listOf(folder)
        repeat(place.each) {
            paths =
                paths.flatMap { path ->
                    meter.list(path).filter { it.type == Item.Type.Folder }.map { "$path/${it.name}" }
                }
        }
        return paths.map { path ->
            val size = meter.measure(path)
            CleanItem(
                path = path, group = place.group,
                title = if (place.each == 0) {
                    place.title
                } else {
                    place.name(path.removePrefix("$folder/"))
                },
                what = place.what, effect = place.effect, safety = place.safety, bytes = size.bytes, fileCount = size.files,
                lastUsedMillis = size.newestMillis.takeIf {
                    it > 0
                },
                comeBack = place.comeBack, toolCommand = place.toolCommand, app = place.app,
            )
        }
    }

    /** Modellen van Ollama delen onderdelen met elkaar, dus alleen Ollama zelf kan er één weghalen. */
    fun ollama(): List<CleanItem> {
        val library = Path(home, ".ollama", "models", "manifests")
        if (!library.isPlainDirectory()) return emptyList()
        val manifests = try {
            Files.walk(library, 5).use { paths ->
                paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.toList()
            }
        } catch (_: IOException) {
            return emptyList()
        }
        return manifests.mapNotNull { file ->
            val parts = library.relativize(file).map { it.toString() }
            if (parts.size < 3) return@mapNotNull null
            val name = parts.drop(1).dropWhile { it == "library" }.dropLast(1).joinToString("/") + ":" + parts.last()
            // De naam komt in een opdracht om te plakken, dus alleen gewone tekens mogen erin.
            if (!name.matches(Regex("[A-Za-z0-9._/:-]+"))) return@mapNotNull null
            val bytes = runCatching {
                Json.parseToJsonElement(Files.readString(file)).jsonObject.getValue("layers").jsonArray.sumOf {
                    it.jsonObject.getValue("size").jsonPrimitive.long
                }
            }.getOrNull() ?: return@mapNotNull null
            CleanItem(
                path = file.toString(), group = CleanGroup.AiModels, title = plain(name), what = msg("ollama.what"),
                effect = msg("ollama.effect", name), safety = Safety.Tool, bytes = bytes, fileCount = 1,
                lastUsedMillis = Files.getLastModifiedTime(file).toMillis(),
                toolCommand = "ollama rm $name", comeBack = "ollama pull $name",
            )
        }
    }

    /** Waar elke app zijn eigen cachemap heeft. Windows heeft zo'n vaste plek niet. */
    private val cacheFolder: String? = when (Os.current) {
        Os.Mac -> "$home/Library/Caches"
        Os.Linux -> "$home/.cache"
        Os.Windows -> null
    }
    private val downloads = UserFolders(home).downloads

    /** Caches van gewone apps. Die van macOS zelf en de mappen die al een eigen uitleg hebben, blijven buiten beeld. */
    private fun isAppCache(path: String): Boolean = cacheFolder != null && depthBelow(cacheFolder, path) == 1 &&
        !path.substringAfterLast('/').let {
            it.startsWith(".") || it.startsWith("com.apple.") || it in setOf(
                "CloudKit",
                "FamilyCircle",
                "GeoServices",
                "PassKit",
            ) || (Os.current == Os.Linux && isFromDesktop(it))
        } &&
        knownPlaces.none { isWithin("$home/${it.path}", path) }

    /** Hierin werkt de bureaubladomgeving zelf, of er staat meer in dan een cache, zoals post van Evolution. */
    private fun isFromDesktop(name: String) = name in setOf(
        "dconf", "evolution", "fontconfig", "gnome-desktop-thumbnailer", "gnome-software", "gstreamer-1.0", "gvfs", "ibus",
        "flatpak", "ksycoca6", "pypoetry", "tracker3", "localsearch3",
    ) || name.startsWith("keyring-") || name.startsWith("mesa_shader_cache")

    suspend fun appCaches(): List<CleanItem> = coroutineScope {
        if (cacheFolder == null) return@coroutineScope emptyList()
        val caches = meter.list(cacheFolder)
            .filter { it.type == Item.Type.Folder && isAppCache("$cacheFolder/${it.name}") }
        caches.map { item ->
            async {
                val size = meter.measure("$cacheFolder/${item.name}")
                CleanItem(
                    path = "$cacheFolder/${item.name}", group = CleanGroup.Caches,
                    title = msg("cache.title", readableName(item.name)),
                    what = msg("cache.what"),
                    effect = msg("cache.effect"),
                    safety = Safety.Check, bytes = size.bytes, fileCount = size.files,
                    lastUsedMillis = size.newestMillis.takeIf {
                        it >
                            0
                    },
                )
            }
        }.awaitAll().filter { it.bytes >= CACHE_BYTES }
    }

    /** Van com.spotify.client naar Spotify. */
    private fun readableName(name: String): String {
        val parts = name.split('.')
        if (parts.size < 3) return name
        val general = setOf("client", "app", "mac", "macos", "desktop", "shipit", "helper")
        return parts.drop(1).lastOrNull { it.lowercase() !in general }?.replaceFirstChar { it.uppercase() } ?: name
    }

    private fun isInstaller(name: String) = name.substringAfterLast('.', "").lowercase() in setOf(
        "dmg",
        "pkg",
        "xip",
        "iso",
        "ipsw",
    ) + if (Os.current == Os.Mac) emptySet() else setOf("msi", "deb", "rpm")

    fun installers(): List<CleanItem> = meter.list(downloads).filter {
        it.type == Item.Type.File &&
            isInstaller(it.name) && !it.cloudOnly
    }.map {
        CleanItem(
            path = "$downloads/${it.name}", group = CleanGroup.Installers, title = plain(it.name),
            what = msg("installer.what"), effect = msg("installer.effect"),
            // Een schijfkopie kan ook eigen gegevens bevatten, dus hier beslist de gebruiker altijd zelf.
            safety = Safety.Check, bytes = it.allocated, fileCount = 1, lastUsedMillis = it.modifiedMillis,
        )
    }

    private fun depthBelow(folder: String, path: String): Int = when {
        path == folder -> 0
        !isWithin(path, folder) -> -1
        else -> path.removePrefix("$folder/").count { it == '/' } + 1
    }

    private fun isKnown(path: String): Boolean = knownPlaces.any { place ->
        place.safety != Safety.Tool && depthBelow("$home/${place.path}", path) == place.each
    }

    /** Of [path] nog steeds een plek van [group] is waar de app iets mag weghalen. */
    fun stillFits(group: CleanGroup, path: String): Boolean = when (group) {
        CleanGroup.Installers -> isInstaller(path.substringAfterLast('/')) &&
            path.substringBeforeLast('/') == downloads

        CleanGroup.Caches -> isAppCache(path)

        else -> isKnown(path)
    }

    private companion object {
        const val CACHE_BYTES = 50_000_000L
    }
}
