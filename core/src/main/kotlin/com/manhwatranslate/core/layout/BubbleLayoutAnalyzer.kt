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
     * Uses visible container edges to give translated text room inside a speech bubble, then keeps
     * the layout away from its outline. A complete, safe interior is inferred only when all four
     * edges can be found; partial edges still clamp [desired] so an OCR box crossing an outline
     * cannot push translated text onto the artwork outside it.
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
        val horizontalReach = maxOf(clampedBase.width * 4, clampedBase.height * 4, 48)
        val verticalReach = maxOf(clampedBase.height * 4, clampedBase.width * 2, 48)
        val leftWall = findWall(
            cleaned,
            clampedBase,
            (cx - horizontalReach).coerceAtLeast(0),
            centerPaper,
            dx = -1,
            dy = 0,
        )
        val rightWall = findWall(
            cleaned,
            clampedBase,
            (cx + horizontalReach).coerceAtMost(cleaned.width - 1),
            centerPaper,
            dx = 1,
            dy = 0,
        )
        val topWall = findWall(
            cleaned,
            clampedBase,
            (cy - verticalReach).coerceAtLeast(0),
            centerPaper,
            dx = 0,
            dy = -1,
        )
        val bottomWall = findWall(
            cleaned,
            clampedBase,
            (cy + verticalReach).coerceAtMost(cleaned.height - 1),
            centerPaper,
            dx = 0,
            dy = 1,
        )
        if (leftWall != null && rightWall != null && topWall != null && bottomWall != null) {
            val safeInterior = inscribedInterior(
                cleaned,
                RectI(leftWall, topWall, rightWall, bottomWall),
                cx,
                cy,
                centerPaper,
            )
            if (safeInterior != null) return safeInterior
        }

        val left = maxOf(desired.left, leftWall ?: desired.left)
        val top = maxOf(desired.top, topWall ?: desired.top)
        val right = minOf(desired.right, rightWall ?: desired.right)
        val bottom = minOf(desired.bottom, bottomWall ?: desired.bottom)
        return if (right > left && bottom > top) RectI(left, top, right, bottom) else desired
    }

    private fun inscribedInterior(
        image: ArgbImage,
        bounds: RectI,
        centerX: Int,
        centerY: Int,
        paper: Int,
    ): RectI? {
        if (bounds.width <= 0 || bounds.height <= 0) return null
        fun rectangleAt(scale: Float): RectI = RectI(
            centerX - ((centerX - bounds.left) * scale).toInt(),
            centerY - ((centerY - bounds.top) * scale).toInt(),
            centerX + ((bounds.right - centerX) * scale).toInt(),
            centerY + ((bounds.bottom - centerY) * scale).toInt(),
        )

        fun staysInside(scale: Float): Boolean {
            val rect = rectangleAt(scale)
            if (rect.width <= 0 || rect.height <= 0) return false
            val quarterX = rect.left + rect.width / 4
            val threeQuarterX = rect.left + rect.width * 3 / 4
            val quarterY = rect.top + rect.height / 4
            val threeQuarterY = rect.top + rect.height * 3 / 4
            val samples = listOf(
                rect.left to rect.top,
                quarterX to rect.top,
                centerX to rect.top,
                threeQuarterX to rect.top,
                rect.right to rect.top,
                rect.left to quarterY,
                rect.left to centerY,
                rect.left to threeQuarterY,
                rect.right to quarterY,
                rect.right to centerY,
                rect.right to threeQuarterY,
                rect.left to rect.bottom,
                quarterX to rect.bottom,
                centerX to rect.bottom,
                threeQuarterX to rect.bottom,
                rect.right to rect.bottom,
            )
            return samples.all { (x, y) ->
                x in 0 until image.width && y in 0 until image.height &&
                    Colors.distance(image.get(x, y), paper) < 48f &&
                    !rayCrossesWall(image, centerX, centerY, x, y, paper)
            }
        }

        if (!staysInside(0.5f)) return null
        var low = 0.5f
        var high = 0.98f
        repeat(8) {
            val middle = (low + high) / 2f
            if (staysInside(middle)) low = middle else high = middle
        }
        return rectangleAt(low * 0.96f)
    }

    private fun rayCrossesWall(
        image: ArgbImage,
        startX: Int,
        startY: Int,
        endX: Int,
        endY: Int,
        paper: Int,
    ): Boolean {
        val dx = endX - startX
        val dy = endY - startY
        val steps = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) * 2
        if (steps == 0) return false
        for (step in 1..steps) {
            val x = startX + dx * step / steps
            val y = startY + dy * step / steps
            if (Colors.distance(image.get(x, y), paper) >= 20f) return true
        }
        return false
    }

    private fun findWall(
        image: ArgbImage,
        base: RectI,
        limit: Int,
        paper: Int,
        dx: Int,
        dy: Int,
    ): Int? {
        val margin = 2
        val wallThreshold = 20f
        val horizontal = dx != 0
        val start = if (horizontal) base.centerX else base.centerY
        val crossStart = if (horizontal) base.top else base.left
        val crossEnd = if (horizontal) base.bottom - 1 else base.right - 1
        val rayOffsets = (0..4).map { index -> crossStart + (crossEnd - crossStart) * index / 4 }.distinct()
        val boundaries = ArrayList<Int>(rayOffsets.size)
        val positions = if (dx < 0 || dy < 0) start downTo limit else start..limit

        for (offset in rayOffsets) {
            for (position in positions) {
                val x = if (horizontal) position else offset
                val y = if (horizontal) offset else position
                if (rayHitsWall(image, x, y, paper, wallThreshold, dx, dy)) {
                    boundaries += when {
                        dx < 0 -> position + margin
                        dx > 0 -> position - margin
                        dy < 0 -> position + margin
                        else -> position - margin
                    }
                    break
                }
            }
        }

        if (boundaries.size < 2) return null
        val boundary = boundaries.sorted()[boundaries.size / 2]
        return boundary.coerceIn(0, if (horizontal) image.width - 1 else image.height - 1)
    }

    private fun rayHitsWall(
        image: ArgbImage,
        x: Int,
        y: Int,
        paper: Int,
        threshold: Float,
        dx: Int,
        dy: Int,
    ): Boolean {
        val nextX = x + dx
        val nextY = y + dy
        if (nextX !in 0 until image.width || nextY !in 0 until image.height) return false
        return Colors.distance(image.get(x, y), paper) >= threshold &&
            Colors.distance(image.get(nextX, nextY), paper) >= threshold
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
