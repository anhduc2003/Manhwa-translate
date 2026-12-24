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
    /**
     * Contrast this block's ink is guaranteed to reach against its paper. Lines take their own
     * colour through [forLine], so they need the same floor the block was drawn to.
     */
    val contrastFloor: Float = 0f,
    /** Ink the source lettering actually used, whether or not it was kept. */
    val measuredInk: Int = 0,
    /** Outline the source lettering actually used, whether or not it was kept. */
    val measuredOutline: Int = 0,
    /**
     * The shadow to draw, when the source had one that the block is keeping. Null means no
     * measured shadow: either the source had none or its style was not kept here.
     */
    val shadowStyle: ShadowStyle? = null,
) {
    companion object {
        /** Least contrast a small block's ink must reach on its own paper. */
        const val SMALL_TEXT_CONTRAST = 4.5f

        /** Least contrast a large block's ink must reach: 18 pt and up reads at a lower ratio. */
        const val LARGE_TEXT_CONTRAST = 3.0f

        /** The drawn size from which the large-lettering floor applies, 18 pt at 96 dpi. */
        const val LARGE_TEXT_PX = 24f

        /** The contrast an ink drawn at [textSizePx] has to reach on its own paper. */
        fun contrastFloorAt(textSizePx: Float): Float =
            if (textSizePx >= LARGE_TEXT_PX) LARGE_TEXT_CONTRAST else SMALL_TEXT_CONTRAST
    }
}

