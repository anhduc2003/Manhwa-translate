package com.manhwatranslate.core.layout

import com.manhwatranslate.core.erase.InkMetrics
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextRegion
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.sqrt

/** What the artwork says about how its lettering was drawn. */
data class SourceLetteringStyle(
    /** Outline thickness as a share of the drawn text size. */
    val strokeWidthFactor: Float,
    val hasShadow: Boolean,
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

    /** A second ink under this share of the letter pixels is JPEG noise, not a shadow. */
    private const val MIN_SECONDARY_SHARE = 0.08f

    /** A shadow sits down and to the right of the glyph it belongs to. */
    private const val MIN_SHADOW_OFFSET_PX = 1.2f

    /** Below this the angle is measurement noise on level lettering, not a slant. */
    private const val MIN_LINE_ANGLE_DEGREES = 1.5f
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
     * True when the original lettering carried a drop shadow: a second ink covering a real share
     * of the letters whose centre of mass sits down and to the right of the first one. An outline
     * drawn evenly around the glyphs has no offset and is not a shadow.
     */
    fun hasDropShadow(page: ArgbImage, mask: TextMask): Boolean {
        val secondary = mask.secondaryInkArgb
        if (secondary == 0 || mask.inkArgb == 0) return false
        var primaryCount = 0
        var secondaryCount = 0
        var primaryX = 0.0
        var primaryY = 0.0
        var secondaryX = 0.0
        var secondaryY = 0.0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val pixel = page.get(mask.left + x, mask.top + y)
                if (Colors.distance(pixel, secondary) < Colors.distance(pixel, mask.inkArgb)) {
                    secondaryCount++
                    secondaryX += x
                    secondaryY += y
                } else {
                    primaryCount++
                    primaryX += x
                    primaryY += y
                }
            }
        }
        val total = primaryCount + secondaryCount
        if (primaryCount == 0 || secondaryCount < total * MIN_SECONDARY_SHARE) return false
        val dx = (secondaryX / secondaryCount - primaryX / primaryCount)
        val dy = (secondaryY / secondaryCount - primaryY / primaryCount)
        return dx > MIN_SHADOW_OFFSET_PX * 0.5f &&
            dy > MIN_SHADOW_OFFSET_PX * 0.5f &&
            sqrt(dx * dx + dy * dy) > MIN_SHADOW_OFFSET_PX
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
            }
            x += step
        }
        if (count < 8) return null
        val denominator = count * sumXX - sumX * sumX
        if (abs(denominator) < 1e-6) return null
        val slope = (count * sumXY - sumX * sumY) / denominator
        return Math.toDegrees(atan(slope)).toFloat()
    }
}
