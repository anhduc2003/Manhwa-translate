package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import kotlin.math.roundToInt

/**
 * Cuts a region that actually holds two bubbles stacked on top of each other.
 *
 * OCR engines group nearby lettering into one region, so a close pair of bubbles arrives as a
 * single region carrying both bubbles' lines. The region then gets one long translation drawn
 * across both outlines, which reads as nonsense and spills over the artwork.
 *
 * Three signals separate the pair. Inside one bubble the lines are packed tightly, so the gap
 * between two bubbles stands out as several times the gap between lines; where the two bubbles
 * touch, the band between their lines crosses the upper bubble's edge; and a panel border can
 * change the paper from white page to shaded panel without leaving a stroke in the gap. A region
 * is cut at every line break where any signal fires.
 */
object RegionSplitter {

    data class Options(
        /** Darker than this counts as ink, so a bubble edge reads as a stroke. */
        val outlineLuminance: Float = 120f,
        /** Share of the lines' shared width a stroke must cover to count as a bubble edge. */
        val outlineCoverage: Float = 0.5f,
        /** Bubble paper is this light on average; lettering on dark artwork is never split. */
        val paperLuminance: Float = 150f,
        /**
         * A gap wider than this share of the line height starts a new bubble without a stroke.
         * It has to stay at or above the grouper's own ratio: a lower one cut at the very gap the
         * grouper had just accepted, so one bubble went back to one region per line.
         */
        val maxGapRatio: Float = 1.2f,
        /** Gaps narrower than this many pixels never split, whatever the line height. */
        val minGapPx: Int = 10,
        /** Trimmed from both lines so their own glyphs never read as an outline. */
        val bandInset: Int = 2,
        /**
         * Colour distance between the paper around two lines that makes them separate regions.
         * A panel border can run between two lines without a stroke inside the gap itself: the
         * upper line sits on the white page and the lower one on the shaded panel. Their boxes are
         * still close enough to group, and a fill that spans both paints the panel's edge white.
         */
        val backgroundShift: Float = 40f,
        /** Thickness of the paper ring sampled around each line, in pixels. */
        val ringThickness: Int = 5,
        /**
         * Leaves side-by-side Japanese columns whole. Stacked-bubble splitting only makes sense
         * for horizontal manhwa lettering, so manga mode keeps it off for tategaki.
         */
        val verticalColumns: Boolean = true,
    )

    fun split(
        image: ArgbImage,
        regions: List<TextRegion>,
        options: Options = Options(),
    ): List<TextRegion> = regions.flatMap { splitRegion(image, it, options) }

    private fun splitRegion(image: ArgbImage, region: TextRegion, options: Options): List<TextRegion> {
        // Tategaki columns are side by side, not stacked. Sorting them by top and cutting at the
        // first wide gap would slice one column off a Japanese bubble, so vertical text is left
        // whole for the layout pass.
        if (options.verticalColumns && RegionGrouper.isVerticalText(region)) return listOf(region)
        val lines = region.lines.sortedBy { it.box.top }
        if (lines.size < 2) return listOf(region)
        if (!linesFitRegion(region, lines)) return listOf(region)
        val threshold = maxOf(options.minGapPx, (medianHeight(lines) * options.maxGapRatio).toInt())
        val groups = ArrayList<MutableList<TextLine>>()
        var current = arrayListOf(lines.first())
        for (index in 1 until lines.size) {
            val upper = lines[index - 1]
            val lower = lines[index]
            // OCR boxes of tightly set lines can overlap vertically. Two separate bubbles never
            // do, and testing a negative gap reads the lettering of one line as the other's
            // background, cutting one bubble into fragments.
            if (upper.box.bottom > lower.box.top) {
                current += lower
                continue
            }
            val gap = lower.box.top - upper.box.bottom
            if (gap > threshold ||
                crossesOutline(image, upper, lower, options) ||
                backgroundShifts(image, upper, lower, options)
            ) {
                groups += current
                current = arrayListOf(lower)
            } else {
                current += lower
            }
        }
        groups += current
        if (groups.size == 1) return listOf(region)
        return groups.map { group ->
            val box = group.map { it.box }.reduce { left, right -> left.union(right) }
            region.copy(
                box = box,
                lines = group,
                text = group.joinToString(" ") { it.text }.trim(),
                // A split group is a new, smaller block. Keeping the merged region's upright size
                // here leaves every piece laid out across the whole group, which is how a phone
                // screen's four messages ended up in one another's rows.
                uprightWidthPx = if (region.rotationDegrees != 0f) box.width else 0,
                uprightHeightPx = if (region.rotationDegrees != 0f) box.height else 0,
            )
        }
    }

