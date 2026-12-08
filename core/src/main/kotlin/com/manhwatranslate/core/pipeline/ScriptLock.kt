package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion

/**
 * Which writing system a page or a chapter is lettered in, read from what the OCR models found.
 *
 * Automatic mode runs a model per writing system, so the regions it returns carry the script of
 * whichever model read them. Requiring every region to agree is what made a chapter never lock:
 * one Latin credit line beside a column of Korean keeps the two scripts mixed, and every tile of
 * every page then keeps paying for all four models — seconds per strip on a phone.
 *
 * The rule here is the one that actually holds on a manhwa page: one writing system carries the
 * dialogue, and anything else is a credit, a watermark or a sign. The dominant script therefore
 * wins as long as it holds most of the letters, not all of them.
 */
object ScriptLock {

    /** Letters of one script needed before a page is called by it. */
    const val MIN_LETTERS = 10

    /** Share of a page's letters the winning script must hold. */
    const val DOMINANT_SHARE = 0.7f

    /** The script this set of regions is in, or null when there is not enough evidence either way. */
    fun dominant(regions: List<TextRegion>): SourceScript? {
        val letters = HashMap<SourceScript, Int>()
        for (region in regions) {
            if (region.script.isAuto) continue
            letters[region.script] = (letters[region.script] ?: 0) + region.letterCount
        }
        val winner = letters.maxByOrNull { it.value } ?: return null
        if (winner.value < MIN_LETTERS) return null
        val total = letters.values.sum()
        if (total <= 0) return null
        if (winner.value.toFloat() / total.toFloat() < DOMINANT_SHARE) return null
        return winner.key
    }
}
