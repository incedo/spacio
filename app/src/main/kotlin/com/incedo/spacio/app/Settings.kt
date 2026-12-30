package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.ArchiveFilter
import com.incedo.spacio.core.Rules
import com.incedo.spacio.core.Store

/** Wat de gebruiker instelde. Alles wordt meteen bewaard. */
class Settings(
    private val store: Store,
    /** Zolang de gebruiker geen andere map kiest, kijkt de app in de thuismap. */
    homeFolder: String?,
    private val now: () -> Long,
) {
    var folders by mutableStateOf(
        Folder.entries.associateWith { store.setting(it.setting) ?: homeFolder.takeIf { _ -> it == Folder.Mac } },
    )
        private set

    var filter by mutableStateOf(
        ArchiveFilter(
            store.setting("filter.bytes")?.toLongOrNull() ?: ArchiveFilter().minBytes,
            store.setting("filter.days")?.toIntOrNull() ?: ArchiveFilter().minAgeDays,
        ),
    )
        private set

    var pins by mutableStateOf(store.pins())
        private set

    var useAi by mutableStateOf(store.setting("ai") != "none")
        private set

    /** Of de app in de menubalk blijft staan en waarschuwt als de schijf vol raakt. */
    var watchSpace by mutableStateOf(store.setting("watch") == "yes")
        private set

    /** Welke weergave het Overzicht het laatst liet zien. Leeg is de gewone weergave met onderdelen. */
    var overviewView by mutableStateOf(store.setting("view.overview").orEmpty())
        private set

    fun changeOverviewView(name: String) {
        store.saveSetting("view.overview", name)
        overviewView = name
    }

    fun changeWatchSpace(value: Boolean) {
        store.saveSetting("watch", if (value) "yes" else "no")
        watchSpace = value
    }

    fun changeUseAi(value: Boolean) {
        store.saveSetting("ai", if (value) "local" else "none")
        useAi = value
    }

    /** Null volgt de taal van de Mac. */
    fun changeLanguage(language: String?) = Language.choose(store, language)

    val rules: Rules get() = Rules(pins, filter, now())

    fun saveFolder(folder: Folder, path: String) {
        store.saveSetting(folder.setting, path)
        folders = folders + (folder to path)
    }

    fun saveFilter(value: ArchiveFilter) {
        store.saveSetting("filter.bytes", value.minBytes.toString())
        store.saveSetting("filter.days", value.minAgeDays.toString())
        filter = value
    }

    fun savePinned(path: String, pinned: Boolean) {
        store.setPinned(path, pinned)
        pins = store.pins()
    }
}
