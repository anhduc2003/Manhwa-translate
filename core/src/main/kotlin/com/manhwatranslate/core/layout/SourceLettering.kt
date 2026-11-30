package com.manhwatranslate.core.layout

import com.manhwatranslate.core.erase.InkMetrics
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextRegion
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.sqrt

/** What the artwork says about how its lettering was framed: its weight and its per-line tilt. */
data class SourceLetteringStyle(
    /** Outline thickness as a share of the drawn text size. */
    val strokeWidthFactor: Float,
    /** Rotation of each line around its own centre, in the block's own frame. */
    val lineRotationsDegrees: List<Float>,
)

/**
 * Reads the rendering of the original lettering off the artwork instead of guessing it.
 *
 * The ink thickness the mask measured decides how heavy the outline has to be, a second ink
 * sitting down and to the right of the first says the original had a drop shadow, and the mean
 * ink height per column gives each line's own angle, which is what a curved shout or a slanted
 * caption needs to stay readable in the same shape.
 */
object SourceLetteringEstimator {

    /** The outline weight this app has always drawn; a style value is read as a bias against it. */
    const val DEFAULT_STROKE_FACTOR = 0.09f

    private const val MIN_STROKE_FACTOR = 0.015f
    private const val MAX_STROKE_FACTOR = 0.10f
    private const val MAX_BIASED_FACTOR = 0.16f

    /** Thickest ring worth drawing from a measurement, as a share of the text size. */
    private const val MAX_MEASURED_OUTLINE = 0.12f

    /** Below this the angle is measurement noise on level lettering, not a slant. */
    private const val MIN_LINE_ANGLE_DEGREES = 2.5f

    /** How far the two edges of a line's strokes may disagree before the angle is disbelieved. */
    private const val MAX_EDGE_DISAGREEMENT_DEGREES = 3f
    private const val MAX_LINE_ANGLE_DEGREES = 15f

    /**
     * Outline weight for the translation, from the thickness the mask measured.
     *
     * [styleFactor] is how far the caller has moved the outline from the app's default, so a page
     * nobody tuned gets exactly the measured weight and a reader who asked for heavier outlines
     * still gets them.
     */
    /**
     * Outline weight for the translation.
     *
     * [outlineWidthPx] is the source's own ring, measured off the artwork. It wins when it is there:
     * the glyph's stroke width says how heavy the letters are, not how thick the line around them
     * is, and a bold face with a hairline outline was coming out with a heavy one.
     */
    fun strokeFactor(
        metrics: InkMetrics,
        estimatedSizePx: Float,
        styleFactor: Float,
        outlineWidthPx: Float = 0f,
    ): Float {
        if (estimatedSizePx <= 0f) return styleFactor
        if (outlineWidthPx > 0f) {
            return (outlineWidthPx / estimatedSizePx).coerceIn(MIN_STROKE_FACTOR, MAX_MEASURED_OUTLINE)
        }
        if (metrics.strokeWidthPx <= 0f) return styleFactor
        val measured = (metrics.strokeWidthPx / (2f * estimatedSizePx)).coerceIn(MIN_STROKE_FACTOR, MAX_STROKE_FACTOR)
        val bias = if (styleFactor > 0f) styleFactor / DEFAULT_STROKE_FACTOR else 1f
        return (measured * bias).coerceIn(0f, MAX_BIASED_FACTOR)
    }

    /**
     * Per-line rotation, relative to the block, from the slant of each line's own ink.
     *
     * The block already carries [region]'s rotation, so what each line adds is the difference
     * between where the line's ink leans and where the block was turned.
     */
    fun lineRotations(mask: TextMask, region: TextRegion): List<Float> {
        if (region.lines.isEmpty()) return emptyList()
        val angles = region.lines.map { lineAngle(mask, lineAnchor(region, it.box)) }
        if (angles.all { it == null }) return emptyList()
        val block = region.rotationDegrees
        return angles.map { angle ->
            val relative = (angle ?: block) - block
            if (abs(relative) < MIN_LINE_ANGLE_DEGREES) 0f else relative.coerceIn(-MAX_LINE_ANGLE_DEGREES, MAX_LINE_ANGLE_DEGREES)
        }
    }

