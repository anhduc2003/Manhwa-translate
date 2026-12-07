package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage

/**
 * What a page-level translator knows besides the current batch.
 *
 * Dialogue lines alone do not say who is speaking to whom, so a model can switch between
 * "tôi/cậu", "tao/mày" and "em/anh" from one bubble to the next. [sourceLines] carries every line
 * of the page in reading order, which is enough for an LLM to infer the recurring speakers and
 * keep one pronoun pair per relationship. The page fields are only hints for the prompt; no
 * translation is read from them.
 */
data class TranslationContext(
    /** Page URL, used by the prompt to name the chapter/page and keep the genre hint. */
    val pageUrl: String = "",
    /** 1-based page number, or 0 when the caller does not know it. */
    val pageIndex: Int = 0,
    /** Number of pages in the batch, or 0 when unknown. */
    val pageCount: Int = 0,
    /** Series or chapter title when the caller has one. */
    val chapterTitle: String = "",
    /** Every workable line of this page, in reading order. */
    val sourceLines: List<String> = emptyList(),
    /**
     * The lines this chapter already translated, oldest first, each as "nguyên văn -> bản dịch".
     * A webtoon strip is read before the strip that follows it, so this is what lets a model keep
     * one pronoun pair and one spelling of a name across the whole chapter instead of deciding
     * again on every page.
     */
    val previousLines: List<String> = emptyList(),
)

/**
 * A [TranslationProvider] that can use page context in its prompt. Plain machine-translation
 * APIs ignore context; cloud and local LLMs implement this so they can keep names, speaker
 * relationships and pronouns consistent across a page.
 */
interface ContextualTranslationProvider : TranslationProvider {

    suspend fun translateWithContext(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
    ): List<String>

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> = translateWithContext(texts, sourceLanguage, target, TranslationContext())
}
