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
    const val MIN_LINE_ANGLE_DEGREES = 5.0f

    /** How far the two edges of a line's strokes may disagree before the angle is disbelieved. */
    private const val MAX_EDGE_DISAGREEMENT_DEGREES = 3f
    private const val MAX_LINE_ANGLE_DEGREES = 15f

    /** Minimum vertical climb/drop across a line before a tilt is accepted as real geometry. */
    private const val MIN_LINE_RISE_PX = 8f
    private const val MIN_LINE_RISE_HEIGHT_SHARE = 0.25f

    /** Minimum share of vertical variance a real tilt must explain, vs glyph-shape scatter. */
    private const val MIN_LINE_R_SQUARED = 0.78f
    private const val MIN_LINE_SPAN_SHARE = 0.45f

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
        val block = region.rotationDegrees
        val angles = region.lines.map { lineAngle(mask, lineAnchor(region, it.box)) }
        if (block == 0f) {
            val mapped = angles.map { angle ->
                if (angle == null || abs(angle) < MIN_LINE_ANGLE_DEGREES) {
                    0f
                } else {
                    angle.coerceIn(-MAX_LINE_ANGLE_DEGREES, MAX_LINE_ANGLE_DEGREES)
                }
            }
            if (mapped.size >= 2) {
                val nonZero = mapped.filter { it != 0f }
                if (nonZero.size == 1 && abs(nonZero.first()) < 8f) {
                    return List(mapped.size) { 0f }
                }
            }
            return mapped
        }
        if (angles.all { it == null }) return emptyList()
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
     * Real lettering is full of short horizontal bars, bowls, dots, and stacked Hangul jamo whose
     * single longest run in a column jumps between the top and bottom of a letter. Measuring
     * those fragments makes level dialogue read as tilted by several degrees.
     *
     * Instead, we first track the line's main vertical band (excluding stray dots from adjacent
     * lines), merge each column's ink inside that band into its full glyph span, keep the
     * full-height glyph columns, and only accept a tilt when both top and bottom envelopes slope
     * the same way with a real vertical rise and a tight linear fit.
     */
    private fun lineAngle(mask: TextMask, box: RectI): Float? {
        val bounds = box.intersection(RectI(mask.left, mask.top, mask.right, mask.bottom)) ?: return null
        if (bounds.width < 24 || bounds.height < 4) return null
        val step = if (bounds.width > 240) 2 else 1
        val columnRuns = ArrayList<Pair<Int, List<IntArray>>>(bounds.width)
        val primaryRuns = ArrayList<IntArray>(bounds.width)
        var x = bounds.left
        while (x < bounds.right) {
            val runs = verticalRuns(mask, bounds, x)
            if (runs.isNotEmpty()) {
                val relX = x - bounds.left
                columnRuns += relX to runs
                // Longest run that does not span the whole window (a full-height bridge can join
                // two lines) anchors the vertical position of this line in column x.
                val anchor = runs.filter { it[2] < bounds.height - 1 }.maxByOrNull { it[2] }
                if (anchor != null) primaryRuns += intArrayOf(relX, anchor[0], anchor[1])
            }
            x += step
        }
        if (primaryRuns.size < 10) return null

        val primaryHeights = primaryRuns.map { it[2] - it[1] + 1 }.sorted()
        val glyphHeight = primaryHeights[((primaryHeights.size - 1) * 85) / 100].coerceAtLeast(3)
        val primaryCentres = primaryRuns.map { it[0].toFloat() to (it[1] + it[2]) / 2f }
        val coarseSlope = medianSlope(sampleEvenly(primaryCentres, 80)) ?: 0f
        val coarseIntercept = medianFloat(primaryCentres.map { it.second - coarseSlope * it.first })
        val bandHalf = maxOf(6f, glyphHeight * 0.75f)

        val spans = ArrayList<IntArray>(columnRuns.size)
        for ((relX, runs) in columnRuns) {
            val bandCenter = coarseIntercept + coarseSlope * relX
            var minTop = Int.MAX_VALUE
            var maxBottom = -1
            for (run in runs) {
                if (run[2] >= bounds.height - 1 && bounds.height > glyphHeight * 1.6f) continue
                val runMid = (run[0] + run[1]) / 2f
                if (abs(runMid - bandCenter) <= bandHalf) {
                    if (run[0] < minTop) minTop = run[0]
                    if (run[1] > maxBottom) maxBottom = run[1]
                }
            }
            if (maxBottom >= minTop) {
                spans += intArrayOf(relX, minTop, maxBottom)
            }
        }
        if (spans.size < 10) return null

        val spanHeights = spans.map { it[2] - it[1] + 1 }.sorted()
        val fullHeight = spanHeights[((spanHeights.size - 1) * 80) / 100].coerceAtLeast(3)
        // Keep columns that span the full glyph body (filtering out punctuation, hyphens, and
        // partial horizontal bars whose vertical position depends on the character shape).
        val kept = spans.filter {
            val height = it[2] - it[1] + 1
            height >= fullHeight * 0.72f && height <= fullHeight * 1.35f
        }
        if (kept.size < 10) return null
        val xSpan = (kept.last()[0] - kept.first()[0]).toFloat()
        if (xSpan < maxOf(24f, bounds.width * MIN_LINE_SPAN_SHARE)) return null

        val sample = if (kept.size > 120) kept.filterIndexed { index, _ -> index % (kept.size / 120 + 1) == 0 } else kept
        val centres = sample.map { it[0].toFloat() to (it[1] + it[2]) / 2f }
        val bottoms = sample.map { it[0].toFloat() to it[2].toFloat() }
        val tops = sample.map { it[0].toFloat() to it[1].toFloat() }
        val middle = medianSlope(centres) ?: return null
        val bottom = medianSlope(bottoms) ?: return null
        val top = medianSlope(tops) ?: return null
        val degrees = Math.toDegrees(atan(middle.toDouble())).toFloat()
        if (abs(degrees) < MIN_LINE_ANGLE_DEGREES) return null
        val bottomDegrees = Math.toDegrees(atan(bottom.toDouble())).toFloat()
        val topDegrees = Math.toDegrees(atan(top.toDouble())).toFloat()
        if (topDegrees * degrees <= 0f || bottomDegrees * degrees <= 0f) return null
        if (abs(bottomDegrees - degrees) > MAX_EDGE_DISAGREEMENT_DEGREES) return null
        if (abs(topDegrees - degrees) > MAX_EDGE_DISAGREEMENT_DEGREES) return null

        val risePx = abs(middle) * xSpan
        if (risePx < maxOf(MIN_LINE_RISE_PX, fullHeight * MIN_LINE_RISE_HEIGHT_SHARE)) return null
        if (rSquared(centres, middle) < MIN_LINE_R_SQUARED) return null
        return degrees
    }

    /** Every contiguous vertical run `[top, bottom, length]` of ink in column [x]. */
    private fun verticalRuns(mask: TextMask, bounds: RectI, x: Int): List<IntArray> {
        val runs = ArrayList<IntArray>(4)
        var start = -1
        for (y in bounds.top..bounds.bottom) {
            val inside = y < bounds.bottom && mask.at(x - mask.left, y - mask.top)
            if (inside) {
                if (start < 0) start = y
            } else if (start >= 0) {
                runs += intArrayOf(start, y - 1, y - start)
                start = -1
            }
        }
        return runs
    }

    private fun <T> sampleEvenly(items: List<T>, limit: Int): List<T> =
        if (items.size <= limit) items else items.filterIndexed { index, _ -> index % (items.size / limit + 1) == 0 }

    private fun medianFloat(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun rSquared(points: List<Pair<Float, Float>>, slope: Float): Float {
        if (points.size < 2) return 0f
        val intercept = medianFloat(points.map { it.second - slope * it.first })
        var meanY = 0.0
        for (p in points) meanY += p.second
        meanY /= points.size
        var ssTot = 0.0
        var ssRes = 0.0
        for (p in points) {
            val dy = p.second - meanY
            val res = p.second - (intercept + slope * p.first)
            ssTot += dy * dy
            ssRes += res * res
        }
        if (ssTot <= 1e-6) return 0f
        return (1.0 - ssRes / ssTot).toFloat()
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
