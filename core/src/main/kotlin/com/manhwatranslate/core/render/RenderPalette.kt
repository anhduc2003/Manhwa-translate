package com.manhwatranslate.core.render

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.InkGradient
import com.manhwatranslate.core.layout.LetteringStyle
import com.manhwatranslate.core.layout.LetteringStyler
import com.manhwatranslate.core.layout.TextLayout

/** Colours one block of translated text is drawn with. */
data class TextPalette(
    val text: Int,
    val stroke: Int,
    val shadow: Int,
    val strokeScale: Float = 1f,
    val backgroundArgb: Int = 0,
    /** Gradient the block is filled with, measured from the source; null for a flat fill. */
    val gradient: InkGradient? = null,
    /** True when a measured style was dropped because it would not have been readable here. */
    val fellBackToAutoContrast: Boolean = false,
    /** Ink the source lettering actually used, whether or not it was kept. */
    val measuredInk: Int = 0,
    /** Outline the source lettering actually used, whether or not it was kept. */
    val measuredOutline: Int = 0,
)

/**
 * Picks the ink, outline and shadow colours for a translation. Bubbles are usually white, but
 * manhwa also uses black bubbles, dark UI windows and coloured shout text, so the cleaned
 * background under the box decides the contrast while the source's own colours are kept.
 * Shared by every compositor so the Android canvas and the demo harness draw the same colours.
 */
object RenderPalette {

    private const val MIN_INK_CONTRAST = 85f

    /** An outline this close to the paper is invisible; it is replaced by a contrasting one. */
    private const val MIN_OUTLINE_CONTRAST = 44f

    private const val DEFAULT_SHADOW = 0x55000000

    private const val VIVID_SATURATION = 65

    fun forBlock(
        page: ArgbImage,
        layout: TextLayout,
        style: RenderStyle,
        originalTextColorArgb: Int,
        lettering: LetteringStyle? = null,
    ): TextPalette {
        val background = meanBackground(page, layout)
        if (!style.autoContrast) {
            return TextPalette(
                style.textColor,
                style.strokeColor,
                style.shadowColor,
                backgroundArgb = background.argb,
                measuredInk = lettering?.ink ?: 0,
                measuredOutline = lettering?.outline ?: 0,
            )
        }

        val measured = lettering?.takeIf { it.ink != 0 || it.gradient != null }
        if (measured != null && LetteringStyler.isLegible(measured, background.argb, MIN_INK_CONTRAST)) {
            val ink = measured.gradient?.meanArgb ?: measured.ink
            val outline = measured.outline.takeIf {
                it != 0 && Colors.distance(it, background.argb) >= MIN_OUTLINE_CONTRAST
            } ?: outlineFor(ink)
            return TextPalette(
                text = ink,
                stroke = outline,
                shadow = measured.shadow?.argb ?: DEFAULT_SHADOW,
                strokeScale = 1f,
                backgroundArgb = background.argb,
                gradient = measured.gradient,
                measuredInk = measured.ink,
                measuredOutline = measured.outline,
            )
        }

        val fellBack = measured != null
        val vivid = originalTextColorArgb.takeIf {
            it != 0 && Colors.saturation(it) > VIVID_SATURATION &&
                Colors.distance(it, background.argb) >= MIN_INK_CONTRAST
        }
        if (vivid != null) {
            return TextPalette(
                text = vivid,
                stroke = outlineFor(vivid),
                shadow = DEFAULT_SHADOW,
                backgroundArgb = background.argb,
                fellBackToAutoContrast = fellBack,
                measuredInk = measured?.ink ?: 0,
                measuredOutline = measured?.outline ?: 0,
            )
        }
        return if (background.luminance < 118f) {
            val darkStrokeScale = if (layout.textSizePx < 13f) 0f else 0.55f
            TextPalette(
                0xFFF6F6F6.toInt(),
                0xAA040812.toInt(),
                0x66000000,
                strokeScale = darkStrokeScale,
                backgroundArgb = background.argb,
                fellBackToAutoContrast = fellBack,
                measuredInk = measured?.ink ?: 0,
                measuredOutline = measured?.outline ?: 0,
            )
        } else {
            TextPalette(
                style.textColor,
                if (Colors.isDark(style.textColor)) 0xFFFFFFFF.toInt() else 0xFF080808.toInt(),
                DEFAULT_SHADOW,
                backgroundArgb = background.argb,
                fellBackToAutoContrast = fellBack,
                measuredInk = measured?.ink ?: 0,
                measuredOutline = measured?.outline ?: 0,
            )
        }
    }

    /** The block palette, with a line's own vivid ink colour when it stands out from the paper. */
    fun forLine(block: TextPalette, style: RenderStyle, originalTextColorArgb: Int): TextPalette {
        if (block.gradient != null) return block
        if (!style.autoContrast || originalTextColorArgb == 0 ||
            Colors.saturation(originalTextColorArgb) <= VIVID_SATURATION ||
            Colors.distance(originalTextColorArgb, block.backgroundArgb) < MIN_INK_CONTRAST
        ) {
            return block
        }
        return block.copy(text = originalTextColorArgb, stroke = outlineFor(originalTextColorArgb))
    }

    private class Background(val argb: Int, val luminance: Float)

    private fun meanBackground(page: ArgbImage, layout: TextLayout): Background {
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
        if (count == 0) return Background(0xFFFFFFFF.toInt(), 255f)
        return Background(
            Colors.opaque((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt()),
            sum / count,
        )
    }

    private fun outlineFor(ink: Int): Int = if (Colors.isDark(ink)) 0xE6FFFFFF.toInt() else 0xCC080808.toInt()
}
