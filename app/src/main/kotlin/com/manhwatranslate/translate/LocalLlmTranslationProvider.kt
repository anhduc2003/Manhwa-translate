package com.manhwatranslate.translate

import android.os.Build
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.BatchFormatter
import com.manhwatranslate.core.translate.ComicStyleLocalizer
import com.manhwatranslate.core.translate.ComicTextNormalizer
import com.manhwatranslate.core.translate.TranslationFailure
import com.manhwatranslate.core.translate.TranslationProvider
import de.kherud.llama.InferenceParameters
import de.kherud.llama.LlamaModel
import de.kherud.llama.ModelParameters
import de.kherud.llama.Pair as LlamaPair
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
    private val tuningProvider: () -> TranslationTuning = { TranslationTuning() },
) : TranslationProvider, Closeable {

    override val id: String = "local-llm"
    override val displayName: String = "LLM trên máy (GGUF)"
    override val recommendedBatchSize: Int = 3

    private data class LoadedKey(val threads: Int, val ctxSize: Int)

    private val mutex = Mutex()
    private var loadedModel: LlamaModel? = null
    private var loadedKey: LoadedKey? = null

    fun isModelAvailable(): Boolean {
        if (modelPath.isBlank()) return false
        val file = File(modelPath)
        return file.isFile && file.length() > 0L && ModelDownloader.hasGgufMagic(file)
    }

    private fun resolveThreads(tuning: TranslationTuning): Int {
        if (tuning.llmThreads in 2..8) return tuning.llmThreads
        val cores = Runtime.getRuntime().availableProcessors()
        // Cap at 4 threads on big.LITTLE Android SoCs so big cores don't stall waiting for little cores.
        return if (cores >= 6) 4 else maxOf(2, cores)
    }

    private fun getOrLoadModel(tuning: TranslationTuning): LlamaModel {
        val threads = resolveThreads(tuning)
        val ctxSize = tuning.speedPreset.llmCtxSize
        val targetKey = LoadedKey(threads, ctxSize)
        val existing = loadedModel
        if (existing != null && loadedKey == targetKey) return existing
        if (existing != null) {
            runCatching { existing.close() }
            loadedModel = null
            loadedKey = null
        }

        if (modelPath.isBlank()) {
            throw TranslationFailure(
                "Chưa chọn mô hình GGUF. Vào Cài đặt → Bộ dịch để tải hoặc chọn file .gguf.",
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
        if (Build.SUPPORTED_ABIS.none { it.startsWith("arm64") }) {
            throw TranslationFailure(
                "LLM trên máy chỉ hỗ trợ thiết bị ARM64 (arm64-v8a). Thiết bị dùng ${Build.SUPPORTED_ABIS.firstOrNull() ?: "không rõ"}.",
                transient = false,
            )
        }

        // libjllama.so depends on libc++_shared and libomp; preloading avoids linker namespace failures.
        runCatching { System.loadLibrary("c++_shared") }
        runCatching { System.loadLibrary("omp") }

        val params = ModelParameters()
            .setModel(file.absolutePath)
            .setCtxSize(ctxSize)
            .setBatchSize(256)
            .setUbatchSize(256)
            .setThreads(threads)
            .setThreadsBatch(threads)
            .setGpuLayers(0)
            .skipWarmup()

        return try {
            LlamaModel(params).also {
                loadedModel = it
                loadedKey = targetKey
            }
        } catch (error: Throwable) {
            throw TranslationFailure(
                "Không nạp được mô hình GGUF (${error.message ?: error.javaClass.simpleName})",
                cause = error,
                transient = false,
            )
        }
    }

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> {
        if (texts.isEmpty()) return emptyList()
        val tuning = tuningProvider()
        return mutex.withLock {
            withContext(Dispatchers.Default) {
                val model = getOrLoadModel(tuning)
                val cleaned = texts.map(ComicTextNormalizer::normalize)
                val rawOutputs = if (cleaned.size == 1) {
                    listOf(translateSingle(model, cleaned.first(), target, tuning))
                } else {
                    val batchAttempt = runCatching {
                        translateBatch(model, cleaned, target, tuning)
                    }.getOrNull()
                    batchAttempt ?: cleaned.map { line -> translateSingle(model, line, target, tuning) }
                }
                rawOutputs.mapIndexed { index, translated ->
                    ComicStyleLocalizer.localize(
                        translated = translated,
                        source = texts[index],
                        target = target,
                        tuning = tuning,
                    )
                }
            }
        }
    }

    /**
     * Stage-2 editorial pass for Hybrid NMT + LLM mode: refines NLLB-200 / VinAI drafts using
     * the original OCR text, user custom prompt, comic style, and uncensored preferences.
     */
    suspend fun rewriteDrafts(
        sources: List<String>,
        drafts: List<String>,
        target: TranslationLanguage,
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
                val polished = if (pairedInputs.size == 1) {
                    val system = LlmPrompt.hybridPolishSystem(target, tuning)
                    val maxPredict = (drafts.first().length * tuning.speedPreset.llmPredictMultiplier).toInt().coerceIn(36, 128)
                    val raw = runGeneration(
                        model = model,
                        prompt = buildPrompt(model, system, pairedInputs.first()),
                        maxPredict = maxPredict,
                        expectedBatchCount = 1,
                        temperature = safeTemp,
                    )
                    listOf(sanitizeRewriteOutput(raw, fallback = drafts.first()))
                } else {
                    val batchAttempt = runCatching {
                        val system = LlmPrompt.hybridPolishSystem(target, tuning)
                        val user = pairedInputs.joinToString("\n")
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
                            prompt = buildPrompt(model, system, singlePrompt),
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
                    )
                }
            }
        }
    }

    private suspend fun translateBatch(
        model: LlamaModel,
        texts: List<String>,
        target: TranslationLanguage,
        tuning: TranslationTuning,
    ): List<String> {
        val system = LlmPrompt.system(target, tuning)
        val user = LlmPrompt.user(texts)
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
        target: TranslationLanguage,
        tuning: TranslationTuning,
    ): String {
        val cleanInput = text.trim()
        if (cleanInput.isEmpty()) return text
        val styleLine = tuning.comicStyle.hint
        val uncensoredNote = if (tuning.uncensored) " Keep uncensored swearing/slang raw." else ""
        val customNote = tuning.customPrompt.trim().takeIf { it.isNotEmpty() }?.let { " Rule: $it." }.orEmpty()
        val system = "You are a comic translator. Translate this manhwa dialogue concisely into ${target.label} " +
            "($styleLine).$uncensoredNote$customNote Output ONLY the translation."
        val maxPredict = (cleanInput.length * (tuning.speedPreset.llmPredictMultiplier + 0.5f)).toInt().coerceIn(32, 128)
        val raw = runGeneration(
            model = model,
            prompt = buildPrompt(model, system, cleanInput),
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

    private fun buildPrompt(model: LlamaModel, system: String, user: String): String {
        val templated = runCatching {
            val chatParams = InferenceParameters("")
                .setMessages(system, listOf(LlamaPair("user", user)))
            model.applyTemplate(chatParams)
        }.getOrNull()?.takeIf { it.isNotBlank() }

        if (templated != null) {
            val trimmed = templated.trimEnd()
            // Many GGUF Jinja templates default add_generation_prompt=false when called via C API.
            return when {
                trimmed.endsWith("<|im_end|>") -> "$trimmed\n<|im_start|>assistant\n"
                trimmed.endsWith("<|eot_id|>") -> "$trimmed<|start_header_id|>assistant<|end_header_id|>\n\n"
                trimmed.endsWith("<end_of_turn>") -> "$trimmed\n<start_of_turn>model\n"
                else -> templated
            }
        }
        return "$system\n\n$user\n\n"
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
