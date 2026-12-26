package com.manhwatranslate.translate

import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.ComicStyleLocalizer
import com.manhwatranslate.core.translate.ContextualTranslationProvider
import com.manhwatranslate.core.translate.DialogueIssue
import com.manhwatranslate.core.translate.DialoguePolish
import com.manhwatranslate.core.translate.DialogueRepairProvider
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
    private val source: SourceLanguage = SourceLanguage.AUTO,
) : ContextualTranslationProvider, DialogueRepairProvider {

    override val id: String = "openai"
    override val displayName: String = "OpenAI ($model)"
    override val preservesLettering: Boolean = true

    // A whole page in one call keeps the speaker/relationship context in a single generation.
    override val recommendedBatchSize: Int = 64

    private val endpoint: String get() = baseUrl.trimEnd('/') + "/chat/completions"

    private fun requestHeaders(): Map<String, String> {
        val cleanKey = apiKey.trim()
        val isFreeGateway = baseUrl.contains("kilo.ai", ignoreCase = true) ||
            baseUrl.contains("127.0.0.1") ||
            baseUrl.contains("localhost") ||
            baseUrl.contains("192.168.")
        if (requireKey && cleanKey.isBlank() && !isFreeGateway) {
            throw TranslationException("Chưa nhập API key cho $baseUrl")
        }
        return if (cleanKey.isNotBlank()) mapOf("Authorization" to "Bearer $cleanKey") else emptyMap()
    }

    private suspend fun complete(payload: JsonObject): String {
        val response = HttpJson.postAi(
            url = endpoint,
            body = payload.toString(),
            headers = requestHeaders(),
        )
        return response["choices"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("message")
            ?.jsonObject
            ?.get("content")
            ?.jsonPrimitive
            ?.content
            ?: throw TranslationException("Phản hồi của mô hình không có nội dung")
    }

    override suspend fun translateWithContext(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
    ): List<String> {
        val payload = chatPayload(model, texts, target, context, tuning, sourceLanguage, source)
        val content = complete(payload)
        val parsed = LlmPrompt.parse(content, texts.size)
        val effective = context.comicMode?.let { tuning.copy(comicMode = it) } ?: tuning
        return parsed.mapIndexed { index, translated ->
            ComicStyleLocalizer.localize(
                translated = translated,
                source = texts[index],
                target = target,
                tuning = effective,
                applyComicStyle = false,
                restoreNames = false,
            )
        }
    }

    override suspend fun repairDialogue(
        source: String,
        draft: String,
        issues: List<DialogueIssue>,
        script: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
    ): String? {
        val payload = chatRepairPayload(
            model = model,
            source = source,
            draft = draft,
            issues = issues,
            target = target,
            context = context,
            tuning = tuning,
            script = script,
            sourceLanguage = this.source,
        )
        return DialoguePolish.firstDialogueBlock(complete(payload)).takeIf { it.isNotBlank() }
    }
}

/**
 * The body one refused line is re-asked with. It is the same system prompt as a page translation
 * so the model keeps the user's style, glossary and pronoun rules, plus the sentence and the
 * reason it was refused.
 */
internal fun chatRepairPayload(
    model: String,
    source: String,
    draft: String,
    issues: List<DialogueIssue>,
    target: TranslationLanguage,
    context: TranslationContext,
    tuning: TranslationTuning,
    script: SourceScript = SourceScript.AUTO,
    sourceLanguage: SourceLanguage = SourceLanguage.AUTO,
): JsonObject = buildJsonObject {
    val language = if (sourceLanguage != SourceLanguage.AUTO) {
        sourceLanguage
    } else {
        SourceLanguage.forPage(script, listOf(source))
    }
    val effective = context.comicMode?.let { tuning.copy(comicMode = it) } ?: tuning
    put("model", model)
    // A repair asks for one wording, not a third paraphrase of a line that already failed once.
    put("temperature", 0.2)
    put("messages", buildJsonArray {
        add(
            buildJsonObject {
                put("role", "system")
                put("content", LlmPrompt.system(target, effective, source = script, language = language))
            },
        )
        add(
            buildJsonObject {
                put("role", "user")
                put("content", LlmPrompt.repairUser(source, draft, issues, target))
            },
        )
    })
}

/**
 * The body an OpenAI-compatible endpoint receives. Kept apart from the call so a test can read
 * exactly what the user's prompt, style and glossary turn into.
 */
internal fun chatPayload(
    model: String,
    texts: List<String>,
    target: TranslationLanguage,
    context: TranslationContext,
    tuning: TranslationTuning,
    script: SourceScript = SourceScript.AUTO,
    source: SourceLanguage = SourceLanguage.AUTO,
): JsonObject = buildJsonObject {
    val language = if (source != SourceLanguage.AUTO) source else SourceLanguage.forPage(script, texts)
    val effective = context.comicMode?.let { tuning.copy(comicMode = it) } ?: tuning
    put("model", model)
    put("temperature", effective.llmTemperature.toDouble().coerceIn(0.0, 1.0))
    put("messages", buildJsonArray {
        add(
            buildJsonObject {
                put("role", "system")
                put("content", LlmPrompt.system(target, effective, source = script, language = language))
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

/** Google AI Studio's Gemini generateContent endpoint. */
class GeminiTranslationProvider(
    private val apiKey: String,
    private val model: String,
    private val tuning: TranslationTuning = TranslationTuning(),
    private val source: SourceLanguage = SourceLanguage.AUTO,
) : ContextualTranslationProvider, DialogueRepairProvider {

    override val id: String = "gemini"
    override val displayName: String = "Gemini ($model)"
    override val preservesLettering: Boolean = true
    override val recommendedBatchSize: Int = 64

    override suspend fun translateWithContext(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
    ): List<String> {
        if (apiKey.isBlank()) throw TranslationException("Chưa nhập API key cho Gemini")
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/${model.trim()}:generateContent?key=$apiKey"
        val payload = geminiPayload(texts, target, context, tuning, sourceLanguage, source)
        val content = geminiContent(HttpJson.postAi(endpoint, payload.toString()))
        val parsed = LlmPrompt.parse(content, texts.size)
        val effective = context.comicMode?.let { tuning.copy(comicMode = it) } ?: tuning
        return parsed.mapIndexed { index, translated ->
            ComicStyleLocalizer.localize(
                translated = translated,
                source = texts[index],
                target = target,
                tuning = effective,
                applyComicStyle = false,
                restoreNames = false,
            )
        }
    }

    override suspend fun repairDialogue(
        source: String,
        draft: String,
        issues: List<DialogueIssue>,
        script: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
    ): String? {
        if (apiKey.isBlank()) return null
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/${model.trim()}:generateContent?key=$apiKey"
        val payload = geminiRepairPayload(
            source = source,
            draft = draft,
            issues = issues,
            target = target,
            context = context,
            tuning = tuning,
            script = script,
            sourceLanguage = this.source,
        )
        val content = geminiContent(HttpJson.postAi(endpoint, payload.toString()))
        return DialoguePolish.firstDialogueBlock(content).takeIf { it.isNotBlank() }
    }

}

private fun geminiContent(response: JsonObject): String {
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
    return content
}

private val GEMINI_HARM_CATEGORIES = listOf(
    "HARM_CATEGORY_HARASSMENT",
    "HARM_CATEGORY_HATE_SPEECH",
    "HARM_CATEGORY_SEXUALLY_EXPLICIT",
    "HARM_CATEGORY_DANGEROUS_CONTENT",
)

/**
 * The body Gemini receives: prompt, the optional safety overrides and the temperature the user
 * chose. Extracted so the settings-to-request path can be tested without a network.
 */
internal fun geminiPayload(
    texts: List<String>,
    target: TranslationLanguage,
    context: TranslationContext,
    tuning: TranslationTuning,
    script: SourceScript = SourceScript.AUTO,
    source: SourceLanguage = SourceLanguage.AUTO,
): JsonObject = buildJsonObject {
    val language = if (source != SourceLanguage.AUTO) source else SourceLanguage.forPage(script, texts)
    val effective = context.comicMode?.let { tuning.copy(comicMode = it) } ?: tuning
    put("systemInstruction", buildJsonObject {
        put("parts", buildJsonArray {
            add(buildJsonObject { put("text", LlmPrompt.system(target, effective, source = script, language = language)) })
        })
    })
    put("contents", buildJsonArray {
        add(
            buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", LlmPrompt.user(texts, context)) })
                })
            },
        )
    })
    if (tuning.uncensored) {
        put(
            "safetySettings",
            buildJsonArray {
                GEMINI_HARM_CATEGORIES.forEach { category ->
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
            put("maxOutputTokens", 4096)
        },
    )
}

/**
 * The Gemini body for one refused line: the same system prompt as a page, the sentence, the draft
 * and the reason, with a low temperature so the repair settles on one wording.
 */
internal fun geminiRepairPayload(
    source: String,
    draft: String,
    issues: List<DialogueIssue>,
    target: TranslationLanguage,
    context: TranslationContext,
    tuning: TranslationTuning,
    script: SourceScript = SourceScript.AUTO,
    sourceLanguage: SourceLanguage = SourceLanguage.AUTO,
): JsonObject = buildJsonObject {
    val language = if (sourceLanguage != SourceLanguage.AUTO) {
        sourceLanguage
    } else {
        SourceLanguage.forPage(script, listOf(source))
    }
    val effective = context.comicMode?.let { tuning.copy(comicMode = it) } ?: tuning
    put("systemInstruction", buildJsonObject {
        put("parts", buildJsonArray {
            add(buildJsonObject { put("text", LlmPrompt.system(target, effective, source = script, language = language)) })
        })
    })
    put("contents", buildJsonArray {
        add(
            buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", LlmPrompt.repairUser(source, draft, issues, target)) })
                })
            },
        )
    })
    if (tuning.uncensored) {
        put(
            "safetySettings",
            buildJsonArray {
                GEMINI_HARM_CATEGORIES.forEach { category ->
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
            put("temperature", 0.2)
            put("maxOutputTokens", 4096)
        },
    )
}
