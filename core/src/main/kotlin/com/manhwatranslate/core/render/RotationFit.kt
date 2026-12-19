package com.manhwatranslate.core.render

import com.manhwatranslate.core.layout.TextContainer
import com.manhwatranslate.core.layout.TextLayout
import kotlin.math.cos
import kotlin.math.sin

/**
 * How much a block laid out level has to be pulled back once the compositor turns it.
 *
 * The layout fits the translation into the space it was given while measuring the block as if it
 * were level: each line is fitted into the span of the rows it occupies. A compositor then rotates
 * the whole block around the box's centre to follow a tilted bubble, and the corners of a block
 * that just fit swing into rows the bubble has already narrowed — onto the wall. The block is
 * squeezed until its turned shape stays inside the bubble interior, row by row.
 *
 * The interior is the one the layout measured for this block. A page the layout fitted into a
 * plain rectangle has no interior to respect, and nothing here invents one: lining text up with
 * the bubble is the layout's job, and this only keeps a turned block inside what it was given.
 */
object RotationFit {

    /** A block is never squeezed past this, however extreme the tilt; it would be unreadable. */
    private const val MIN_SCALE = 0.2f

    /** How finely each edge of the block is probed while searching for a scale that fits. */
    private const val EDGE_SAMPLES = 96

    /** Bisection steps used to find the largest scale that still fits. */
    private const val SEARCH_STEPS = 14

    /** Scale to draw [item] at, given the width of its widest line, 1 when it needs no squeeze. */
    fun scale(item: RenderItem, blockWidthPx: Float): Float {
        val degrees = item.rotationDegrees
        if (degrees == 0f || blockWidthPx <= 0f) return 1f
        val height = drawnHeightPx(item.layout)
        if (height <= 0f) return 1f
        // Only a measured bubble narrows the rows a turned block reaches. The layout's own fit
        // already keeps the lines inside a plain box, and squeezing there would shrink captions
        // for a corner that lands on nothing but the panel they sit on.
        val interior = item.layout.container?.takeIf { it.foundOutline } ?: return 1f
        // The interior is measured row by row, so the turned block is tested the same way: the
        // corners of a block are what leave a round bubble, and those corners sit on narrow rows.
        if (fitsInInterior(item, interior, blockWidthPx, height, degrees, 1f)) return 1f
        var fits = MIN_SCALE
        var tooBig = 1f
        repeat(SEARCH_STEPS) {
            val middle = (fits + tooBig) / 2f
            if (fitsInInterior(item, interior, blockWidthPx, height, degrees, middle)) {
                fits = middle
            } else {
                tooBig = middle
            }
        }
        return fits
    }

    /**
     * Height of the lettering itself, not of the line boxes around it: the last line's leading and
     * the first line's ascent are empty, and counting them would squeeze a caption that fits.
     */
    private fun drawnHeightPx(layout: TextLayout): Float {
        if (layout.lines.isEmpty()) return 0f
        val cap = if (layout.capHeightPx > 0f) layout.capHeightPx else layout.blockHeightPx
        return (layout.blockHeightPx - layout.lineHeightPx + cap).coerceAtLeast(1f)
    }

    /** The turned block against the interior's own rows: every probed point has to land inside. */
    private fun fitsInInterior(
        item: RenderItem,
        interior: TextContainer,
        blockWidthPx: Float,
        height: Float,
        degrees: Float,
        scale: Float,
    ): Boolean {
        val radians = Math.toRadians(degrees.toDouble())
        val cosine = cos(radians).toFloat()
        val sine = sin(radians).toFloat()
        val centerX = item.layout.box.centerX.toFloat()
        val centerY = item.layout.box.centerY.toFloat()
        val halfWidth = blockWidthPx * scale / 2f
        val halfHeight = height * scale / 2f
        for (edge in 0 until 4) {
            for (step in 0..EDGE_SAMPLES) {
                val t = 2f * step / EDGE_SAMPLES - 1f
                val u = when (edge) {
                    0, 1 -> t * halfWidth
                    else -> if (edge == 2) halfWidth else -halfWidth
                }
                val v = when (edge) {
                    0 -> -halfHeight
                    1 -> halfHeight
                    else -> t * halfHeight
                }
                val x = centerX + u * cosine - v * sine
                val y = centerY + u * sine + v * cosine
                if (y < interior.bounds.top || y > interior.bounds.bottom) return false
                val span = interior.spanAt(y)
                if (span.width <= 0f || x < span.left || x > span.right) return false
            }
        }
        return true
    }
}
