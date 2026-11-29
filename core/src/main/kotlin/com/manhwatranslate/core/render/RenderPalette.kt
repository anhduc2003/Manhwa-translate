package com.manhwatranslate.core.render

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.TextLayout

/** Colours one block of translated text is drawn with. */
data class TextPalette(
    val text: Int,
    val stroke: Int,
    val shadow: Int,
    val strokeScale: Float = 1f,
    val backgroundArgb: Int = 0,
)

/**
 * Picks the ink, outline and shadow colours for a translation. Bubbles are usually white, but
 * manhwa also uses black bubbles, dark UI windows and coloured shout text, so the cleaned
 * background under the box decides the contrast while a vivid original ink colour is kept.
 * Shared by every compositor so the Android canvas and the demo harness draw the same colours.
 */
object RenderPalette {

    private const val VIVID_SATURATION = 65
    private const val MIN_INK_CONTRAST = 85f

    fun forBlock(
        page: ArgbImage,
        layout: TextLayout,
        style: RenderStyle,
        originalTextColorArgb: Int,
    ): TextPalette {
        if (!style.autoContrast) {
            return TextPalette(style.textColor, style.strokeColor, style.shadowColor)
        }
        var sum = 0f
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0
        val step = maxOf(1, minOf(page.width, page.height) / 400)
        var y = layout.box.top.coerceAtLeast(0)
        while (y < layout.box.bottom && y < page.height) {
            var x = layout.box.left.coerceAtLeast(0)
            while (x < layout.box.right && x < page.width) {
                val p = page.get(x, y)
                sum += Colors.luminance(p)
                sumR += Colors.red(p)
                sumG += Colors.green(p)
                sumB += Colors.blue(p)
                count++
                x += step
            }
            y += step
        }
        val mean = if (count == 0) 255f else sum / count
        val meanBg = if (count == 0) 0xFFFFFFFF.toInt() else {
            Colors.opaque((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt())
        }
        if (originalTextColorArgb != 0 &&
            Colors.saturation(originalTextColorArgb) > VIVID_SATURATION &&
            Colors.distance(originalTextColorArgb, meanBg) >= MIN_INK_CONTRAST
        ) {
            return TextPalette(originalTextColorArgb, outlineFor(originalTextColorArgb), 0x55000000, backgroundArgb = meanBg)
        }
        return if (mean < 118f) {
            val darkStrokeScale = if (layout.textSizePx < 13f) 0f else 0.55f
            TextPalette(
                0xFFF6F6F6.toInt(),
                0xAA040812.toInt(),
                0x66000000,
                strokeScale = darkStrokeScale,
                backgroundArgb = meanBg,
            )
        } else {
            TextPalette(
                style.textColor,
                if (Colors.isDark(style.textColor)) 0xFFFFFFFF.toInt() else 0xFF080808.toInt(),
                0x55000000,
                backgroundArgb = meanBg,
            )
        }
    }

    /** The block palette, with a line's own vivid ink colour when it stands out from the paper. */
    fun forLine(block: TextPalette, style: RenderStyle, originalTextColorArgb: Int): TextPalette {
        if (!style.autoContrast || originalTextColorArgb == 0 ||
            Colors.saturation(originalTextColorArgb) <= VIVID_SATURATION ||
            Colors.distance(originalTextColorArgb, block.backgroundArgb) < MIN_INK_CONTRAST
        ) {
            return block
        }
        return block.copy(text = originalTextColorArgb, stroke = outlineFor(originalTextColorArgb))
    }

    private fun outlineFor(ink: Int): Int = if (Colors.isDark(ink)) 0xE6FFFFFF.toInt() else 0xCC080808.toInt()
}
