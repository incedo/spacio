package com.incedo.spacio.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlin.io.path.name

enum class FrozenState { Stored, Removed, Restored }

/** Eén map of bestand in een pakket. [mark] vat samen hoe de bron eruitzag, zodat een latere wijziging opvalt. */
data class FrozenPart(
    val path: String,
    val file: String,
    val hash: String,
    val bytes: Long,
    val mark: String,
    val skipped: List<String>,
    val isFile: Boolean = false,
)

data class FrozenApp(
    val key: String,
    val id: String,
    val name: String,
    val parts: List<FrozenPart>,
    /** Mappen met alleen cache. Die gaan niet mee in het pakket. */
    val caches: List<String>,
    val nasFolder: String,
    val backupFolder: String?,
    val atMillis: Long,
    val signed: Boolean,
    val state: FrozenState = FrozenState.Stored,
) {
    val bytes: Long get() = parts.sumOf { it.bytes }
}

/** Bewaart een pakket als tekst: in het register van de app en in het pakket zelf. */
internal object FrozenJson {
    fun toJson(app: FrozenApp): JsonObject = buildJsonObject {
        put("key", app.key)
        put("id", app.id)
        put("name", app.name)
        put("nas", app.nasFolder)
        put("backup", app.backupFolder)
        put("at", app.atMillis)
        put("signed", app.signed)
        put("state", app.state.name)
        put("caches", JsonArray(app.caches.map(::JsonPrimitive)))
        put(
            "parts",
            JsonArray(
                app.parts.map { part ->
                    buildJsonObject {
                        put("path", part.path)
                        put("file", part.file)
                        put("sha256", part.hash)
                        put("bytes", part.bytes)
                        put("mark", part.mark)
                        put("isFile", part.isFile)
                        put("skipped", JsonArray(part.skipped.map(::JsonPrimitive)))
                    }
                },
            ),
        )
    }

    fun fromJson(text: String): FrozenApp {
        val app = Json.parseToJsonElement(text).jsonObject
        fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
        fun JsonObject.texts(name: String) = getValue(name).jsonArray.map { it.jsonPrimitive.content }
        return FrozenApp(
            app.text("key"), app.text("id"), app.text("name"),
            app.getValue("parts").jsonArray.map { it.jsonObject }.map {
                FrozenPart(
                    it.text("path"),
                    it.text("file"),
                    it.text("sha256"),
                    it.getValue("bytes").jsonPrimitive.long,
                    it.text("mark"),
                    it.texts("skipped"),
                    it.getValue("isFile").jsonPrimitive.boolean,
                )
            },
            app.texts("caches"), app.text("nas"), app["backup"]?.jsonPrimitive?.contentOrNull, app.getValue("at").jsonPrimitive.long,
            app.getValue("signed").jsonPrimitive.boolean,
            FrozenState.valueOf(app.text("state")),
        )
    }
}
