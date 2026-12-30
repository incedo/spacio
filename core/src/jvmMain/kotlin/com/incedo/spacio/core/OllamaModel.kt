package com.incedo.spacio.core

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Een model dat via Ollama op deze Mac draait. Er gaat niets naar buiten. */
class OllamaModel private constructor(private val model: String) : AdviceModel {
    override val label: String = "lokaal model $model"

    override suspend fun advise(question: String, facts: List<Fact>): ModelAnswer {
        val body = buildJsonObject {
            put("model", model)
            put("stream", false)
            put("format", "json")
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", INSTRUCTION)
                }
                addJsonObject {
                    put("role", "user")
                    put("content", "Vraag: $question\nFeiten: ${describe(facts)}")
                }
            }
        }
        val request = HttpRequest.newBuilder(BASE.resolve("/api/chat")).timeout(Duration.ofMinutes(3))
            .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build()
        val response = runInterruptible(Dispatchers.IO) { client.send(request, HttpResponse.BodyHandlers.ofString()) }
        check(response.statusCode() == 200) { "Het lokale model gaf een fout (${response.statusCode()})." }
        val content = Json.parseToJsonElement(response.body()).jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
        return parse(content)
    }

    companion object {
        private val BASE = URI("http://127.0.0.1:11434")
        private val client: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build()
        private const val INSTRUCTION =
            "Je adviseert in het Nederlands welke bestanden naar een NAS kunnen. Je kent alleen de feiten en de codes. " +
                "Antwoord met JSON: {\"samenvatting\": tekst, \"adviezen\": [{\"code\": code, \"voorstel\": \"archiveren\" of \"eerst kopieren\" of \"bewaren\", " +
                "\"reden\": korte zin, \"onzeker\": true of false}]}. Kies archiveren alleen als komtInAanmerking waar is en nasKopie Identiek is. " +
                "Zet het belangrijkste advies eerst en verzin geen codes of getallen."

        /** Het eerste geïnstalleerde model, of null als Ollama niet draait of geen model heeft. */
        suspend fun find(): OllamaModel? = runCatching {
            val request = HttpRequest.newBuilder(BASE.resolve("/api/tags")).timeout(Duration.ofSeconds(2)).build()
            val response = runInterruptible(Dispatchers.IO) { client.send(request, HttpResponse.BodyHandlers.ofString()) }
            Json.parseToJsonElement(response.body()).jsonObject["models"]!!.jsonArray
                .firstNotNullOfOrNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }?.let(::OllamaModel)
        }.getOrNull()

        internal fun describe(facts: List<Fact>): String = buildJsonObject {
            putJsonArray("bestanden") {
                facts.forEach {
                    addJsonObject {
                        put("code", it.code)
                        put("type", it.kind.label)
                        put("grootte", formatBytes(it.bytes))
                        put("dagenOngewijzigd", it.ageDays)
                        put("project", it.project)
                        put("nasKopie", it.nasCopy.label)
                        put("komtInAanmerking", it.eligible)
                    }
                }
            }
        }.toString()

        internal fun parse(content: String): ModelAnswer {
            val answer = Json.parseToJsonElement(content).jsonObject
            val suggestions = answer["adviezen"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { item ->
                fun text(name: String) = (item[name] as? JsonPrimitive)?.contentOrNull
                val proposal = when (text("voorstel")?.lowercase()) {
                    "archiveren" -> Proposal.ArchiveNow
                    "eerst kopieren", "eerst kopiëren" -> Proposal.CopyFirst
                    "bewaren" -> Proposal.Keep
                    else -> return@mapNotNull null
                }
                Suggestion(text("code") ?: return@mapNotNull null, proposal, text("reden").orEmpty(), (item["onzeker"] as? JsonPrimitive)?.booleanOrNull ?: true)
            }
            return ModelAnswer((answer["samenvatting"] as? JsonPrimitive)?.contentOrNull.orEmpty(), suggestions)
        }
    }
}
