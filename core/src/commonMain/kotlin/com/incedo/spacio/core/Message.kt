package com.incedo.spacio.core

/** Een hoeveelheid schijfruimte in een [Message]. De taal bepaalt hoe die eruitziet. */
data class Size(val bytes: Long)

/**
 * Een tekst voor de gebruiker, los van de taal. [key] verwijst naar een regel in de vertaalbestanden en [args] vult de
 * open plekken in.
 *
 * Een argument is een naam of pad (String), een aantal (Long), een [Size] of weer een [Message]. Twee berichten zijn
 * gelijk als ze hetzelfde zeggen, in welke taal ook. Maak er een met [msg], [plain] of [joined].
 */
data class Message internal constructor(val key: String, val args: List<Any> = emptyList()) {
    /** De tekst zelf als die in elke taal hetzelfde is, zoals een bestandsnaam. Anders null. */
    val plainText: String? get() = if (key == PLAIN) args[0] as String else null

    companion object {
        const val PLAIN = "="
        const val JOINED = "+"
    }
}

fun msg(key: String, vararg args: Any): Message = Message(key, args.map { if (it is Int) it.toLong() else it })

/** Een naam, pad of antwoord van een model. Dit wordt nooit vertaald. */
fun plain(text: String): Message = Message(Message.PLAIN, listOf(text))

/** Meerdere berichten achter elkaar. Null als er geen zijn. */
fun joined(parts: List<Message>, separator: String = " "): Message? = when (parts.size) {
    0 -> null
    1 -> parts[0]
    else -> Message(Message.JOINED, listOf(separator) + parts)
}

/** Een fout met uitleg die de gebruiker mag zien. */
interface Explained {
    val explanation: Message
}
