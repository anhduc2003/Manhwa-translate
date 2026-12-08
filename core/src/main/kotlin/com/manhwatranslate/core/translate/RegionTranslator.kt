package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage

/**
 * Turns a page's regions into translated text.
 *
 * The pipeline asks for one page at a time, but a chapter is not a set of independent pages: the
 * same shout repeats across strips, and a line on strip nine only reads right if the translator
 * knows what the characters said on strip eight. [TranslationService] is the plain per-page
 * implementation; [com.manhwatranslate.core.web.ChapterTranslationSession] wraps it to answer for
 * the whole chapter.
 */
interface RegionTranslator {

    suspend fun translateRegions(
        regions: List<TextRegion>,
        script: SourceScript,
        target: TranslationLanguage,
        minLetterCount: Int,
        context: TranslationContext?,
        onProgress: (Float) -> Unit,
    ): TranslationBatchResult
}
