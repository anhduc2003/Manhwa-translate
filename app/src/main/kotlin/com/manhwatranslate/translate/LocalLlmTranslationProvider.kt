package com.manhwatranslate.translate

import android.content.Context
import android.os.Build
import com.manhwatranslate.ai.DeviceHardwareProfiler
import com.manhwatranslate.core.edit.AiAssistantPlanParser
import com.manhwatranslate.core.model.AccelerationMode
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.BatchFormatter
import com.manhwatranslate.core.translate.ComicStyleLocalizer
import com.manhwatranslate.core.translate.ComicTextNormalizer
import com.manhwatranslate.core.translate.ContextualTranslationProvider
import com.manhwatranslate.core.translate.DialogueIssueKind
import com.manhwatranslate.core.translate.DialoguePolish
import com.manhwatranslate.core.translate.DialogueQuality
import com.manhwatranslate.core.translate.GlossarySheet
import com.manhwatranslate.core.translate.GlossaryTerm
import com.manhwatranslate.core.translate.LlmPrompt
import com.manhwatranslate.core.translate.ModelMemoryGuard
import com.manhwatranslate.core.translate.RepairBudget
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.TranslationFailure
import com.manhwatranslate.core.translate.TranslationProvider
import de.kherud.llama.InferenceParameters
import de.kherud.llama.LlamaModel
import de.kherud.llama.ModelParameters
import de.kherud.llama.Pair as LlamaPair
import de.kherud.llama.args.CacheType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * Runs a quantized GGUF model directly on the device through llama.cpp (`libjllama.so`), so a
 * page is translated without any network or API key.
 *
 * Uses streaming [LlamaModel.generate] so coroutine cancellation ("Huỷ"), repetition loops, and
 * completed translations abort native generation immediately instead of blocking for hundreds of
 * unused tokens on CPU, while honoring user-configured [TranslationTuning] (prompt, speed, threads,
 * temperature, style, glossary, uncensored).
 */
