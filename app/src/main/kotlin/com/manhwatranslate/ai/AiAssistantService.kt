package com.manhwatranslate.ai

import com.manhwatranslate.core.edit.AiAssistantPlan
import com.manhwatranslate.core.edit.AiAssistantPlanParser
import com.manhwatranslate.core.edit.AiAssistantPromptBuilder
import com.manhwatranslate.core.edit.AiPageSnapshot
import com.manhwatranslate.core.edit.OfflineRuleAiPlanner
import com.manhwatranslate.translate.HttpJson
import com.manhwatranslate.translate.LocalLlmTranslationProvider
import com.manhwatranslate.translate.TranslationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class AiAssistantResponse(
    val plan: AiAssistantPlan,
    val latencyMs: Long,
    val backendBadge: String,
    val modelUsed: String,
)

class AiAssistantService(
    private val localLlmResolver: () -> LocalLlmTranslationProvider,
) {

    suspend fun askAndPlan(
        preset: AiProviderPreset,
        baseUrl: String,
        apiKey: String,
        model: String,
        snapshot: AiPageSnapshot,
        recentHistory: List<Pair<String, String>>,
        userCommand: String,
        hybridInstantOffline: Boolean = true,
    ): AiAssistantResponse {
        val started = System.currentTimeMillis()
        val rawBase = baseUrl.trim().ifBlank { preset.defaultBaseUrl }
        val effectiveBase = if (preset == AiProviderPreset.KILO_FREE && rawBase.contains("ai-gateway.kilo.ai")) {
            preset.defaultBaseUrl
        } else rawBase
        val effectiveModel = model.trim().ifBlank { preset.defaultModel }

        // Hybrid zero-latency path: clear tool directives execute in <5ms on-device without waiting for network.
        if (preset == AiProviderPreset.LOCAL_INSTANT || hybridInstantOffline) {
            val instant = OfflineRuleAiPlanner.plan(userCommand, snapshot)
            if (instant != null) {
                return AiAssistantResponse(
                    plan = instant,
                    latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                    backendBadge = "Offline 0ms CPU",
                    modelUsed = "Manhwa NLU v1",
                )
            }
            if (preset == AiProviderPreset.LOCAL_INSTANT) {
                val localLlm = localLlmResolver()
                if (localLlm.isModelAvailable()) {
                    val ggufAnswer = runLocalGguf(localLlm, snapshot, recentHistory, userCommand)
                    return AiAssistantResponse(
                        plan = ggufAnswer,
                        latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                        backendBadge = localLlm.activeBackendSummary.ifBlank { "GGUF CPU/GPU" },
                        modelUsed = localLlm.modelPath.substringAfterLast('/'),
                    )
                }
                return AiAssistantResponse(
                    plan = AiAssistantPlan(
                        reply = "Lệnh này cần mô hình AI tạo sinh (hoặc bạn thử diễn đạt rõ hơn như: " +
                            "\"Tất cả khung cỡ 26 chữ đen viền trắng căn giữa\", \"Phục hồi vùng 1 về gốc\", " +
                            "\"Đổi giọng kiếm hiệp\", \"Tìm 'cậu' thay bằng 'ngươi'\"). " +
                            "Bạn cũng có thể chọn **Kilo Free** hoặc tải model **GGUF ~398 MB** ngay ở tab **Model · API · Offline**!",
                        actions = emptyList(),
                        sourceLabel = "Offline 0ms",
                    ),
                    latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                    backendBadge = "Offline 0ms",
                    modelUsed = "Manhwa NLU v1",
                )
            }
        }

        if (preset == AiProviderPreset.LOCAL_GGUF) {
            val localLlm = localLlmResolver()
            val plan = runLocalGguf(localLlm, snapshot, recentHistory, userCommand)
            return AiAssistantResponse(
                plan = plan,
                latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                backendBadge = localLlm.activeBackendSummary.ifBlank { "GGUF CPU/GPU" },
                modelUsed = localLlm.modelPath.substringAfterLast('/').ifBlank { "GGUF Offline" },
            )
        }

        val systemPrompt = AiAssistantPromptBuilder.systemPrompt(compact = false)
        val userPrompt = AiAssistantPromptBuilder.userPrompt(snapshot, recentHistory, userCommand)
        var actualModelUsed = effectiveModel
        val rawText = try {
            if (preset == AiProviderPreset.GEMINI) {
                callGemini(apiKey = apiKey, model = effectiveModel, system = systemPrompt, user = userPrompt)
            } else {
                callOpenAiCompatible(
                    preset = preset,
                    baseUrl = effectiveBase,
                    apiKey = apiKey,
                    model = effectiveModel,
                    system = systemPrompt,
                    user = userPrompt,
                )
            }
        } catch (primaryErr: Exception) {
            // Fast automatic fallback on Kilo Free if router picked a slow/unavailable model
            if (preset == AiProviderPreset.KILO_FREE && effectiveModel != "nvidia/nemotron-3.5-lightning:free") {
                actualModelUsed = "nvidia/nemotron-3.5-lightning:free"
                callOpenAiCompatible(
                    preset = preset,
                    baseUrl = preset.defaultBaseUrl,
                    apiKey = apiKey,
                    model = actualModelUsed,
                    system = systemPrompt,
                    user = userPrompt,
                )
            } else {
                throw primaryErr
            }
        }

        val parsed = AiAssistantPlanParser.parse(rawText, snapshot)
            ?: AiAssistantPlan(
                reply = rawText.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
                    .ifBlank { "AI không trả về nội dung." },
                actions = emptyList(),
                sourceLabel = preset.shortLabel,
            )

        return AiAssistantResponse(
            plan = parsed.copy(sourceLabel = "${preset.shortLabel} ($actualModelUsed)"),
            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            backendBadge = preset.shortLabel,
            modelUsed = actualModelUsed,
        )
    }

    private suspend fun runLocalGguf(
        localLlm: LocalLlmTranslationProvider,
        snapshot: AiPageSnapshot,
        recentHistory: List<Pair<String, String>>,
        userCommand: String,
    ): AiAssistantPlan {
        if (!localLlm.isModelAvailable()) {
            throw TranslationException(
                "Chưa có mô hình Offline GGUF trên máy. Vào tab Model · API · Offline → chọn tải Qwen 2.5 0.5B (~398 MB) hoặc Sailor2 1B, hoặc chuyển sang Offline 0ms!",
            )
        }
        if (AiAssistantPlanParser.looksLikeConversationalQuery(userCommand)) {
            val sysChat = "Bạn là Trợ lý AI biên tập truyện tranh Manhwa. Trả lời tự nhiên, thân thiện và ngắn gọn bằng tiếng Việt (tối đa 2 câu)."
            val usrChat = "Trang hiện có ${snapshot.regions.size} khung chữ. Người dùng nói: ${userCommand.trim()}"
            val rawChat = localLlm.chatComplete(
                systemPrompt = sysChat,
                userPrompt = usrChat,
                maxPredict = 96,
                temperature = 0.45f,
                expectJson = false,
                timeoutMs = 25_000L,
            )
            val cleanChat = AiAssistantPlanParser.extractReplyFallback(rawChat)
                ?: rawChat.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
            return AiAssistantPlan(
                reply = cleanChat.ifBlank { "Xin chào! Tôi đã sẵn sàng nhận lệnh chỉnh sửa cho ${snapshot.regions.size} khung trên trang." },
                actions = emptyList(),
                sourceLabel = "GGUF Offline",
            )
        }
        val systemPrompt = AiAssistantPromptBuilder.systemPrompt(compact = true)
        val userPrompt = AiAssistantPromptBuilder.userPrompt(
            snapshot = snapshot,
            recentHistory = recentHistory,
            userCommand = userCommand,
            maxRegionsInPrompt = 8,
            compact = true,
        )
        val raw = localLlm.chatComplete(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            maxPredict = 220,
            temperature = 0.15f,
            expectJson = true,
            timeoutMs = 35_000L,
        )
        val parsed = AiAssistantPlanParser.parse(raw, snapshot)
        if (parsed != null) return parsed.copy(sourceLabel = "GGUF Offline")
        val fallbackReply = AiAssistantPlanParser.extractReplyFallback(raw)
        return AiAssistantPlan(
            reply = fallbackReply ?: "Model offline chưa tạo xong lệnh chi tiết. Hãy thử diễn đạt cụ thể hơn (vd: \"Cỡ chữ 26 màu đen căn giữa\" hoặc \"Phục hồi vùng 1 về gốc\").",
            actions = emptyList(),
            sourceLabel = "GGUF Offline",
        )
    }

    private suspend fun callOpenAiCompatible(
        preset: AiProviderPreset,
        baseUrl: String,
        apiKey: String,
        model: String,
        system: String,
        user: String,
    ): String {
        val cleanKey = apiKey.trim()
        if (preset.requiresApiKey && cleanKey.isBlank()) {
            throw TranslationException("Chưa nhập API key cho ${preset.shortLabel}. Hãy bấm Đổi Model / API để dán key hoặc chuyển sang Kilo Free.")
        }
        val endpoint = baseUrl.trimEnd('/') + "/chat/completions"
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", 0.22)
            put("max_tokens", 1600)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", system)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", user)
                })
            })
        }
        val headers = buildMap {
            if (cleanKey.isNotBlank()) put("Authorization", "Bearer $cleanKey")
            if (preset == AiProviderPreset.OPENROUTER_FREE || baseUrl.contains("openrouter.ai")) {
                put("HTTP-Referer", "https://github.com/anhduc2003/Manhwa-translate")
                put("X-Title", "Manhwa Translate Studio")
            }
        }
        val response = HttpJson.postAi(url = endpoint, body = payload.toString(), headers = headers)
        return response["choices"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("message")
            ?.jsonObject
            ?.get("content")
            ?.jsonPrimitive
            ?.content
            ?.takeIf { it.isNotBlank() }
            ?: throw TranslationException("${preset.shortLabel} không trả về nội dung")
    }

    private suspend fun callGemini(
        apiKey: String,
        model: String,
        system: String,
        user: String,
    ): String {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            throw TranslationException("Chưa nhập API key Google Gemini")
        }
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/${model.trim()}:generateContent?key=$cleanKey"
        val payload = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", system) }) })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray { add(buildJsonObject { put("text", user) }) })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.22)
                put("maxOutputTokens", 2048)
                put("responseMimeType", "application/json")
            })
        }
        val response = HttpJson.postAi(endpoint, payload.toString())
        return response["candidates"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("content")
            ?.jsonObject
            ?.get("parts")
            ?.jsonArray
            ?.joinToString("") { part -> (part as? JsonObject)?.get("text")?.jsonPrimitive?.content.orEmpty() }
            ?.takeIf { it.isNotBlank() }
            ?: throw TranslationException("Gemini không trả về nội dung")
    }

    /**
     * Fetches live model IDs from Kilo Gateway ($0 free prioritized), OpenRouter, Gemini,
     * OpenAI-compatible APIs, or local Ollama/LM Studio servers.
     */
    suspend fun fetchLiveModels(
        preset: AiProviderPreset,
        baseUrl: String,
        apiKey: String,
    ): List<String> {
        val cleanKey = apiKey.trim()
        if (preset == AiProviderPreset.GEMINI) {
            if (cleanKey.isBlank()) return preset.suggestedModels
            val raw = HttpJson.get("https://generativelanguage.googleapis.com/v1beta/models?key=$cleanKey")
            val root = HttpJson.json.parseToJsonElement(raw).jsonObject
            return root["models"]?.jsonArray.orEmpty().mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.content?.removePrefix("models/") ?: return@mapNotNull null
                if (name.contains("gemini", ignoreCase = true)) name else null
            }.distinct().take(40).ifEmpty { preset.suggestedModels }
        }
        val base = baseUrl.trim().ifBlank { preset.defaultBaseUrl }.trimEnd('/')
        val headers = if (cleanKey.isNotBlank()) mapOf("Authorization" to "Bearer $cleanKey") else emptyMap()
        val raw = HttpJson.get("$base/models", headers)
        val root = HttpJson.json.parseToJsonElement(raw).jsonObject
        val data = root["data"] as? JsonArray ?: return preset.suggestedModels

        val freeIds = mutableListOf<String>()
        val paidIds = mutableListOf<String>()
        for (el in data) {
            val obj = el as? JsonObject ?: continue
            val id = obj["id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: continue
            val pricing = obj["pricing"] as? JsonObject
            val promptZero = pricing?.get("prompt")?.jsonPrimitive?.content?.toDoubleOrNull() == 0.0
            val completionZero = pricing?.get("completion")?.jsonPrimitive?.content?.toDoubleOrNull() == 0.0
            val looksFree = id.endsWith(":free") || id.contains("/free") || (promptZero && completionZero)
            if (looksFree) freeIds += id else paidIds += id
        }
        return when (preset) {
            AiProviderPreset.KILO_FREE, AiProviderPreset.OPENROUTER_FREE ->
                (listOf(preset.defaultModel) + freeIds).distinct().take(60)
            else ->
                (freeIds + paidIds).distinct().take(60).ifEmpty { preset.suggestedModels }
        }
    }

    suspend fun testConnection(
        preset: AiProviderPreset,
        baseUrl: String,
        apiKey: String,
        model: String,
    ): String {
        val started = System.currentTimeMillis()
        if (preset == AiProviderPreset.LOCAL_INSTANT) {
            return "Offline NLU sẵn sàng (<1ms) • ${DeviceHardwareProfiler.profile().summary()}"
        }
        if (preset == AiProviderPreset.LOCAL_GGUF) {
            val llm = localLlmResolver()
            val out = llm.chatComplete(
                systemPrompt = "Reply OK only.",
                userPrompt = "OK?",
                maxPredict = 32,
                temperature = 0f,
                expectJson = false,
                timeoutMs = 20_000L,
            )
            val ms = System.currentTimeMillis() - started
            return "GGUF OK (${ms}ms) • ${llm.activeBackendSummary}: ${out.trim().take(24)}"
        }
        val effectiveBase = baseUrl.trim().ifBlank { preset.defaultBaseUrl }
        val effectiveModel = model.trim().ifBlank { preset.defaultModel }
        val reply = if (preset == AiProviderPreset.GEMINI) {
            callGemini(apiKey, effectiveModel, "Reply with OK", "Ping")
        } else {
            callOpenAiCompatible(preset, effectiveBase, apiKey, effectiveModel, "Reply with OK", "Ping")
        }
        val ms = System.currentTimeMillis() - started
        return "${preset.shortLabel} OK (${ms}ms · $effectiveModel): ${reply.trim().take(32)}"
    }
}
