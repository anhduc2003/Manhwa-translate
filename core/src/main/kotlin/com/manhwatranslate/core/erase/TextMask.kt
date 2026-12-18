package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI

/**
 * The background colour a line of lettering actually sits on. A bubble can change tone between
 * lines — a translucent bubble over the page, a caption crossing from page to art — and one fitted
 * surface then paints the bright half's colour across the dark half. These colours let the eraser
 * follow the bubble instead.
 */
data class LineTint(val box: RectI, val argb: Int)

/**
 * Binary mask over a rectangle of the page. Values are 1 where pixels belong to letters
 * (and therefore must be erased) and 0 elsewhere.
 */
class TextMask(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val data: ByteArray,
    val backgroundArgb: Int,
    val backgroundContrast: Float,
    val inkArgb: Int = 0,
    val surface: BackgroundSurface? = null,
    val metrics: InkMetrics = InkMetrics.Empty,
    val secondaryInkArgb: Int = 0,
    val surfaceError: Float = 0f,
    val roiMask: ByteArray? = null,
    /** Every ink colour measured in the region, primary first: black, white and a caption colour. */
    val inkColours: List<Int> = emptyList(),
    /**
     * Page paper the mask still covers inside a page plate.
     *
     * Non-zero means the mask is asking the fill to paint page with the region's paper — the caption
     * that went dark over its own page. It is reported rather than fixed: the builder already takes
     * that page out, and what is left here is what its plate test declined to touch, so a page that
     * reports anything above a few pixels is one to look at.
     */
    val pagePixelsInMask: Int = 0,
    /**
     * The container the lettering sits in, when the region has one: the outline that must never be
     * painted over and the area it encloses. Share [left]/[top] with this mask.
     */
    val frame: GlyphSegmenter.Frame? = null,
    /**
     * Pixels just outside the mask that belong to the page rather than to the lettering — the
     * bubble wall the mask grew onto, most of all. As a pixel map over this mask's rectangle,
     * they are never painted and never counted as lettering the fill failed to remove.
     */
    val preserved: ByteArray? = null,
    /** Per-line background colours, in page coordinates, when the region has more than one. */
    val lineTints: List<LineTint> = emptyList(),
    /** The detected text lines in page coordinates, for a fill that follows each line's ground. */
    val lineBoxes: List<RectI> = emptyList(),
) {
    init {
        require(data.size == width * height) { "Mask size mismatch" }
    }

    val right: Int get() = left + width
    val bottom: Int get() = top + height

    fun at(x: Int, y: Int): Boolean = data[y * width + x].toInt() != 0

    fun markedCount(): Int = data.count { it.toInt() != 0 }

    fun coverage(): Float = if (data.isEmpty()) 0f else markedCount().toFloat() / data.size.toFloat()

    /**
     * The part of this mask inside [rect], in page coordinates, as a mask of its own. The geometry
     * of the region (surface, inks, frame) is shared, the pixels are not.
     */
    fun subRegion(rect: RectI): TextMask {
        val left = maxOf(rect.left, this.left)
        val top = maxOf(rect.top, this.top)
        val right = minOf(rect.right, this.right)
        val bottom = minOf(rect.bottom, this.bottom)
        val width = (right - left).coerceAtLeast(0)
        val height = (bottom - top).coerceAtLeast(0)
        val data = ByteArray(width * height)
        for (y in 0 until height) {
            val source = (top + y - this.top) * this.width + (left - this.left)
            java.lang.System.arraycopy(this.data, source, data, y * width, width)
        }
        val croppedPreserved = preserved?.let { source ->
            ByteArray(width * height).also { crop ->
                for (y in 0 until height) {
                    val from = (top + y - this.top) * this.width + (left - this.left)
                    java.lang.System.arraycopy(source, from, crop, y * width, width)
                }
            }
        }
        return TextMask(
            left = left,
            top = top,
            width = width,
            height = height,
            data = data,
            backgroundArgb = backgroundArgb,
            backgroundContrast = backgroundContrast,
            inkArgb = inkArgb,
            surface = surface,
            metrics = metrics,
            secondaryInkArgb = secondaryInkArgb,
            surfaceError = surfaceError,
            roiMask = roiMask,
            inkColours = inkColours,
            frame = frame,
            preserved = croppedPreserved,
            lineTints = emptyList(),
            lineBoxes = lineBoxes,
        )
    }

    /**
     * The part of this mask inside [rect], with the fitted background surface dropped.
     *
     * A surface is fitted in the mask's own local coordinates; cropping the mask without dropping
     * it would make the fill read the wrong part of the gradient. The flat paper colour is measured
     * on the same crop, so it remains usable and is the safe choice for a bubble-bounded fill.
     */
    fun clippedTo(rect: RectI): TextMask {
        if (rect.left <= left && rect.top <= top && rect.right >= right && rect.bottom >= bottom) {
            return this
        }
        val clipped = subRegion(rect)
        return TextMask(
            left = clipped.left,
            top = clipped.top,
            width = clipped.width,
            height = clipped.height,
            data = clipped.data,
            backgroundArgb = clipped.backgroundArgb,
            backgroundContrast = clipped.backgroundContrast,
            inkArgb = clipped.inkArgb,
            surface = null,
            metrics = clipped.metrics,
            secondaryInkArgb = clipped.secondaryInkArgb,
            surfaceError = clipped.surfaceError,
            // The ROI is sized to the original crop; keeping it after a second crop would index
            // a smaller buffer with the old coordinates. Null means "measure the whole mask".
            roiMask = null,
            inkColours = clipped.inkColours,
            pagePixelsInMask = clipped.pagePixelsInMask,
            frame = clipped.frame,
            preserved = clipped.preserved,
            lineTints = clipped.lineTints,
            lineBoxes = clipped.lineBoxes,
        )
    }

    /** The same mask seen from another origin, sharing its pixel buffer. */
    fun translated(dx: Int, dy: Int): TextMask = TextMask(
        left = left + dx,
        top = top + dy,
        width = width,
        height = height,
        data = data,
        backgroundArgb = backgroundArgb,
        backgroundContrast = backgroundContrast,
        inkArgb = inkArgb,
        surface = surface,
        metrics = metrics,
        secondaryInkArgb = secondaryInkArgb,
        surfaceError = surfaceError,
        roiMask = roiMask,
        inkColours = inkColours,
        frame = frame,
        preserved = preserved,
        lineTints = lineTints.map { it.copy(box = it.box.translated(dx, dy)) },
        lineBoxes = lineBoxes.map { it.translated(dx, dy) },
    )
}
