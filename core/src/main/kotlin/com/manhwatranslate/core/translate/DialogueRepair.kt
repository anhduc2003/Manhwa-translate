package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage

/**
 * A backend that can be asked to translate one refused line again, with the reason it was refused.
 *
 * Only a prompt-carrying model can do this: a machine-translation API has no way to read "the
 * answer still has Korean in it" and try again. [TranslationService] therefore keeps the repair
 * optional and hands the line to whatever implements this, while every other backend keeps the
 * deterministic cleanup that [DialoguePolish] can do without a network call.
 */
interface DialogueRepairProvider {

    /**
     * One more attempt at [source], given the [draft] that failed [issues].
     *
     * Returns the replacement line, or null when the backend has no better answer. The caller
     * accepts it only when it clears at least one blocking defect, so an unhelpful reply costs a
     * request but never replaces a line that was merely imperfect.
     */
    suspend fun repairDialogue(
        source: String,
        draft: String,
        issues: List<DialogueIssue>,
        script: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
    ): String?
}
