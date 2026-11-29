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
    private const val MIN_LINE_ANGLE_DEGREES = 5.0f
    private const val MIN_ENVELOPE_ANGLE_DEGREES = 3.0f
    private const val MAX_ENVELOPE_DIVERGENCE_DEGREES = 6.5f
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

    /**
     * When an upright-detected region (`rotationDegrees == 0`) has lines that all share a coherent
     * slant rather than forming an arch, promotes that shared angle to the region's block rotation
     * and derives tight upright dimensions from the masked ink along that axis.
     */
    fun promoteUniformRotation(
        mask: TextMask,
        region: TextRegion,
        lineRotations: List<Float>,
    ): Pair<TextRegion, List<Float>> {
        if (region.rotationDegrees != 0f || region.lines.size < 2 || lineRotations.isEmpty()) {
            return region to lineRotations
        }
        val measured = lineRotations.filter { it != 0f }
        if (measured.size < 2 || measured.size * 2 < region.lines.size) return region to lineRotations
        if (measured.max() - measured.min() > 5f) return region to lineRotations
        val mean = (measured.sum() / measured.size.toFloat()).coerceIn(-20f, 20f)
        if (abs(mean) < MIN_LINE_ANGLE_DEGREES) return region to lineRotations

        val (uw, uh) = uprightInkExtent(mask, region, mean) ?: return region to lineRotations
        val residual = lineRotations.map { angle ->
            if (angle == 0f) 0f else (angle - mean).let { d -> if (abs(d) < MIN_LINE_ANGLE_DEGREES) 0f else d }
        }
        val cleanResidual = if (residual.all { it == 0f }) emptyList() else residual
        val promoted = region.copy(
            rotationDegrees = mean,
            uprightWidthPx = uw,
            uprightHeightPx = uh,
        )
        return promoted to cleanResidual
    }

    private fun uprightInkExtent(mask: TextMask, region: TextRegion, angleDegrees: Float): Pair<Int, Int>? {
        val rad = Math.toRadians(angleDegrees.toDouble())
        val cos = kotlin.math.cos(rad)
        val sin = kotlin.math.sin(rad)
        val cx = region.box.centerX.toDouble()
        val cy = region.box.centerY.toDouble()
        var minU = Double.POSITIVE_INFINITY
        var maxU = Double.NEGATIVE_INFINITY
        var minV = Double.POSITIVE_INFINITY
        var maxV = Double.NEGATIVE_INFINITY
        var hits = 0
        for (y in 0 until mask.height) {
            val py = mask.top + y
            if (py < region.box.top || py >= region.box.bottom) continue
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val px = mask.left + x
                if (px < region.box.left || px >= region.box.right) continue
                val dx = px - cx
                val dy = py - cy
                val u = dx * cos + dy * sin
                val v = -dx * sin + dy * cos
                if (u < minU) minU = u
                if (u > maxU) maxU = u
                if (v < minV) minV = v
                if (v > maxV) maxV = v
                hits++
            }
        }
        if (hits < 8) return null
        val uw = ((maxU - minU).toInt() + 8).coerceIn(12, region.box.width + region.box.height)
        val uh = ((maxV - minV).toInt() + 8).coerceIn(12, region.box.width + region.box.height)
        return uw to uh
    }

    /** A line of a turned region has its box in page space; use the block's own line pitch instead. */
    private fun lineAnchor(region: TextRegion, box: RectI): RectI {
        if (region.rotationDegrees == 0f) return box
        val pitch = region.box.height.toFloat() / region.lines.size.coerceAtLeast(1)
        val center = box.centerY
        val half = (pitch / 2f).toInt().coerceAtLeast(2)
        return RectI(box.left, center - half, box.right, center + half)
    }

    /** Angle of a line's baseline & top envelope across its width, in degrees clockwise. */
    private fun lineAngle(mask: TextMask, box: RectI): Float? {
        val bounds = box.intersection(RectI(mask.left, mask.top, mask.right, mask.bottom)) ?: return null
        if (bounds.width < 32 || bounds.height < 4) return null
        val step = if (bounds.width > 240) 2 else 1
        val xs = ArrayList<Double>(bounds.width / step + 1)
        val means = ArrayList<Double>(bounds.width / step + 1)
        val tops = ArrayList<Double>(bounds.width / step + 1)
        val bottoms = ArrayList<Double>(bounds.width / step + 1)
        var x = bounds.left
        while (x < bounds.right) {
            var total = 0
            var sum = 0
            var top = -1
            var bottom = -1
            var gaps = 0
            var gapRun = 0
            var seenInk = false
            for (y in bounds.top until bounds.bottom) {
                if (!mask.at(x - mask.left, y - mask.top)) {
                    if (seenInk) gapRun++
                    continue
                }
                if (seenInk && gapRun >= 3) gaps++
                seenInk = true
                gapRun = 0
                if (top < 0) top = y
                bottom = y
                total++
                sum += y
            }
            // A column spanning top to bottom with a clear blank gap belongs to multiple lines;
            // skip it rather than averaging stacked lines into a false slant.
            val singleLine = total >= 1 && (bottom - top < bounds.height - 1 || gaps == 0)
            if (singleLine) {
                xs += (x - bounds.left).toDouble()
                means += sum.toDouble() / total
                tops += top.toDouble()
                bottoms += bottom.toDouble()
            }
            x += step
        }
        if (xs.size < 12) return null
        val angleMean = fitAngle(xs, means) ?: return null
        if (abs(angleMean) < MIN_LINE_ANGLE_DEGREES) return null

        // Trailing punctuation ("...", ".", ",") drops the top/mean on the right while leaving the
        // baseline horizontal. Genuine rotation tilts both top and bottom envelopes steadily together.
        val angleTop = fitAngle(xs, tops) ?: return null
        val angleBottom = fitAngle(xs, bottoms) ?: return null
        if (angleTop * angleMean <= 0f || angleBottom * angleMean <= 0f) return null
        if (abs(angleTop) < MIN_ENVELOPE_ANGLE_DEGREES || abs(angleBottom) < MIN_ENVELOPE_ANGLE_DEGREES) return null
        if (abs(angleTop - angleBottom) > maxOf(MAX_ENVELOPE_DIVERGENCE_DEGREES, abs(angleMean) * 0.7f)) return null

        val third = means.size / 3
        val m0 = medianOf(means.subList(0, third))
        val m1 = medianOf(means.subList(third, 2 * third))
        val m2 = medianOf(means.subList(2 * third, means.size))
        val d1 = m1 - m0
        val d2 = m2 - m1
        if (d1 * angleMean <= 0.0 || d2 * angleMean <= 0.0) return null
        val minStep = minOf(abs(d1), abs(d2))
        val maxStep = maxOf(abs(d1), abs(d2))
        if (minStep < maxOf(0.8, 0.35 * maxStep)) return null

        return angleMean
    }

    private fun fitAngle(xs: List<Double>, ys: List<Double>): Float? {
        val count = xs.size
        if (count < 2) return null
        var sumX = 0.0
        var sumY = 0.0
        var sumXX = 0.0
        var sumXY = 0.0
        for (i in 0 until count) {
            val x = xs[i]
            val y = ys[i]
            sumX += x
            sumY += y
            sumXX += x * x
            sumXY += x * y
        }
        val denominator = count * sumXX - sumX * sumX
        if (abs(denominator) < 1e-6) return null
        val slope = (count * sumXY - sumX * sumY) / denominator
        return Math.toDegrees(atan(slope)).toFloat()
    }

    private fun medianOf(values: List<Double>): Double {
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }
}
