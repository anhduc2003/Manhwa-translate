package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Horizontal extent a single line of text may use, on one row of the page. */
data class TextSpan(val left: Float, val right: Float) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) / 2f
}

/**
 * The space a translation may actually use.
 *
 * A speech bubble is not a rectangle: its walls are round, they can be broken by the artwork or
 * partly wiped by the eraser, and the tail is not a place for words. So the container keeps a
 * per-row span instead of one box, which lets a long translation wrap into the widest row and
 * keeps every line off the outline at the height it is drawn.
 *
 * [spans] are absolute page coordinates and already include the clearance kept from the outline;
 * [bounds] is the rectangle the spans fit in, which is what a [TextLayout] reports.
 */
class TextContainer internal constructor(
    val bounds: RectI,
    /** Clearance that was kept from the outline, for reporting. */
    val paddingPx: Float,
    /** Measured thickness of the outline this interior was fitted to; 0 when none was found. */
    val outlinePx: Float,
    /** False when the caller fell back to a plain rectangle. */
    val foundOutline: Boolean,
    private val lefts: IntArray,
    private val rights: IntArray,
) {
    init {
        require(lefts.size == rights.size) { "span arrays disagree" }
        require(bounds.height > 0) { "container must cover at least one row" }
    }

    /** Rows of the page the interior covers. */
    val rows: Int get() = lefts.size

    /** Pixels of usable interior. */
    val interiorArea: Long = lefts.indices.sumOf { (rights[it] - lefts[it]).coerceAtLeast(0).toLong() }

    /** How much of [bounds] the interior really covers: 1.0 for a rectangle, lower for a bubble. */
    val interiorShare: Float =
        if (bounds.area <= 0L) 0f else interiorArea.toFloat() / bounds.area.toFloat()

    /** Widest span, the width a single line could use at its best row. */
    val maxWidth: Float = lefts.indices.maxOfOrNull { (rights[it] - lefts[it]).coerceAtLeast(0).toFloat() } ?: 0f

    fun spanAt(y: Float): TextSpan {
        val row = rowIndex(y)
        return TextSpan(lefts[row].toFloat(), rights[row].toFloat())
    }

    /** The span every row between [top] and [bottom] can accept: the tightest one. */
    fun spanBetween(top: Float, bottom: Float): TextSpan {
        if (bottom < top) return spanAt(top)
        val from = rowIndex(top)
        val to = rowIndex(bottom)
        if (from == to) return TextSpan(lefts[from].toFloat(), rights[from].toFloat())
        var left = Float.NEGATIVE_INFINITY
        var right = Float.POSITIVE_INFINITY
        for (row in from..to) {
            if (lefts[row] > left) left = lefts[row].toFloat()
            if (rights[row] < right) right = rights[row].toFloat()
        }
        return if (right <= left) TextSpan(left, left) else TextSpan(left, right)
    }

    /** True when a glyph box of the given extents stays inside the interior. */
    fun contains(left: Float, top: Float, right: Float, bottom: Float): Boolean {
        val span = spanBetween(top, bottom)
        return left >= span.left - 0.5f && right <= span.right + 0.5f && span.width > 0f
    }

    /**
     * The same interior cut down to the rows between [top] and [bottom]: the row spans outside
     * the slice are dropped, so a block laid into the slice keeps the wall clearance at the
     * height it is drawn. Null when the range covers no row of this interior.
     */
    fun rowsBetween(top: Float, bottom: Float): TextContainer? {
        if (bottom < top) return null
        val from = rowIndex(top)
        val to = rowIndex(bottom)
        if (to < from) return null
        return TextContainer.ofSpans(
            bounds = RectI(bounds.left, bounds.top + from, bounds.right, bounds.top + to + 1),
            paddingPx = paddingPx,
            outlinePx = outlinePx,
            foundOutline = foundOutline,
            lefts = lefts.copyOfRange(from, to + 1),
            rights = rights.copyOfRange(from, to + 1),
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TextContainer) return false
        return bounds == other.bounds &&
            paddingPx == other.paddingPx &&
            outlinePx == other.outlinePx &&
            foundOutline == other.foundOutline &&
            lefts.contentEquals(other.lefts) &&
            rights.contentEquals(other.rights)
    }

    override fun hashCode(): Int {
        var result = bounds.hashCode()
        result = 31 * result + paddingPx.hashCode()
        result = 31 * result + outlinePx.hashCode()
        result = 31 * result + foundOutline.hashCode()
        result = 31 * result + lefts.contentHashCode()
        result = 31 * result + rights.contentHashCode()
        return result
    }

    private fun rowIndex(y: Float): Int = floor(y).toInt().coerceIn(bounds.top, bounds.bottom - 1) - bounds.top

    companion object {
        /** A plain rectangle: the fallback whenever no outline can be trusted. */
        fun rectangle(box: RectI, paddingPx: Float = 0f): TextContainer {
            val widest = min(box.width, box.height)
            val pad = paddingPx.coerceIn(0f, max(0f, widest / 2f - 1f))
            val inset = pad.roundToInt()
            val left = box.left + inset
            val right = max(left + 1, box.right - inset)
            val lefts = IntArray(max(1, box.height)) { left }
            val rights = IntArray(max(1, box.height)) { right }
            val bounds = RectI(box.left, box.top, max(box.left + 1, box.right), max(box.top + 1, box.bottom))
            return TextContainer(bounds, pad, 0f, foundOutline = false, lefts = lefts, rights = rights)
        }

        internal fun ofSpans(
            bounds: RectI,
            paddingPx: Float,
            outlinePx: Float,
            foundOutline: Boolean,
            lefts: IntArray,
            rights: IntArray,
        ): TextContainer = TextContainer(bounds, paddingPx, outlinePx, foundOutline, lefts, rights)
    }
}
