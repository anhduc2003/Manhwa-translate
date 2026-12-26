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
 * Backends that already localize their own output are left unwrapped in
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
    override val needsDialoguePolish: Boolean = true
    override val preservesLettering: Boolean get() = delegate.preservesLettering

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> = translateWithSources(texts, texts, sourceLanguage, target)

    override suspend fun translateWithSources(
        texts: List<String>,
        sources: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> {
        val raw = delegate.translateWithSources(texts, sources, sourceLanguage, target)
        if (raw.size != texts.size) return raw
        return raw.mapIndexed { index, translated ->
            ComicStyleLocalizer.localize(
                translated = translated,
                source = sources.getOrElse(index) { texts[index] },
                target = target,
                tuning = tuning,
            )
        }
    }
}
