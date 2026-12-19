package com.manhwatranslate.core.render

import com.manhwatranslate.core.geometry.RectI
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
    /** Colour of the ring drawn around the letters; meaningless while [strokeScale] is zero. */
    val stroke: Int,
    /** Colour of the drop shadow, or zero when the block is drawn without one. */
    val shadow: Int,
    /**
     * Share of the measured outline weight this block draws. Zero is a block drawn with no ring at
     * all, which is what a source with no outline gets: a ring invented over it, or one the colour
     * of the ink, thickens the letters instead of decorating them.
     */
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
 * Picks the ink, outline and shadow colours for a translation.
 *
 * The block is lettered the way the source was, then checked against the paper it will actually be
 * drawn on. Two rules run through everything here:
 *
 * 1. **Follow the source, but only where it was a choice.** A crimson bubble, a gold gradient, blue
 *    dialogue on a white bubble or a black line around white letters is the artist's design and is
 *    reproduced. Black and grey lettering, and a page whose ink is only tinted because the whole
 *    page is, are the page's own ink: they are re-lettered in this app's standard ink so the reader
 *    can tell the translation from the original.
 * 2. **A ring has to separate something.** An outline is drawn only when the source drew one that
 *    is visible against both its ink and the paper, or when the ink cannot carry itself otherwise.
 *    Black letters ringed in black, or a ring the colour of the bubble, is not a style: drawing it
 *    around a clean typeface only makes the letters fatter and blurrier. Where there is nothing to
 *    separate, the block is drawn as plain fill.
 *
 * Shared by every compositor so the Android canvas and the demo harness draw the same colours.
 */
object RenderPalette {

    /** The ink this app letters with on pale paper, overridable by the reader's setting. */
    private const val STANDARD_INK = 0xFF101010.toInt()

    /** The ink reserved for a dark bubble. */
    private const val LIGHT_INK = 0xFFF6F6F6.toInt()

    /**
     * Least Lab chroma an ink needs before it is a colour at all. Below it the lettering is black,
     * white or grey whatever its hue numbers say, and it comes out in the standard ink.
     */
    private const val MIN_VISIBLE_CHROMA = 18f

    /**
     * How much more colourful than the paper under it an ink has to be before the colour is the
     * artist's choice.
     *
     * A page with a colour cast lifts its lettering and its paper by the same hue, so the two stay
     * close together however strong the cast is; a page whose paper is white and whose letters are
     * blue picked that blue. This is what tells the two apart, which the old fixed hue band could
     * not: dialogue drawn in navy on a white bubble was being re-lettered in black even though the
     * artist had clearly chosen the colour.
     */
    private const val INK_ABOVE_PAPER_CHROMA = 14f

    /**
     * Past this chroma the colour is unmistakable on any paper — a royal blue at 68 is a choice to
     * letter in blue — so the paper comparison is not needed.
     */
    private const val SURE_INK_CHROMA = 55f

    /** How far from the dominant colour a sample may be and still be the same paper. */
    private const val PAPER_TOLERANCE = 46f

    /** Least luminance ratio between a shadow and its ink before the shadow is not the ink again. */
    private const val SHADOW_TO_INK_RATIO = 1.35f

    /**
     * Contrast the ink has to reach against the paper under the block to be lettered in the
     * source's own colour. A ring can carry a weaker ink, but nothing carries a colour that is
     * the paper — a crimson caption on a crimson bubble is not readable however it is ringed.
     */
    private const val MIN_BARE_INK_CONTRAST = 2.1f
    private const val MIN_RINGED_INK_CONTRAST = 1.45f

    /** Least contrast a ring has to reach against its own ink before it is that ink drawn twice. */
    private const val OUTLINE_TO_INK_RATIO = 2f

    /** What makes a ring visible on the paper: contrast, or failing that a colour of its own. */
    private const val OUTLINE_TO_PAPER_RATIO = 1.35f
    private const val OUTLINE_FROM_PAPER_DISTANCE = 40f