    /** A line of a turned region has its box in page space; use the block's own line pitch instead. */
    private fun lineAnchor(region: TextRegion, box: RectI): RectI {
        if (region.rotationDegrees == 0f) return box
        val pitch = region.box.height.toFloat() / region.lines.size.coerceAtLeast(1)
        val center = box.centerY
        val half = (pitch / 2f).toInt().coerceAtLeast(2)
        return RectI(box.left, center - half, box.right, center + half)
    }

    /**
     * Angle of a line's stroke across its width, in degrees clockwise.
     *
     * The line is read one column at a time, and only through the one run of ink that is its own
     * stroke: a column that also catches the dots of the line above, or the tail of the line below,
     * would otherwise shift its middle and invent a slant that is not on the page. The columns that
     * survive are the ordinary ones, and the angle is the median of the slopes between them, which
     * a handful of odd columns cannot bend. Both edges of the strokes have to agree on it: text that
     * is really set at an angle turns as a whole, while a misread column moves only one edge.
     */
    private fun lineAngle(mask: TextMask, box: RectI): Float? {
        val bounds = box.intersection(RectI(mask.left, mask.top, mask.right, mask.bottom)) ?: return null
        if (bounds.width < 24 || bounds.height < 4) return null
        val step = if (bounds.width > 240) 2 else 1
        val runs = ArrayList<IntArray>(bounds.width)
        var x = bounds.left
        while (x < bounds.right) {
            val stroke = longestRun(mask, bounds, x)
            if (stroke != null) runs += intArrayOf(x - bounds.left, stroke[0], stroke[1])
            x += step
        }
        if (runs.size < 10) return null
        val heights = runs.map { it[2] - it[1] + 1 }.sorted()
        val median = heights[heights.size / 2]
        // An ordinary stroke column is about as tall as the median one. A column carrying a dot
        // above or below its letter is far taller, and the full stop far shorter; neither can say
        // where the line runs.
        val kept = runs.filter {
            val height = it[2] - it[1] + 1
            height >= median * 0.75f && height <= median * 1.4f
        }
        if (kept.size < 10) return null
        val sample = if (kept.size > 120) kept.filterIndexed { index, _ -> index % (kept.size / 120 + 1) == 0 } else kept
        val centres = sample.map { it[0].toFloat() to (it[1] + it[2]) / 2f }
        val bottoms = sample.map { it[0].toFloat() to it[2].toFloat() }
        val tops = sample.map { it[0].toFloat() to it[1].toFloat() }
        val middle = medianSlope(centres) ?: return null
        val bottom = medianSlope(bottoms) ?: return null
        val top = medianSlope(tops) ?: return null
        val degrees = Math.toDegrees(atan(middle.toDouble())).toFloat()
        val bottomDegrees = Math.toDegrees(atan(bottom.toDouble())).toFloat()
        val topDegrees = Math.toDegrees(atan(top.toDouble())).toFloat()
        if (abs(bottomDegrees - degrees) > MAX_EDGE_DISAGREEMENT_DEGREES) return null
        if (abs(topDegrees - degrees) > MAX_EDGE_DISAGREEMENT_DEGREES) return null
        return degrees
    }

    /**
     * The one contiguous run of ink in a column that can be this line's own stroke: the longest,
     * so a dot of the line above loses to the letters it sits over.
     */
    private fun longestRun(mask: TextMask, bounds: RectI, x: Int): IntArray? {
        var best: IntArray? = null
        var start = -1
        for (y in bounds.top..bounds.bottom) {
            val inside = y < bounds.bottom && mask.at(x - mask.left, y - mask.top)
            if (inside) {
                if (start < 0) start = y
            } else if (start >= 0) {
                val run = intArrayOf(start, y - 1, y - 1 - start + 1)
                if (best == null || run[2] > best[2]) best = run
                start = -1
            }
        }
        // A run that fills the whole window belongs to more than one line; it cannot be measured.
        if (best != null && best[2] >= bounds.height - 1) return null
        return best
    }

    /** Median of the slopes between every pair of points: a fit that ignores a few stray columns. */
    private fun medianSlope(points: List<Pair<Float, Float>>): Float? {
        val slopes = ArrayList<Float>(points.size * points.size / 2)
        for (i in points.indices) {
            for (j in i + 1 until points.size) {
                val dx = points[j].first - points[i].first
                if (dx == 0f) continue
                slopes += (points[j].second - points[i].second) / dx
            }
        }
        if (slopes.isEmpty()) return null
        slopes.sort()
        return slopes[slopes.size / 2]
    }
}