class LocalLlmTranslationProvider(
    val modelPath: String,
    private val context: Context? = null,
    private val tuningProvider: () -> TranslationTuning = { TranslationTuning() },
    private val accelerationModeProvider: () -> AccelerationMode = { AccelerationMode.AUTO },
    private val gpuLayersProvider: () -> Int = { 99 },
) : ContextualTranslationProvider, Closeable {

    override val id: String = "local-llm"
    override val displayName: String = "LLM trên máy (GGUF CPU/GPU)"
    // Six lines per generation: the prompt is what costs on a phone CPU, so the measured
    // page of six lines goes in one call instead of two.
    override val recommendedBatchSize: Int = 6

    private data class LoadedKey(
        val threads: Int,
        val ctxSize: Int,
        val gpuLayers: Int,
    )

    private val mutex = Mutex()
    private val repairBudget = RepairBudget()
    private var loadedModel: LlamaModel? = null
    private var loadedKey: LoadedKey? = null
    @Volatile
    var activeBackendSummary: String = ""
        private set

    /** Physical RAM, the number Android kills the process over; 0 when the context is missing. */
    private fun totalRamBytes(): Long {
        val ctx = context ?: return 0L
        val manager = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            ?: return 0L
        val info = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem
    }

    fun isModelAvailable(): Boolean {
        if (modelPath.isBlank()) return false
        val file = File(modelPath)
        return file.isFile && file.length() > 0L && ModelDownloader.hasGgufMagic(file)
    }

    private fun resolveThreads(tuning: TranslationTuning): Int =
        DeviceHardwareProfiler.resolveOptimalThreads(tuning.llmThreads, context)

    private fun resolveGpuLayers(): Int = when (accelerationModeProvider()) {
        AccelerationMode.CPU_FAST -> 0
        AccelerationMode.AUTO, AccelerationMode.GPU_NNAPI -> gpuLayersProvider().coerceIn(0, 99)
    }

    private fun getOrLoadModel(tuning: TranslationTuning, minCtxSize: Int = 0): LlamaModel {
        val threads = resolveThreads(tuning)
        val ctxSize = maxOf(tuning.speedPreset.llmCtxSize, minCtxSize)
        val desiredGpuLayers = resolveGpuLayers()
        val targetKey = LoadedKey(threads, ctxSize, desiredGpuLayers)
        val existing = loadedModel
        if (existing != null && loadedKey == targetKey) return existing
        if (existing != null) {
            runCatching { existing.close() }
            loadedModel = null
            loadedKey = null
        }

        if (modelPath.isBlank()) {
            throw TranslationFailure(
                "Chưa chọn mô hình GGUF. Vào Cài đặt → Bộ dịch hoặc Trợ lý AI để tải hoặc chọn file .gguf.",
                transient = false,
            )
        }
        val file = File(modelPath)
        if (!file.isFile || file.length() <= 0L) {
            throw TranslationFailure(
                "Không tìm thấy file mô hình GGUF trên máy ($modelPath). Hãy tải lại hoặc chọn lại file.",
                transient = false,
            )
        }
        if (!ModelDownloader.hasGgufMagic(file)) {
            throw TranslationFailure(
                "File mô hình không đúng chuẩn GGUF (${file.name}). Có thể tải bị lỗi hoặc file hỏng.",
                transient = false,
            )
        }
        ModelMemoryGuard.rejection(file.length(), totalRamBytes())?.let { reason ->
            throw TranslationFailure(reason, transient = false)
        }
        if (Build.SUPPORTED_ABIS.none { it.startsWith("arm64") }) {
            throw TranslationFailure(
                "LLM trên máy chỉ hỗ trợ thiết bị ARM64 (arm64-v8a). Thiết bị dùng ${Build.SUPPORTED_ABIS.firstOrNull() ?: "không rõ"}.",
                transient = false,
            )
        }

        // libjllama.so depends on libc++_shared and libomp; preloading avoids linker namespace failures.
        runCatching { System.loadLibrary("c++_shared") }
        runCatching { System.loadLibrary("omp") }

        val hw = DeviceHardwareProfiler.profile(context)
        val effectiveGpuLayers = if (hw.hasVulkanGpu) desiredGpuLayers else 0

        fun buildParams(gpuLayers: Int, useFastKv: Boolean): ModelParameters =
            ModelParameters()
                .setModel(file.absolutePath)
                .setCtxSize(ctxSize)
                .setBatchSize(256)
                .setUbatchSize(256)
                .setThreads(threads)
                .setThreadsBatch(threads)
                .setGpuLayers(gpuLayers)
                .skipWarmup()
                .apply {
                    if (useFastKv) {
                        enableFlashAttn()
                        setCacheTypeK(CacheType.Q8_0)
                        setCacheTypeV(CacheType.Q8_0)
                    }
                }

        // Start with clean multi-core OpenMP/NEON settings (avoiding sched_setaffinity/priority spinlocks
        // on non-root Android big.LITTLE kernels), enabling FlashAttn/GPU when supported.
        val attempts = buildList {
            if (effectiveGpuLayers > 0) {
                add(Pair(effectiveGpuLayers, true) to "GPU($effectiveGpuLayers) + ${threads}T + FlashAttn")
                add(Pair(effectiveGpuLayers, false) to "GPU($effectiveGpuLayers) + ${threads}T")
            }
            add(Pair(0, false) to "CPU ARM64 (${threads}T)")
            add(Pair(0, true) to "CPU ARM64 (${threads}T + FlashAttn)")
        }.distinctBy { it.first }

        var lastError: Throwable? = null
        for ((cfg, desc) in attempts) {
            val (gpuL, useFastKv) = cfg
            val loadedAttempt = runCatching {
                LlamaModel(buildParams(gpuL, useFastKv))
            }
            loadedAttempt.onSuccess { model ->
                loadedModel = model
                loadedKey = targetKey
                activeBackendSummary = desc
                return model
            }.onFailure { err ->
                lastError = err
            }
        }

        val rawMsg = lastError?.message ?: lastError?.javaClass?.simpleName.orEmpty()
        val friendlyHint = if (rawMsg.contains("unknown model architecture", ignoreCase = true)) {
            "Engine GGUF hiện tại hỗ trợ Qwen 2.5, DeepSeek-R1-Distill, Gemma 3/2, Llama 3.2, Phi-3.5, Sailor2, SeaLLMs. " +
                "Với kiến trúc mới hơn (Qwen 3.x), hãy dùng qua Kilo/OpenRouter/Ollama hoặc chọn model GGUF tương thích trong danh sách."
        } else {
            "Không nạp được mô hình GGUF ($rawMsg)"
        }
        throw TranslationFailure(
            friendlyHint,
            cause = lastError,
            transient = false,
        )
    }

    /**
     * Runs an interactive AI Assistant planning/chat completion on the shared GGUF model with
     * `<think>` preservation in deep-thinking mode, early JSON termination, and wall-clock guard.
     */
    suspend fun chatComplete(
        systemPrompt: String,
        userPrompt: String,
        maxPredict: Int = 260,
        temperature: Float = 0.22f,
        expectJson: Boolean = true,
        allowThink: Boolean = false,
        timeoutMs: Long = 45_000L,
    ): String {
        val tuning = tuningProvider()
        return mutex.withLock {
            withContext(Dispatchers.Default) {
                DeviceHardwareProfiler.withBoostedInferencePriority {
                    val model = getOrLoadModel(tuning, minCtxSize = 2048)
                    val formatted = buildPrompt(model, systemPrompt, userPrompt, allowThink = allowThink)
                    val params = InferenceParameters(formatted)
                        .setTemperature(temperature.coerceIn(0f, 1.0f))
                        .setTopP(0.9f)
                        .setRepeatPenalty(1.13f)
                        .setRepeatLastN(48)
                        .setNPredict(maxPredict.coerceIn(32, 768))
                        .setCachePrompt(false)
                        .setStopStrings(
                            "</s>",
                            "<|im_end|>",
                            "<|eot_id|>",
                            "<end_of_turn>",
                            "<|end|>",
                            "<|endoftext|>",
                            "<｜end▁of▁sentence｜>",
                        )

                    val sb = StringBuilder()
                    val deadline = System.currentTimeMillis() + timeoutMs
                    val iterator = model.generate(params).iterator()
                    try {
                        while (iterator.hasNext()) {
                            if (!currentCoroutineContext().isActive) {
                                iterator.cancel()
                                throw CancellationException("Đã huỷ suy luận AI Offline")
                            }
                            if (System.currentTimeMillis() > deadline) {
                                iterator.cancel()
                                break
                            }
                            val token = iterator.next().text
                            if (token.isNotEmpty()) {
                                sb.append(token)
                                val current = sb.toString()
                                if (hasRepetitionLoop(current)) {
                                    iterator.cancel()
                                    break
                                }
                                val jsonDone = if (expectJson) {
                                    if (allowThink) {
                                        AiAssistantPlanParser.extractCompletePlanJson(current) != null
                                    } else {
                                        AiAssistantPlanParser.extractJsonObject(current) != null
                                    }
                                } else false
                                if (jsonDone) {
                                    iterator.cancel()
                                    break
                                }
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        runCatching { iterator.cancel() }
                        throw cancelled
                    } catch (error: Throwable) {
                        runCatching { iterator.cancel() }
                        if (sb.isEmpty()) {
                            throw TranslationFailure(
                                "Lỗi suy luận GGUF trên máy: ${error.message ?: error.javaClass.simpleName}",
                                cause = error,
                                transient = false,
                            )
                        }
                    } finally {
                        runCatching { iterator.cancel() }
                    }
                    sb.toString()
                }
            }
        }
    }

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> = translateWithContext(texts, sourceLanguage, target, TranslationContext())

    /**
     * The page context is the difference between "tôi/cậu" on one bubble and "tao/mày" on the
     * next: a chunk of three lines cannot know who has been addressing whom for the rest of the
     * page. The user's glossary is parsed once here so the prompt and the final pass apply the
     * same terms.
     */
    override suspend fun translateWithContext(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
        pageContext: TranslationContext,
    ): List<String> {
        if (texts.isEmpty()) return emptyList()
        val tuning = tuningProvider()
        val terms = GlossarySheet.parse(tuning.glossaryRules)
        return mutex.withLock {
            withContext(Dispatchers.Default) {
                val model = getOrLoadModel(tuning)
                val cleaned = texts.map(ComicTextNormalizer::normalize)
                val rawOutputs = if (cleaned.size == 1) {
                    listOf(
                        runCatching { translateSingle(model, cleaned.first(), sourceLanguage, target, tuning, pageContext) }
                            .getOrElse { error ->
                                if (error is CancellationException) throw error
                                translateSingle(
                                    model,
                                    cleaned.first(),
                                    sourceLanguage,
                                    target,
                                    tuning,
                                    TranslationContext(),
                                )
                            },
                    )
                } else {
                    val batchAttempt = runCatching {
                        translateBatch(model, cleaned, sourceLanguage, target, tuning, pageContext)
                    }.getOrNull()
                    batchAttempt ?: cleaned.map { line ->
                        runCatching { translateSingle(model, line, sourceLanguage, target, tuning, pageContext) }
                            .getOrElse { error ->
                                if (error is CancellationException) throw error
                                // An oversized context must not be the reason a bubble stays foreign.
                                translateSingle(model, line, sourceLanguage, target, tuning, TranslationContext())
                            }
                    }
                }
                val polished = rawOutputs.mapIndexed { index, translated ->
                    polishLine(texts[index], translated, target, tuning, terms)
                }
                // A batch that came back half-untranslated usually means the long page context
                // confused a small model; one plain retry is cheaper than repairing line by line.
                val settled = if (DialogueQuality.needsPageRetry(texts, polished, target)) {
                    val plain = runCatching {
                        translateBatch(model, cleaned, sourceLanguage, target, tuning, TranslationContext())
                            .mapIndexed { index, translated ->
                                polishLine(texts[index], translated, target, tuning, terms)
                            }
                    }.getOrNull()
                    if (plain != null &&
                        DialogueQuality.blockingCount(texts, plain, target) <
                        DialogueQuality.blockingCount(texts, polished, target)
                    ) {
                        plain
                    } else {
                        polished
                    }
                } else {
                    polished
                }
                repairBlockedLines(model, texts, settled, sourceLanguage, target, tuning, terms, pageContext)
            }
        }
    }

    /**
     * The page context is read-only for the model, but it still costs tokens: a 120-line page on a
     * 1024-token window would crowd out the three lines actually being translated.
     */
    private fun contextLineLimit(preset: TranslationSpeedPreset): Int = when (preset) {
        TranslationSpeedPreset.FAST -> 24
        TranslationSpeedPreset.BALANCED -> 40
        TranslationSpeedPreset.QUALITY -> 60
    }

    private fun contextCharLimit(preset: TranslationSpeedPreset): Int = when (preset) {
        TranslationSpeedPreset.FAST -> 600
        TranslationSpeedPreset.BALANCED -> 1_200
        TranslationSpeedPreset.QUALITY -> 1_800
    }

    private fun polishLine(
        source: String,
        translated: String,
        target: TranslationLanguage,
        tuning: TranslationTuning,
        terms: List<GlossaryTerm>,
    ): String = DialoguePolish.polish(
        source = source,
        translated = ComicStyleLocalizer.localize(
            translated = translated,
            source = source,
            target = target,
            tuning = tuning,
            applyComicStyle = false,
            applyGlossary = false,
        ),
        target = target,
        terms = terms,
    )

    /**
     * One more generation for the bubbles a reader would immediately see are broken: Korean left
     * in place, a phrase looped to the token limit, a sentence that grew into a paragraph. Only
     * blocking defects are re-asked, and only a handful per batch, so a good page pays nothing.
     */
    private suspend fun repairBlockedLines(
        model: LlamaModel,
        sources: List<String>,
        translated: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
        tuning: TranslationTuning,
        terms: List<GlossaryTerm>,
        pageContext: TranslationContext,
    ): List<String> {
        if (target != TranslationLanguage.VIETNAMESE) return translated
        val budget = when (tuning.speedPreset) {
            TranslationSpeedPreset.FAST -> 0
            TranslationSpeedPreset.BALANCED -> 3
            TranslationSpeedPreset.QUALITY -> 6
        }
        if (budget == 0) return translated
        // The service hands one page over in batches of three, so the budget has to survive the
        // batch boundaries or a 30-line page quietly pays 30 generations instead of three.
        val remaining = repairBudget.remaining(pageContext, budget)
        if (remaining == 0) return translated
        val output = translated.toMutableList()
        var repaired = 0
        for (index in sources.indices) {
            if (repaired >= remaining) break
            val issues = DialogueQuality.inspect(sources[index], output[index], target)
            if (DialogueQuality.blocking(issues).isEmpty()) continue
            repaired++
            val candidate = runCatching {
                val raw = runGeneration(
                    model = model,
                    prompt = buildPrompt(
                        model,
                        LlmPrompt.system(target, tuning, compact = true, source = sourceLanguage),
                        LlmPrompt.repairUser(sources[index], output[index], issues, target),
                    ),
                    maxPredict = (sources[index].length * (tuning.speedPreset.llmPredictMultiplier + 0.5f))
                        .toInt()
                        .coerceIn(32, 128),
                    expectedBatchCount = 1,
                    temperature = (tuning.llmTemperature * 0.5f).coerceIn(0f, 0.2f),
                )
                DialoguePolish.polish(
                    source = sources[index],
                    translated = DialoguePolish.firstDialogueBlock(raw),
                    target = target,
                    terms = terms,
                )
            }.getOrNull()
            if (candidate.isNullOrBlank()) continue
            // A model asked to fix a line sometimes answers with the complaint instead of the line.
            val candidateIssues = DialogueQuality.blocking(DialogueQuality.inspect(sources[index], candidate, target))
            if (candidateIssues.any { it.kind == DialogueIssueKind.MARKUP_LEAK }) continue
            if (candidateIssues.size < DialogueQuality.blocking(issues).size) output[index] = candidate
        }
        repairBudget.record(pageContext, repaired)
        return output
    }

    /**
     * Stage-2 editorial pass for Hybrid NMT + LLM mode: refines NLLB-200 / VinAI drafts using
     * the original OCR text, user custom prompt, comic style, and uncensored preferences.
     */
    suspend fun rewriteDrafts(
        sources: List<String>,
        drafts: List<String>,
        target: TranslationLanguage,
        context: TranslationContext = TranslationContext(),
    ): List<String> {
        if (sources.isEmpty() || sources.size != drafts.size) return drafts
        val tuning = tuningProvider()
        val safeTemp = tuning.llmTemperature.coerceIn(0f, 0.45f)
        return mutex.withLock {
            withContext(Dispatchers.Default) {
                val model = getOrLoadModel(tuning)
                val pairedInputs = sources.indices.map { i ->
                    val cleanSrc = ComicTextNormalizer.normalize(sources[i])
                    if (drafts.size == 1) {
                        "Câu gốc: \"$cleanSrc\"\nBản dịch nháp: \"${drafts[i]}\"\nHãy viết lại câu thoại ${target.label} tự nhiên nhất:"
                    } else {
                        "[[${i + 1}]] $cleanSrc => ${drafts[i]}"
                    }
                }
                val pageBlock = LlmPrompt.contextBlock(
                    context,
                    texts = emptyList(),
                    maxLines = contextLineLimit(tuning.speedPreset),
                    maxChars = contextCharLimit(tuning.speedPreset),
                )
                val polished = if (pairedInputs.size == 1) {
                    val system = LlmPrompt.hybridPolishSystem(target, tuning)
                    val maxPredict = (drafts.first().length * tuning.speedPreset.llmPredictMultiplier).toInt().coerceIn(36, 128)
                    val raw = runGeneration(
                        model = model,
                        prompt = buildPrompt(model, system, pageBlock + pairedInputs.first()),
                        maxPredict = maxPredict,
                        expectedBatchCount = 1,
                        temperature = safeTemp,
                    )
                    listOf(sanitizeRewriteOutput(raw, fallback = drafts.first()))
                } else {
                    val batchAttempt = runCatching {
                        val system = LlmPrompt.hybridPolishSystem(target, tuning)
                        val user = pageBlock + pairedInputs.joinToString("\n")
                        val charBudget = drafts.sumOf { it.length }
                        val maxPredict = (charBudget * tuning.speedPreset.llmPredictMultiplier + drafts.size * 20).toInt().coerceIn(64, 240)
                        val raw = runGeneration(
                            model = model,
                            prompt = buildPrompt(model, system, user),
                            maxPredict = maxPredict,
                            expectedBatchCount = drafts.size,
                            temperature = safeTemp,
                        )
                        val cleaned = raw.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
                        val parsed = BatchFormatter.parse(cleaned, drafts.size)
                            ?: throw TranslationException("Hybrid LLM không giữ đúng [[n]]")
                        parsed.mapIndexed { idx, line -> sanitizeRewriteOutput(line, drafts[idx]) }
                    }.getOrNull()
                    batchAttempt ?: sources.indices.map { i ->
                        val system = LlmPrompt.hybridPolishSystem(target, tuning)
                        val singlePrompt = "Câu gốc: \"${ComicTextNormalizer.normalize(sources[i])}\"\n" +
                            "Bản dịch nháp: \"${drafts[i]}\"\nViết lại câu thoại ${target.label}:"
                        val maxPredict = (drafts[i].length * tuning.speedPreset.llmPredictMultiplier).toInt().coerceIn(36, 128)
                        val raw = runGeneration(
                            model = model,
                            prompt = buildPrompt(model, system, pageBlock + singlePrompt),
                            maxPredict = maxPredict,
                            expectedBatchCount = 1,
                            temperature = safeTemp,
                        )
                        sanitizeRewriteOutput(raw, fallback = drafts[i])
                    }
                }
                polished.mapIndexed { index, translated ->
                    ComicStyleLocalizer.localize(
                        translated = translated,
                        source = sources[index],
                        target = target,
                        tuning = tuning,
                        applyComicStyle = false,
                    )
                }
            }
        }
    }

    private suspend fun translateBatch(
        model: LlamaModel,
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
        tuning: TranslationTuning,
        pageContext: TranslationContext,
    ): List<String> {
        val system = LlmPrompt.system(target, tuning, compact = true, source = sourceLanguage)
        val user = LlmPrompt.user(texts, pageContext, contextLineLimit(tuning.speedPreset), contextCharLimit(tuning.speedPreset))
        val charBudget = texts.sumOf { it.length }
        val maxPredict = (charBudget * tuning.speedPreset.llmPredictMultiplier + texts.size * 24).toInt().coerceIn(64, 240)
        val raw = runGeneration(
            model = model,
            prompt = buildPrompt(model, system, user),
            maxPredict = maxPredict,
            expectedBatchCount = texts.size,
            temperature = tuning.llmTemperature,
        )
        val cleaned = raw.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
        // Require explicit [[n]] markers for batches so a chatty preamble line never shifts translations.
        return BatchFormatter.parse(cleaned, texts.size)
            ?: throw TranslationException("Mô hình không giữ đúng định dạng [[n]] cho nhóm ${texts.size} dòng")
    }

    private suspend fun translateSingle(
        model: LlamaModel,
        text: String,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
        tuning: TranslationTuning,
        pageContext: TranslationContext,
    ): String {
        val cleanInput = text.trim()
        if (cleanInput.isEmpty()) return text
        val system = LlmPrompt.system(target, tuning, compact = true, source = sourceLanguage)
        val user = LlmPrompt.user(
            listOf(cleanInput),
            pageContext,
            contextLineLimit(tuning.speedPreset),
            contextCharLimit(tuning.speedPreset),
        )
        val maxPredict = (cleanInput.length * (tuning.speedPreset.llmPredictMultiplier + 0.5f)).toInt().coerceIn(32, 128)
        val raw = runGeneration(
            model = model,
            prompt = buildPrompt(model, system, user),
            maxPredict = maxPredict,
            expectedBatchCount = 1,
            temperature = tuning.llmTemperature,
        )
        return sanitizeSingleOutput(raw, cleanInput)
    }

    private fun sanitizeRewriteOutput(raw: String, fallback: String): String {
        var text = sanitizeSingleOutput(raw, fallback)
        if ("=>" in text) text = text.substringAfterLast("=>").trim()
        if ("[Nháp]" in text) text = text.substringAfterLast("[Nháp]").trim(':', ' ')
        if (text.startsWith("[Gốc]", ignoreCase = true) || text.startsWith("Câu gốc", ignoreCase = true)) {
            return fallback
        }
        text = text.removeSurrounding("\"")
        return text.ifBlank { fallback }
    }

    private fun sanitizeSingleOutput(raw: String, fallback: String): String {
        val noThink = raw.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
        val firstBlock = noThink.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                line.replace(Regex("""^(?:Tiếng\s*Việt|Vietnamese|Translation|Bản\s*dịch|Dịch)\s*:\s*""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""^\[\[\d+]]\s*"""), "")
                    .replace(Regex("""^\[(?:Nháp|Kết quả)\]\s*:?\s*""", RegexOption.IGNORE_CASE), "")
                    .trim()
            }
            .firstOrNull { line ->
                line.isNotEmpty() &&
                    !line.startsWith("Here's", ignoreCase = true) &&
                    !line.startsWith("Here is", ignoreCase = true) &&
                    !line.endsWith(":")
            }
            ?: noThink.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return firstBlock.ifEmpty { fallback }
    }

    private suspend fun runGeneration(
        model: LlamaModel,
        prompt: String,
        maxPredict: Int,
        expectedBatchCount: Int,
        temperature: Float,
    ): String {
        val params = InferenceParameters(prompt)
            .setTemperature(temperature.coerceIn(0f, 1.0f))
            .setTopP(0.9f)
            .setRepeatPenalty(1.16f)
            .setRepeatLastN(48)
            .setNPredict(maxPredict)
            .setStopStrings(
                "</s>",
                "<|im_end|>",
                "<|eot_id|>",
                "<end_of_turn>",
                "<|end|>",
                "<|endoftext|>",
            )

        val sb = StringBuilder()
        val iterator = try {
            model.generate(params).iterator()
        } catch (error: Throwable) {
            throw TranslationFailure(
                "Lỗi khởi tạo suy luận LLM: ${error.message ?: error.javaClass.simpleName}",
                cause = error,
                transient = false,
            )
        }

        try {
            while (iterator.hasNext()) {
                if (!currentCoroutineContext().isActive) {
                    iterator.cancel()
                    throw CancellationException("Người dùng đã huỷ dịch LLM")
                }
                val token = iterator.next().text
                if (token.isEmpty()) continue
                sb.append(token)

                val current = sb.toString()
                if (hasRepetitionLoop(current)) {
                    iterator.cancel()
                    break
                }
                if (expectedBatchCount == 1) {
                    val trimmed = current.trimStart()
                    if (trimmed.contains("\n\n") && trimmed.substringBefore("\n\n").isNotBlank()) {
                        iterator.cancel()
                        break
                    }
                } else if (token.contains('\n') || current.endsWith('\n')) {
                    val stripped = current.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
                    if (BatchFormatter.parse(stripped, expectedBatchCount) != null) {
                        iterator.cancel()
                        break
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            runCatching { iterator.cancel() }
            throw cancelled
        } catch (error: Throwable) {
            runCatching { iterator.cancel() }
            throw TranslationFailure(
                "Lỗi suy luận LLM trên máy: ${error.message ?: error.javaClass.simpleName}",
                cause = error,
                transient = false,
            )
        }
        return sb.toString()
    }

    private fun buildPrompt(model: LlamaModel, system: String, user: String, allowThink: Boolean = false): String {
        val templated = runCatching {
            val chatParams = InferenceParameters("")
                .setMessages(system, listOf(LlamaPair("user", user)))
            model.applyTemplate(chatParams)
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: runCatching {
                // Models like Gemma 2/3 reject system roles in Jinja templates; fold system into user turn.
                val merged = if (system.isBlank()) user else "$system\n\n$user"
                val chatParams = InferenceParameters("")
                    .setMessages("", listOf(LlamaPair("user", merged)))
                model.applyTemplate(chatParams)
            }.getOrNull()?.takeIf { it.isNotBlank() }

        val rawPrompt = if (templated != null) {
            val trimmed = templated.trimEnd()
            // Many GGUF Jinja templates default add_generation_prompt=false when called via C API.
            when {
                trimmed.endsWith("<|im_end|>") -> "$trimmed\n<|im_start|>assistant\n"
                trimmed.endsWith("<|eot_id|>") -> "$trimmed<|start_header_id|>assistant<|end_header_id|>\n\n"
                trimmed.endsWith("<end_of_turn>") -> "$trimmed\n<start_of_turn>model\n"
                else -> templated
            }
        } else {
            "<|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n$user<|im_end|>\n<|im_start|>assistant\n"
        }

        // Skip empty/slow <think> only when fast mode is requested; preserve <think> for Deep Reasoning mode.
        val isThinkingFamily = modelPath.contains("qwen3", ignoreCase = true) ||
            modelPath.contains("deepseek-r1", ignoreCase = true)
        return when {
            allowThink && isThinkingFamily && !rawPrompt.endsWith("<think>") && rawPrompt.endsWith("\n") ->
                "${rawPrompt}<think>\n"
            !allowThink && modelPath.contains("qwen3", ignoreCase = true) && rawPrompt.endsWith("<|im_start|>assistant\n") ->
                "$rawPrompt<think>\n\n</think>\n\n"
            else -> rawPrompt
        }
    }

    private fun hasRepetitionLoop(text: String): Boolean {
        if (text.length < 48) return false
        val tail = text.takeLast(48)
        for (len in 12..16) {
            val unit = tail.takeLast(len)
            if (unit.isBlank()) continue
            if (tail.endsWith(unit + unit + unit)) return true
        }
        return false
    }

    override fun close() {
        runCatching { loadedModel?.close() }
        loadedModel = null
        loadedKey = null
    }
}
