package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextRegion

enum class TextAlignment {
    LEFT,
    CENTER,
    RIGHT,
}

/**
 * On-device document layout & container analyzer:
 * 1. Infers original paragraph alignment (`LEFT`, `CENTER`, `RIGHT`) from OCR line positions.
 * 2. Probes the cleaned speech bubble / UI frame interior around a region so expanded boxes gain
 *    breathing room inside open bubble paper without crossing dark outlines or UI borders.
 * 3. Orders regions by horizontal panel bands (gutter-separated) before left-to-right sorting.
 */
object BubbleLayoutAnalyzer {

    fun inferAlignment(region: TextRegion): TextAlignment {
        val lines = region.lines
        if (lines.size < 2) return TextAlignment.CENTER
        val minLeft = lines.minOf { it.box.left }
        val maxRight = lines.maxOf { it.box.right }
        val leftSpread = lines.maxOf { kotlin.math.abs(it.box.left - minLeft) }
        val rightSpread = lines.maxOf { kotlin.math.abs(maxRight - it.box.right) }
        val centerAvg = lines.map { it.box.centerX }.average()
        val centerSpread = lines.maxOf { kotlin.math.abs(it.box.centerX - centerAvg) }
        return when {
            leftSpread <= 6 && centerSpread > leftSpread + 6.0 && rightSpread > leftSpread + 8 -> TextAlignment.LEFT
            rightSpread <= 6 && centerSpread > rightSpread + 6.0 && leftSpread > rightSpread + 8 -> TextAlignment.RIGHT
            else -> TextAlignment.CENTER
        }
    }

    /**
     * Clamps [desired] against strong container borders detected on [cleaned], preventing the box
     * from spilling translated text onto speech bubble outlines or UI frame borders. Walls are
     * searched from the centre of [baseBox] outward, so a base box that already runs past the
     * bubble edge (OCR often boxes lettering that sits partly outside the balloon) is shrunk to
     * the paper inside it instead of being kept at its full size.
     */
    fun constrainToContainer(
        cleaned: ArgbImage,
        baseBox: RectI,
        desired: RectI,
        rotationDegrees: Float = 0f,
    ): RectI {
        if (rotationDegrees != 0f) return desired
        val clampedBase = baseBox.clamped(cleaned.width, cleaned.height) ?: return desired
        val cx = clampedBase.centerX.coerceIn(0, cleaned.width - 1)
        val cy = clampedBase.centerY.coerceIn(0, cleaned.height - 1)
        val centerPaper = cleaned.get(cx, cy)
        val throughCenterX = RectI(cx, clampedBase.top, cx + 1, clampedBase.bottom)
        val throughCenterY = RectI(clampedBase.left, cy, clampedBase.right, cy + 1)

        val maxLeft = findWall(cleaned, throughCenterX, desired.left, centerPaper, dx = -1, dy = 0)
        val maxRight = findWall(cleaned, throughCenterX, desired.right, centerPaper, dx = 1, dy = 0)
        val maxTop = findWall(cleaned, throughCenterY, desired.top, centerPaper, dx = 0, dy = -1)
        val maxBottom = findWall(cleaned, throughCenterY, desired.bottom, centerPaper, dx = 0, dy = 1)

        val left = maxOf(desired.left, maxLeft)
        val top = maxOf(desired.top, maxTop)
        val right = minOf(desired.right, maxRight)
        val bottom = minOf(desired.bottom, maxBottom)
        return if (right > left && bottom > top) RectI(left, top, right, bottom) else desired
    }

