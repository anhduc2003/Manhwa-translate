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

    /** Below this the angle is measurement noise on level lettering, not a slant. */
    private const val MIN_LINE_ANGLE_DEGREES = 1.5f

    /** Columns of ink a line needs before its slope means anything: a short line fits anything. */
    private const val MIN_ANGLE_COLUMNS = 12

    /**
     * Share of the row-to-row spread a real slant explains. Lettering drawn along a slope carries
     * its ink down the line at one steady rate, so the fit follows almost all of it; a fit that
     * explains less is following something else — a bubble tail beside a short last line, or the
     * edge of a box that clipped a neighbour — and rotating the translation by it tilts a level
     * line.
     */
    private const val MIN_ANGLE_FIT = 0.55

    /** And the slope has to move the line by this much across its own width to be visible at all. */
    private const val MIN_ANGLE_RISE_PX = 2.5
    private const val MAX_LINE_ANGLE_DEGREES = 15f

    /**
     * Outline weight for the translation, from the thickness the mask measured.
     *
     * [styleFactor] is how far the caller has moved the outline from the app's default, so a page
     * nobody tuned gets exactly the measured weight and a reader who asked for heavier outlines
     * still gets them.
     */
    fun strokeFactor(metrics: InkMetrics, estimatedSizePx: Float, styleFactor: Float): Float {
        if (metrics.strokeWidthPx <= 0f || estimatedSizePx <= 0f) return styleFactor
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

    /** Angle of a line's mean ink height across its width, in degrees clockwise. */
    private fun lineAngle(mask: TextMask, box: RectI): Float? {
        val bounds = box.intersection(RectI(mask.left, mask.top, mask.right, mask.bottom)) ?: return null
        if (bounds.width < 24 || bounds.height < 4) return null
        val step = if (bounds.width > 240) 2 else 1
        var count = 0
        var sumX = 0.0
        var sumY = 0.0
        var sumXX = 0.0
        var sumXY = 0.0
        var sumYY = 0.0
        var x = bounds.left
        while (x < bounds.right) {
            var total = 0
            var sum = 0
            var top = -1
            var bottom = -1
            for (y in bounds.top until bounds.bottom) {
                if (!mask.at(x - mask.left, y - mask.top)) continue
                if (top < 0) top = y
                bottom = y
                total++
                sum += y
            }
            // A column filled top to bottom belongs to more than one line; skip it rather than
            // letting two lines average into a slant.
            val singleLine = total >= 1 && bottom - top < bounds.height - 1
            if (singleLine) {
                val dx = (x - bounds.left).toDouble()
                val mean = sum.toDouble() / total
                count++
                sumX += dx
                sumY += mean
                sumXX += dx * dx
                sumXY += dx * mean
                sumYY += mean * mean
            }
            x += step
        }
        if (count < MIN_ANGLE_COLUMNS) return null
        val meanX = sumX / count
        val meanY = sumY / count
        val spread = sumXX - sumX * meanX
        if (spread < 1e-6) return null
        val spreadY = sumYY - sumY * meanY
        val covariance = sumXY - sumX * meanY
        // How much of the way the ink drifts down the line the straight fit actually explains.
        // Without this a tail or a clipped neighbour beside one short line tilts the whole line,
        // which is what a reader sees as text drawn at an angle on a level page.
        if (spreadY > 1e-6 && covariance * covariance / (spread * spreadY) < MIN_ANGLE_FIT) return null
        val slope = covariance / spread
        if (abs(slope) * bounds.width < MIN_ANGLE_RISE_PX) return null
        return Math.toDegrees(atan(slope)).toFloat()
    }
}
