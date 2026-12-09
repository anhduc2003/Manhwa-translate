package com.manhwatranslate.translate

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Asks an endpoint which models it serves, so the settings screen can offer a list instead of
 * asking the user to remember an id like `deepseek-chat` or `grok-4-fast-non-reasoning`.
 *
 * OpenAI-compatible servers answer `GET /v1/models`; Google's own list needs the key in the query
 * and only the entries that can actually answer `generateContent` are useful as translators.
 */
object ModelCatalog {

    suspend fun openAiModels(baseUrl: String, apiKey: String): List<String> {
        val server = baseUrl.trim().trimEnd('/')
        if (server.isEmpty()) throw TranslationException("Chưa nhập Base URL")
        val key = apiKey.trim()
        val headers = if (key.isNotEmpty()) mapOf("Authorization" to "Bearer $key") else emptyMap()
        val raw = HttpJson.get("$server/models", headers)
        val models = parseOpenAiModels(raw)
        if (models.isEmpty()) throw TranslationException("Máy chủ không trả về model nào để chọn")
        return models
    }

    /** Google lists `models/gemini-2.0-flash`; the config field wants the bare name. */
    suspend fun geminiModels(apiKey: String): List<String> {
        val key = apiKey.trim()
        if (key.isEmpty()) throw TranslationException("Chưa nhập API key cho Gemini")
        val raw = HttpJson.get("https://generativelanguage.googleapis.com/v1beta/models?key=$key")
        val models = parseGeminiModels(raw)
        if (models.isEmpty()) throw TranslationException("Không tìm thấy model Gemini nào dùng được")
        return models
    }

    internal fun parseOpenAiModels(raw: String): List<String> {
        val root = runCatching { HttpJson.json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        val entries = when {
            root is kotlinx.serialization.json.JsonArray -> root
            else -> root.jsonObject["data"]?.jsonArray
                ?: root.jsonObject["models"]?.jsonArray
                ?: return emptyList()
        }
        return entries
            .mapNotNull { entry ->
                val id = when (entry) {
                    is kotlinx.serialization.json.JsonPrimitive -> entry.content
                    else -> entry.jsonObject["id"]?.jsonPrimitive?.content
                        ?: entry.jsonObject["name"]?.jsonPrimitive?.content
                }
                id?.trim()?.takeIf { it.isNotEmpty() }
            }
            .distinct()
            .sorted()
    }

    internal fun parseGeminiModels(raw: String): List<String> {
        val root = runCatching { HttpJson.json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        val entries = root.jsonObject["models"]?.jsonArray ?: return emptyList()
        return entries
            .filter { entry ->
                val methods = entry.jsonObject["supportedGenerationMethods"]?.jsonArray
                    ?: return@filter true
                methods.any { it.jsonPrimitive.content.equals("generateContent", ignoreCase = true) }
            }
            .mapNotNull { entry -> entry.jsonObject["name"]?.jsonPrimitive?.content?.removePrefix("models/") }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }
}
