package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.Message
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.Translation
import com.incedo.spacio.core.Translations
import java.util.Locale

/**
 * De taal waarin de app nu praat. Alle schermen lezen [texts], dus na een wissel staat meteen alles in de nieuwe taal.
 */
object Language {
    private const val SETTING = "language"

    /** De eerste voorkeurstaal van macOS, of Engels als de app die niet kent. */
    val ofMac: String = Translations.best(listOf(Locale.getDefault(Locale.Category.DISPLAY).toLanguageTag()))

    var texts: Translation by mutableStateOf(Translations.of(ofMac))
        private set

    /** Wat de gebruiker koos. Null betekent: dezelfde taal als de Mac. */
    var chosen: String? by mutableStateOf(null)
        private set

    fun load(store: Store) {
        val saved = store.setting(SETTING)
            // Tot en met versie 1.9 sprak de app alleen Nederlands. Wie hem toen al had, houdt dat.
            ?: (if (store.isNew) "" else "nl").also { store.saveSetting(SETTING, it) }
        show(saved.takeIf { it in Translations.languages })
    }

    fun choose(store: Store, language: String?) {
        store.saveSetting(SETTING, language.orEmpty())
        show(language)
    }

    fun show(language: String?) {
        chosen = language
        texts = Translations.of(language ?: ofMac)
    }

    /** Hoe de sprekers zelf hun taal noemen, zodat iedereen de eigen taal herkent. */
    fun nameOf(language: String): String = Locale.of(language).let {
        it.getDisplayLanguage(it).replaceFirstChar { first ->
            first.titlecase(it)
        }
    }
}

/** De tekst bij een sleutel, in de gekozen taal. */
fun tr(key: String, vararg args: Any): String = Language.texts.text(key, *args)

/** Een melding uit de kern, in de gekozen taal. */
fun text(message: Message): String = Language.texts.text(message)

fun formatBytes(bytes: Long): String = Language.texts.bytes(bytes)
