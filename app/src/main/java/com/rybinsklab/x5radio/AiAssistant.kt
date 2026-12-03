package com.rybinsklab.x5radio

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL

/**
 * Лёгкий ИИ-советник через OpenAI-совместимый API (chat/completions).
 * Endpoint/ключ/модель настраиваются в приложении.
 */
object AiAssistant {

    data class Config(val baseUrl: String, val apiKey: String, val model: String)

    /** Спросить ИИ: подать контекст приёмника и вопрос. */
    fun ask(cfg: Config, userPrompt: String, radioContext: String): Result<String> {
        if (cfg.baseUrl.isBlank() || cfg.apiKey.isBlank() || cfg.model.isBlank()) {
            return Result.failure(IllegalStateException("Заполните адрес API, ключ и модель"))
        }
        val url = cfg.baseUrl.trimEnd('/') +
                if (cfg.baseUrl.contains("/chat/completions")) "" else "/chat/completions"

        val body = buildJsonObject {
            put("model", cfg.model)
            put("temperature", 0.4)
            put("max_tokens", 700)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put(
                        "content",
                        "Ты — эксперт по коротковолновому приёму (SI4732) и DX-поиску. " +
                                "Отвечай по-русски, кратко и практично: конкретные частоты в кГц/МГц, " +
                                "диапазоны, время UTC. Учитывай время суток и широту приёмника."
                    )
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", radioContext + "\n\nВопрос: " + userPrompt)
                })
            }.let { JsonArray(it.toList()) })
        }.toString()

        return runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 120000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer " + cfg.apiKey)
            val bytes = body.toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readBytes()
                ?: ByteArray(0)
            conn.disconnect()
            if (code !in 200..299) {
                error("HTTP $code: " + resp.toString(Charsets.UTF_8).take(300))
            }
            extractContent(resp.toString(Charsets.UTF_8))
        }
    }

    /** choices[0].message.content из ответа chat/completions. */
    private fun extractContent(jsonText: String): String {
        val obj = Json.parseToJsonElement(jsonText).let { it as? kotlinx.serialization.json.JsonObject }
            ?: error("Некорректный ответ API")
        val choices = obj["choices"] as? JsonArray ?: error("В ответе нет choices")
        val first = choices.firstOrNull() as? kotlinx.serialization.json.JsonObject ?: error("Пустой choices")
        val message = first["message"] as? kotlinx.serialization.json.JsonObject ?: error("Нет message")
        val content = (message["content"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            ?: error("Нет content")
        return content
    }
}
