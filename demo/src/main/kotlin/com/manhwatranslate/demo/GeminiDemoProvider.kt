package com.manhwatranslate.demo

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.ContextualTranslationProvider
import com.manhwatranslate.core.translate.LlmPrompt
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.TranslationFailure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Gemini, wired exactly like the app's provider (same prompt, same batching, thinking switched
 * off), so a chapter measured here answers for the build the reader installs.
 */
class GeminiDemoProvider(
    private val apiKey: String,
    private val model: String = "gemini-2.5-flash",
    private val tuning: TranslationTuning = TranslationTuning(),
) : ContextualTranslationProvider {

    override val id: String = "gemini"
    override val displayName: String = "Gemini ($model)"
    override val recommendedBatchSize: Int = 64

    override suspend fun translateWithContext(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
    ): List<String> {
        val key = apiKey.trim()
        if (key.isBlank()) throw TranslationFailure("Chưa có GEMINI_API_KEY", transient = false)
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/${model.trim()}:generateContent?key=$key"
        val prompt = LlmPrompt.system(target, tuning) + "\n\n" + LlmPrompt.user(texts, context)
        val payload = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("parts", buildJsonArray { add(buildJsonObject { put("text", prompt) }) })
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", tuning.llmTemperature.toDouble().coerceIn(0.0, 1.0))
                    put("maxOutputTokens", 8192)
                    put(
                        "thinkingConfig",
                        buildJsonObject { put("thinkingBudget", 0) },
                    )
                },
            )
        }
        val connection = java.net.URI(endpoint).toURL().openConnection()
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.connectTimeout = 20000
        connection.readTimeout = 120000
        connection.outputStream.use { it.write(payload.toString().toByteArray()) }
        val raw = connection.inputStream.bufferedReader().readText()
        val response = Json.parseToJsonElement(raw).jsonObject
        val content = response["candidates"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("content")
            ?.jsonObject
            ?.get("parts")
            ?.jsonArray
            ?.joinToString("") { part -> part.jsonObject["text"]?.jsonPrimitive?.content.orEmpty() }
        if (content.isNullOrBlank()) throw TranslationFailure("Gemini không trả về nội dung")
        return LlmPrompt.parse(content, texts.size)
    }
}
