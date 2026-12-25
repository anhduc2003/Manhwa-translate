package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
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
    /** Luminance spread of one sheet of bubble paper. */
    private const val PAPER_TOLERANCE = 26f
    /** Share of a band that must be paper before the gap counts as empty despite a few ink pixels. */
    private const val PAPER_SHARE = 0.86f
    /** How far from the band's paper a run of pixels must sit to belong to a drawn edge. */
    private const val WALL_LUMINANCE = 55f
    /** Share of the gap's width one continuous run of edge pixels must cover to be a wall. */
    private const val WALL_RUN_SHARE = 0.4f

    data class Options(
        /**
         * Largest vertical gap between two blocks of the same bubble, as a share of their line
         * height. Manhwa bubbles are set with a leading of about one line height, and a 0.9 share
         * cut every bubble whose leading was a little looser into one block per line, so each line
         * was translated as a sentence of its own.
         */
        val maxGapRatio: Float = 1.2f,
        /** Share of the narrower block's width that must overlap horizontally. */
        val minHorizontalOverlap: Float = 0.35f,
        /** Two blocks never join when the result would be taller than this many of their heights. */
        val maxHeightRatio: Float = 4.5f,
        /** Largest horizontal gap between two Japanese columns, as a share of their width. */
        val maxColumnGapRatio: Float = 1.2f,
        /** Share of the shorter column's height that must overlap vertically. */
        val minColumnOverlap: Float = 0.35f,
        /** Two columns never join when the result would be wider than this many of their widths. */
        val maxColumnWidthRatio: Float = 8f,
        /** Luminance spread of the band between two blocks still counted as quiet bubble paper. */
        val quietBandSpread: Float = 24f,
        /**
         * Page rows where a panel ends and the next begins. Two blocks on opposite sides of one
         * of these rows belong to different panels, even when their x ranges overlap and the gap
         * looks like one tall bubble's line spacing. Manga pages put a bubble at the bottom of one
         * panel and another at the top of the next; without this cut the columns of both are
         * merged into one region and translated as a single sentence.
         */
        val horizontalCuts: List<Int> = emptyList(),
        /**
         * Joins side-by-side Japanese columns into one tategaki block. Manhwa mode keeps this off
         * so a Korean/Chinese webtoon's tall boxes are never read as a manga column.
         */
        val verticalColumns: Boolean = true,
    )

    fun group(
        image: ArgbImage,
        regions: List<TextRegion>,
        options: Options = Options(),
    ): List<TextRegion> {
        // A word the detector read twice, once inside a larger multi-line block, is already part
        // of that block's text; keeping it would translate the same word as its own bubble.
        val deduped = regions.filter { region ->
            if (region.text.none { it.isLetter() }) return@filter true
            val text = region.text.trim().lowercase().trim { !it.isLetterOrDigit() }
            if (text.isEmpty()) return@filter true
            regions.none { other ->
                other !== region &&
                    region.box.coverageBy(other.box) >= 0.7f &&
                    other.text.lowercase().contains(text)
            }
        }
        val working = ArrayList(deduped)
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
        return working.sortedBy { it.box.top }.mapIndexed { index, region ->
            val ordered = if (options.verticalColumns && isVerticalText(region) && region.lines.size > 1) {
                val lines = region.lines.sortedWith(
                    compareByDescending<TextLine> { it.box.centerX }.thenBy { it.box.top },
                )
                region.copy(lines = lines, text = lines.joinToString("") { it.text }.trim())
            } else {
                region
            }
            ordered.copy(id = index)
        }
    }

    private fun canJoin(image: ArgbImage, a: TextRegion, b: TextRegion, options: Options): Boolean {
        if (kotlin.math.abs(a.rotationDegrees - b.rotationDegrees) > 10f) return false
        // A page number or a numeric sound effect is not a word of the dialogue it touches; keep
        // it separate so the classifier can skip it instead of folding it into the sentence.
        if (a.text.none { it.isLetter() } || b.text.none { it.isLetter() }) return false
        if (crossesPanelCut(a, b, options.horizontalCuts)) return false
        if (options.verticalColumns && isVerticalText(a) && isVerticalText(b)) {
            return canJoinColumns(image, a, b, options)
        }
        // Two touching fragments on one row (a word the detector split off the end of a line)
        // belong to the same line. Side-by-side bubbles have a gap between them and stay apart.
        val verticalOverlap = minOf(a.box.bottom, b.box.bottom) - maxOf(a.box.top, b.box.top)
        val shorterBox = minOf(a.box.height, b.box.height).coerceAtLeast(1)
        if (verticalOverlap >= shorterBox * 0.6f) {
            val left = if (a.box.left <= b.box.left) a else b
            val right = if (left === a) b else a
            val smaller = if (left.box.height <= right.box.height) left else right
            if (smaller.box.height > smaller.box.width * 1.4f) return false
            val gap = right.box.left - left.box.right
            if (gap > maxOf(2, (shorterBox * 0.2f).toInt())) return false
            val taller = maxOf(left.box.height, right.box.height)
            if (taller > shorterBox * 1.8f) {
                val larger = if (left.box.height >= right.box.height) left else right
                val smaller = if (larger === left) right else left
                val contained = smaller.box.top >= larger.box.top && smaller.box.bottom <= larger.box.bottom
                if (!contained) return false
            }
            return true
        }
        val upper = if (a.box.top <= b.box.top) a else b
        val lower = if (upper === a) b else a
        // The height the lines were drawn at, not their box's. A reading twenty degrees off level
        // comes back as the axis-aligned corner of the line, nearly twice as tall as the lettering:
        // the gap below a shout bubble then measured 1.17 of that box and a caption four line
        // heights further down was joined to it and translated as its second sentence. The two
        // chain guards below keep the box: they bound how far a run of lines may grow, not how far
        // apart two lines may sit.
        val lineHeight = maxOf(uprightLineHeight(upper), uprightLineHeight(lower)).coerceAtLeast(1)
        val boxHeight = maxOf(upper.box.height, lower.box.height).coerceAtLeast(1)
        // A display-size sound effect printed over the art is not another line of the bubble it
        // happens to sit under. OCR gives it a box several times the dialogue's height; joining
        // them hands the mask builder one region whose paper is the artwork, so neither line can
        // be erased. Keep them separate and let the sound-effect filter decide the display text.
        val upperLine = medianLineHeight(upper)
        val lowerLine = medianLineHeight(lower)
        val shorter = minOf(upperLine, lowerLine).coerceAtLeast(1)
        if (maxOf(upperLine, lowerLine) > shorter * 2f) return false
        val gap = lower.box.top - upper.box.bottom
        if (gap > lineHeight * options.maxGapRatio) return false
        if (lower.box.top < upper.box.bottom - boxHeight) return false
        if (mergedHeight(upper.box, lower.box) > boxHeight * options.maxHeightRatio) return false
        val narrower = minOf(upper.box.width, lower.box.width).coerceAtLeast(1)
        if (upper.box.horizontalOverlap(lower.box) < narrower * options.minHorizontalOverlap) return false
        // Two lines on different grounds are different blocks even when they sit close: a whisper
        // printed on the artwork beside a bubble is not the bubble's next line.
        if (kotlin.math.abs(paperAround(image, upper.box) - paperAround(image, lower.box)) > 40f) return false
        return isQuiet(image, upper.box, lower.box, options.quietBandSpread)
    }

    private fun crossesPanelCut(a: TextRegion, b: TextRegion, cuts: List<Int>): Boolean {
        if (cuts.isEmpty()) return false
        val upper = if (a.box.top <= b.box.top) a else b
        val lower = if (upper === a) b else a
        return cuts.any { cut -> upper.box.bottom <= cut && lower.box.top >= cut }
    }

    /**
     * True for a block whose lines are Japanese-style columns: taller than they are wide. This is
     * what separates tategaki from a horizontal line whose box happens to be inside a tall bubble.
     */
    internal fun isVerticalText(region: TextRegion): Boolean {
        val cjk = region.text.any {
            it in '\u3040'..'\u30FF' || it in '\u3400'..'\u9FFF' || it in '\uAC00'..'\uD7AF'
        }
        if (!cjk) return false
        val widths = region.lines.map { it.box.width }.filter { it > 0 }.sorted()
        val heights = region.lines.map { it.box.height }.filter { it > 0 }.sorted()
        if (widths.isEmpty() || heights.isEmpty()) return false
        val medianWidth = widths[widths.size / 2]
        val medianHeight = heights[heights.size / 2]
        return medianHeight > medianWidth * 1.4f
    }

    /**
     * Joins two vertical columns of one Japanese bubble. The ordinary grouping is vertical
     * (one line above another); tategaki is the other axis, so the gap is horizontal and the
     * columns have to overlap at both the top and the bottom.
     */
    private fun canJoinColumns(image: ArgbImage, a: TextRegion, b: TextRegion, options: Options): Boolean {
        if (a.rotationDegrees != 0f || b.rotationDegrees != 0f) return false
        val overlap = minOf(a.box.bottom, b.box.bottom) - maxOf(a.box.top, b.box.top)
        val shorter = minOf(a.box.height, b.box.height).coerceAtLeast(1)
        if (overlap < shorter * options.minColumnOverlap) return false
        val left = if (a.box.centerX <= b.box.centerX) a else b
        val right = if (left === a) b else a
        val gap = left.box.right - right.box.left
        val columnWidth = minOf(left.box.width, right.box.width).coerceAtLeast(1)
        if (gap > columnWidth * options.maxColumnGapRatio) return false
        if (gap < -columnWidth * 0.6f) return false
        val union = a.box.union(b.box)
        if (union.width > maxOf(a.box.width, b.box.width) * options.maxColumnWidthRatio) return false
        val bandLeft = (left.box.right + 1).coerceIn(0, image.width)
        val bandRight = (right.box.left - 1).coerceIn(bandLeft, image.width)
        if (bandRight - bandLeft >= 2) {
            val luminances = ArrayList<Float>()
            val top = maxOf(a.box.top, b.box.top).coerceIn(0, image.height)
            val bottom = minOf(a.box.bottom, b.box.bottom).coerceIn(top + 1, image.height)
            for (y in top until bottom) {
                for (x in bandLeft until bandRight) luminances += Colors.luminance(image.get(x, y))
            }
            if (luminances.size >= 8) {
                val sorted = luminances.sorted()
                val paper = sorted[sorted.size / 2]
                val quiet = sorted.count { kotlin.math.abs(it - paper) <= PAPER_TOLERANCE } / sorted.size.toFloat()
                if (quiet < PAPER_SHARE) return false
            }
        }
        return true
    }

    /** Median luminance of a thin ring just outside [box], the ground the lettering sits on. */
    private fun paperAround(image: ArgbImage, box: RectI): Float {
        val values = ArrayList<Float>(64)
        val left = (box.left - 3).coerceIn(0, image.width - 1)
        val right = (box.right + 2).coerceIn(left + 1, image.width)
        val top = (box.top - 3).coerceIn(0, image.height - 1)
        val bottom = (box.bottom + 2).coerceIn(top + 1, image.height)
        for (x in left until right) {
            values += Colors.luminance(image.get(x, top))
            values += Colors.luminance(image.get(x, bottom - 1))
        }
        for (y in top until bottom) {
            values += Colors.luminance(image.get(left, y))
            values += Colors.luminance(image.get(right - 1, y))
        }
        if (values.isEmpty()) return 0f
        values.sort()
        return values[values.size / 2]
    }

    /** The band between two blocks has to look like bubble paper, not like artwork in between. */
    private fun isQuiet(image: ArgbImage, upper: RectI, lower: RectI, limit: Float): Boolean {
        val top = upper.bottom.coerceAtMost(lower.top)
        val bottom = lower.top.coerceAtLeast(top + 1)
        val left = maxOf(upper.left, lower.left).coerceIn(0, image.width)
        val right = minOf(upper.right, lower.right).coerceIn(left, image.width)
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
        val width = right - left
        val values = FloatArray((sampleBottom - sampleTop) * width)
        var index = 0
        var sum = 0.0
        var sumSquares = 0.0
        for (y in sampleTop until sampleBottom) {
            for (x in left until right) {
                val luminance = Colors.luminance(image.get(x, y))
                values[index++] = luminance
                sum += luminance
                sumSquares += luminance * luminance
            }
        }
        if (index < 8) return true
        val sorted = values.copyOf(index).apply { sort() }
        val paper = sorted[index / 2]
        // A drawn line across the gap is a bubble wall, not paper with a few stray pixels. Two
        // stacked bubbles leave their outlines in the gap; a curved outline covers only part of
        // the gap's width on any one row, so the paper share stayed high and both bubbles were
        // translated as one sentence.
        if (crossesWall(values, index, width, paper)) return false
        val mean = sum / index
        val variance = sumSquares / index - mean * mean
        if (variance <= 0.0) return true
        if (kotlin.math.sqrt(variance) <= limit) return true
        // A few ink pixels are not artwork. The accent of an accented capital, the tail of a Q and
        // the descender of the line above reach into the gap, and their share of a band that is
        // otherwise bubble paper is still small — but variance counts each of them, so two lines
        // of one Spanish or all-caps bubble stayed separate and were translated as fragments. When
        // most of the band sits within a paper-thin spread of the band's own median the gap is
        // paper; a bubble wall or artwork crossing it leaves far less than that.
        val paperShare = sorted.count { kotlin.math.abs(it - paper) <= PAPER_TOLERANCE } / index.toFloat()
        return paperShare >= PAPER_SHARE
    }

    /** True when one row of the band carries an unbroken stroke: a bubble edge, not lettering. */
    private fun crossesWall(values: FloatArray, count: Int, width: Int, paper: Float): Boolean {
        if (width < 8) return false
        val needed = maxOf(8, (width * WALL_RUN_SHARE).roundToInt())
        var row = 0
        while (row + width <= count) {
            var run = 0
            var longest = 0
            for (x in row until row + width) {
                if (kotlin.math.abs(values[x] - paper) > WALL_LUMINANCE) {
                    run++
                    if (run > longest) longest = run
                } else {
                    run = 0
                }
            }
            if (longest >= needed) return true
            row += width
        }
        return false
    }

    private fun medianLineHeight(region: TextRegion): Int {
        val heights = region.lines.map { it.box.height.coerceAtLeast(1) }.sorted()
        return if (heights.isEmpty()) region.box.height.coerceAtLeast(1) else heights[heights.size / 2]
    }

    private fun medianLineWidth(region: TextRegion): Int {
        val widths = region.lines.map { it.box.width.coerceAtLeast(1) }.sorted()
        return if (widths.isEmpty()) region.box.width.coerceAtLeast(1) else widths[widths.size / 2]
    }

    /** Line height with the inflation of a turned box undone. */
    private fun uprightLineHeight(region: TextRegion): Int {
        val height = medianLineHeight(region)
        if (region.rotationDegrees == 0f) return height
        val (_, upright) = OcrGeometry.uprightSize(
            RectI(0, 0, medianLineWidth(region), height),
            region.rotationDegrees,
        )
        return upright
    }

    private fun mergedHeight(first: RectI, second: RectI): Int =
        maxOf(first.bottom, second.bottom) - minOf(first.top, second.top)

    private fun join(first: TextRegion, second: TextRegion): TextRegion {
        val vertical = isVerticalText(first) && isVerticalText(second)
        val unionBox = first.box.union(second.box)
        val lines = if (vertical) {
            (first.lines + second.lines).sortedWith(compareByDescending<TextLine> { it.box.centerX }.thenBy { it.box.top })
        } else {
            (first.lines + second.lines).sortedWith(compareBy({ it.box.top }, { it.box.left }))
        }
        val dominant = when {
            first.rotationDegrees == 0f && second.rotationDegrees != 0f -> first
            second.rotationDegrees == 0f && first.rotationDegrees != 0f -> second
            first.box.height >= second.box.height -> first
            else -> second
        }
        val rot = if (first.rotationDegrees != 0f && second.rotationDegrees != 0f) dominant.rotationDegrees else 0f
        val verticalOverlap = minOf(first.box.bottom, second.box.bottom) - maxOf(first.box.top, second.box.top)
        val shorterBox = minOf(first.box.height, second.box.height).coerceAtLeast(1)
        val sameRow = verticalOverlap >= shorterBox * 0.6f
        val text = when {
            vertical -> lines.joinToString("") { it.text }.trim()
            sameRow -> lines.joinToString(" ") { it.text }.trim()
            else -> OcrTextMerge.merge(first.text, second.text)
        }
        return first.copy(
            box = unionBox,
            lines = lines,
            text = text,
            confidence = minOf(first.confidence ?: 1f, second.confidence ?: 1f),
            font = dominant.font,
            rotationDegrees = rot,
            uprightWidthPx = if (rot != 0f) unionBox.width else 0,
            uprightHeightPx = if (rot != 0f) unionBox.height else 0,
        )
    }
}