/**
 * Picks the ink, outline and shadow colours for a translation.
 *
 * The block is lettered the way the source was, then checked against the paper it will actually be
 * drawn on. Two rules run through everything here:
 *
 * 1. **The page's ink is the page's.** Whatever colour the artist lettered a block in — black,
 *    navy, cream, gold — is the colour the translation is lettered in, as long as it can be read
 *    on the paper it lands on. Only an ink that cannot be read there is moved, and then as little
 *    as possible along its own lightness, keeping its hue. This app's own #101010/#F6F6F6 is for a
 *    block whose ink could not be measured at all.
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

    /** Least contrast a ring has to reach against its own ink before it is that ink drawn twice. */
    private const val OUTLINE_TO_INK_RATIO = 2f

    /** What makes a ring visible on the paper: contrast, or failing that a colour of its own. */
    private const val OUTLINE_TO_PAPER_RATIO = 1.35f
    private const val OUTLINE_FROM_PAPER_DISTANCE = 40f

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

        val floor = inkContrastFloor(textSizePx)
        val sourceInk = measured?.ink?.takeIf { it != 0 } ?: originalTextColorArgb.takeIf { it != 0 }

        // A gradient the artist set survives as a gradient when it is a design and still reads on
        // this paper; where it does not read it is moved along its own lightness like any ink, and
        // a neutral gradient is shading rather than a design and flattens to its mean.
        val gradient = measured?.gradient
            ?.takeIf { it.stops.size >= 2 && isStylisedInk(measured, paper.argb) }
            ?.let { shiftGradient(it, paper.argb, floor) }

        if (sourceInk == null && gradient == null) {
            // Nothing was measured here: this app's ink, in the tone that reads on this paper.
            return drawnIn(
                standardInk(style, paper, floor),
                null,
                style,
                paper,
                textSizePx,
                sourceTextSizePx,
                fellBackToAutoContrast = false,
                usedStandardInk = measured != null,
            )
        }

        // The page's own colour, moved only as far as the floor demands. A block whose ink reads
        // is lettered in exactly the ink the artist used. An outline that carries the contrast
        // against the paper keeps the fill colour too: black letters ringed in white on a dark
        // sign are readable because of the ring, not because the fill was lightened.
        val outline = measured?.outline ?: 0
        val ringCarries = sourceInk != null && outline != 0 &&
            Colors.relativeLuminance(sourceInk) < 0.35f &&
            Colors.relativeLuminance(paper.argb) < 0.35f &&
            ringToDraw(outline, sourceInk, paper.argb) != 0 &&
            Colors.contrastRatio(outline, paper.argb) >= floor
        val ink = gradient?.meanArgb ?: if (ringCarries) {
            sourceInk!!
        } else {
            legibleInk(sourceInk ?: 0, paper.argb, floor)
        }
        return drawnIn(
            ink,
            measured,
            style,
            paper,
            textSizePx,
            sourceTextSizePx,
            gradient = gradient,
            fellBackToAutoContrast = false,
            usedStandardInk = false,
        )
    }

    /**
     * The block palette, with a line's own ink colour from the source.
     *
     * A source can letter one line in another colour — a red word in a black sentence. That line
     * keeps its colour, moved along its own lightness like the block's ink when the paper cannot
     * carry it. A block with no ring does not grow one on a single line.
     */
    fun forLine(block: TextPalette, style: RenderStyle, originalTextColorArgb: Int): TextPalette {
        if (block.gradient != null || !style.autoContrast || originalTextColorArgb == 0) return block
        val paper = block.backgroundArgb
        val floor = if (block.contrastFloor > 0f) block.contrastFloor else TextPalette.SMALL_TEXT_CONTRAST
        val ringCarries = block.stroke != 0 &&
            Colors.relativeLuminance(originalTextColorArgb) < 0.35f &&
            Colors.relativeLuminance(paper) < 0.35f &&
            Colors.contrastRatio(block.stroke, paper) >= floor
        val ink = if (ringCarries) originalTextColorArgb else legibleInk(originalTextColorArgb, paper, floor)
        if (ink == block.text) return block
        val ring = ringToDraw(block.stroke, ink, paper)
        return block.copy(
            text = ink,
            stroke = ring,
            strokeScale = if (ring == 0) 0f else 1f,
        )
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
            contrastFloor = inkContrastFloor(textSizePx),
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
            contrastFloor = inkContrastFloor(style.textSizeScale * 16f),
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
     * This app's ink, in whichever of its two tones reads on [paper].
     *
     * It is only reached when the source's own ink could not be measured at all: every ink that
     * was measured is the page's and is drawn, moved along its lightness when it has to be.
     */
    private fun standardInk(style: RenderStyle, paper: Paper, floor: Float): Int {
        val dark = if (style.textColor != 0 && Colors.isDark(style.textColor)) style.textColor else STANDARD_INK
        val best = if (Colors.contrastRatio(dark, paper.argb) >= Colors.contrastRatio(LIGHT_INK, paper.argb)) {
            dark
        } else {
            LIGHT_INK
        }
        if (Colors.contrastRatio(best, paper.argb) >= floor) return best
        // A paper that sits right between the two tones (a mid green, a mid rose) is a hair short
        // of the floor in both; the ends of the range are then the only inks that still read.
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        return if (Colors.contrastRatio(black, paper.argb) >= Colors.contrastRatio(white, paper.argb)) black else white
    }

    /** Least contrast lettering of [textSizePx] has to reach on its paper. */
    private fun inkContrastFloor(textSizePx: Float): Float = TextPalette.contrastFloorAt(textSizePx)

    /**
     * [ink] as it has to be drawn on [paper]: itself when it reads there, otherwise the nearest
     * colour along its own lightness that does — hue and colourfulness kept, darkness or lightness
     * added only as far as the floor demands.
     *
     * The direction is away from the paper: lettering on pale paper is darkened, lettering on dark
     * paper is lightened. A near-white ink on a mid-tone bubble cannot reach the floor that way at
     * all, so the other direction is tried, which is the only way both rules can hold: the ink is
     * the artist's, and the block is readable.
     */
    private fun legibleInk(ink: Int, paper: Int, floor: Float): Int {
        if (ink == 0) return if (Colors.isDark(paper)) LIGHT_INK else STANDARD_INK
        if (Colors.contrastRatio(ink, paper) >= floor) return ink
        val towardDark = Colors.relativeLuminance(paper) >= 0.18f
        val move = inkMove(ink, paper, floor, towardDark) ?: inkMove(ink, paper, floor, !towardDark)
        if (move != null) return moved(ink, move)
        return if (towardDark) Colors.opaque(0, 0, 0) else Colors.opaque(255, 255, 255)
    }

    /** How far an ink has to travel, and which way, to read on its paper. */
    private data class InkMove(val amount: Float, val darker: Boolean)

    /**
     * The shortest move of [ink]'s own value toward black ([darker]) or toward white that reads on
     * [paper]; null when that end of the range cannot read at all. The channels keep their ratios
     * toward black and their distance to white shrinks when lightening, so the hue never turns: a
     * pale warmth deepens into the same warmth instead of becoming a different colour.
     */
    private fun inkMove(ink: Int, paper: Int, floor: Float, darker: Boolean): InkMove? {
        val end = if (darker) Colors.opaque(0, 0, 0) else Colors.opaque(255, 255, 255)
        if (Colors.contrastRatio(end, paper) < floor) return null
        var near = 0f
        var far = 1f
        repeat(16) {
            val middle = (near + far) / 2f
            val probe = moved(ink, InkMove(middle, darker))
            if (Colors.contrastRatio(probe, paper) >= floor) far = middle else near = middle
        }
        return InkMove(far, darker)
    }

    /** [ink] moved [move] of the way to black or to white. */
    private fun moved(ink: Int, move: InkMove): Int {
        fun channel(value: Int): Int {
            val from = value.toFloat()
            val to = if (move.darker) 0f else 255f
            return (from + (to - from) * move.amount).toInt().coerceIn(0, 255)
        }
        return Colors.opaque(channel(Colors.red(ink)), channel(Colors.green(ink)), channel(Colors.blue(ink)))
    }

    /**
     * A measured gradient, moved as one piece by the worst stop's own move until it reads on
     * [paper]. Null when no move can carry it, which leaves the flat ink to be chosen instead.
     */
    private fun shiftGradient(gradient: InkGradient, paper: Int, floor: Float): InkGradient? {
        val worst = gradient.stops.minByOrNull { Colors.contrastRatio(it.argb, paper) } ?: return null
        if (Colors.contrastRatio(worst.argb, paper) >= floor) return gradient
        val towardDark = Colors.relativeLuminance(paper) >= 0.18f
        val move = inkMove(worst.argb, paper, floor, towardDark)
            ?: inkMove(worst.argb, paper, floor, !towardDark)
            ?: return null
        return gradient.copy(stops = gradient.stops.map { stop -> stop.copy(argb = moved(stop.argb, move)) })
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
