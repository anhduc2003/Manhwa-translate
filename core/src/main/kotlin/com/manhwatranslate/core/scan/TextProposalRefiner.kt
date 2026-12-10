package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI

/**
 * Validates and de-duplicates detector boxes before they are sent back to OCR.
 *
 * This deliberately does not join neighbouring boxes: two adjacent speech lines or sound effects
 * can be distinct reading units even when their rectangles nearly touch.
 */
object TextProposalRefiner {
    private const val MIN_SIDE = 8
    private const val DUPLICATE_IOU = 0.55f
    private const val DUPLICATE_CONTAINMENT = 0.86f

    data class Result(
        val boxes: List<RectI>,
        val discardedInvalid: Int,
        val discardedDuplicates: Int,
        val clipped: Int,
    )

    fun refine(
        proposals: List<RectI>,
        imageWidth: Int,
        imageHeight: Int,
    ): Result {
        if (imageWidth <= 0 || imageHeight <= 0 || proposals.isEmpty()) {
            return Result(emptyList(), proposals.size, 0, 0)
        }

        var invalid = 0
        var clipped = 0
        val valid = ArrayList<RectI>(proposals.size)
        for (proposal in proposals) {
            if (proposal.isEmpty) {
                invalid++
                continue
            }
            val bounded = proposal.clamped(imageWidth, imageHeight)
            if (bounded == null || bounded.width < MIN_SIDE || bounded.height < MIN_SIDE) {
                invalid++
                continue
            }
            if (bounded != proposal) clipped++
            valid += bounded
        }

        // Prefer the larger proposal when two detectors describe the same lettering at different
        // scales. Stable geometric tie-breaks make output deterministic across runs.
        val ranked = valid.sortedWith(
            compareByDescending<RectI> { it.area }
                .thenBy { it.top }
                .thenBy { it.left }
                .thenBy { it.bottom }
                .thenBy { it.right },
        )
        val kept = ArrayList<RectI>(ranked.size)
        var duplicates = 0
        for (candidate in ranked) {
            val duplicate = kept.any { accepted ->
                candidate.iou(accepted) >= DUPLICATE_IOU ||
                    candidate.coverageBy(accepted) >= DUPLICATE_CONTAINMENT ||
                    accepted.coverageBy(candidate) >= DUPLICATE_CONTAINMENT
            }
            if (duplicate) duplicates++ else kept += candidate
        }

        return Result(
            boxes = kept.sortedWith(compareBy<RectI> { it.top }.thenBy { it.left }),
            discardedInvalid = invalid,
            discardedDuplicates = duplicates,
            clipped = clipped,
        )
    }
}
