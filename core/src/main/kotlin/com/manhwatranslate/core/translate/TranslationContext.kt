package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage

/** One finished line pair of the chapter: what the artist wrote and what the reader sees. */
data class TranslationPair(
    val source: String,
    val translated: String,
)

/**
 * What a page-level translator knows besides the current batch.
 *
 * Dialogue lines alone do not say who is speaking to whom, so a model can switch between
 * "tôi/cậu", "tao/mày" and "em/anh" from one bubble to the next. [sourceLines] carries every line
 * of the page in reading order, which is enough for an LLM to infer the recurring speakers and
 * keep one pronoun pair per relationship. The page fields are only hints for the prompt; no
 * translation is read from them.
 *
 * [recentPairs] is the chapter behind this page: the last finished pages' source and translated
 * lines, so the first bubble here continues the sentence the previous page ended on instead of
 * starting a new script. [continuityNotes] and [settledPronounPair] carry the address terms and
 * the pronoun pair the chapter already settled into.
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
    /** The last lines of the earlier pages of this chapter, oldest first. */
    val recentPairs: List<TranslationPair> = emptyList(),
    /** Decisions the chapter has carried: names, address terms, the pronoun pair in use. */
    val continuityNotes: List<String> = emptyList(),
    /** The pronoun pair the translation has been using, e.g. `tôi–cậu`; empty when undecided. */
    val settledPronounPair: String = "",
    /** Address terms found on this page (오빠, さん, 您…), with the pair they imply. */
    val addressSignals: List<AddressSignal> = emptyList(),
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