    private fun findWall(
        image: ArgbImage,
        base: RectI,
        limit: Int,
        paper: Int,
        dx: Int,
        dy: Int,
    ): Int {
        val margin = 2
        val wallThreshold = 48f
        if (dx < 0) {
            val start = base.left
            val end = limit.coerceAtLeast(0)
            for (x in start downTo end) {
                if (columnHitsWall(image, x, base.top, base.bottom, paper, wallThreshold)) {
                    return (x + margin).coerceAtMost(start)
                }
            }
            return end
        }
        if (dx > 0) {
            val start = base.right - 1
            val end = limit.coerceAtMost(image.width)
            for (x in start until end) {
                if (columnHitsWall(image, x, base.top, base.bottom, paper, wallThreshold)) {
                    return (x - margin).coerceAtLeast(base.right)
                }
            }
            return end
        }
        if (dy < 0) {
            val start = base.top
            val end = limit.coerceAtLeast(0)
            for (y in start downTo end) {
                if (rowHitsWall(image, y, base.left, base.right, paper, wallThreshold)) {
                    return (y + margin).coerceAtMost(start)
                }
            }
            return end
        }
        val start = base.bottom - 1
        val end = limit.coerceAtMost(image.height)
        for (y in start until end) {
            if (rowHitsWall(image, y, base.left, base.right, paper, wallThreshold)) {
                return (y - margin).coerceAtLeast(base.bottom)
            }
        }
        return end
    }

    private fun columnHitsWall(
        image: ArgbImage,
        x: Int,
        top: Int,
        bottom: Int,
        paper: Int,
        threshold: Float,
    ): Boolean {
        val step = maxOf(1, (bottom - top) / 8)
        var samples = 0
        var hits = 0
        var y = top + (bottom - top) / 6
        val yEnd = bottom - (bottom - top) / 6
        while (y < yEnd) {
            samples++
            if (Colors.distance(image.get(x, y), paper) >= threshold) hits++
            y += step
        }
        return samples > 0 && hits * 2 >= samples
    }

    private fun rowHitsWall(
        image: ArgbImage,
        y: Int,
        left: Int,
        right: Int,
        paper: Int,
        threshold: Float,
    ): Boolean {
        val step = maxOf(1, (right - left) / 8)
        var samples = 0
        var hits = 0
        var x = left + (right - left) / 6
        val xEnd = right - (right - left) / 6
        while (x < xEnd) {
            samples++
            if (Colors.distance(image.get(x, y), paper) >= threshold) hits++
            x += step
        }
        return samples > 0 && hits * 2 >= samples
    }

    /**
     * Groups regions into horizontal panel bands separated by flat gutters, then orders regions
     * top-to-bottom and left-to-right within each panel.
     */
    fun sortPanelReadingOrder(image: ArgbImage, regions: List<TextRegion>): List<TextRegion> {
        if (regions.size <= 1) return regions
        val sortedByTop = regions.sortedBy { it.box.top }
        val panels = ArrayList<MutableList<TextRegion>>()
        var currentPanel = mutableListOf(sortedByTop.first())
        var panelBottom = sortedByTop.first().box.bottom

        for (index in 1 until sortedByTop.size) {
            val region = sortedByTop[index]
            val gap = region.box.top - panelBottom
            if (gap > 20 && hasHorizontalGutter(image, panelBottom, region.box.top)) {
                panels += currentPanel
                currentPanel = mutableListOf(region)
                panelBottom = region.box.bottom
            } else {
                currentPanel += region
                panelBottom = maxOf(panelBottom, region.box.bottom)
            }
        }
        panels += currentPanel

        val ordered = ArrayList<TextRegion>(regions.size)
        for (panel in panels) {
            val sorted = panel.sortedWith(
                compareBy<TextRegion> { it.box.top / 32 }.thenBy { it.box.left },
            )
            ordered += sorted
        }
        return ordered.mapIndexed { index, region -> region.copy(id = index) }
    }

    private fun hasHorizontalGutter(image: ArgbImage, fromY: Int, toY: Int): Boolean {
        val yStart = (fromY + 2).coerceIn(0, image.height - 1)
        val yEnd = (toY - 2).coerceIn(yStart, image.height)
        if (yEnd <= yStart) return false
        val stepX = maxOf(4, image.width / 40)
        val stepY = maxOf(2, (yEnd - yStart) / 6)
        var y = yStart
        while (y < yEnd) {
            var minLum = 255f
            var maxLum = 0f
            var x = 0
            while (x < image.width) {
                val lum = Colors.luminance(image.get(x, y))
                if (lum < minLum) minLum = lum
                if (lum > maxLum) maxLum = lum
                x += stepX
            }
            if (maxLum - minLum <= 12f) return true
            y += stepY
        }
        return false
    }
}
