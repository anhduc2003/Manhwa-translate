package com.manhwatranslate.core.render

import com.manhwatranslate.core.model.PlateShape

/** The drop shadow a block is drawn with, in the block's own pixels. */
data class ShadowPlan(
    val argb: Int,
    val dx: Float,
    val dy: Float,
    /** Blur radius; zero is a hard copy of the letters, one pixel down. */
    val radiusPx: Float,
)

/** The backdrop plate drawn behind a block, in page pixels. [cornerRadiusPx] is a radius. */
data class PlatePlan(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val shape: PlateShape,
    val cornerRadiusPx: Float,
)

/**
 * The geometry a compositor draws a block with, worked out once.
 *
 * Every value here used to be computed separately in the Android canvas and in the Java2D harness,
 * and the two had drifted: the harness drew no plate corner rounding, no fit squeeze, a hard shadow
 * where the phone drew a blurred one, and fixed pixel offsets where the phone scaled with the text.
 * A preview that does not match the phone cannot settle a question about the phone, so the numbers
 * live here and both platforms only execute them.
 */
object TextDrawPlanner {

    /** Default shadow offset from the letters, as a share of the text size. */
    private const val DEFAULT_SHADOW_DX_SHARE = 0.03f
    private const val DEFAULT_SHADOW_DY_SHARE = 0.05f

    /** Default blur radius as a share of the text size, and the widest any shadow may get. */
    private const val DEFAULT_SHADOW_RADIUS_SHARE = 0.06f
    private const val MAX_SHADOW_RADIUS_SHARE = 0.6f

    /** Room the plate keeps around the block when the caller measured none. */
    private const val PLATE_PADDING_FLOOR_PX = 4f
    private const val PLATE_PADDING_SHARE = 0.4f

    /** Corner radius of a rounded plate, as a share of the block's shorter side. */
    private const val PLATE_CORNER_SHARE = 0.22f

    /** Alpha the whole block is drawn with, 0..255. A block at zero draws nothing at all. */
    fun layerAlpha(style: RenderStyle): Int = (style.opacity.coerceIn(0f, 1f) * 255).toInt()

    /**
     * Scale the block is squeezed by so it cannot leave its box. A block the layout already fits is
     * drawn at its own size; one that overflows at every readable size is pulled back rather than
     * spilled onto the artwork beside the bubble.
     */
    fun fitScale(item: RenderItem, maxLineWidthPx: Float): Float =
        item.layout.scaleToFit(maxLineWidthPx)

    /**
     * Full width of the ring drawn around one line, or zero for none. A line the palette lettered
     * without a ring is never stroked, however heavy the style's own outline is.
     */
    fun ringWidthPx(item: RenderItem, palette: TextPalette): Float {
        if (palette.stroke == 0 || palette.strokeScale <= 0f) return 0f
        val factor = if (item.explicitStrokeWidth || item.strokeWidthFactor > 0f) {
            item.strokeWidthFactor
        } else {
            item.style.strokeWidthFactor
        }
        return item.layout.textSizePx * factor * palette.strokeScale * 2f
    }

    /**
     * The shadow under the block, or null when it draws none.
     *
     * [TextPalette.shadow] is the palette's answer, and it is the only answer: a shadow the palette
     * dropped — the reader's switch is off, or the colour would only have thickened the ink — is not
     * brought back here because the source happened to carry one.
     */
    fun shadow(item: RenderItem, palette: TextPalette): ShadowPlan? {
        val colour = palette.shadow
        if (colour == 0) return null
        val size = item.layout.textSizePx
        val measured = palette.shadowStyle
        val dx = item.shadowOffsetX ?: measured?.offsetX ?: (size * DEFAULT_SHADOW_DX_SHARE)
        val dy = item.shadowOffsetY ?: measured?.offsetY ?: (size * DEFAULT_SHADOW_DY_SHARE)
        val radius = (item.shadowSpreadPx ?: measured?.spreadPx ?: (size * DEFAULT_SHADOW_RADIUS_SHARE))
            .coerceIn(0f, size * MAX_SHADOW_RADIUS_SHARE)
        return ShadowPlan(argb = colour, dx = dx, dy = dy, radiusPx = radius)
    }

    /** The plate behind the block, or null when the block has none. */
    fun plate(item: RenderItem): PlatePlan? {
        if (item.plateColorArgb == 0) return null
        val box = item.layout.box
        val pad = if (item.platePaddingPx > 0f) {
            item.platePaddingPx
        } else {
            maxOf(PLATE_PADDING_FLOOR_PX, item.layout.padding) * PLATE_PADDING_SHARE
        }
        val corner = if (item.plateShape == PlateShape.ROUNDED) {
            minOf(box.width, box.height) * PLATE_CORNER_SHARE
        } else {
            0f
        }
        return PlatePlan(
            left = box.left - pad,
            top = box.top - pad,
            right = box.right + pad,
            bottom = box.bottom + pad,
            shape = item.plateShape,
            cornerRadiusPx = corner,
        )
    }
}
