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

    /** How much darker the gap must be than the two blocks' own rows to be a drawn border. */
    private const val CONTRAST = 0.3f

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
        fun blockDark(box: RectI): Float {
            val shares = ArrayList<Float>(box.height)
            for (y in box.top until box.bottom) shares += darkShare(y)
            if (shares.isEmpty()) return 0f
            shares.sort()
            return shares[shares.size / 2]
        }
        var darkest = 0f
        for (y in top..bottom) darkest = maxOf(darkest, darkShare(y))
        if (darkest < WALL_SHARE) return false
        // A border is darker than the paper the two lines sit on. On a white bubble the gap is
        // dark while most rows of the blocks are white; on white lettering over a dark panel the
        // gap is as dark as most rows of the blocks, and that is one caption across artwork. The
        // median row is used rather than the middle one, which for a single line of lettering is
        // the glyph row itself.
        val interior = maxOf(blockDark(upper), blockDark(lower))
        return darkest - interior >= CONTRAST
    }
}
