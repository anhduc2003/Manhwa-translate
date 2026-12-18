package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.LetteringOrientation
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import kotlin.math.max

/**
 * Splits two overlapping manga speech balloons that OCR has returned as one column group.
 *
 * Two balloons can overlap so heavily that the front balloon's white fill hides the back one's
 * outline. The interior is then one connected white area, but the outer silhouette keeps a notch
 * where the two balloons meet. A group of tategaki columns spread across that notch is two
 * utterances, not one: translating it as a single sentence puts two speakers in one bubble.
 *
 * The split is deliberately conservative. It needs a vertical column layout, a clear downward
 * notch in the top outline, and columns on both sides of that notch. A single balloon with a
 * decorative notch but no column gap is left alone.
 */
object BubbleContourSplitter {

    private const val DARK = 100f
    private const val NOTCH_MIN_DEPTH_PX = 6

    fun split(image: ArgbImage, regions: List<TextRegion>): List<TextRegion> {
        var nextId = (regions.maxOfOrNull { it.id } ?: 0) + 1
        val result = ArrayList<TextRegion>(regions.size + 1)
        for (region in regions) {
            val parts = splitOne(image, region)
            if (parts == null) {
                result += region
            } else {
                parts.forEachIndexed { index, part ->
                    result += part.copy(id = if (index == 0) region.id else nextId++)
                }
            }
        }
        return result
    }

    private fun splitOne(image: ArgbImage, region: TextRegion): List<TextRegion>? {
        val vertical = region.orientation == LetteringOrientation.VERTICAL ||
            (region.lines.isNotEmpty() && region.lines.all { it.box.height > it.box.width * 1.4f })
        if (!vertical || region.lines.size < 2) return null

        val box = region.box.clamped(image.width, image.height) ?: return null
        if (box.width < 40 || box.height < 40) return null
        val top = (box.top - max(8, box.height / 12)).coerceAtLeast(0)
        val scanBottom = (box.centerY).coerceAtMost(image.height - 1)
        val width = box.width
        if (scanBottom <= top || width < 20) return null

        val outlineY = IntArray(width) { -1 }
        for (offset in 0 until width) {
            val x = box.left + offset
            var found = -1
            for (y in top..scanBottom) {
                if (Colors.luminance(image.get(x, y)) <= DARK) {
                    found = y
                    break
                }
            }
            outlineY[offset] = found
        }
        val valid = outlineY.filter { it >= 0 }.sorted()
        if (valid.size < width / 2) return null
        val baseline = valid[valid.size / 2]

        var notchX = -1
        var notchY = baseline
        val margin = (width * 0.18f).toInt().coerceAtLeast(3)
        for (x in margin until width - margin) {
            val y = outlineY[x]
            if (y > notchY) {
                notchY = y
                notchX = x
            }
        }
        if (notchX < 0 || notchY - baseline < NOTCH_MIN_DEPTH_PX) return null
        var notchLeft = notchX
        while (notchLeft > 0 && outlineY[notchLeft - 1] >= baseline + NOTCH_MIN_DEPTH_PX) notchLeft--
        var notchRight = notchX
        while (notchRight < width - 1 && outlineY[notchRight + 1] >= baseline + NOTCH_MIN_DEPTH_PX) notchRight++
        if (notchRight - notchLeft + 1 < max(4, width / 12)) return null

        // The notch has to sit in a real gap between columns, not over a letter or a bubble wall.
        // Tiny ruby runs between columns are not columns; ignore them when measuring that gap.
        val mainLines = region.lines.filter {
            it.box.height >= box.height * 0.25f && it.box.height > it.box.width * 1.4f
        }
        if (mainLines.size < 2) return null
        val ordered = mainLines.sortedBy { it.box.centerX }
        val gapPair = ordered.zipWithNext().firstOrNull { (left, right) ->
            left.box.centerX < box.left + notchX && right.box.centerX >= box.left + notchX
        } ?: return null
        val gap = gapPair.second.box.left - gapPair.first.box.right
        val medianWidth = ordered.map { it.box.width }.sorted()[ordered.size / 2]
        if (gap < max(4, (medianWidth * 0.25f).toInt())) return null

        val splitX = (gapPair.first.box.right + gapPair.second.box.left) / 2
        val leftLines = region.lines.filter { it.box.centerX < splitX }
        val rightLines = region.lines.filter { it.box.centerX >= splitX }
        if (leftLines.isEmpty() || rightLines.isEmpty()) return null
        return listOf(
            partOf(region, leftLines),
            partOf(region, rightLines),
        )
    }

    private fun partOf(region: TextRegion, lines: List<TextLine>): TextRegion {
        val box = lines.map { it.box }.reduce { left, right -> left.union(right) }
        val ruby = region.ruby.filter { span -> lines.any { it.box.intersects(span.box) } }
        return region.copy(
            box = box,
            lines = lines,
            text = lines.joinToString("") { it.text }.trim(),
            ruby = ruby,
            plate = null,
            orientation = LetteringOrientation.VERTICAL,
        )
    }
}
