package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextRegion
import kotlin.math.roundToInt

/**
 * Puts the pieces of one speech bubble back together.
 *
 * OCR often returns a bubble as several blocks: a short line above a longer one, a name tag
 * inside a caption, a line of hand lettering next to the lettering on the artwork. Translating
 * those pieces one by one gives the same sentence several font sizes and loses the context, so
 * neighbouring blocks that sit in the same quiet area of the page are merged into the region
 * they belong to before anything is erased or translated.
 */
object RegionGrouper {

    /** Share of a line's height at either end of the gap that belongs to the line, not the gap. */
    private const val BAND_INSET_RATIO = 0.12f
    private const val BAND_INSET_MIN = 2
    private const val BAND_INSET_MAX = 6

    /** Gap, as a share of the line height, under which a continued sentence joins its next line. */
    private const val CONTINUATION_GAP_RATIO = 0.6f

    /** Horizontal overlap two continuation lines need, as a share of the narrower block. */
    private const val CONTINUATION_OVERLAP = 0.5f



    data class Options(
        /** Largest vertical gap between two blocks of the same bubble, as a share of their line height. */
        val maxGapRatio: Float = 0.9f,
        /** Share of the narrower block's width that must overlap horizontally. */
        val minHorizontalOverlap: Float = 0.35f,
        /** Two blocks never join when the result would be taller than this many of their heights. */
        val maxHeightRatio: Float = 4.5f,
        /** Luminance spread of the band between two blocks still counted as quiet bubble paper. */
        val quietBandSpread: Float = 24f,
    )

    fun group(
        image: ArgbImage,
        regions: List<TextRegion>,
        options: Options = Options(),
    ): List<TextRegion> {
        val working = ArrayList(regions)
        var merged = true
        while (merged) {
            merged = false
            outer@ for (i in working.indices) {
                for (j in i + 1 until working.size) {
                    if (!canJoin(image, working[i], working[j], options)) continue
                    val joined = join(working[i], working[j])
                    working.removeAt(j)
                    working[i] = joined
                    merged = true
                    break@outer
                }
            }
        }
        return working.sortedBy { it.box.top }.mapIndexed { index, region -> region.copy(id = index) }
    }

    private fun canJoin(image: ArgbImage, a: TextRegion, b: TextRegion, options: Options): Boolean {
        if (kotlin.math.abs(a.rotationDegrees - b.rotationDegrees) > 10f) return false
        val upper = if (a.box.top <= b.box.top) a else b
        val lower = if (upper === a) b else a
        val lineHeight = maxOf(upper.box.height, lower.box.height).coerceAtLeast(1)
        val gap = lower.box.top - upper.box.bottom
        if (gap > lineHeight * options.maxGapRatio) return false
        if (lower.box.top < upper.box.bottom - lineHeight) return false
        if (mergedHeight(upper.box, lower.box) > lineHeight * options.maxHeightRatio) return false
        val narrower = minOf(upper.box.width, lower.box.width).coerceAtLeast(1)
        val overlap = upper.box.horizontalOverlap(lower.box)
        if (overlap < narrower * options.minHorizontalOverlap) return false
        // A line that stops mid-sentence is continued by the block under it, whatever the artwork
        // behind the two of them looks like: manhwa lettering sits on the drawing as often as in a
        // white bubble, and the quiet-band test kept those paragraphs as one block per line. They
        // were then translated one fragment at a time, which is how a sentence came out as three
        // unrelated sentences.
        if (overlap >= narrower * CONTINUATION_OVERLAP &&
            gap <= lineHeight * CONTINUATION_GAP_RATIO &&
            continues(upper.text, lower.text) &&
            !hasWall(image, upper.box, lower.box)
        ) {
            return true
        }
        return isQuiet(image, upper.box, lower.box, options.quietBandSpread)
    }

    private fun hasWall(image: ArgbImage, upper: RectI, lower: RectI): Boolean =
        BubbleWall.exists(image, upper, lower)

    /** The band between two blocks has to look like bubble paper, not like artwork in between. */
    private fun isQuiet(image: ArgbImage, upper: RectI, lower: RectI, limit: Float): Boolean {
        val top = upper.bottom.coerceAtMost(lower.top)
        val bottom = lower.top.coerceAtLeast(top + 1)
        val left = maxOf(upper.left, lower.left)
        val right = minOf(upper.right, lower.right)
        if (bottom <= top || right <= left) return true
        // The rows hugging either block are still that block's own ink: the descenders and shadow
        // below the upper line, the tips of the lower line's ascenders. They are not what lies
        // between two bubbles. A hand-drawn box leaves enough margin for that to go unnoticed, but
        // a detector's tight box makes those rows most of the band, which is how two lines of one
        // bubble ended up read as two separate blocks on a real page.
        val inset = (maxOf(upper.height, lower.height) * BAND_INSET_RATIO)
            .roundToInt()
            .coerceIn(BAND_INSET_MIN, BAND_INSET_MAX)
        if (bottom - top <= inset * 2) return true
        val sampleTop = (top + inset).coerceIn(0, image.height - 1)
        val sampleBottom = (bottom - inset).coerceIn(sampleTop + 1, image.height)
        var sum = 0.0
        var sumSquares = 0.0
        var count = 0
        for (y in sampleTop until sampleBottom) {
            for (x in left.coerceAtLeast(0) until right.coerceAtMost(image.width)) {
                val luminance = Colors.luminance(image.get(x, y)).toDouble()
                sum += luminance
                sumSquares += luminance * luminance
                count++
            }
        }
        if (count < 8) return true
        val mean = sum / count
        val variance = sumSquares / count - mean * mean
        if (variance <= 0.0) return true
        return kotlin.math.sqrt(variance) <= limit
    }

    private fun continues(upper: String, lower: String): Boolean = LineContinuation.continues(upper, lower)

    private fun mergedHeight(first: RectI, second: RectI): Int =
        maxOf(first.bottom, second.bottom) - minOf(first.top, second.top)

    private fun join(first: TextRegion, second: TextRegion): TextRegion {
        val unionBox = first.box.union(second.box)
        val lines = (first.lines + second.lines).sortedWith(compareBy({ it.box.top }, { it.box.left }))
        val dominant = when {
            first.rotationDegrees == 0f && second.rotationDegrees != 0f -> first
            second.rotationDegrees == 0f && first.rotationDegrees != 0f -> second
            first.box.height >= second.box.height -> first
            else -> second
        }
        val rot = if (first.rotationDegrees != 0f && second.rotationDegrees != 0f) dominant.rotationDegrees else 0f
        return first.copy(
            box = unionBox,
            lines = lines,
            text = listOf(first.text, second.text).filter { it.isNotBlank() }.joinToString(" "),
            confidence = minOf(first.confidence ?: 1f, second.confidence ?: 1f),
            font = dominant.font,
            rotationDegrees = rot,
            uprightWidthPx = if (rot != 0f) unionBox.width else 0,
            uprightHeightPx = if (rot != 0f) unionBox.height else 0,
        )
    }
}
