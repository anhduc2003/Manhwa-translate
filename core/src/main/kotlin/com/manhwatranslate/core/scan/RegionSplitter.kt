package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion

/**
 * Cuts a region that actually holds two bubbles stacked on top of each other.
 *
 * OCR engines group nearby lettering into one region, so a close pair of bubbles arrives as a
 * single region carrying both bubbles' lines. The region then gets one long translation drawn
 * across both outlines, which reads as nonsense and spills over the artwork.
 *
 * Two signals separate the pair. Inside one bubble the lines are packed tightly, so the gap
 * between two bubbles stands out as several times the gap between lines; and where the two
 * bubbles touch, the band between their lines crosses the upper bubble's edge. A region is cut
 * at every line break where either signal fires.
 */
object RegionSplitter {

    data class Options(
        /** Darker than this counts as ink, so a bubble edge reads as a stroke. */
        val outlineLuminance: Float = 120f,
        /** Share of the lines' shared width a stroke must cover to count as a bubble edge. */
        val outlineCoverage: Float = 0.5f,
        /** Bubble paper is this light on average; lettering on dark artwork is never split. */
        val paperLuminance: Float = 150f,
        /** A gap wider than this share of the line height starts a new bubble without a stroke. */
        val maxGapRatio: Float = 0.85f,
        /** Gaps narrower than this many pixels never split, whatever the line height. */
        val minGapPx: Int = 10,
        /** Trimmed from both lines so their own glyphs never read as an outline. */
        val bandInset: Int = 2,
    )

    fun split(
        image: ArgbImage,
        regions: List<TextRegion>,
        options: Options = Options(),
    ): List<TextRegion> = regions.flatMap { splitRegion(image, it, options) }

    private fun splitRegion(image: ArgbImage, region: TextRegion, options: Options): List<TextRegion> {
        val lines = region.lines.sortedWith(compareBy({ it.box.top }, { it.box.left }))
        if (lines.size < 2) return listOf(region)
        if (!linesFitRegion(region, lines)) return listOf(region)
        val lineH = medianHeight(lines).coerceAtLeast(1)
        val threshold = maxOf(options.minGapPx, (lineH * options.maxGapRatio).toInt())

        // Cluster lines with Union-Find so interleaved side-by-side notes (outside a curved bubble
        // border) never bridge across an inside dialogue block that happens to share the same Y band.
        val parent = IntArray(lines.size) { it }
        fun find(node: Int): Int {
            var cur = node
            while (parent[cur] != cur) {
                parent[cur] = parent[parent[cur]]
                cur = parent[cur]
            }
            return cur
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        for (i in lines.indices) {
            for (j in i + 1 until lines.size) {
                val upper = lines[i]
                val lower = lines[j]
                val gap = lower.box.top - upper.box.bottom
                if (gap > threshold) break
                val narrower = minOf(upper.box.width, lower.box.width).coerceAtLeast(1)
                val sideBySideSeparated = gap < 0 && upper.box.horizontalOverlap(lower.box) < narrower * 0.25f
                if (sideBySideSeparated) continue
                if (crossesOutline(image, upper, lower, options)) continue
                if (BubbleBoundary.separated(image, upper.box, lower.box, lineH)) continue
                union(i, j)
            }
        }

        val clusters = LinkedHashMap<Int, MutableList<TextLine>>()
        for (i in lines.indices) {
            clusters.getOrPut(find(i)) { ArrayList() } += lines[i]
        }
        val groups = clusters.values.toList()
        if (groups.size == 1) return listOf(region)
        return groups.map { group ->
            val sortedGroup = group.sortedWith(compareBy({ it.box.top }, { it.box.left }))
            val box = sortedGroup.map { it.box }.reduce { left, right -> left.union(right) }
            val uprightHeight = if (region.rotationDegrees != 0f && region.uprightHeightPx > 0) {
                ((region.uprightHeightPx * sortedGroup.size.toFloat()) / lines.size).toInt().coerceAtLeast(12)
            } else {
                region.uprightHeightPx
            }
            region.copy(
                box = box,
                lines = sortedGroup,
                text = sortedGroup.joinToString(" ") { it.text }.trim(),
                uprightHeightPx = uprightHeight,
            )
        }
    }

    /**
     * A region whose lines sit outside its own box has boxes measured against another origin,
     * so its pixel coordinates say nothing about the image and it is left alone.
     */
    private fun linesFitRegion(region: TextRegion, lines: List<TextLine>): Boolean {
        val union = lines.map { it.box }.reduce { left, right -> left.union(right) }
        val slack = 4
        return union.left >= region.box.left - slack &&
            union.top >= region.box.top - slack &&
            union.right <= region.box.right + slack &&
            union.bottom <= region.box.bottom + slack
    }

    /**
     * True when the band between two lines carries a border or divider stroke wide enough to
     * separate stacked bubbles or UI frames (dark outline on light bubbles, or bright glowing
     * border on dark panels).
     */
    private fun crossesOutline(
        image: ArgbImage,
        upper: TextLine,
        lower: TextLine,
        options: Options,
    ): Boolean {
        val left = maxOf(upper.box.left, lower.box.left).coerceIn(0, image.width)
        val right = minOf(upper.box.right, lower.box.right).coerceIn(left, image.width)
        val span = right - left
        if (span < 8) return false
        val top = (upper.box.bottom + options.bandInset).coerceIn(0, image.height)
        val bottom = (lower.box.top - options.bandInset).coerceIn(top, image.height)
        if (bottom - top < 2) return false

        val values = FloatArray((bottom - top) * span)
        var idx = 0
        for (y in top until bottom) {
            for (x in left until right) {
                values[idx++] = Colors.luminance(image.get(x, y))
            }
        }
        if (idx == 0) return false
        val sorted = values.copyOf(idx).apply { sort() }
        val paperLum = sorted[idx / 2]
        val needed = span * options.outlineCoverage

        if (paperLum >= options.paperLuminance) {
            for (y in top until bottom) {
                var dark = 0
                for (x in left until right) {
                    if (Colors.luminance(image.get(x, y)) < options.outlineLuminance) dark++
                }
                if (dark >= needed) return true
            }
        } else {
            // Dark bubble or dark UI window: split when a glowing/contrasting frame line cuts across.
            for (y in top until bottom) {
                var edge = 0
                for (x in left until right) {
                    if (kotlin.math.abs(Colors.luminance(image.get(x, y)) - paperLum) >= 55f) edge++
                }
                if (edge >= needed) return true
            }
        }
        return false
    }

    private fun medianHeight(lines: List<TextLine>): Int {
        val heights = lines.map { it.box.height }.sorted()
        return heights[heights.size / 2].coerceAtLeast(1)
    }
}
