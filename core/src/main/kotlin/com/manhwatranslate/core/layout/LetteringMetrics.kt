package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors

/**
 * How one block of translated text actually sits in its container.
 *
 * [overflows] counts lines whose drawn glyphs leave the interior — a number that must stay at
 * zero, and the one thing a quick visual check cannot be trusted for. [raggedness] is the mean
 * shortfall of the lines against the longest one, so a balanced block reads low and a block with
 * a stub last line reads high.
 */
data class LetteringStats(
    val box: RectI,
    val textSizePx: Float,
    val lineCount: Int,
    val widestLinePx: Float,
    val raggedness: Float,
    val overflows: Int,
    /** Share of the usable interior the drawn block covers. */
    val usedShare: Float,
    /** Share of the interior rectangle the container really gives: 1.0 for a plain crop. */
    val interiorShare: Float,
) {
    companion object {
        val Empty = LetteringStats(RectI(0, 0, 1, 1), 0f, 0, 0f, 0f, 0, 0f, 0f)
    }
}

/** Measures a layout against the container it was fitted into. */
object LetteringMetrics {

    /**
     * The colour the translation was actually drawn with, read back off the page.
     *
     * Only pixels that differ from the erased page count: that difference is the drawn lettering.
     * The most common of those colours is the fill, so comparing it with the ink measured on the
     * source is a real check of whether the colour came out right, not of whether the code meant
     * to keep it.
     */
    fun drawnInk(
        cleaned: ArgbImage,
        rendered: ArgbImage,
        layout: TextLayout,
        measurer: TextMeasurer,
    ): Int {
        if (layout.lines.isEmpty()) return 0
        val counts = HashMap<Int, Int>()
        val sums = HashMap<Int, LongArray>()
        for ((index, line) in layout.lines.withIndex()) {
            if (line.isEmpty()) continue
            val width = measurer.measureWidth(line, layout.textSizePx, layout.font)
            if (width <= 0f) continue
            val left = layout.leftFor(width, index).toInt()
            val baseline = layout.baselineFor(index).toInt()
            val top = (baseline - layout.capHeightPx).toInt()
            val step = kotlin.math.max(1, layout.textSizePx.toInt() / 6)
            var y = top
            while (y <= baseline) {
                var x = left
                while (x <= left + width.toInt()) {
                    if (x in 0 until cleaned.width && y in 0 until cleaned.height) {
                        val drawn = rendered.get(x, y)
                        if (Colors.distance(drawn, cleaned.get(x, y)) > 48f) {
                            val key = ((Colors.red(drawn) shr 3) shl 10) or
                                ((Colors.green(drawn) shr 3) shl 5) or
                                (Colors.blue(drawn) shr 3)
                            counts[key] = (counts[key] ?: 0) + 1
                            val sum = sums.getOrPut(key) { LongArray(3) }
                            sum[0] += Colors.red(drawn)
                            sum[1] += Colors.green(drawn)
                            sum[2] += Colors.blue(drawn)
                        }
                    }
                    x += step
                }
                y += step
            }
        }
        val best = counts.maxByOrNull { it.value } ?: return 0
        val sum = sums[best.key] ?: return 0
        val n = best.value.coerceAtLeast(1)
        return Colors.opaque(
            (sum[0] / n).toInt(),
            (sum[1] / n).toInt(),
            (sum[2] / n).toInt(),
        )
    }

    /**
     * Lines whose drawn glyphs touch the artwork they are set in: every point along the line's box
     * that is far from the paper under the block counts as an outline. This is the check that does
     * not trust the container — it looks at the pixels the text will cover.
     */
    fun outlineTouches(page: ArgbImage, layout: TextLayout, measurer: TextMeasurer): Int {
        if (layout.lines.isEmpty()) return 0
        var touches = 0
        for ((index, line) in layout.lines.withIndex()) {
            if (line.isEmpty()) continue
            val width = measurer.measureWidth(line, layout.textSizePx, layout.font)
            if (width <= 0f) continue
            val left = layout.leftFor(width, index)
            val baseline = layout.baselineFor(index)
            val top = baseline - layout.capHeightPx
            val bottom = baseline + layout.textSizePx * 0.12f
            if (boxTouchesInk(page, left, top, left + width, bottom)) touches++
        }
        return touches
    }

    private fun boxTouchesInk(
        page: ArgbImage,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): Boolean {
        val l = kotlin.math.floor(left).toInt().coerceIn(0, page.width - 1)
        val t = kotlin.math.floor(top).toInt().coerceIn(0, page.height - 1)
        val r = kotlin.math.ceil(right).toInt().coerceIn(l + 1, page.width)
        val b = kotlin.math.ceil(bottom).toInt().coerceIn(t + 1, page.height)
        val paper = page.get((l + r) / 2, (t + b) / 2)
        val stepX = kotlin.math.max(2, (r - l) / 12)
        val stepY = kotlin.math.max(1, (b - t) / 4)
        var x = l
        while (x <= r - 1) {
            for (y in intArrayOf(t, b - 1)) {
                if (Colors.distance(page.get(x, y), paper) >= 70f) return true
            }
            x += stepX
        }
        var y = t
        while (y <= b - 1) {
            for (col in intArrayOf(l, r - 1)) {
                if (Colors.distance(page.get(col, y), paper) >= 70f) return true
            }
            y += stepY
        }
        return false
    }

    fun of(layout: TextLayout, measurer: TextMeasurer): LetteringStats {
        if (layout.lines.isEmpty()) return LetteringStats.Empty
        val widths = layout.lines.map { measurer.measureWidth(it, layout.textSizePx, layout.font) }
        val widest = widths.maxOrNull() ?: 0f
        // Raggedness is how much of the room each line was given it leaves unused. Measured
        // against the widest line instead, a block shaped to fit a round bubble would read as
        // ragged, which is the opposite of what it is.
        val raggedness = if (layout.lines.size < 2) {
            0f
        } else {
            widths.indices.sumOf { index ->
                val span = layout.lineSpans.getOrNull(index)?.width ?: layout.availableWidth
                if (span <= 0f) 0.0 else ((span - widths[index]) / span).coerceIn(0f, 1f).toDouble()
            }.toFloat() / layout.lines.size
        }
        val container = layout.container
        var overflows = 0
        for ((index, line) in layout.lines.withIndex()) {
            if (line.isEmpty()) continue
            val width = widths[index]
            val left = layout.leftFor(width, index)
            val baseline = layout.baselineFor(index)
            val top = baseline - layout.capHeightPx
            // Descenders are part of the glyph: they count when checking the outline too.
            val descent = if (layout.descentPx > 0f) layout.descentPx else layout.textSizePx * 0.12f
            val bottom = baseline + descent
            val inside = top >= layout.box.top - 0.5f && bottom <= layout.box.bottom + 0.5f &&
                if (container != null) {
                    container.contains(left, top, left + width, bottom)
                } else {
                    left >= layout.box.left && left + width <= layout.box.right
                }
            if (!inside) overflows++
        }
        val interior = container?.interiorArea ?: layout.box.area
        val used = widest * layout.blockHeightPx
        return LetteringStats(
            box = layout.box,
            textSizePx = layout.textSizePx,
            lineCount = layout.lines.size,
            widestLinePx = widest,
            raggedness = raggedness,
            overflows = overflows,
            usedShare = if (interior <= 0L) 0f else (used / interior).coerceIn(0f, 1f),
            interiorShare = container?.interiorShare ?: 1f,
        )
    }
}
