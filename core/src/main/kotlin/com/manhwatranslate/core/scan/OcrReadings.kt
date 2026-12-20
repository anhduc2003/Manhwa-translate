package com.manhwatranslate.core.scan

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion

/**
 * Compares OCR readings of the same page against each other.
 *
 * Two things are known about a reading: how much of its text is in the writing system the model was
 * asked to read, and how confident the model was. The first is free — it is a range check per
 * character — and it used to be the whole of the decision, which meant two models that both returned
 * *some* plausible text were separated by nothing at all when their boxes covered the same bubble.
 * The second is what ML Kit's per-element confidence measures, and it is the only calibrated number
 * a recogniser offers about its own answer: the Korean model reading a Korean bubble at 0.93 is a
 * better answer than the Latin model making three letters out of the same strokes at 0.41.
 *
 * The score is the confidence weighted by how much of the text belongs to the script, so a model
 * cannot win by being confident about the wrong alphabet: 0.95 confidence on text that is 10% Korean
 * scores far below 0.6 confidence on text that is all Korean.
 *
 * Confidence is a probability about the letters a model found, not about the bubble: two models
 * that each read half of it are both confident. So a reading that explains more of the bubble wins
 * an otherwise tied comparison, and the count of recognised letters is the tie-break. What the
 * score deliberately does not do is invent a language model — when the Latin model is almost
 * certain that a Korean bubble says "2l0" and the Korean model is only fairly sure of "김밥", the
 * Latin answer still wins, because nothing in the tile says which of them read the strokes.
 */
object OcrReadings {

    /**
     * Confidence assumed for a reading that reports none. Backends that do not expose a confidence
     * (a remote OCR that returns only boxes and text) are compared on plausibility alone, so the
     * prior is neutral rather than optimistic.
     */
    const val NEUTRAL_CONFIDENCE = 0.75f

    /** Share of the score that is the script match rather than the model's own confidence. */
    private const val PLAUSIBILITY_SHARE = 0.45f

    /** Score under which a reading is not text at all: no letters, or none in a known script. */
    const val MIN_SCORE = 0.05f

    /**
     * Share of a reading's letters that have to belong to its own script. This is the filter the
     * merge ran before it had a confidence to weigh: a model that made mostly foreign letters out
     * of the strokes has not read the bubble, however sure it is of what it saw.
     */
    const val MIN_PLAUSIBILITY = 0.15f

    /** Boxes overlapping this much are the same bubble read twice. */
    private const val SAME_BOX_IOU = 0.35f

    /** Share of a box another box covers, in either direction, that makes them one bubble. */
    private const val SAME_BOX_COVERAGE = 0.7f

    /** Share of [text]'s letters that belong to [script]; 1 for an unpinned source language. */
    fun plausibility(text: String, script: SourceScript): Float {
        if (script == SourceScript.AUTO) return if (text.any { it.isLetter() }) 1f else 0f
        var letters = 0
        var matching = 0
        for (char in text) {
            if (!char.isLetter()) continue
            letters++
            if (inScript(char.code, script)) matching++
        }
        return if (letters == 0) 0f else matching.toFloat() / letters.toFloat()
    }

    /** How well [region] reads as text in its own script, in 0..1. */
    fun score(region: TextRegion): Float {
        val plausibility = plausibility(region.text, region.script)
        if (plausibility <= 0f) return 0f
        val confidence = region.confidence ?: NEUTRAL_CONFIDENCE
        val scriptShare = 1f - PLAUSIBILITY_SHARE + PLAUSIBILITY_SHARE * plausibility
        return confidence.coerceIn(0f, 1f) * scriptShare
    }

    private fun inScript(code: Int, script: SourceScript): Boolean = when (script) {
        SourceScript.KOREAN -> code in 0xAC00..0xD7AF || code in 0x1100..0x11FF
        SourceScript.CHINESE -> code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF
        SourceScript.JAPANESE -> code in 0x3040..0x30FF || code in 0x4E00..0x9FFF
        SourceScript.LATIN -> code < 0x250
        SourceScript.AUTO -> true
    }

    /** Whether two readings describe the same lettering. */
    fun sameBubble(first: TextRegion, second: TextRegion): Boolean =
        first.box.iou(second.box) > SAME_BOX_IOU ||
            first.box.coverageBy(second.box) > SAME_BOX_COVERAGE ||
            second.box.coverageBy(first.box) > SAME_BOX_COVERAGE

    /**
     * One reading per bubble out of the same tile read by several models.
     *
     * The strongest reading of a bubble wins it whole: taking the best line from each model would
     * build a sentence no model ever read, mixing a Korean line with the Latin model's guess at the
     * same strokes. Readings that do not overlap are all kept, however weak, because a soft effect
     * in the corner of a tile is exactly the case where two boxes at 0.3 are the only evidence there
     * is.
     */
    fun merge(readings: List<List<TextRegion>>): List<TextRegion> {
        val candidates = readings.flatten()
            .map { region -> region to score(region) }
            .filter { it.second > MIN_SCORE && plausibility(it.first.text, it.first.script) >= MIN_PLAUSIBILITY }
            .sortedWith(
                compareByDescending<Pair<TextRegion, Float>> { it.second }
                    .thenByDescending { it.first.letterCount }
                    .thenBy { it.first.box.top }
                    .thenBy { it.first.box.left },
            )
        val accepted = ArrayList<TextRegion>()
        for ((region, _) in candidates) {
            if (accepted.none { sameBubble(it, region) }) accepted += region
        }
        return accepted
    }
}
