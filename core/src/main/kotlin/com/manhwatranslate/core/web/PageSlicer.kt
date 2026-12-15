package com.manhwatranslate.core.web

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs
import kotlin.math.ceil

/**
 * How a tall page is cut so it can be translated at its native width without holding the whole
 * page at once.
 *
 * A 720x16196 webtoon strip is 11.7 MP. The reader's budget may only fit 6 MP of pipeline buffers,
 * so the old single-page path decoded it at ~74% scale and the WebView then stretched the result
 * over the reading column. Cutting it into [MAX_SLICES] native-width pieces keeps the sharpness of
 * the source: each piece fits the budget, and the pieces are stitched back into one page image
 * before encoding.
 */
object PageSlicer {

    /** More pieces than this cost more translation round trips than the sharpness is worth. */
    const val MAX_SLICES = 6

    /** A piece must still hold a readable panel. */
    const val MIN_SLICE_HEIGHT = 1200

    /** The single-page plan must have lost at least this much width before slicing pays. */
    const val MIN_WIDTH_PERCENT = 85L

    /**
     * How many native-width slices [sourceHeight] needs, or null when slicing does not apply.
     *
     * Slicing is only useful when the single-page plan would shrink the width: a page that is
     * already narrow enough stays on the one-call path. [maxSlicePixels] is what one slice may
     * cost in the pipeline, and [downscaledWidth] is the width the single-page plan would output.
     *
     * [requiredWidth] is the width the reader will actually show the page at, in device pixels.
     * The web reader passes it because a strip is stretched over the reading column: a plan that
     * keeps 90% of a 720 px source still looks soft at 1 100 device px, so the page is cut into
     * native-width slices instead of being scaled and then blurred by the browser. Zero falls back
     * to [minWidthPercent] of the source width.
     */
    fun sliceCount(
        sourceWidth: Int,
        sourceHeight: Int,
        maxSlicePixels: Int,
        downscaledWidth: Int,
        minWidthPercent: Long = MIN_WIDTH_PERCENT,
        requiredWidth: Int = 0,
        maxSlices: Int = MAX_SLICES,
    ): Int? {
        if (sourceWidth <= 0 || sourceHeight <= 0 || maxSlicePixels <= 0) return null
        if (downscaledWidth >= sourceWidth) return null
        val needed = if (requiredWidth > 0) {
            requiredWidth.coerceIn(1, sourceWidth)
        } else {
            (sourceWidth.toLong() * minWidthPercent / 100L).toInt().coerceAtLeast(1)
        }
        // A few percent of width loss is not worth extra OCR passes and translation calls.
        if (downscaledWidth >= needed) return null
        val maxHeight = maxSlicePixels / sourceWidth
        if (maxHeight < MIN_SLICE_HEIGHT) return null
        val count = ceil(sourceHeight.toDouble() / maxHeight.toDouble()).toInt()
        return count.takeIf { it in 2..maxSlices.coerceAtLeast(2) }
    }

    /**
     * Source rows where [count] slices should be cut. [preview] is a cheap downsample of the page;
     * the cut near each ideal boundary is the row with the least ink, so lettering is not split
     * between two translations. The result is empty when no valid cut exists and the caller should
     * fall back to the single-page path.
     */
    fun cutRows(
        preview: ArgbImage,
        sourceHeight: Int,
        count: Int,
        maxSliceHeight: Int,
    ): List<Int> {
        if (count <= 1) return emptyList()
        if (preview.height < 2 || sourceHeight <= 0 || maxSliceHeight < MIN_SLICE_HEIGHT) return emptyList()
        val cuts = ArrayList<Int>(count - 1)
        var previous = 0
        for (index in 1 until count) {
            val remaining = count - index
            val ideal = (sourceHeight.toLong() * index / count).toInt()
            val minCut = maxOf(
                previous + MIN_SLICE_HEIGHT,
                sourceHeight - remaining * maxSliceHeight,
            )
            val maxCut = minOf(
                sourceHeight - remaining * MIN_SLICE_HEIGHT,
                previous + maxSliceHeight,
            )
            if (minCut > maxCut) return emptyList()

            val idealPreview = (ideal.toLong() * preview.height / sourceHeight)
                .toInt()
                .coerceIn(1, preview.height - 1)
            val search = maxOf(4, preview.height / (count * 8))
            val from = maxOf(1, idealPreview - search)
            val to = minOf(preview.height - 1, idealPreview + search)
            var bestRow = ideal.coerceIn(minCut, maxCut)
            var bestScore = Long.MAX_VALUE
            for (y in from..to) {
                val sourceRow = (y.toLong() * sourceHeight / preview.height).toInt()
                // A row outside the feasible interval cannot become a cut by clamping: its score
                // belongs to a different row than the one that would be returned.
                if (sourceRow < minCut || sourceRow > maxCut) continue
                val score = rowInk(preview, y)
                if (score < bestScore) {
                    bestScore = score
                    bestRow = sourceRow
                }
            }
            cuts += bestRow
            previous = bestRow
        }
        return cuts
    }

    /** Horizontal contrast plus darkness plus a vertical contrast term: a gutter scores lowest. */
    private fun rowInk(preview: ArgbImage, y: Int): Long {
        var score = 0L
        var left = Colors.luminance(preview.get(0, y))
        for (x in 1 until preview.width) {
            val value = Colors.luminance(preview.get(x, y))
            score += (abs(value - left) * 4f).toLong()
            score += ((255f - value) * 0.5f).toLong()
            left = value
        }
        val above = if (y > 0) y - 1 else y
        for (x in 0 until preview.width) {
            val value = Colors.luminance(preview.get(x, y))
            val over = Colors.luminance(preview.get(x, above))
            score += abs(value - over).toLong()
        }
        return score
    }
}
