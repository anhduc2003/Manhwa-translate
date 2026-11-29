package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import kotlin.math.roundToInt

/**
 * Where a crop that was turned a quarter turn before it was read lands back on the page.
 *
 * Lettering that runs down the page — a vertical line of manga dialogue, a shout drawn on its
 * side — is invisible to a reader that expects a level line, so the crop is turned and read
 * again. The boxes that come back are in the turned copy, and putting them back needs the turn
 * undone: a quarter turn is exact, and it swaps the box's own width and height.
 */
object QuarterTurn {

    /** Column of the unturned crop for a point of the turned copy. */
    fun sourceX(px: Float, py: Float, clockwise: Boolean, cropWidth: Int): Float =
        if (clockwise) py else cropWidth - py

    /** Row of the unturned crop for a point of the turned copy. */
    fun sourceY(px: Float, py: Float, clockwise: Boolean, cropHeight: Int): Float =
        if (clockwise) cropHeight - px else px

    /** The box of the unturned crop that holds everything the turned [box] covers. */
    fun toSource(box: RectI, clockwise: Boolean, cropWidth: Int, cropHeight: Int): RectI {
        val xs = floatArrayOf(
            sourceX(box.left.toFloat(), box.top.toFloat(), clockwise, cropWidth),
            sourceX(box.right.toFloat(), box.top.toFloat(), clockwise, cropWidth),
            sourceX(box.left.toFloat(), box.bottom.toFloat(), clockwise, cropWidth),
            sourceX(box.right.toFloat(), box.bottom.toFloat(), clockwise, cropWidth),
        )
        val ys = floatArrayOf(
            sourceY(box.left.toFloat(), box.top.toFloat(), clockwise, cropHeight),
            sourceY(box.right.toFloat(), box.top.toFloat(), clockwise, cropHeight),
            sourceY(box.left.toFloat(), box.bottom.toFloat(), clockwise, cropHeight),
            sourceY(box.right.toFloat(), box.bottom.toFloat(), clockwise, cropHeight),
        )
        val left = xs.min().roundToInt()
        val top = ys.min().roundToInt()
        return RectI(left, top, maxOf(xs.max().roundToInt(), left + 1), maxOf(ys.max().roundToInt(), top + 1))
    }
}
