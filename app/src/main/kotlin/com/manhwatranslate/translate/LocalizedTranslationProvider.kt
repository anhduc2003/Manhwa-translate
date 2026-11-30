package com.manhwatranslate.translate

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.ComicStyleLocalizer
import com.manhwatranslate.core.translate.TranslationProvider

/**
 * Wraps any translation backend so the user's AI-dịch tuning (comic style, glossary, uncensored
 * sharpness) is applied to the result regardless of which backend produced it.
 *
 * NMT/LLM backends that already localize internally (ONNX NMT, local GGUF) are left unwrapped in
 * [AppContainer]; this wrapper is for the plain machine-translation APIs (Google Cloud, DeepL,
 * free sources, ML Kit) that have no notion of a prompt or a style, so their output is localized
 * here instead.
 */
class LocalizedTranslationProvider(
    private val delegate: TranslationProvider,
    private val tuning: TranslationTuning,
) : TranslationProvider {

    override val id: String = delegate.id
    override val displayName: String = delegate.displayName
    override val recommendedBatchSize: Int = delegate.recommendedBatchSize

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> {
        val raw = delegate.translate(texts, sourceLanguage, target)
        if (raw.size != texts.size) return raw
        return raw.mapIndexed { index, translated ->
            ComicStyleLocalizer.localize(
                translated = translated,
                source = texts[index],
                target = target,
                tuning = tuning,
            )
        }
    }
}
