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

    /** Lettering size as a share of the baseline-to-baseline pitch it is set on. */
    private const val SIZE_PER_PITCH = 0.78f

    /**
     * Tategaki glyph size as a share of the column width the glyphs fill. A column is one glyph
     * wide, so its width is the size itself, not a pitch: reading it as a pitch set every vertical
     * Japanese block a quarter smaller than the lettering it replaced.
     */
    private const val COLUMN_SIZE_FACTOR = 0.9f

    /**
     * How far the measured line pitch may exceed the pitch the region box implies before it is
     * disbelieved. Line boxes of one block sit within its box; a pitch much wider than the box means
     * lines from two blocks were grouped together, and the box-derived pitch is used instead.
     */
    private const val MAX_PITCH_GROWTH = 1.5f

    /**
     * Lettering size as a share of the ink its own line box holds, for a line with a descender.
     *
     * A line box is the glyphs' ink, not the size they were set at: a line that hangs below the
     * baseline spans its ascender and its descender, about nine tenths of the size. Measured over
     * this app's own corpus with the page's real OCR, this share is what a reader sees on the page.
     *
     * The region box is a different measurement the scan stage grows over the bubble, and reading
     * it as lettering set blocks at twice their size: on the demo page a two-line block with a
     * 249px box was drawn at 47px where the letters are 30px.
     */
    private const val SIZE_PER_INK = 1.12f

    /**
     * The same share for a line that sits on the baseline.
     *
     * With nothing hanging below, a line box is the ascender alone: over the corpus, lettering
     * without a descender measured 1.26 of its own box where lettering with one measured 1.12, and
     * reading the former with the share above set it a tenth under the original. This share sits
     * under that measurement on purpose, because a thick face or an outline thickens the box too
     * and nothing in the box says which of them it was.
     */
    private const val SIZE_PER_INK_FLAT = 1.22f

    /**
     * Letters that hang below the baseline, which is what makes a line box taller than its
     * ascender. The Vietnamese vowels with a dot below do too, as does a comma or a bracket.
     */
    private const val DESCENDERS = "gjpqy,;()[]{}|ạẹịọụỳỵỷỹ"

    /**
     * Slant, in pixels of horizontal shift per row, above which the original counts as italic.
     *
     * About eight and a half degrees. The shear is measured by finding the lean that sharpens the
     * line's ink columns, and on a real chapter an italic face measured 0.20 on every one of its
     * lines while upright lettering measured 0.00 to 0.10 — the couple of hundredths the old
     * seventeen-degree threshold was guarding against are well below this. At 0.30 a plainly
     * italic page was drawn upright, which is a larger and more visible miss than the slight
     * stylistic match a leaning original gets from being set in italic.
     */
    private const val SLANT_ITALIC_LIMIT = 0.15f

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
        // A turned block is measured in its own frame: its page box is the axis-aligned hull of a
        // leaning block, and the upright height it carries is the only measurement of it in the
        // frame the letters are set in.
        val uprightBlock = region.rotationDegrees != 0f && region.uprightHeightPx > 0
        val blockHeight = if (uprightBlock) region.uprightHeightPx.toFloat() else region.box.height.toFloat()
        val boxPitch = blockHeight / lineCount
        // The pitch the lettering itself is set on, measured between its own line boxes. The region
        // box is a different measurement: the scan stage grows it over the bubble around the
        // lettering, and dividing that grown height by the line count doubled the size every
        // translation on the page was drawn at. A line box only ever contains its own glyphs.
        val linePitch = if (lineCount >= 2 && !uprightBlock) medianLinePitch(region) else 0f
        val lineHeight = when {
            vertical -> medianWidth.toFloat()
            linePitch > 0f && linePitch <= boxPitch * MAX_PITCH_GROWTH -> linePitch
            boxPitch <= 0f -> 0f
            else -> boxPitch
        }
        // A glyph fills its em square, so a CJK line box is the size itself and the ascender share
        // below does not describe it. A line that hangs below the baseline fills its em box too,
        // and for those the pipeline has already taken the ring back off the box it handed over.
        val hangs = cjk || region.text.any { it.lowercaseChar() in DESCENDERS }
        val inkShare = if (hangs) SIZE_PER_INK else SIZE_PER_INK_FLAT
        // The ink the block's own line boxes hold, which is what is left of the lettering once the
        // box around it is disbelieved: a line box cannot be taller than the glyphs it was drawn
        // around, while the region box can be taller than the whole bubble. A line of capitals is
        // the cap height alone, so the box the page drew its ring in still holds that ring, which
        // is not lettering: measured as ink it read a 22px line as 28px.
        val ring = if (hangs) {
            0f
        } else {
            region.lettering
                ?.takeIf { it.outline != 0 && it.fillInsideRing }
                ?.outlineWidthPx ?: 0f
        }
        val lineBox = if (uprightBlock) boxPitch else medianLineHeight(region)
        val lineInk = if (lineBox > 0f) (lineBox - ring).coerceAtLeast(lineBox * 0.5f) else 0f
        val ratio = if (lineHeight <= 0f) 0f else metrics.strokeWidthPx / lineHeight
        val weight = when {
            ratio <= 0f -> FontWeightLevel.BOLD
            ratio < REGULAR_STROKE_LIMIT -> FontWeightLevel.REGULAR
            ratio < 0.30f -> FontWeightLevel.BOLD
            else -> FontWeightLevel.BLACK
        }
        val italic = kotlin.math.abs(metrics.slant) > SLANT_ITALIC_LIMIT
        val family = preferredFamily ?: FontFamilyKind.SANS
        val size = when {
            vertical -> medianWidth * COLUMN_SIZE_FACTOR
            linePitch > 0f -> minOf(lineHeight * SIZE_PER_PITCH, lineInk * inkShare)
            lineInk > 0f -> lineInk * inkShare
            else -> lineHeight * SIZE_PER_PITCH
        }.coerceIn(minSizePx, maxSizePx)
        return Result(
            font = FontSpec(family = family, weight = weight, italic = italic),
            strokeRatio = ratio,
            estimatedTextSizePx = size,
        )
    }

    /** Median height of the region's own line boxes, in pixels. */
    private fun medianLineHeight(region: TextRegion): Float {
        val heights = region.lines.map { it.box.height }.filter { it > 0 }.sorted()
        if (heights.isEmpty()) return 0f
        return heights[heights.size / 2].toFloat()
    }

    /** Median baseline-to-baseline distance of the region's own line boxes, in pixels. */
    private fun medianLinePitch(region: TextRegion): Float {
        val centres = region.lines.map { it.box.centerY.toFloat() }.sorted()
        val deltas = centres.zipWithNext { first, second -> second - first }.filter { it > 0f }.sorted()
        if (deltas.isEmpty()) return 0f
        return deltas[deltas.size / 2]
    }
}
