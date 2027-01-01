package com.incedo.spacio.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path

/** Programma's die een map gelijk houden met een andere plek. */
enum class SyncService(val title: String?, private val key: String) {
    Qsync("Qsync", "sync.nas"),
    ICloud("iCloud", "sync.devices"),
    Dropbox("Dropbox", "sync.devices"),
    Nextcloud("Nextcloud", "sync.server"),
    Syncthing("Syncthing", "sync.devices"),
    Other(null, "sync.other"),
    ;

    val caution: Message get() = if (title == null) msg(key) else msg(key, title)
}

data class SyncFolder(val path: String, val service: SyncService)

/**
 * Alle mappen die gelijklopen met een andere plek. Wat je daar weghaalt, kan ook op die andere plek verdwijnen.
 * Dit is de enige plek die dat bepaalt, zodat een nieuw programma meteen overal beschermd is.
 */
class SyncFolders private constructor(private val home: String, private val folders: Set<SyncFolder>) {
    val paths: Set<String> = folders.mapTo(HashSet()) { it.path }

    /** Het programma dat [path] gelijk houdt, of null. Herkent ook vaste mapnamen zoals OneDrive. */
    fun serviceOf(path: String): SyncService? = folders.find { isWithin(path, it.path) }?.service ?: byName(path)

    /** Ook raak als er dieper in [path] een map zit die gelijkloopt. Nodig voor alles wat een hele map weghaalt. */
    fun touching(path: String): SyncService? = serviceOf(path) ?: folders.find { isWithin(it.path, path) }?.service

    private fun byName(path: String): SyncService? = when {
        PathProtection.of("$path/x", home) != Protection.Synced -> null
        isWithin(path, "$home/Library/Mobile Documents") -> SyncService.ICloud
        else -> path.split('/').let { parts -> SyncService.entries.find { it.title in parts } } ?: SyncService.Other
    }

    companion object {
        /**
         * Leest de instellingen opnieuw. Bewaar het antwoord hooguit zolang één zoektocht duurt, want een koppeling kan
         * er zo bij komen.
         */
        fun read(home: String): SyncFolders = SyncFolders(
            home,
            listOf(
                SyncService.Qsync to Qsync.localFolders(home),
                SyncService.ICloud to ICloud.syncedFolders(home),
                SyncService.Dropbox to dropbox(home),
                SyncService.Nextcloud to nextcloud(home),
                SyncService.Syncthing to syncthing(home),
            ).flatMapTo(LinkedHashSet()) { (service, paths) ->
                paths.flatMap(::spellings).map { SyncFolder(it, service) }
            },
        )

        /** Een programma kan een map via een koppeling kennen. De app werkt met het echte pad, dus dat telt ook. */
        private fun spellings(path: String): Set<String> {
            val plain = Path(path).normalize()
            return setOfNotNull(plain.toString(), runCatching { plain.toRealPath().toString() }.getOrNull())
        }

        /** Dropbox noemt per account de gekozen map. */
        private fun dropbox(home: String): Set<String> = configured(
            Path(home, ".dropbox", "info.json"),
            "$home/Dropbox",
        ) { file ->
            Json.parseToJsonElement(Files.readString(file)).jsonObject.values.mapNotNull {
                (it as? JsonObject)?.get("path")?.jsonPrimitive?.content
            }
        }

        /**
         * Vanaf versie 33 bewaart Nextcloud zijn instellingen in een afgeschermde map. Een oude lijst kan er nog naast
         * staan.
         */
        private fun nextcloud(home: String): Set<String> = listOf(
            "Library/Containers/com.nextcloud.desktopclient/Data/Library/Preferences",
            "Library/Preferences",
            ".config",
            "AppData/Roaming",
        ).flatMapTo(HashSet()) { place ->
            configured(Path(home, place, "Nextcloud", "nextcloud.cfg"), "$home/Nextcloud") { file ->
                Files.readAllLines(file).filter { "localPath=" in it }.map {
                    qtText(it.substringAfter("localPath="))
                }
            }
        }

        /**
         * Alleen de mappen direct onder de hoofdmap. Onder 'defaults' staat een voorbeeld dat naar de hele thuismap
         * wijst.
         */
        private fun syncthing(home: String): Set<String> = listOf(
            "Library/Application Support/Syncthing",
            ".local/state/syncthing",
            ".config/syncthing",
            "AppData/Local/Syncthing",
        ).flatMapTo(HashSet()) { place ->
            configured(Path(home, place, "config.xml"), "$home/Sync") { file ->
                parseXml(Files.readAllBytes(file)).documentElement.children("folder").map { it.getAttribute("path") }
                    .map { if (it == "~" || it.startsWith("~/")) home + it.drop(1) else it }
            }
        }

        /** Zijn er instellingen maar zijn ze niet te lezen, dan geldt de map die het programma standaard gebruikt. */
        private fun configured(file: Path, usual: String, read: (Path) -> List<String>): Set<String> {
            if (Files.notExists(file)) return emptySet()
            val found = runCatching { read(file) }.getOrNull() ?: return setOf(usual)
            return found.filterTo(HashSet()) { it.startsWith("/") && it.length > 1 }
        }

        /** Nextcloud bewaart tekst zoals Qt dat doet: soms tussen aanhalingstekens, en een letter als é als \xe9. */
        private fun qtText(value: String): String = value.trim().removeSurrounding("\"")
            .replace(Regex("""\\x([0-9a-fA-F]{1,4})""")) { it.groupValues[1].toInt(16).toChar().toString() }
            .replace(Regex("""\\(["\\])""")) { it.groupValues[1] }
    }
}
