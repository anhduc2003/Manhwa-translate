package com.manhwatranslate.core.render

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.InkGradient
import com.manhwatranslate.core.layout.LetteringStyle
import com.manhwatranslate.core.layout.LetteringStyler
import com.manhwatranslate.core.layout.ShadowStyle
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
    /**
     * True when the source's own colour was not a colour the artist chose — navy dialogue, a
     * neutral gradient — so the block was lettered in the standard ink instead.
     */
    val usedStandardInk: Boolean = false,
    /** Ink the source lettering actually used, whether or not it was kept. */
    val measuredInk: Int = 0,
    /** Outline the source lettering actually used, whether or not it was kept. */
    val measuredOutline: Int = 0,
    /**
     * The shadow to draw, when the source had one that the block is keeping. Null means no
     * measured shadow: either the source had none or its style was not kept here.
     */
    val shadowStyle: ShadowStyle? = null,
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

    /**
     * Least Lab chroma an ink needs before its colour is the artist's choice rather than a dark
     * blue or a grey that happens to be blue-ish. Crimson sits at 66, gold at 63, a mid green and
     * a purple at 45, and navy at 43 — which is why the hue band below has to do the last part.
     */
    private const val MIN_INK_CHROMA = 35f

    /**
     * Past this chroma the colour is unmistakable whatever its hue — a royal blue at 68 is a choice
     * to letter in blue, while navy at 43 is the page's own ink. The veto only has to cover the
     * moderate range, which is where grey-blue and navy sit.
     */
    private const val SURE_INK_CHROMA = 55f

    /**
     * Lab hues, in degrees, that read as the source's blue rather than as a chosen colour: navy,
     * indigo and steel blue land at 265–295, while a purple the artist meant sits past 305 and a
     * green at 150. Blue dialogue drawn in blue reads as lettering nobody removed.
     *
     * This band only applies to moderate chroma. It is a soft edge on purpose: a colour near it is
     * a colour nobody can name, and the person's complaint puts those on the standard ink.
     */
    private const val BLUE_HUE_FROM = 245f
    private const val BLUE_HUE_TO = 302f

    fun forBlock(
        page: ArgbImage,
        layout: TextLayout,
        style: RenderStyle,
        originalTextColorArgb: Int,
        lettering: LetteringStyle? = null,
        sourceTextSizePx: Float = 0f,
    ): TextPalette = forBox(
        page = page,
        box = layout.box,
        textSizePx = layout.textSizePx,
        style = style,
        originalTextColorArgb = originalTextColorArgb,
        lettering = lettering,
        sourceTextSizePx = sourceTextSizePx,
    )

    /**
     * The same question asked of a bare box, for a caller that has the placement but not a finished
     * layout: the colorize stage asks it before and after recolouring, to prove a recoloured bubble
     * did not move the ink the lettering stage will draw.
     *
     * [lettering] is the style measured from the source, which colorization never touches; a caller
     * comparing two pages passes the same value to both, or null to compare the auto-contrast answer
     * the policy would give on the page's own background. [sourceTextSizePx] is how tall the source
     * lettering was, so a shadow measured in those pixels is scaled to [textSizePx].
     */
    fun forBox(
        page: ArgbImage,
        box: com.manhwatranslate.core.geometry.RectI,
        textSizePx: Float,
        style: RenderStyle,
        originalTextColorArgb: Int,
        lettering: LetteringStyle? = null,
        sourceTextSizePx: Float = 0f,
    ): TextPalette {
        val background = meanBackground(page, box)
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
        // A measurement is kept when the colour it found is a colour the artist chose. Navy
        // dialogue is the source's ink, not a choice to reproduce: it has to come out black, or a
        // reader thinks the original lettering is still there.
        val stylised = measured != null && isStylisedInk(measured)
        if (measured != null && stylised && LetteringStyler.isLegible(measured, background.argb, MIN_INK_CONTRAST)) {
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
                shadowStyle = measured.shadow?.scaledTo(sourceTextSizePx, textSizePx),
            )
        }

        // Reaching here with a stylised measurement means it was not legible enough to keep, so what
        // is left is either a colour the artist did not choose or one this paper cannot carry.
        val fellBack = measured != null && stylised
        val policy = measured != null && !stylised
        // Keep light / white original lettering on mid-tone or coloured panels instead of turning
        // it dark when there is clear contrast against the background or a dark outline around it.
        val lightSourceInk = measured?.ink?.takeIf { it != 0 } ?: originalTextColorArgb
        if (background.luminance in 118f..210f &&
            lightSourceInk != 0 &&
            Colors.luminance(lightSourceInk) >= 205f
        ) {
            val contrast = Colors.distance(lightSourceInk, background.argb)
            val outlineContrast = measured?.outline?.takeIf { it != 0 }
                ?.let { Colors.distance(it, background.argb) } ?: 0f
            if (contrast >= MIN_INK_CONTRAST ||
                (measured?.outline != 0 && outlineContrast >= MIN_INK_CONTRAST && contrast >= 30f)
            ) {
                val outline = measured?.outline?.takeIf {
                    it != 0 && Colors.distance(it, background.argb) >= MIN_OUTLINE_CONTRAST
                } ?: outlineFor(lightSourceInk)
                return TextPalette(
                    text = lightSourceInk,
                    stroke = outline,
                    shadow = measured?.shadow?.argb ?: DEFAULT_SHADOW,
                    strokeScale = 1f,
                    backgroundArgb = background.argb,
                    measuredInk = measured?.ink ?: 0,
                    measuredOutline = measured?.outline ?: 0,
                    shadowStyle = measured?.shadow?.scaledTo(sourceTextSizePx, textSizePx),
                )
            }
        }
        val vivid = originalTextColorArgb.takeIf {
            it != 0 && isStylisedInk(it) && Colors.distance(it, background.argb) >= MIN_INK_CONTRAST
        }
        if (vivid != null) {
            return TextPalette(
                text = vivid,
                stroke = outlineFor(vivid),
                shadow = DEFAULT_SHADOW,
                backgroundArgb = background.argb,
                fellBackToAutoContrast = fellBack,
                usedStandardInk = policy,
                measuredInk = measured?.ink ?: 0,
                measuredOutline = measured?.outline ?: 0,
            )
        }
        return if (background.luminance < 118f) {
            val darkStrokeScale = if (textSizePx < 13f) 0f else 0.55f
            TextPalette(
                0xFFF6F6F6.toInt(),
                0xAA040812.toInt(),
                0x66000000,
                strokeScale = darkStrokeScale,
                backgroundArgb = background.argb,
                fellBackToAutoContrast = fellBack,
                usedStandardInk = policy,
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
                usedStandardInk = policy,
                measuredInk = measured?.ink ?: 0,
                measuredOutline = measured?.outline ?: 0,
            )
        }
    }

    /** The block palette, with a line's own vivid ink colour when it stands out from the paper. */
    fun forLine(block: TextPalette, style: RenderStyle, originalTextColorArgb: Int): TextPalette {
        if (block.gradient != null) return block
        if (!style.autoContrast || originalTextColorArgb == 0 ||
            !isStylisedInk(originalTextColorArgb) ||
            Colors.distance(originalTextColorArgb, block.backgroundArgb) < MIN_INK_CONTRAST
        ) {
            return block
        }
        return block.copy(text = originalTextColorArgb, stroke = outlineFor(originalTextColorArgb))
    }

    /**
     * True when the ink is a colour the artist chose to letter in, rather than the page's ordinary
     * dark ink read through JPEG. A gradient counts only when every stop is such a colour: a
     * neutral or blue-grey gradient is the source's ink shading, not a design.
     */
    private fun isStylisedInk(style: LetteringStyle): Boolean {
        val stops = style.gradient?.stops?.map { it.argb }
        if (!stops.isNullOrEmpty()) return stops.any { isStylisedInk(it) }
        return isStylisedInk(style.ink)
    }

    private fun isStylisedInk(argb: Int): Boolean {
        if (argb == 0) return false
        val chroma = Colors.chroma(argb)
        if (chroma < MIN_INK_CHROMA) return false
        if (chroma >= SURE_INK_CHROMA) return true
        val hue = Colors.hueDegrees(argb)
        return hue < BLUE_HUE_FROM || hue > BLUE_HUE_TO
    }

    private class Background(val argb: Int, val luminance: Float)

    private fun meanBackground(page: ArgbImage, box: com.manhwatranslate.core.geometry.RectI): Background {
        var sum = 0f
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0
        val step = maxOf(1, minOf(page.width, page.height) / 400)
        var y = box.top.coerceAtLeast(0)
        while (y < box.bottom && y < page.height) {
            var x = box.left.coerceAtLeast(0)
            while (x < box.right && x < page.width) {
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
