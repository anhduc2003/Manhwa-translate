package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Turns a box measured on a scaled copy of a tile back into page coordinates. The order
 * matters: the box is first divided by the scale it was measured at, then moved by the tile's
 * position on the page. Doing it the other way round shrinks the tile offset as well and puts
 * every region on the wrong part of a long page.
 */
object OcrGeometry {

    /**
     * The size of a turned rectangle before its axis-aligned box inflated it.
     *
     * A W x H block turned by θ has a box of W·cosθ + H·sinθ by W·sinθ + H·cosθ. Using the box
     * itself as the upright size makes a small rotation look like a block half again as tall,
     * and every message on a tilted phone screen is then laid out across its neighbour.
     */
    fun uprightSize(box: RectI, rotationDegrees: Float): Pair<Int, Int> {
        if (box.width <= 0 || box.height <= 0) return 0 to 0
        val angle = abs(rotationDegrees)
        val acute = if (angle > 90f) 180f - angle else angle
        // Near a quarter turn the two sides swap and the inverse degenerates; the box is all the
        // page can say then.
        if (acute >= 40f) return box.width to box.height
        val radians = Math.toRadians(acute.toDouble())
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        // Undo the inflation the turn gave the box, which is W·cos + H·sin wide and
        // W·sin + H·cos tall: the division by cos(2θ) is what returns the drawn size.
        val spread = c * c - s * s
        val width = ((box.width * c - box.height * s) / spread).roundToInt().coerceAtLeast(1)
        val height = ((box.height * c - box.width * s) / spread).roundToInt().coerceAtLeast(1)
        return width to height
    }

    fun toPage(box: RectI, scale: Float, offsetX: Int, offsetY: Int): RectI {
        val safe = if (scale <= 0f) 1f else scale
        return RectI(
            (box.left / safe).toInt() + offsetX,
            (box.top / safe).toInt() + offsetY,
            (box.right / safe).toInt() + offsetX,
            (box.bottom / safe).toInt() + offsetY,
        )
    }
}
