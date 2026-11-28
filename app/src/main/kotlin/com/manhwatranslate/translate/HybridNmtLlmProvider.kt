package com.manhwatranslate.translate

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.translate.TranslationProvider
import kotlinx.coroutines.CancellationException

/**
 * 2-stage on-device translator combining ONNX NMT (`NLLB-200`, `VinAI v2`, `EnViT5`) for accurate
 * Korean/Japanese/Chinese/English comprehension with an optional local GGUF LLM editorial pass so
 * user custom prompts, comic tone, and uncensored expression apply cleanly on top of NMT drafts.
 */
class HybridNmtLlmProvider(
    private val onnxNmt: OnnxNmtTranslationProvider,
    private val localLlm: LocalLlmTranslationProvider?,
) : TranslationProvider {

    override val id: String = onnxNmt.id
    override val displayName: String = if (localLlm?.isModelAvailable() == true) {
        "AI ONNX + Biên tập LLM"
    } else {
        onnxNmt.displayName
    }
    override val recommendedBatchSize: Int = if (localLlm?.isModelAvailable() == true) 3 else onnxNmt.recommendedBatchSize

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> {
        val drafts = onnxNmt.translate(texts, sourceLanguage, target)
        val llm = localLlm ?: return drafts
        if (!llm.isModelAvailable()) return drafts
        return runCatching {
            llm.rewriteDrafts(sources = texts, drafts = drafts, target = target)
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            drafts
        }
    }
}