    /**
     * A region whose lines sit outside its own box has boxes measured against another origin,
     * so its pixel coordinates say nothing about the image and it is left alone.
     */
    private fun linesFitRegion(region: TextRegion, lines: List<TextLine>): Boolean {
        val union = lines.map { it.box }.reduce { left, right -> left.union(right) }
        val slack = 4
        return union.left >= region.box.left - slack &&
            union.top >= region.box.top - slack &&
            union.right <= region.box.right + slack &&
            union.bottom <= region.box.bottom + slack
    }

    /**
     * True when the band between two lines carries a border or divider stroke wide enough to
     * separate stacked bubbles or UI frames (dark outline on light bubbles, or bright glowing
     * border on dark panels).
     */
    private fun crossesOutline(
        image: ArgbImage,
        upper: TextLine,
        lower: TextLine,
        options: Options,
    ): Boolean {
        val left = maxOf(upper.box.left, lower.box.left).coerceIn(0, image.width)
        val right = minOf(upper.box.right, lower.box.right).coerceIn(left, image.width)
        val span = right - left
        if (span < 8) return false
        val top = (upper.box.bottom + options.bandInset).coerceIn(0, image.height)
        val bottom = (lower.box.top - options.bandInset).coerceIn(top, image.height)
        if (bottom - top < 2) return false

        val values = FloatArray((bottom - top) * span)
        var idx = 0
        for (y in top until bottom) {
            for (x in left until right) {
                values[idx++] = Colors.luminance(image.get(x, y))
            }
        }
        if (idx == 0) return false
        val sorted = values.copyOf(idx).apply { sort() }
        val paperLum = sorted[idx / 2]
        // A bubble edge is one stroke running across the gap. Counting dark pixels instead also
        // counted the accents and tails that reach into a tightly set bubble's line gap, and cut a
        // single bubble into one fragment per line; the run has to be contiguous to be a stroke.
        val needed = maxOf(8, (span * options.outlineCoverage).roundToInt())
        val darkEdge = paperLum >= options.paperLuminance
        var row = 0
        while (row + span <= idx) {
            var run = 0
            var longest = 0
            for (x in row until row + span) {
                val luminance = values[x]
                val border = if (darkEdge) {
                    luminance < options.outlineLuminance
                } else {
                    // Dark bubble or dark UI window: a glowing/contrasting frame line cuts across.
                    kotlin.math.abs(luminance - paperLum) >= 55f
                }
                if (border) {
                    run++
                    if (run > longest) longest = run
                } else {
                    run = 0
                }
            }
            if (longest >= needed) return true
            row += span
        }
        return false
    }

    /**
     * True when the clean paper around the two lines is not the same colour. A page border, a
     * bubble's edge or a jump from white margin into a shaded panel can all sit between two lines
     * without leaving a dark stroke in the gap, and a region that spans it erases across the edge.
     */
    private fun backgroundShifts(
        image: ArgbImage,
        upper: TextLine,
        lower: TextLine,
        options: Options,
    ): Boolean {
        // Display lettering (chapter titles, big cover lines) sits on painted gradients whose
        // colour changes from one line to the next. That shift is the artwork, not a panel border
        // between two bubbles; cutting it split a title into fragments that were then erased one
        // line at a time and left their outlines behind.
        if (maxOf(upper.box.height, lower.box.height) > image.width * DISPLAY_LINE_RATIO) return false
        val above = stripColour(image, upper.box.left, upper.box.right, upper.box.top - options.ringThickness, upper.box.top)
            ?: return false
        val below = stripColour(image, lower.box.left, lower.box.right, lower.box.bottom, lower.box.bottom + options.ringThickness)
            ?: return false
        if (Colors.luminance(above) < 50f || Colors.luminance(below) < 50f) return false
        return Colors.distance(above, below) >= options.backgroundShift
    }

    /** Median colour of the pixels in a thin strip, used to read the paper past a line. */
    private fun stripColour(image: ArgbImage, left: Int, right: Int, top: Int, bottom: Int): Int? {
        val l = left.coerceIn(0, image.width)
        val r = right.coerceIn(0, image.width)
        val t = top.coerceIn(0, image.height)
        val b = bottom.coerceIn(0, image.height)
        if (l >= r || t >= b) return null
        val reds = ArrayList<Int>()
        val greens = ArrayList<Int>()
        val blues = ArrayList<Int>()
        for (y in t until b) {
            for (x in l until r) {
                val pixel = image.get(x, y)
                reds += Colors.red(pixel)
                greens += Colors.green(pixel)
                blues += Colors.blue(pixel)
            }
        }
        if (reds.isEmpty()) return null
        reds.sort()
        greens.sort()
        blues.sort()
        val middle = reds.size / 2
        return Colors.opaque(reds[middle], greens[middle], blues[middle])
    }

    private const val DISPLAY_LINE_RATIO = 0.055f

    private fun medianHeight(lines: List<TextLine>): Int {
        val heights = lines.map { it.box.height }.sorted()
        return heights[heights.size / 2].coerceAtLeast(1)
    }
}
