package com.manhwatranslate.translate

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.ComicStyleLocalizer
import com.manhwatranslate.core.translate.ContextualTranslationProvider
import com.manhwatranslate.core.translate.LlmPrompt
import com.manhwatranslate.core.translate.TranslationContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Any chat-completions endpoint: Kilo Free, OpenAI, DeepSeek, xAI Grok, Zhipu GLM, Groq, OpenRouter, Ollama/local. */
class OpenAiTranslationProvider(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val tuning: TranslationTuning = TranslationTuning(),
    private val requireKey: Boolean = true,
) : ContextualTranslationProvider {

    override val id: String = "openai"
    override val displayName: String = "OpenAI ($model)"

    // A whole page in one call keeps the speaker/relationship context in a single generation.
    override val recommendedBatchSize: Int = 64

    override suspend fun translateWithContext(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
    ): List<String> {
        val cleanKey = apiKey.trim()
        val isFreeGateway = baseUrl.contains("kilo.ai", ignoreCase = true) ||
            baseUrl.contains("127.0.0.1") ||
            baseUrl.contains("localhost") ||
            baseUrl.contains("192.168.")
        if (requireKey && cleanKey.isBlank() && !isFreeGateway) {
            throw TranslationException("Chưa nhập API key cho $baseUrl")
        }
        val endpoint = baseUrl.trimEnd('/') + "/chat/completions"
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", tuning.llmTemperature.toDouble().coerceIn(0.0, 1.0))
            put("messages", buildJsonArray {
                add(
                    buildJsonObject {
                        put("role", "system")
                        put("content", LlmPrompt.system(target, tuning))
                    },
                )
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", LlmPrompt.user(texts, context))
                    },
                )
            })
        }
        val headers = if (cleanKey.isNotBlank()) mapOf("Authorization" to "Bearer $cleanKey") else emptyMap()
        val response = HttpJson.post(
            url = endpoint,
            body = payload.toString(),
            headers = headers,
        )
        val content = response["choices"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("message")
            ?.jsonObject
            ?.get("content")
            ?.jsonPrimitive
            ?.content
            ?: throw TranslationException("Phản hồi của mô hình không có nội dung")
        val parsed = LlmPrompt.parse(content, texts.size)
        return parsed.mapIndexed { index, translated ->
            ComicStyleLocalizer.localize(
                translated = translated,
                source = texts[index],
                target = target,
                tuning = tuning,
                applyComicStyle = false,
            )
        }
    }
}

/** Google AI Studio's Gemini generateContent endpoint. */
class GeminiTranslationProvider(
    private val apiKey: String,
    private val model: String,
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
        // A key pasted from the AI Studio page often carries a trailing newline, and a newline in
        // a URL makes the whole call fail as a broken request rather than a bad key.
        val key = apiKey.trim()
        if (key.isBlank()) throw TranslationException("Chưa nhập API key cho Gemini")
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/${model.trim()}:generateContent?key=$key"
        val prompt = LlmPrompt.system(target, tuning) + "\n\n" + LlmPrompt.user(texts, context)
        val payload = buildJsonObject {
            put("contents", buildJsonArray {
                add(
                    buildJsonObject {
                        put("parts", buildJsonArray { add(buildJsonObject { put("text", prompt) }) })
                    },
                )
            })
            if (tuning.uncensored) {
                put(
                    "safetySettings",
                    buildJsonArray {
                        UNCENSORED_HARM_CATEGORIES.forEach { category ->
                            add(
                                buildJsonObject {
                                    put("category", category)
                                    put("threshold", "BLOCK_NONE")
                                },
                            )
                        }
                    },
                )
            }
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", tuning.llmTemperature.toDouble().coerceIn(0.0, 1.0))
                    // A page of dialogue fits comfortably; a truncated batch loses lines.
                    put("maxOutputTokens", 8192)
                    // Translating a page is not a reasoning task, and a thinking budget turns a
                    // 1 s answer into a 10-30 s one. The 2.5/3.x models take the switch; older
                    // models reject the field, so it is only sent where it is understood.
                    if (supportsThinkingBudget(model)) {
                        put(
                            "thinkingConfig",
                            buildJsonObject { put("thinkingBudget", 0) },
                        )
                    }
                },
            )
        }
        val response = HttpJson.post(endpoint, payload.toString())
        val content = response["candidates"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("content")
            ?.jsonObject
            ?.get("parts")
            ?.jsonArray
            ?.joinToString("") { part -> (part as? JsonObject)?.get("text")?.jsonPrimitive?.content.orEmpty() }
        if (content.isNullOrBlank()) throw TranslationException("Gemini không trả về nội dung")
        val parsed = LlmPrompt.parse(content, texts.size)
        return parsed.mapIndexed { index, translated ->
            ComicStyleLocalizer.localize(
                translated = translated,
                source = texts[index],
                target = target,
                tuning = tuning,
                applyComicStyle = false,
            )
        }
    }

    private companion object {
        /** Gemini 2.5 and 3.x accept a thinking budget; 1.x and 2.0 reject the field. */
        fun supportsThinkingBudget(model: String): Boolean {
            val name = model.lowercase()
            return name.contains("2.5") || name.startsWith("gemini-3") || name.contains("gemini-3")
        }

        val UNCENSORED_HARM_CATEGORIES = listOf(
            "HARM_CATEGORY_HARASSMENT",
            "HARM_CATEGORY_HATE_SPEECH",
            "HARM_CATEGORY_SEXUALLY_EXPLICIT",
            "HARM_CATEGORY_DANGEROUS_CONTENT",
        )
    }
}
