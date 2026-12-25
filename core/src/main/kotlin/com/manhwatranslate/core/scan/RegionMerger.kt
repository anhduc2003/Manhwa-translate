package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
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

    fun refine(raw: List<TextRegion>, options: Options = Options()): List<TextRegion> {
        val cleaned = raw
            .filter { !it.isBlank }
            .filter { it.box.width >= options.minBoxSizePx && it.box.height >= options.minBoxSizePx }
            .filter { it.letterCount >= options.minLetterCount }
        val deduped = mergeOverlaps(cleaned, options)
        val stitched = if (options.mergeAdjacentSplits) mergeSplits(deduped, options) else deduped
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

    private fun mergeSplits(regions: List<TextRegion>, options: Options): List<TextRegion> {
        val sorted = regions.sortedBy { it.box.top }
        val result = ArrayList<TextRegion>()
        for (region in sorted) {
            val split = result.firstOrNull { existing -> isSplit(existing, region, options) }
            if (split != null) {
                result.remove(split)
                result += merge(split, region)
            } else {
                result += region
            }
        }
        return result
    }

    private fun isSplit(a: TextRegion, b: TextRegion, options: Options): Boolean {
        val gap = a.box.verticalGap(b.box)
        if (gap > options.maxSplitGapPx) return false
        val overlapWidth = a.box.horizontalOverlap(b.box)
        val minWidth = minOf(a.box.width, b.box.width)
        if (minWidth <= 0) return false
        val horizontalOverlapRatio = overlapWidth.toFloat() / minWidth.toFloat()
        if (horizontalOverlapRatio < 0.75f) return false
        val leftAligned = kotlin.math.abs(a.box.left - b.box.left) <= 4
        val centered = kotlin.math.abs(a.box.centerX - b.box.centerX) <= maxOf(3, minWidth / 8)
        return leftAligned || centered
    }

    private fun merge(a: TextRegion, b: TextRegion): TextRegion {
        // A turned pass reports the axis-aligned corner of a slanted line, which is much taller
        // than the line itself. Merging it with the level reading of the same line and taking the
        // union inflates the box over the surrounding card or artwork; the level reading is the
        // page's own line, so keep its box, lines and text unless it caught only a tiny fragment.
        val level = when {
            a.rotationDegrees == 0f && b.rotationDegrees != 0f -> a
            b.rotationDegrees == 0f && a.rotationDegrees != 0f -> b
            else -> null
        }
        if (level != null && level.letterCount > 2) {
            val other = if (level === a) b else a
            return level.copy(
                confidence = listOfNotNull(level.confidence, other.confidence).average().takeIf { !it.isNaN() }?.toFloat(),
            )
        }
        val box = a.box.union(b.box)
        val lines = dedupeLines(a.lines + b.lines)
        val text = if (lines.isNotEmpty()) {
            lines.joinToString(" ") { it.text }.trim()
        } else {
            listOf(a.text, b.text).filter { it.isNotBlank() }.joinToString(" ").trim()
        }
        val confidence = listOfNotNull(a.confidence, b.confidence).average().takeIf { !it.isNaN() }
        val dominant = when {
            a.rotationDegrees == 0f && b.rotationDegrees != 0f -> a
            b.rotationDegrees == 0f && a.rotationDegrees != 0f -> b
            a.letterCount >= b.letterCount -> a
            else -> b
        }
        val rot = if (a.rotationDegrees != 0f && b.rotationDegrees != 0f) dominant.rotationDegrees else 0f
        return TextRegion(
            id = a.id,
            box = box,
            lines = lines,
            text = text,
            script = if (a.script == com.manhwatranslate.core.model.SourceScript.AUTO) b.script else a.script,
            confidence = confidence?.toFloat(),
            rotationDegrees = rot,
            uprightWidthPx = if (rot != 0f) box.width else 0,
            uprightHeightPx = if (rot != 0f) box.height else 0,
            originalTextColorArgb = dominant.originalTextColorArgb,
        )
    }

    fun dedupeLines(lines: List<TextLine>): List<TextLine> {
        val kept = ArrayList<TextLine>()
        for (line in lines.sortedBy { it.box.top }) {
            if (line.text.isBlank()) continue
            val existingIndex = kept.indexOfFirst { existing ->
                existing.box.iou(line.box) > 0.5f ||
                    (existing.text == line.text && existing.box.intersects(line.box)) ||
                    sameRow(existing, line)
            }
            if (existingIndex >= 0) {
                val existing = kept[existingIndex]
                val compatible = OcrTextMerge.compatible(existing.text, line.text)
                val text = if (compatible) {
                    OcrTextMerge.merge(existing.text, line.text)
                } else if (line.text.count(Char::isLetter) > existing.text.count(Char::isLetter)) {
                    line.text
                } else {
                    existing.text
                }
                kept[existingIndex] = existing.copy(
                    box = existing.box.union(line.box),
                    text = text,
                )
            } else {
                kept += line
            }
        }
        return kept.sortedWith(compareBy({ it.box.top }, { it.box.left }))
    }

    private fun sameRow(first: TextLine, second: TextLine): Boolean {
        val overlap = minOf(first.box.bottom, second.box.bottom) - maxOf(first.box.top, second.box.top)
        if (overlap <= 0) return false
        val shorter = minOf(first.box.height, second.box.height).coerceAtLeast(1)
        if (overlap < shorter * 0.45f) return false
        return first.box.horizontalOverlap(second.box) > 0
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
