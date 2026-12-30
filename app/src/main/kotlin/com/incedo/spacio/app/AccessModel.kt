package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Regelt de vraag om Volledige schijftoegang. Overslaan mag, en dan vraagt de app er niet vanzelf nog eens om. */
class AccessModel(
    private val store: Store,
    private val check: () -> Boolean? = { null },
    private val checkAfterRestart: () -> Boolean = { false },
) {
    var granted by mutableStateOf(check())
        private set

    /** De app had toegang en is die kwijt, meestal door een nieuwe versie. */
    val wasLost: Boolean = granted == false && store.setting(SETTING) == "given"

    /** Of de uitleg in beeld staat. */
    var isAsking by mutableStateOf(granted == false && store.setting(SETTING) != "skipped")
        private set

    /** Of Systeeminstellingen openstaat en het hulpvenster met het icoon in beeld is. */
    var isHelping by mutableStateOf(false)
        private set

    init {
        if (granted == true) store.saveSetting(SETTING, "given")
    }

    fun ask() {
        isAsking = true
    }

    fun startHelping() {
        isHelping = true
    }

    fun stopHelping() {
        isHelping = false
    }

    fun skip() {
        store.saveSetting(SETTING, "skipped")
        isAsking = false
        isHelping = false
    }

    /** Kijkt of de toegang er inmiddels is. Geeft true als de app daarvoor opnieuw open moet. */
    suspend fun refresh(): Boolean {
        granted = withContext(Dispatchers.IO) { check() }
        if (granted == true) {
            store.saveSetting(SETTING, "given")
            isAsking = false
            isHelping = false
            return false
        }
        return isHelping && withContext(Dispatchers.IO) { checkAfterRestart() }
    }

    private companion object {
        const val SETTING = "access"
    }
}
