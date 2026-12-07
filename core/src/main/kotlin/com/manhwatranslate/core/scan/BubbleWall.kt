package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors

/**
 * A drawn border between two blocks of lettering: a dark row across the gap that has lighter
 * paper on at least one side.
 *
 * The flanking row is what separates a bubble border from a dark caption panel. White lettering
 * on a black box is dark on every row of the gap, including above and below it, and that is the
 * panel's own background — a sentence running across it is one block, not two bubbles.
 */
internal object BubbleWall {

    private const val WALL_DARK = 95.0
    private const val WALL_SHARE = 0.8f

    fun exists(image: ArgbImage, upper: RectI, lower: RectI): Boolean {
        val top = (upper.bottom + 1).coerceAtLeast(0)
        val bottom = (lower.top - 1).coerceAtMost(image.height - 1)
        if (bottom < top) return false
        val left = maxOf(upper.left, lower.left).coerceAtLeast(0)
        val right = minOf(upper.right, lower.right).coerceAtMost(image.width)
        if (right <= left) return false
        val width = right - left
        fun darkShare(y: Int): Float {
            if (y < 0 || y >= image.height) return 0f
            var dark = 0
            var x = left
            while (x < right) {
                if (Colors.luminance(image.get(x, y)) < WALL_DARK) dark++
                x++
            }
            return dark.toFloat() / width
        }
        // A border only separates blocks that sit on light paper: on a white bubble the gap is
        // dark and the blocks are white, while white lettering over a dark panel has a gap that is
        // exactly the colour of the panel behind the glyphs. The paper is the dominant colour of
        // both boxes, which a tight box around lettering still answers correctly.
        fun paperIsLight(): Boolean {
            val buckets = HashMap<Int, Int>()
            var best = 0
            var bestCount = 0
            for (box in listOf(upper, lower)) {
                val stepX = maxOf(1, box.width / 40)
                val stepY = maxOf(1, box.height / 8)
                var y = box.top
                while (y < box.bottom) {
                    var x = box.left
                    while (x < box.right) {
                        if (x >= 0 && y >= 0 && x < image.width && y < image.height) {
                            val pixel = image.get(x, y)
                            val key = ((Colors.red(pixel) shr 5) shl 6) or
                                ((Colors.green(pixel) shr 5) shl 3) or
                                (Colors.blue(pixel) shr 5)
                            val count = (buckets[key] ?: 0) + 1
                            buckets[key] = count
                            if (count > bestCount) {
                                bestCount = count
                                best = key
                            }
                        }
                        x += stepX
                    }
                    y += stepY
                }
            }
            if (bestCount == 0) return false
            val red = ((best shr 6) and 0x7) * 32 + 16
            val green = ((best shr 3) and 0x7) * 32 + 16
            val blue = (best and 0x7) * 32 + 16
            return Colors.luminance(Colors.opaque(red, green, blue)) >= WALL_DARK
        }
        var darkest = 0f
        for (y in top..bottom) darkest = maxOf(darkest, darkShare(y))
        if (darkest < WALL_SHARE) return false
        // A border is darker than the paper the two lines sit on. On a white bubble the gap is
        // dark while most rows of the blocks are white; on white lettering over a dark panel the
        // gap is as dark as most rows of the blocks, and that is one caption across artwork. The
        // median row is used rather than the middle one, which for a single line of lettering is
        // the glyph row itself.
        return darkest >= WALL_SHARE && paperIsLight()
    }
}
