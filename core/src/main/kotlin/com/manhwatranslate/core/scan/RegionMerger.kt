package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion

/**
 * Cleans up raw detector output: the same bubble found twice in overlapping tiles, or a
 * paragraph cut in half at a tile boundary, must end up as exactly one region.
 */
object RegionMerger {

    data class Options(
        val iouThreshold: Float = 0.30f,
        val containmentThreshold: Float = 0.70f,
        val maxSplitGapPx: Int = 6,
        val minLetterCount: Int = 1,
        val minBoxSizePx: Int = 6,
        val mergeAdjacentSplits: Boolean = true,
    )

    fun refine(raw: List<TextRegion>, options: Options = Options(), image: ArgbImage? = null): List<TextRegion> {
        val cleaned = raw
            .filter { !it.isBlank }
            .filter { it.box.width >= options.minBoxSizePx && it.box.height >= options.minBoxSizePx }
            .filter { it.letterCount >= options.minLetterCount }
        val deduped = mergeOverlaps(cleaned, options)
        val stitched = if (options.mergeAdjacentSplits) mergeSplits(deduped, options, image) else deduped
        return sortReadingOrder(stitched).mapIndexed { index, region -> region.copy(id = index) }
    }

    private fun mergeOverlaps(regions: List<TextRegion>, options: Options): List<TextRegion> {
        val result = ArrayList<TextRegion>()
        for (region in regions) {
            var current = region
            var index = 0
            while (index < result.size) {
                val existing = result[index]
                val iou = existing.box.iou(current.box)
                val contained = existing.box.coverageBy(current.box) >= options.containmentThreshold ||
                    current.box.coverageBy(existing.box) >= options.containmentThreshold
                val sameText = existing.text.isNotBlank() && existing.text == current.text
                if (iou >= options.iouThreshold || contained || (sameText && existing.box.iou(current.box) > 0.15f)) {
                    current = merge(existing, current)
                    result.removeAt(index)
                } else {
                    index++
                }
            }
            result += current
        }
        return result
    }

    private fun mergeSplits(regions: List<TextRegion>, options: Options, image: ArgbImage?): List<TextRegion> {
        val sorted = regions.sortedBy { it.box.top }
        val result = ArrayList<TextRegion>()
        for (region in sorted) {
            val split = result.firstOrNull { existing -> isSplit(existing, region, options, image) }
            if (split != null) {
                result.remove(split)
                result += merge(split, region)
            } else {
                result += region
            }
        }
        return result
    }

    private fun isSplit(a: TextRegion, b: TextRegion, options: Options, image: ArgbImage?): Boolean {
        val gap = a.box.verticalGap(b.box)
        if (gap > options.maxSplitGapPx) return false
        val overlapWidth = a.box.horizontalOverlap(b.box)
        val minWidth = minOf(a.box.width, b.box.width)
        if (minWidth <= 0) return false
        val horizontalOverlapRatio = overlapWidth.toFloat() / minWidth.toFloat()
        if (horizontalOverlapRatio < 0.75f) return false
        val leftAligned = kotlin.math.abs(a.box.left - b.box.left) <= 4
        val centered = kotlin.math.abs(a.box.centerX - b.box.centerX) <= maxOf(3, minWidth / 8)
        if (!leftAligned && !centered) return false
        if (image != null) {
            val lineH = maxOf(10, minOf(a.box.height / a.lines.size.coerceAtLeast(1), b.box.height / b.lines.size.coerceAtLeast(1)))
            if (BubbleBoundary.separated(image, a.box, b.box, lineH)) return false
        }
        return true
    }

    private fun merge(a: TextRegion, b: TextRegion): TextRegion {
        val box = a.box.union(b.box)
        val lines = dedupeLines(a.lines + b.lines)
        val text = if (lines.isNotEmpty()) {
            lines.joinToString(" ") { it.text }.trim()
        } else {
            listOf(a.text, b.text).filter { it.isNotBlank() }.joinToString(" ").trim()
        }
        val confidence = listOfNotNull(a.confidence, b.confidence).average().takeIf { !it.isNaN() }
        val dominant = if (a.letterCount >= b.letterCount) a else b
        val (uprightW, uprightH) = if (dominant.rotationDegrees != 0f) {
            mergeUprightBounds(a, b, dominant.rotationDegrees)
        } else {
            0 to 0
        }
        return TextRegion(
            id = a.id,
            box = box,
            lines = lines,
            text = text,
            script = if (a.script == com.manhwatranslate.core.model.SourceScript.AUTO) b.script else a.script,
            confidence = confidence?.toFloat(),
            rotationDegrees = dominant.rotationDegrees,
            uprightWidthPx = uprightW,
            uprightHeightPx = uprightH,
            originalTextColorArgb = dominant.originalTextColorArgb,
        )
    }

    internal fun mergeUprightBounds(a: TextRegion, b: TextRegion, angleDegrees: Float): Pair<Int, Int> {
        val rad = Math.toRadians(angleDegrees.toDouble())
        val cos = kotlin.math.cos(rad)
        val sin = kotlin.math.sin(rad)
        var minU = Double.POSITIVE_INFINITY
        var maxU = Double.NEGATIVE_INFINITY
        var minV = Double.POSITIVE_INFINITY
        var maxV = Double.NEGATIVE_INFINITY
        for (region in listOf(a, b)) {
            val upright = region.uprightBox()
            val cx = region.box.centerX.toDouble()
            val cy = region.box.centerY.toDouble()
            val hw = upright.width / 2.0
            val hh = upright.height / 2.0
            val uCenter = cx * cos + cy * sin
            val vCenter = -cx * sin + cy * cos
            minU = minOf(minU, uCenter - hw)
            maxU = maxOf(maxU, uCenter + hw)
            minV = minOf(minV, vCenter - hh)
            maxV = maxOf(maxV, vCenter + hh)
        }
        val width = kotlin.math.ceil(maxU - minU).toInt().coerceAtLeast(1)
        val height = kotlin.math.ceil(maxV - minV).toInt().coerceAtLeast(1)
        return width to height
    }

    fun dedupeLines(lines: List<TextLine>): List<TextLine> {
        val kept = ArrayList<TextLine>()
        for (line in lines.sortedBy { it.box.top }) {
            val duplicate = kept.any { existing ->
                existing.box.iou(line.box) > 0.5f || (existing.text == line.text && existing.box.intersects(line.box))
            }
            if (!duplicate && line.text.isNotBlank()) kept += line
        }
        return kept.sortedWith(compareBy({ it.box.top }, { it.box.left }))
    }

    /** Manhwa pages read top to bottom; side-by-side bubbles read left to right. */
    fun sortReadingOrder(regions: List<TextRegion>): List<TextRegion> {
        if (regions.isEmpty()) return regions
        val sorted = regions.sortedWith(
            compareBy<TextRegion> { it.box.top / 24 }.thenBy { it.box.left },
        )
        return sorted
    }

    fun assignIds(regions: List<TextRegion>): List<TextRegion> =
        regions.mapIndexed { index, region -> region.withId(index) }
}
