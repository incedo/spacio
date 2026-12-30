package com.incedo.spacio.core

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
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Een model dat via Ollama op deze Mac draait. Er gaat niets naar buiten. */
class OllamaModel private constructor(private val model: String, private val language: String) : AdviceModel {
    override val label = msg("advice.source.model", model)

    override suspend fun advise(question: String, facts: List<Fact>): ModelAnswer {
        val body = buildJsonObject {
            put("model", model)
            put("stream", false)
            put("format", "json")
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", instruction(language))
                }
                addJsonObject {
                    put("role", "user")
                    put("content", "Question: $question\nFacts: ${describe(facts)}")
                }
            }
        }
        val request = HttpRequest.newBuilder(BASE.resolve("/api/chat")).timeout(Duration.ofMinutes(3))
            .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build()
        val response = runInterruptible(Dispatchers.IO) { client.send(request, HttpResponse.BodyHandlers.ofString()) }
        if (response.statusCode() != 200) {
            throw CheckFailed(msg("advice.model_failed", response.statusCode().toString()))
        }
        val content =
            Json.parseToJsonElement(response.body()).jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
        return parse(content)
    }

    companion object {
        private val BASE = URI("http://127.0.0.1:11434")
        private val client: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build()
        private fun instruction(language: String) =
            "You advise which files can move to a NAS. You only know the facts and the codes. " +
                "Write every text in $language. " +
                "Answer with JSON: {\"summary\": text, \"suggestions\": [{\"code\": code, " +
                "\"proposal\": \"archive\" or \"copy first\" or \"keep\", " +
                "\"reason\": short sentence, \"uncertain\": true or false}]}. " +
                "Only choose archive when eligible is true and nasCopy is Identical. " +
                "Put the most important suggestion first and do not make up codes or numbers."

        /**
         * Het eerste geïnstalleerde model, of null als Ollama niet draait of geen model heeft. Het antwoordt in
         * [language], de Engelse naam van een taal.
         */
        suspend fun find(language: String): OllamaModel? = runCatching {
            val request = HttpRequest.newBuilder(BASE.resolve("/api/tags")).timeout(Duration.ofSeconds(2)).build()
            val response = runInterruptible(Dispatchers.IO) {
                client.send(request, HttpResponse.BodyHandlers.ofString())
            }
            Json.parseToJsonElement(response.body()).jsonObject["models"]!!.jsonArray
                .firstNotNullOfOrNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }?.let {
                    OllamaModel(it, language)
                }
        }.getOrNull()

        internal fun describe(facts: List<Fact>): String = buildJsonObject {
            putJsonArray("files") {
                facts.forEach {
                    addJsonObject {
                        put("code", it.code)
                        put("type", it.kind.name)
                        put("size", Translations.of(Translations.FALLBACK).bytes(it.bytes))
                        put("daysUnchanged", it.ageDays)
                        put("project", it.project.name)
                        put("nasCopy", it.nasCopy.name)
                        put("eligible", it.eligible)
                    }
                }
            }
        }.toString()

        internal fun parse(content: String): ModelAnswer {
            val answer = Json.parseToJsonElement(content).jsonObject
            val suggestions =
                answer["suggestions"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { item ->
                    fun text(name: String) = (item[name] as? JsonPrimitive)?.contentOrNull
                    val proposal = when (text("proposal")?.lowercase()) {
                        "archive" -> Proposal.ArchiveNow
                        "copy first" -> Proposal.CopyFirst
                        "keep" -> Proposal.Keep
                        else -> return@mapNotNull null
                    }
                    Suggestion(
                        text("code") ?: return@mapNotNull null,
                        proposal,
                        plain(text("reason").orEmpty()),
                        (item["uncertain"] as? JsonPrimitive)?.booleanOrNull ?: true,
                    )
                }
            return ModelAnswer(plain((answer["summary"] as? JsonPrimitive)?.contentOrNull.orEmpty()), suggestions)
        }
    }
}