    /**
     * Least contrast a kept tone needs on its paper, and how unlike this app's inks it must be: a
     * near-white that only lost a few levels to the scan is still the app's off-white, while a
     * cream the artist chose sits a good way off it.
     */
    private const val MIN_KEPT_TONE_CONTRAST = 3f
    private const val MIN_KEPT_TONE_DISTANCE = 40f

    /** One quantised colour bucket of a box: how many samples it holds and their channel sums. */
    private const val BUCKET_COUNT = 0
    private const val BUCKET_RED = 1
    private const val BUCKET_GREEN = 2
    private const val BUCKET_BLUE = 3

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
        box: RectI,
        textSizePx: Float,
        style: RenderStyle,
        originalTextColorArgb: Int,
        lettering: LetteringStyle? = null,
        sourceTextSizePx: Float = 0f,
    ): TextPalette {
        val measuredPaper = measurePaper(page, box)
        val plateAlpha = (style.plateColorArgb ushr 24) and 0xFF
        val paper = if (style.plateColorArgb != 0 && plateAlpha >= 96) {
            Paper(Colors.blend(measuredPaper.argb, style.plateColorArgb or 0xFF000000.toInt(), plateAlpha / 255f))
        } else {
            measuredPaper
        }
        val measured = lettering?.takeIf { it.ink != 0 || it.gradient != null }
        if (!style.autoContrast) return asPicked(style, paper, measured)

        // The artist's own lettering, kept whole — ink, gradient, outline and shadow — whenever the
        // paper under the block can still carry it. That is the answer for most coloured bubbles.
        val artist = measured != null && isStylisedInk(measured, paper.argb)
        if (artist) {
            // A measured design keeps the bar it always had: a gold gradient on pale paper is a
            // choice the artist made, not a colour to overrule on contrast alone.
            val ink = measured!!.gradient?.meanArgb ?: measured.ink
            if (LetteringStyler.isLegible(measured, paper.argb)) {
                return drawnIn(ink, measured, style, paper, textSizePx, sourceTextSizePx, gradient = measured.gradient)
            }
        }
        val fellBack = artist
        val usedStandardInk = measured != null && !artist

        // A colour read straight off the mask when the styler had no style to measure: thin or
        // partly erased lettering still leaves enough behind to say the block was lettered in red.
        val vivid = originalTextColorArgb.takeIf { it != 0 && isStylisedInk(it, paper.argb) }
        if (vivid != null) {
            val candidate = LetteringStyle(ink = vivid, outline = measured?.outline ?: 0)
            if (LetteringStyler.isLegible(candidate, paper.argb)) {
                val palette = drawnIn(
                    vivid,
                    measured,
                    style,
                    paper,
                    textSizePx,
                    sourceTextSizePx,
                    fellBackToAutoContrast = fellBack,
                    usedStandardInk = usedStandardInk,
                )
                if (carriesItself(palette)) return palette
            }
        }

        // A tone the artist set that is not one of this app's two inks — cream lettering on a dark
        // panel — is the artist's colour even though it has almost no chroma. It is kept when it
        // reads on the paper; only a tone that reads as the app's own white or black is re-lettered.
        val tone = measured?.ink?.takeIf { it != 0 } ?: originalTextColorArgb.takeIf { it != 0 }
        if (tone != null && keepsItsOwnTone(tone, paper.argb)) {
            return drawnIn(
                tone,
                measured,
                style,
                paper,
                textSizePx,
                sourceTextSizePx,
                fellBackToAutoContrast = fellBack,
                usedStandardInk = usedStandardInk,
            )
        }

        // Everything else is the page's own ink: this app's lettering, readable on this paper. The
        // source's outline still comes along when it is a border the paper can show, which is what
        // keeps a dark line around light dialogue on a shaded bubble.
        val ink = standardInk(style, paper, measured)
        return drawnIn(
            ink,
            measured,
            style,
            paper,
            textSizePx,
            sourceTextSizePx,
            fellBackToAutoContrast = fellBack,
            usedStandardInk = usedStandardInk,
        )
    }

    /**
     * True when the ink this block would be drawn in can be read on the paper it lands on: either
     * it contrasts enough by itself, or the ring it carries does the separating. A colour that only
     * repeats the paper is not a style, it is a block nobody can read.
     */
    private fun carriesItself(palette: TextPalette): Boolean {
        val ink = palette.gradient?.meanArgb ?: palette.text
        val floor = if (palette.strokeScale > 0f && palette.stroke != 0) {
            MIN_RINGED_INK_CONTRAST
        } else {
            MIN_BARE_INK_CONTRAST
        }
        return Colors.contrastRatio(ink, palette.backgroundArgb) >= floor
    }

    /** The block palette, with a line's own vivid ink colour when it stands out from the paper. */
    fun forLine(block: TextPalette, style: RenderStyle, originalTextColorArgb: Int): TextPalette {
        if (block.gradient != null) return block
        if (!style.autoContrast || originalTextColorArgb == 0 || !isStylisedInk(originalTextColorArgb, block.backgroundArgb)) {
            return block
        }
        val paper = Paper(block.backgroundArgb)
        val line = LetteringStyle(ink = originalTextColorArgb, outline = block.stroke)
        // The line keeps its own colour only if it can be read here; otherwise the block's ink,
        // which was already chosen for this paper, stays.
        if (!LetteringStyler.isLegible(line, paper.argb)) return block
        val ring = ringToDraw(block.stroke, originalTextColorArgb, paper.argb)
        val candidate = block.copy(
            text = originalTextColorArgb,
            stroke = ring,
            strokeScale = if (ring == 0) 0f else 1f,
        )
        return if (carriesItself(candidate)) candidate else block
    }

    /**
     * The block as one colour decision: the ink that was picked, the ring the source drew around it
     * when that ring is still a border, and the shadow that was measured with it.
     */
    private fun drawnIn(
        ink: Int,
        measured: LetteringStyle?,
        style: RenderStyle,
        paper: Paper,
        textSizePx: Float,
        sourceTextSizePx: Float,
        gradient: InkGradient? = null,
        fellBackToAutoContrast: Boolean = false,
        usedStandardInk: Boolean = false,
    ): TextPalette {
        val ring = if (style.explicitStroke) {
            style.strokeColor.takeIf { it != 0 && Colors.distance(it, ink) >= 12f } ?: 0
        } else {
            ringToDraw(measured?.outline ?: 0, ink, paper.argb)
        }
        val shadow = shadowFor(measured, style, ink)
        return TextPalette(
            text = ink,
            stroke = ring,
            shadow = shadow,
            strokeScale = if (ring == 0) 0f else 1f,
            backgroundArgb = paper.argb,
            gradient = gradient,
            fellBackToAutoContrast = fellBackToAutoContrast,
            usedStandardInk = usedStandardInk,
            measuredInk = measured?.ink ?: 0,
            measuredOutline = measured?.outline ?: 0,
            // A shadow the block does not draw is not handed on: the compositors draw whatever
            // geometry arrives here, and a measured shadow the palette dropped — the reader turned
            // shadows off, or the shadow would only have thickened the ink — must not come back.
            shadowStyle = measured?.shadow?.scaledTo(sourceTextSizePx, textSizePx)?.takeIf { shadow != 0 },
        )
    }

    /**
     * The shadow this block is drawn with, or zero for none.
     *
     * The reader's own switch is checked before anything else, because it is the reader's page:
     * a source whose lettering carried a drop shadow still comes out flat when they turned shadows
     * off. Past that, a measured shadow is the artwork's and is always kept. A style default is not
     * measured from anything: it is only drawn when it can separate the ink from the paper. A black
     * shadow under black letters is the ink drawn twice, one and a half pixels down — it thickens
     * the block without lifting it, which is the same complaint as a ring the colour of the ink — so
     * it is dropped rather than drawn.
     */
    private fun shadowFor(measured: LetteringStyle?, style: RenderStyle, ink: Int): Int {
        if (!style.shadowEnabled) return 0
        if (style.explicitShadow) {
            return style.shadowColor.takeIf { it != 0 } ?: 0x88000000.toInt()
        }
        measured?.shadow?.argb?.let { return it }
        if (measured != null) return 0
        val shadow = style.shadowColor
        if (shadow == 0) return 0
        return shadow.takeIf { Colors.contrastRatio(it, ink) >= SHADOW_TO_INK_RATIO } ?: 0
    }

    /**
     * The reader's own colours, when automatic contrast is off.
     *
     * They are drawn as picked, with one exception: a stroke that would not show is dropped rather
     * than drawn. A stroke the colour of the ink is not an outline — painting it around the glyph
     * adds its width to every letter — and one the colour of the paper is invisible either way.
     */
    private fun asPicked(style: RenderStyle, paper: Paper, measured: LetteringStyle?): TextPalette {
        val stroke = if (style.explicitStroke) {
            style.strokeColor.takeIf { it != 0 && Colors.distance(it, style.textColor) >= 8f } ?: 0
        } else {
            LetteringStyler.usableOutline(
                LetteringStyle(ink = style.textColor, outline = style.strokeColor),
                paper.argb,
            )
        }
        return TextPalette(
            text = style.textColor,
            stroke = stroke,
            shadow = shadowFor(null, style, style.textColor),
            strokeScale = if (stroke == 0) 0f else 1f,
            backgroundArgb = paper.argb,
            measuredInk = measured?.ink ?: 0,
            measuredOutline = measured?.outline ?: 0,
        )
    }

    /**
     * The ring worth drawing around [ink] on [paper], or zero for none.
     *
     * A ring has to separate something. One it cannot be told from its ink is that ink drawn twice
     * and is dropped; one it cannot be told from the paper is a ring nobody sees. "Cannot be told
     * from the paper" is stricter than a luminance ratio: a brown border on grey artwork is close to
     * the grey in luminance and still writes the only line between gold letters and the art behind
     * them, so a ring a colour of its own is kept.
     */
    private fun ringToDraw(outline: Int, ink: Int, paper: Int): Int {
        if (outline == 0) return 0
        if (Colors.contrastRatio(outline, ink) < OUTLINE_TO_INK_RATIO) return 0
        if (Colors.contrastRatio(outline, paper) >= OUTLINE_TO_PAPER_RATIO) return outline
        return outline.takeIf { Colors.distance(it, paper) >= OUTLINE_FROM_PAPER_DISTANCE } ?: 0
    }

    /**
     * True when [ink] is a tone of its own that still reads on [paper]: cream lettering on a dark
     * panel, warm off-white against a night sky. It is no colour the chroma test would call a
     * design, but it is also nothing like this app's own off-white, and re-lettering it cold loses
     * the warmth the reader saw. A plain grey or white is still the page's own ink.
     */
    private fun keepsItsOwnTone(ink: Int, paper: Int): Boolean {
        if (!Colors.isDark(paper)) return false
        if (Colors.isDark(ink)) return false
        if (Colors.contrastRatio(ink, paper) < MIN_KEPT_TONE_CONTRAST) return false
        return Colors.distance(ink, LIGHT_INK) >= MIN_KEPT_TONE_DISTANCE
    }

    /**
     * This app's standard ink, in whichever of its two tones reads on [paper] — and in the source's
     * own direction where it can.
     *
     * The two tones are compared against the paper instead of comparing the paper to a brightness
     * threshold: a three-quarter grey bubble is dark for near-black ink and light for off-white, and
     * the ratio says which way round it actually is. [measured] then settles the close calls: white
     * dialogue lettered on a dusty rose panel stays light even though black scores a higher ratio
     * there, because light lettering on a coloured panel is what the artist drew. The source only
     * gets that say while its own ink reads on the paper, so a washed-out pale ink on white paper
     * does not drag the block into being light on light.
     */
    private fun standardInk(style: RenderStyle, paper: Paper, measured: LetteringStyle?): Int {
        val dark = if (style.textColor != 0 && Colors.isDark(style.textColor)) style.textColor else STANDARD_INK
        val best = if (Colors.contrastRatio(dark, paper.argb) >= Colors.contrastRatio(LIGHT_INK, paper.argb)) {
            dark
        } else {
            LIGHT_INK
        }
        val sourceInk = measured?.ink ?: 0
        if (sourceInk == 0 || !LetteringStyler.isLegible(LetteringStyle(ink = sourceInk), paper.argb)) return best
        val sameDirection = if (Colors.isDark(sourceInk)) dark else LIGHT_INK
        if (!LetteringStyler.isLegible(LetteringStyle(ink = sameDirection), paper.argb)) return best
        return sameDirection
    }

    /**
     * The paper a block sits on: the colour most of the box has, not the average of everything in
     * it. A box can reach over a bubble's border or across two tones of the page, and the average
     * of a white bubble and a black border is a grey no pixel on the page has — ink was being chosen
     * for that grey, which is how light dialogue inside a shaded bubble came out dark.
     */
    private fun measurePaper(page: ArgbImage, box: RectI): Paper {
        val step = maxOf(1, minOf(page.width, page.height) / 400)
        val buckets = HashMap<Int, IntArray>()
        var y = box.top.coerceAtLeast(0)
        while (y < box.bottom && y < page.height) {
            var x = box.left.coerceAtLeast(0)
            while (x < box.right && x < page.width) {
                val pixel = page.get(x, y)
                val key = ((Colors.red(pixel) shr 4) shl 8) or
                    ((Colors.green(pixel) shr 4) shl 4) or
                    (Colors.blue(pixel) shr 4)
                val bucket = buckets.getOrPut(key) { IntArray(4) }
                bucket[BUCKET_COUNT]++
                bucket[BUCKET_RED] += Colors.red(pixel)
                bucket[BUCKET_GREEN] += Colors.green(pixel)
                bucket[BUCKET_BLUE] += Colors.blue(pixel)
                x += step
            }
            y += step
        }
        if (buckets.isEmpty()) return Paper(0xFFFFFFFF.toInt())
        val dominant = buckets.values.maxByOrNull { it[BUCKET_COUNT] }!!
        val centre = Colors.opaque(
            dominant[BUCKET_RED] / dominant[BUCKET_COUNT],
            dominant[BUCKET_GREEN] / dominant[BUCKET_COUNT],
            dominant[BUCKET_BLUE] / dominant[BUCKET_COUNT],
        )
        // The bucket only says where the paper is; its own colour is the average of the samples
        // that really belong to it, so quantisation and compression noise do not tint the paper.
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0
        y = box.top.coerceAtLeast(0)
        while (y < box.bottom && y < page.height) {
            var x = box.left.coerceAtLeast(0)
            while (x < box.right && x < page.width) {
                val pixel = page.get(x, y)
                if (Colors.distance(pixel, centre) <= PAPER_TOLERANCE) {
                    sumR += Colors.red(pixel)
                    sumG += Colors.green(pixel)
                    sumB += Colors.blue(pixel)
                    count++
                }
                x += step
            }
            y += step
        }
        if (count == 0) return Paper(centre)
        return Paper(
            Colors.opaque((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt()),
        )
    }

    /**
     * True when the ink is a colour the artist chose to letter in, rather than the page's ordinary
     * dark ink read through JPEG. A gradient counts only when every stop is such a colour: a
     * neutral or blue-grey gradient is the source's ink shading, not a design.
     */
    private fun isStylisedInk(style: LetteringStyle, paper: Int): Boolean {
        val stops = style.gradient?.stops?.map { it.argb }
        if (!stops.isNullOrEmpty()) return stops.all { isStylisedInk(it, paper) }
        return isStylisedInk(style.ink, paper)
    }

    /**
     * True when [argb] is a colour somebody picked, judged against the paper it is drawn on: an ink
     * that is visibly more colourful than that paper is a choice, and an ink lifted by the same cast
     * as the paper is not.
     */
    private fun isStylisedInk(argb: Int, paper: Int): Boolean {
        if (argb == 0) return false
        val chroma = Colors.chroma(argb)
        if (chroma < MIN_VISIBLE_CHROMA) return false
        if (chroma >= SURE_INK_CHROMA) return true
        return chroma - Colors.chroma(paper) >= INK_ABOVE_PAPER_CHROMA
    }

    /** The paper under a block: one colour, which is all any decision here needs from it. */
    private class Paper(val argb: Int)
}
