package com.manhwatranslate.ai

import com.manhwatranslate.core.edit.AiAssistantPlan
import com.manhwatranslate.core.edit.AiAssistantPlanParser
import com.manhwatranslate.core.edit.AiAssistantPromptBuilder
import com.manhwatranslate.core.edit.AiPageSnapshot
import com.manhwatranslate.core.edit.OfflineRuleAiPlanner
import com.manhwatranslate.core.edit.PostVerificationResult
import com.manhwatranslate.translate.HttpJson
import com.manhwatranslate.translate.LocalLlmTranslationProvider
import com.manhwatranslate.translate.TranslationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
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

private data class RawLlmOutput(
    val content: String,
    val externalReasoning: String = "",
)

class AiAssistantService(
    private val localLlmResolver: () -> LocalLlmTranslationProvider,
    /**
     * The key saved for a preset. The sheet keeps the typed key in its own field, which is empty
     * when the key was entered once and never re-typed — the provider then saw an empty key and
     * failed (or fell back), which looked like "the API is not connected".
     */
    private val savedKeyFor: (AiProviderPreset) -> String = { "" },
) {

    /**
     * True when the on-device planner answers instead of the selected provider.
     *
     * Only an offline engine can be "sped up" by the rules planner: with a cloud model connected
     * the reader asked that model, and taking the shortcut anyway is why the chat looked like it
     * ignored the API. A cloud failure still degrades through [offlineRescue].
     */
    internal fun usesOfflinePlanner(preset: AiProviderPreset, hybridInstantOffline: Boolean): Boolean =
        preset.isOffline && (hybridInstantOffline || preset == AiProviderPreset.LOCAL_INSTANT)

    /** The key the call should use: what the caller passed, or the one saved for the preset. */
    internal fun resolveKey(preset: AiProviderPreset, apiKey: String): String {
        val typed = apiKey.trim()
        if (typed.isNotBlank()) return typed
        return savedKeyFor(preset).trim()
    }

    private companion object {
        /** What Kilo Free is retried on when the routed model is slow or unavailable. */
        const val KILO_FAST_MODEL = "nvidia/nemotron-3.5-lightning:free"
    }

    suspend fun askAndPlan(
        preset: AiProviderPreset,
        baseUrl: String,
        apiKey: String,
        model: String,
        snapshot: AiPageSnapshot,
        recentHistory: List<Pair<String, String>>,
        userCommand: String,
        hybridInstantOffline: Boolean = true,
        deepThinking: Boolean = true,
        onDelta: (suspend (String) -> Unit)? = null,
    ): AiAssistantResponse {
        val started = System.currentTimeMillis()
        val rawBase = baseUrl.trim().ifBlank { preset.defaultBaseUrl }
        val effectiveBase = if (preset == AiProviderPreset.KILO_FREE && rawBase.contains("ai-gateway.kilo.ai")) {
            preset.defaultBaseUrl
        } else rawBase
        val effectiveModel = model.trim().ifBlank { preset.defaultModel }

        // Hybrid zero-latency path: clear tool directives execute on-device with page inspection +
        // post-verification. It belongs to the offline engines: when a cloud model is selected the
        // reader asked *that* model, and answering from the rules engine was why a connected API
        // looked like it was never used. A cloud failure still falls back through [offlineRescue].
        if (usesOfflinePlanner(preset, hybridInstantOffline)) {
            val instant = OfflineRuleAiPlanner.plan(userCommand, snapshot, deepThinking = deepThinking)
            if (instant != null) {
                return AiAssistantResponse(
                    plan = instant,
                    latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                    backendBadge = "Offline 0ms CPU",
                    modelUsed = if (deepThinking) "Manhwa Reasoner" else "Manhwa NLU v1",
                )
            }
            if (preset == AiProviderPreset.LOCAL_INSTANT) {
                val localLlm = localLlmResolver()
                if (localLlm.isModelAvailable()) {
                    val ggufAnswer = runLocalGguf(localLlm, snapshot, recentHistory, userCommand, deepThinking = deepThinking)
                    return AiAssistantResponse(
                        plan = ggufAnswer,
                        latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                        backendBadge = localLlm.activeBackendSummary.ifBlank { "GGUF CPU/GPU" },
                        modelUsed = localLlm.modelPath.substringAfterLast('/'),
                    )
                }
                val auditFallback = OfflineRuleAiPlanner.plan("kiểm tra trang", snapshot, deepThinking = true)
                return AiAssistantResponse(
                    plan = AiAssistantPlan(
                        reply = "Câu lệnh mở này cần mô hình AI tạo sinh (hoặc bạn thử: \"kiểm tra và tự sửa hết lỗi trang này\", " +
                            "\"tất cả khung cỡ 26 chữ đen viền trắng căn giữa\", \"phục hồi vùng 1 về gốc\").\n\n" +
                            auditFallback?.reply.orEmpty(),
                        actions = emptyList(),
                        thinking = auditFallback?.thinking.orEmpty(),
                        sourceLabel = "Offline Reasoner",
                    ),
                    latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                    backendBadge = "Offline Reasoner",
                    modelUsed = "Manhwa NLU",
                )
            }
        }

        if (preset == AiProviderPreset.LOCAL_GGUF) {
            val localLlm = localLlmResolver()
            val plan = runLocalGguf(localLlm, snapshot, recentHistory, userCommand, deepThinking = deepThinking)
            return AiAssistantResponse(
                plan = plan,
                latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                backendBadge = localLlm.activeBackendSummary.ifBlank { "GGUF CPU/GPU" },
                modelUsed = localLlm.modelPath.substringAfterLast('/').ifBlank { "GGUF Offline" },
            )
        }

        val systemPrompt = AiAssistantPromptBuilder.systemPrompt(compact = false, deepThinking = deepThinking)
        val userPrompt = AiAssistantPromptBuilder.userPrompt(snapshot, recentHistory, userCommand, includeDiagnostics = true)
        val call = try {
            callPlannedProvider(
                preset = preset,
                baseUrl = effectiveBase,
                apiKey = resolveKey(preset, apiKey),
                model = effectiveModel,
                system = systemPrompt,
                user = userPrompt,
                deepThinking = deepThinking,
                onDelta = onDelta,
            )
        } catch (primaryErr: Exception) {
            // A dead provider must not leave the page uneditable when the phone can plan the edit
            // itself: the rules engine answers the same directive, so the chat degrades to offline
            // instead of to an error. A question the rules cannot answer still reports the failure.
            offlineRescue(userCommand, snapshot, deepThinking, preset, primaryErr)?.let { return it }
            throw primaryErr
        }
        val rawOutput = call.first
        val actualModelUsed = call.second

        val parsed = AiAssistantPlanParser.parse(rawOutput.content, snapshot, externalReasoning = rawOutput.externalReasoning)
            ?: AiAssistantPlan(
                reply = rawOutput.content.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
                    .ifBlank { "AI không trả về nội dung." },
                actions = emptyList(),
                thinking = rawOutput.externalReasoning,
                sourceLabel = preset.shortLabel,
            )

        return AiAssistantResponse(
            plan = parsed.copy(sourceLabel = "${preset.shortLabel} ($actualModelUsed)"),
            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            backendBadge = preset.shortLabel,
            modelUsed = actualModelUsed,
        )
    }

    /** Round-2 verification & follow-up refinement when post-action checks report remaining issues. */
    suspend fun verifyAndRefine(
        preset: AiProviderPreset,
        baseUrl: String,
        apiKey: String,
        model: String,
        userCommand: String,
        verification: PostVerificationResult,
        afterSnapshot: AiPageSnapshot,
    ): AiAssistantPlan? {
        if (preset == AiProviderPreset.LOCAL_INSTANT || preset == AiProviderPreset.LOCAL_GGUF) {
            return null
        }
        val rawBase = baseUrl.trim().ifBlank { preset.defaultBaseUrl }
        val effectiveBase = if (preset == AiProviderPreset.KILO_FREE && rawBase.contains("ai-gateway.kilo.ai")) {
            preset.defaultBaseUrl
        } else rawBase
        val effectiveModel = model.trim().ifBlank { preset.defaultModel }
        val sys = AiAssistantPromptBuilder.systemPrompt(compact = true, deepThinking = true)
        val usr = AiAssistantPromptBuilder.verificationPrompt(userCommand, verification, afterSnapshot)
        val key = resolveKey(preset, apiKey)
        val raw = if (preset == AiProviderPreset.GEMINI) {
            callGemini(key, effectiveModel, sys, usr, deepThinking = true)
        } else {
            callOpenAiCompatible(preset, effectiveBase, key, effectiveModel, sys, usr, deepThinking = true)
        }
        return AiAssistantPlanParser.parse(raw.content, afterSnapshot, externalReasoning = raw.externalReasoning)
    }

    /**
     * The chosen provider's answer, and which model actually produced it.
     *
     * Kilo Free routes to whatever model its gateway picks, and a routed model that is slow or
     * down fails the request; one retry on the small model it always serves turns that into an
     * answer instead of an error. Every other provider fails as it comes, and the caller decides
     * what to fall back to.
     */
    private suspend fun callPlannedProvider(
        preset: AiProviderPreset,
        baseUrl: String,
        apiKey: String,
        model: String,
        system: String,
        user: String,
        deepThinking: Boolean,
        onDelta: (suspend (String) -> Unit)? = null,
    ): Pair<RawLlmOutput, String> = try {
        val output = if (preset == AiProviderPreset.GEMINI) {
            callGemini(apiKey = apiKey, model = model, system = system, user = user, deepThinking = deepThinking)
        } else if (onDelta != null) {
            // Streaming only changes when the words appear, never what the plan is: the whole
            // answer is re-parsed from the assembled text exactly as the non-streamed one was.
            callOpenAiStreaming(
                preset = preset,
                baseUrl = baseUrl,
                apiKey = apiKey,
                model = model,
                system = system,
                user = user,
                deepThinking = deepThinking,
                onDelta = onDelta,
            )
        } else {
            callOpenAiCompatible(
                preset = preset,
                baseUrl = baseUrl,
                apiKey = apiKey,
                model = model,
                system = system,
                user = user,
                deepThinking = deepThinking,
            )
        }
        output to model
    } catch (primaryErr: Exception) {
        if (preset == AiProviderPreset.KILO_FREE && model != KILO_FAST_MODEL) {
            val retried = callOpenAiCompatible(
                preset = preset,
                baseUrl = preset.defaultBaseUrl,
                apiKey = apiKey,
                model = KILO_FAST_MODEL,
                system = system,
                user = user,
                deepThinking = deepThinking,
            )
            retried to KILO_FAST_MODEL
        } else {
            throw primaryErr
        }
    }

    /**
     * The on-device planner's answer to [userCommand], used when the chosen provider could not be
     * reached. Null when the rules cannot do anything with the command, so the caller reports the
     * provider's own error rather than a reply that pretends to have understood a question.
     */
    private fun offlineRescue(
        userCommand: String,
        snapshot: AiPageSnapshot,
        deepThinking: Boolean,
        preset: AiProviderPreset,
        failure: Exception,
    ): AiAssistantResponse? {
        val started = System.currentTimeMillis()
        val plan = OfflineRuleAiPlanner.plan(userCommand, snapshot, deepThinking = deepThinking) ?: return null
        val reason = failure.message?.take(140)?.ifBlank { null } ?: failure.javaClass.simpleName
        return AiAssistantResponse(
            plan = plan.copy(
                reply = plan.reply + "\n\nKhông gọi được ${preset.shortLabel} ($reason), nên lệnh này " +
                    "đã được xử lý bằng bộ máy trên máy.",
                sourceLabel = "Offline dự phòng",
            ),
            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            backendBadge = "Offline dự phòng",
            modelUsed = if (deepThinking) "Manhwa Reasoner" else "Manhwa NLU",
        )
    }

    private suspend fun runLocalGguf(
        localLlm: LocalLlmTranslationProvider,
        snapshot: AiPageSnapshot,
        recentHistory: List<Pair<String, String>>,
        userCommand: String,
        deepThinking: Boolean,
    ): AiAssistantPlan {
        if (!localLlm.isModelAvailable()) {
            throw TranslationException(
                "Chưa có mô hình Offline GGUF trên máy. Vào tab Model · API · Offline → chọn tải DeepSeek-R1 1.5B (Thinking), Sailor2 1B hoặc Gemma 3 1B, hoặc chuyển sang Offline 0ms!",
            )
        }
        if (AiAssistantPlanParser.looksLikeConversationalQuery(userCommand)) {
            val sysChat = if (deepThinking) {
                "Bạn là Trợ lý AI biên tập truyện tranh Manhwa. Hãy suy nghĩ ngắn trong <think>...</think> rồi trả lời chi tiết, tự nhiên và hữu ích bằng tiếng Việt."
            } else {
                "Bạn là Trợ lý AI biên tập truyện tranh Manhwa. Trả lời tự nhiên và ngắn gọn bằng tiếng Việt (tối đa 2 câu)."
            }
            val usrChat = "Trang ${snapshot.pageWidth}x${snapshot.pageHeight}px có ${snapshot.regions.size} khung chữ. " +
                "Người dùng hỏi: ${userCommand.trim()}"
            val rawChat = localLlm.chatComplete(
                systemPrompt = sysChat,
                userPrompt = usrChat,
                maxPredict = if (deepThinking) 240 else 96,
                temperature = 0.35f,
                expectJson = false,
                allowThink = deepThinking,
                timeoutMs = if (deepThinking) 45_000L else 25_000L,
            )
            val thinkMatches = Regex("""(?is)<think>(.*?)</think>""").findAll(rawChat)
                .map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.joinToString("\n")
            val cleanChat = AiAssistantPlanParser.extractReplyFallback(rawChat)
                ?: rawChat.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
            return AiAssistantPlan(
                reply = cleanChat.ifBlank { "Xin chào! Tôi đã sẵn sàng nhận lệnh chỉnh sửa cho ${snapshot.regions.size} khung trên trang." },
                actions = emptyList(),
                thinking = thinkMatches,
                sourceLabel = "GGUF Offline",
            )
        }
        val systemPrompt = AiAssistantPromptBuilder.systemPrompt(compact = true, deepThinking = deepThinking)
        val userPrompt = AiAssistantPromptBuilder.userPrompt(
            snapshot = snapshot,
            recentHistory = recentHistory,
            userCommand = userCommand,
            maxRegionsInPrompt = 8,
            compact = true,
            includeDiagnostics = deepThinking,
        )
        val raw = localLlm.chatComplete(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            maxPredict = if (deepThinking) 420 else 220,
            temperature = 0.18f,
            expectJson = true,
            allowThink = deepThinking,
            timeoutMs = if (deepThinking) 55_000L else 35_000L,
        )
        val parsed = AiAssistantPlanParser.parse(raw, snapshot)
        if (parsed != null) return parsed.copy(sourceLabel = "GGUF Offline")
        val fallbackReply = AiAssistantPlanParser.extractReplyFallback(raw)
        val fallbackThink = Regex("""(?is)<think>(.*?)</think>""").findAll(raw)
            .map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        return AiAssistantPlan(
            reply = fallbackReply ?: "Model offline chưa tạo xong lệnh chi tiết. Hãy thử diễn đạt cụ thể hơn (vd: \"Cỡ chữ 26 màu đen căn giữa\" hoặc \"Kiểm tra và tự sửa hết lỗi\").",
            actions = emptyList(),
            thinking = fallbackThink,
            sourceLabel = "GGUF Offline",
        )
    }

    /**
     * The same request as [callOpenAiCompatible], asked to stream, with the plan's reply shown as it
     * forms. [onDelta] receives the reply text parsed out of the half-written JSON, so what appears
     * in the chat is the answer rather than braces and field names.
     */
    private fun headersFor(preset: AiProviderPreset, baseUrl: String, cleanKey: String): Map<String, String> =
        buildMap {
            if (cleanKey.isNotBlank()) put("Authorization", "Bearer $cleanKey")
            if (preset == AiProviderPreset.OPENROUTER_FREE || baseUrl.contains("openrouter.ai")) {
                put("HTTP-Referer", "https://github.com/anhduc2003/Manhwa-translate")
                put("X-Title", "Manhwa Translate Studio")
            }
        }

    private suspend fun callOpenAiStreaming(
        preset: AiProviderPreset,
        baseUrl: String,
        apiKey: String,
        model: String,
        system: String,
        user: String,
        deepThinking: Boolean,
        onDelta: suspend (String) -> Unit,
    ): RawLlmOutput {
        val cleanKey = resolveKey(preset, apiKey)
        if (preset.requiresApiKey && cleanKey.isBlank()) {
            throw TranslationException("Chưa nhập API key cho ${preset.shortLabel}. Hãy bấm Đổi Model / API để dán key hoặc chuyển sang Kilo Free.")
        }
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", if (deepThinking) 0.25 else 0.18)
            put("max_tokens", if (deepThinking) 2400 else 1400)
            put("stream", true)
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
        val answer = HttpJson.streamAi(
            url = baseUrl.trimEnd('/') + "/chat/completions",
            body = payload.toString(),
            headers = headersFor(preset, baseUrl, cleanKey),
            onDelta = { assembled ->
                val visible = AiAssistantPlanParser.partialReply(assembled)
                if (visible.isNotBlank()) onDelta(visible)
            },
        )
        if (answer.content.isBlank() && answer.reasoning.isBlank()) {
            throw TranslationException("${preset.shortLabel} không trả về nội dung")
        }
        return RawLlmOutput(answer.content.ifBlank { answer.reasoning }, answer.reasoning)
    }

    private suspend fun callOpenAiCompatible(
        preset: AiProviderPreset,
        baseUrl: String,
        apiKey: String,
        model: String,
        system: String,
        user: String,
        deepThinking: Boolean = true,
    ): RawLlmOutput {
        val cleanKey = apiKey.trim()
        if (preset.requiresApiKey && cleanKey.isBlank()) {
            throw TranslationException("Chưa nhập API key cho ${preset.shortLabel}. Hãy bấm Đổi Model / API để dán key hoặc chuyển sang Kilo Free.")
        }
        val endpoint = baseUrl.trimEnd('/') + "/chat/completions"
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", if (deepThinking) 0.25 else 0.18)
            put("max_tokens", if (deepThinking) 2400 else 1400)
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
        val headers = headersFor(preset, baseUrl, cleanKey)
        val response = HttpJson.postAi(url = endpoint, body = payload.toString(), headers = headers)
        val msgObj = response["choices"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("message")
            ?.jsonObject
        val content = msgObj?.get("content")?.jsonPrimitive?.content.orEmpty()
        val reasoning = (msgObj?.get("reasoning_content")?.jsonPrimitive?.content
            ?: msgObj?.get("reasoning")?.jsonPrimitive?.content)
            .orEmpty()
        if (content.isBlank() && reasoning.isBlank()) {
            throw TranslationException("${preset.shortLabel} không trả về nội dung")
        }
        return RawLlmOutput(
            content = content.ifBlank { reasoning },
            externalReasoning = reasoning,
        )
    }

    private suspend fun callGemini(
        apiKey: String,
        model: String,
        system: String,
        user: String,
        deepThinking: Boolean = true,
        expectJson: Boolean = true,
    ): RawLlmOutput {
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
                put("temperature", if (deepThinking) 0.25 else 0.18)
                // The plan is JSON, a connection ping is not; asking a "reply OK" ping for JSON
                // made the check fail on an answer that was fine.
                put("maxOutputTokens", if (deepThinking) 2400 else 1600)
                if (expectJson) put("responseMimeType", "application/json")
                // A page-edit plan is not a reasoning task, and a thinking budget adds 10-30 s to
                // every call of a model that supports it (2.5/3.x; older models reject the field).
                val name = model.lowercase()
                if (name.contains("2.5") || name.contains("gemini-3")) {
                    put("thinkingConfig", buildJsonObject { put("thinkingBudget", 0) })
                }
            })
        }
        val response = HttpJson.postAi(endpoint, payload.toString())
        val parts = response["candidates"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("content")
            ?.jsonObject
            ?.get("parts")
            ?.jsonArray
            .orEmpty()
        val thoughts = parts.mapNotNull { part ->
            val obj = part as? JsonObject ?: return@mapNotNull null
            if (obj["thought"]?.jsonPrimitive?.booleanOrNull == true) {
                obj["text"]?.jsonPrimitive?.content
            } else null
        }.joinToString("\n")
        val content = parts.mapNotNull { part ->
            val obj = part as? JsonObject ?: return@mapNotNull null
            if (obj["thought"]?.jsonPrimitive?.booleanOrNull == true) null
            else obj["text"]?.jsonPrimitive?.content
        }.joinToString("")
        if (content.isBlank()) throw TranslationException("Gemini không trả về nội dung")
        return RawLlmOutput(content = content, externalReasoning = thoughts)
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
        val cleanKey = resolveKey(preset, apiKey)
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
        val key = resolveKey(preset, apiKey)
        if (preset.requiresApiKey && key.isBlank()) {
            throw TranslationException(
                "Chưa có API key cho ${preset.shortLabel}. Dán key vào ô API key rồi bấm Lưu key, " +
                    "hoặc chọn Kilo Free (không cần key).",
            )
        }
        val reply = try {
            if (preset == AiProviderPreset.GEMINI) {
                callGemini(key, effectiveModel, "Reply with OK", "Ping", deepThinking = false, expectJson = false)
            } else {
                callOpenAiCompatible(
                    preset = preset,
                    baseUrl = effectiveBase,
                    apiKey = key,
                    model = effectiveModel,
                    system = "Reply with OK",
                    user = "Ping",
                    deepThinking = false,
                )
            }
        } catch (error: Exception) {
            throw TranslationException(
                "${preset.shortLabel} không trả lời (${error.message?.take(140) ?: error.javaClass.simpleName}). " +
                    "Kiểm tra lại base URL ($effectiveBase) và model ($effectiveModel).",
                error,
                transient = false,
            )
        }
        val ms = System.currentTimeMillis() - started
        return "${preset.shortLabel} OK (${ms}ms · $effectiveModel): ${reply.content.trim().take(32)}"
    }
}
