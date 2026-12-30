package com.incedo.spacio.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** Bewaart een [Message] als tekst, zodat wat er in het register staat met de taal van de app meegaat. */
internal object MessageFormat {
    private const val START = "[\""

    /** Een gewone naam blijft zichzelf, zodat ook wat oudere versies bewaarden te lezen is. */
    fun write(message: Message): String =
        message.plainText?.takeIf { !it.startsWith(START) } ?: element(message).toString()

    fun read(text: String): Message = if (!text.startsWith(START)) {
        plain(text)
    } else {
        runCatching {
            message(
                Json.parseToJsonElement(text).jsonArray,
            )
        }.getOrElse { plain(text) }
    }

    private fun element(value: Any): JsonElement = when (value) {
        is Message -> JsonArray(listOf(JsonPrimitive(value.key)) + value.args.map(::element))
        is Size -> JsonObject(mapOf("bytes" to JsonPrimitive(value.bytes)))
        is Long -> JsonPrimitive(value)
        else -> JsonPrimitive(value.toString())
    }

    private fun message(array: JsonArray) = Message(array[0].jsonPrimitive.content, array.drop(1).map(::argument))

    private fun argument(element: JsonElement): Any = when (element) {
        is JsonArray -> message(element)
        is JsonObject -> Size(element.getValue("bytes").jsonPrimitive.long)
        is JsonPrimitive -> if (element.isString) element.content else element.long
    }
}
