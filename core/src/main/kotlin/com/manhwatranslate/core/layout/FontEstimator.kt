package com.manhwatranslate.core.layout

import com.manhwatranslate.core.erase.InkMetrics
import com.manhwatranslate.core.model.TextRegion

/**
 * Picks the closest available font for the original lettering: weight from measured stroke
 * thickness and italic from the slant of the ink. Dialogue is always set in the dialogue family;
 * the condensed display face is only ever used when it is asked for by name.
 */
object FontEstimator {

    /**
     * Stroke thickness, as a share of the line pitch, above which the bundled bold face matches the
     * original better than the regular one. A translation is drawn smaller than the lettering it
     * replaces, so its strokes only keep the original's thickness in the bold face.
     */
    private const val REGULAR_STROKE_LIMIT = 0.08f

    /**
     * Slant, in pixels of horizontal shift per row, above which the original counts as italic.
     * About seventeen degrees: the measured shear of a leaning line runs about a tenth under the
     * true lean, so this is a real, unmistakable slant rather than the couple of hundredths that
     * ordinary artwork and a lightly leaning face both produce. Setting a bubble in italic is a
     * large, visible change, and being wrong about it is what made translated pages read as
     * warped; being wrong the other way costs a slight stylistic match on a leaning original.
     */
    private const val SLANT_ITALIC_LIMIT = 0.30f

    data class Result(
        val font: FontSpec,
        val strokeRatio: Float,
        val estimatedTextSizePx: Float,
    )

    fun estimate(
        region: TextRegion,
        metrics: InkMetrics,
        preferredFamily: FontFamilyKind?,
        maxSizePx: Float,
        minSizePx: Float,
    ): Result {
        val lineCount = region.lines.size.coerceAtLeast(1)
        val cjk = region.text.any {
            it in '\u3040'..'\u30FF' || it in '\u3400'..'\u9FFF' || it in '\uAC00'..'\uD7AF'
        }
        val widths = region.lines.map { it.box.width }.filter { it > 0 }.sorted()
        val medianWidth = widths.getOrNull(widths.size / 2) ?: 0
        val vertical = cjk && medianWidth > 0 &&
            region.lines.all { it.box.height > it.box.width * 1.4f }
        // Tategaki columns are one character wide; their font size is the column width, not the
        // bubble height divided by the number of columns. The latter reads a 20px Japanese glyph
        // as a 50px one and sets every translation larger than its bubble.
        val lineHeight = if (vertical) {
            medianWidth.toFloat()
        } else {
            region.box.height.toFloat() / lineCount
        }
        val ratio = if (lineHeight <= 0f) 0f else metrics.strokeWidthPx / lineHeight
        val weight = when {
            ratio <= 0f -> FontWeightLevel.BOLD
            ratio < REGULAR_STROKE_LIMIT -> FontWeightLevel.REGULAR
            ratio < 0.30f -> FontWeightLevel.BOLD
            else -> FontWeightLevel.BLACK
        }
        val italic = kotlin.math.abs(metrics.slant) > SLANT_ITALIC_LIMIT
        val family = preferredFamily ?: FontFamilyKind.SANS
        val size = (lineHeight * 0.78f).coerceIn(minSizePx, maxSizePx)
        return Result(
            font = FontSpec(family = family, weight = weight, italic = italic),
            strokeRatio = ratio,
            estimatedTextSizePx = size,
        )
    }
}
