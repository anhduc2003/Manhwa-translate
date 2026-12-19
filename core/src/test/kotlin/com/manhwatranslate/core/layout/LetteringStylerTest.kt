package com.manhwatranslate.core.layout

import com.manhwatranslate.core.erase.InkMetrics
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What the artwork says about its own lettering colours: the ink at the inside of the strokes, the
 * ring at their edge, a gradient that runs through the ink and a shadow thrown to one side. All of
 * it is measured from the page, because the app must letter a page the way the artist did without
 * anyone setting anything.
 */
class LetteringStylerTest {

    private val width = 260
    private val height = 200
    private val paper = Colors.opaque(252, 252, 253)

    private fun blank(): ArgbImage = ArgbImage.filled(width, height, paper)

    /** Marks every pixel that is not the paper, the way the eraser's mask would. */
    private fun maskOf(image: ArgbImage, ink: Int = 0, background: Int = paper): TextMask {
        val data = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (Colors.distance(image.get(x, y), background) >= 40f) data[y * width + x] = 1
            }
        }
        return TextMask(
            left = 0,
            top = 0,
            width = width,
            height = height,
            data = data,
            backgroundArgb = background,
            backgroundContrast = 200f,
            inkArgb = ink,
        )
    }

    private fun disc(image: ArgbImage, cx: Int, cy: Int, radius: Int, ink: Int) {
        for (y in cy - radius..cy + radius) {
            for (x in cx - radius..cx + radius) {
                if (x !in 0 until width || y !in 0 until height) continue
                val dx = x - cx
                val dy = y - cy
                if (dx * dx + dy * dy > radius * radius) continue
                image.set(x, y, ink)
            }
        }
    }

    /** A block of letters: thick horizontal bars, evenly spaced. */
    private fun bars(image: ArgbImage, ink: Int, thickness: Int = 9) {
        for (index in 0 until 4) {
            val top = 40 + index * 30
            for (y in top until top + thickness) {
                for (x in 60 until 200) image.set(x, y, ink)
            }
        }
    }

    @Test
    fun `one flat ink is not a gradient`() {
        val image = blank()
        bars(image, Colors.opaque(20, 20, 24))

        val style = LetteringStyler.measure(image, maskOf(image))

        assertNull(style.gradient, "flat ink should read as one colour, not a gradient")
        assertEquals(Colors.opaque(20, 20, 24), style.ink)
        assertNull(style.shadow, "an even block of letters has no shadow")
        assertEquals(0, style.outline)
    }

    @Test
    fun `ink that runs from gold to orange is a gradient with its own ends`() {
        val image = blank()
        val top = Colors.opaque(255, 226, 138)
        val bottom = Colors.opaque(255, 122, 46)
        for (y in 40 until 160) {
            val share = (y - 40) / 119f
            val ink = Colors.opaque(
                Colors.red(top) + ((Colors.red(bottom) - Colors.red(top)) * share).toInt(),
                Colors.green(top) + ((Colors.green(bottom) - Colors.green(top)) * share).toInt(),
                Colors.blue(top) + ((Colors.blue(bottom) - Colors.blue(top)) * share).toInt(),
            )
            if ((y / 9) % 2 == 0) continue
            for (x in 60 until 200) image.set(x, y, ink)
        }

        val style = LetteringStyler.measure(image, maskOf(image))
        val gradient = style.gradient

        assertNotNull(gradient, "a colour that changes down the block is a gradient")
        assertTrue(gradient!!.isVertical, "the gradient runs down the block, not across it")
        assertTrue(
            Colors.distance(gradient.stops.first().argb, top) < 45f,
            "top stop read as ${Integer.toHexString(gradient.stops.first().argb)}",
        )
        assertTrue(
            Colors.distance(gradient.stops.last().argb, bottom) < 45f,
            "bottom stop read as ${Integer.toHexString(gradient.stops.last().argb)}",
        )
    }

    @Test
    fun `dyed lettering that shifts by a couple of dozen levels is still a gradient`() {
        // The navy a real page was lettered in, run from a lighter top to a darker bottom by about
        // 35 levels: far below the 56 black lettering needs, and plainly visible on the page.
        val image = blank()
        val top = Colors.opaque(74, 111, 168)
        val bottom = Colors.opaque(61, 91, 133)
        for (y in 40 until 160) {
            val share = (y - 40) / 119f
            val ink = Colors.opaque(
                Colors.red(top) + ((Colors.red(bottom) - Colors.red(top)) * share).toInt(),
                Colors.green(top) + ((Colors.green(bottom) - Colors.green(top)) * share).toInt(),
                Colors.blue(top) + ((Colors.blue(bottom) - Colors.blue(top)) * share).toInt(),
            )
            if ((y / 9) % 2 == 0) continue
            for (x in 60 until 200) image.set(x, y, ink)
        }

        val gradient = LetteringStyler.measure(image, maskOf(image)).gradient

        assertNotNull(gradient, "a dyed block that shades by 30 levels is a gradient")
        assertTrue(gradient!!.isVertical, "it runs down the block")
        assertTrue(
            Colors.distance(gradient.stops.first().argb, top) < 40f,
            "top stop read as ${Integer.toHexString(gradient.stops.first().argb)}",
        )
    }

    @Test
    fun `black lettering that shifts by the same amount is noise, not a gradient`() {
        val image = blank()
        val top = Colors.opaque(40, 40, 44)
        val bottom = Colors.opaque(10, 10, 14)
        for (y in 40 until 160) {
            val share = (y - 40) / 119f
            val ink = Colors.opaque(
                Colors.red(top) + ((Colors.red(bottom) - Colors.red(top)) * share).toInt(),
                Colors.green(top) + ((Colors.green(bottom) - Colors.green(top)) * share).toInt(),
                Colors.blue(top) + ((Colors.blue(bottom) - Colors.blue(top)) * share).toInt(),
            )
            if ((y / 9) % 2 == 0) continue
            for (x in 60 until 200) image.set(x, y, ink)
        }

        assertNull(
            LetteringStyler.measure(image, maskOf(image)).gradient,
            "a grey block that drifts by 30 levels is JPEG shading, not a design",
        )
    }

    @Test
    fun `the outline is the ink that wraps the letters, whatever it is coloured`() {
        val image = blank()
        disc(image, 130, 100, 46, Colors.opaque(21, 90, 190))
        disc(image, 130, 100, 28, Colors.opaque(250, 240, 210))

        val style = LetteringStyler.measure(image, maskOf(image))

        assertEquals(Colors.opaque(250, 240, 210), style.ink)
        assertEquals(Colors.opaque(21, 90, 190), style.outline)
        assertTrue(style.outlineShare > 0.3f, "the ring covers ${style.outlineShare} of the block")
    }

    /** A block of letters with a line [ringWidth] px wide drawn around every bar. */
    private fun outlinedBars(image: ArgbImage, ink: Int, ring: Int, thickness: Int = 9, ringWidth: Int = 2) {
        for (index in 0 until 4) {
            val top = 40 + index * 30
            for (y in top - ringWidth until top + thickness + ringWidth) {
                for (x in 60 - ringWidth until 200 + ringWidth) image.set(x, y, ring)
            }
        }
        bars(image, ink, thickness)
    }

    @Test
    fun `the width of the source's own ring is measured, not taken from its strokes`() {
        val image = blank()
        val ink = Colors.opaque(24, 24, 28)
        // A ring the paper cannot hide: pale enough to be an outline, not pale enough to be paper.
        outlinedBars(image, ink, Colors.opaque(96, 132, 214), thickness = 9, ringWidth = 2)

        val style = LetteringStyler.measure(image, maskOf(image))

        assertEquals(ink, style.ink)
        assertEquals(2f, style.outlineWidthPx, 0.6f, "a 2 px ring is 2 px thick")
        val stroke = SourceLetteringEstimator.strokeFactor(
            metrics = InkMetrics(0.1f, 9f, 0f, 100),
            estimatedSizePx = 30f,
            styleFactor = 0.09f,
            outlineWidthPx = style.outlineWidthPx,
        )
        assertEquals(2f / 30f, stroke, 0.011f, "the ring's own width wins over the stroke's 9 px")
    }

    @Test
    fun `a ring too close to its ink is not an outline at all`() {
        // Black letters ringed in near-black: on the page the two read as one colour, so drawing
        // the ring again only fattens the translation. That is the black outline around black text
        // a reader saw, and it is the block this rule exists for.
        val black = LetteringStyle(ink = Colors.opaque(16, 16, 20), outline = Colors.opaque(48, 48, 56))
        val grey = LetteringStyle(ink = Colors.opaque(16, 16, 20), outline = Colors.opaque(74, 74, 82))

        assertEquals(0, LetteringStyler.usableOutline(black, paper), "a shade off the ink is no border")
        assertEquals(
            Colors.opaque(74, 74, 82),
            LetteringStyler.usableOutline(grey, paper),
            "twice the ink's luminance is a border the eye can follow",
        )
    }

    @Test
    fun `two outlines keep the heavier one as the main colour`() {
        val image = blank()
        disc(image, 130, 100, 52, Colors.opaque(240, 200, 60))
        disc(image, 130, 100, 40, Colors.opaque(150, 20, 30))
        disc(image, 130, 100, 22, Colors.opaque(20, 20, 24))

        val style = LetteringStyler.measure(image, maskOf(image))

        assertEquals(Colors.opaque(20, 20, 24), style.ink)
        assertEquals(Colors.opaque(150, 20, 30), style.outline, "the tighter ring is the outline")
        assertEquals(Colors.opaque(240, 200, 60), style.secondOutline, "the outer ring is the second one")
    }

    @Test
    fun `an ink the paper would swallow is not legible, an outlined one is`() {
        val faint = LetteringStyle(ink = Colors.opaque(226, 226, 228))
        val outlined = LetteringStyle(
            ink = Colors.opaque(255, 226, 138),
            outline = Colors.opaque(16, 16, 20),
            gradient = null,
        )

        assertTrue(!LetteringStyler.isLegible(faint, paper), "pale ink on pale paper cannot be read")
        assertTrue(
            LetteringStyler.isLegible(outlined, paper),
            "gold on pale paper reads because of the dark line around it",
        )
    }

    @Test
    fun `a gradient with the paper's own colour in it is not legible`() {
        val style = LetteringStyle(
            ink = Colors.opaque(250, 248, 200),
            gradient = InkGradient(
                dx = 0f,
                dy = 1f,
                stops = listOf(InkStop(0f, Colors.opaque(252, 252, 253)), InkStop(1f, Colors.opaque(255, 122, 46))),
            ),
        )

        assertTrue(!LetteringStyler.isLegible(style, paper))
    }

    @Test
    fun `a measured style reaches the palette untouched`() {
        val image = blank()
        bars(image, Colors.opaque(200, 30, 40))
        val style = LetteringStyler.measure(image, maskOf(image))
        val layout = TextLayoutEngine(FakeMonospaceMeasurer()).layout("Xin chào", RectI(60, 30, 200, 180))

        val palette = com.manhwatranslate.core.render.RenderPalette.forBlock(
            image,
            layout,
            com.manhwatranslate.core.render.RenderStyle(),
            originalTextColorArgb = 0,
            lettering = style,
        )

        assertEquals(style.ink, palette.text)
        assertEquals(style.ink, palette.measuredInk)
        assertTrue(!palette.fellBackToAutoContrast, "red on pale paper is readable as it is")
    }

    @Test
    fun `a neutral source ink is darkened until it reads and is still reported as measured`() {
        val image = blank()
        // Grey enough to be seen, and still grey: the source's own ink, not a chosen colour.
        val pale = Colors.opaque(220, 220, 222)
        val style = LetteringStyle(ink = pale)
        val layout = TextLayoutEngine(FakeMonospaceMeasurer()).layout("Xin chào", RectI(60, 30, 200, 180))

        val palette = com.manhwatranslate.core.render.RenderPalette.forBlock(
            image,
            layout,
            com.manhwatranslate.core.render.RenderStyle(),
            originalTextColorArgb = 0,
            lettering = style,
        )

        // The page's ink is the page's: a grey that cannot be read on white is darkened, not
        // replaced by this app's black.
        assertTrue(
            com.manhwatranslate.core.image.Colors.contrastRatio(palette.text, palette.backgroundArgb) >= palette.contrastFloor,
            "the drawn ink reads on the paper",
        )
        assertTrue(!palette.usedStandardInk, "the measured grey is the block's ink")
        assertEquals(style.ink, palette.measuredInk, "the report still knows what the source used")
    }

    @Test
    fun `a coloured ink the paper would swallow is moved along its own lightness until it reads`() {
        // A brown-orange ink on a paper of almost the same tone: the colour is the artist's, so it
        // is darkened until it reads rather than swapped for this app's ink.
        val weak = ArgbImage.filled(width, height, Colors.opaque(120, 96, 74))
        val style = LetteringStyle(ink = Colors.opaque(150, 96, 54))
        val layout = TextLayoutEngine(FakeMonospaceMeasurer()).layout("Xin chào", RectI(60, 30, 200, 180))

        val palette = com.manhwatranslate.core.render.RenderPalette.forBlock(
            weak,
            layout,
            com.manhwatranslate.core.render.RenderStyle(),
            originalTextColorArgb = 0,
            lettering = style,
        )

        assertTrue(
            com.manhwatranslate.core.image.Colors.contrastRatio(palette.text, palette.backgroundArgb) >= palette.contrastFloor,
            "the block is drawn in a colour that can be read",
        )
        assertTrue(palette.text != style.ink, "a swallowed ink is moved, not drawn as it was")
        assertTrue(palette.text != com.manhwatranslate.core.render.RenderStyle().textColor, "and not replaced either")
    }

    /**
     * A block of lettering carrying its own ring: [glyphWidth] wide bars [glyphHeight] tall, [gap]
     * apart, every one of them outlined [ringWidth] px. With a thick ring and a gap narrower than
     * two of them the rings run together, which is what tight bold lettering looks like and what
     * made the ring's deepest corner as deep as the white core it surrounds.
     */
    private fun ringedGlyphs(
        paint: (x: Int, y: Int, argb: Int) -> Unit,
        fill: Int,
        ring: Int,
        glyphWidth: Int = 8,
        glyphHeight: Int = 34,
        gap: Int = 6,
        ringWidth: Int = 6,
    ) {
        for (index in 0 until 5) {
            val left = 60 + index * (glyphWidth + gap)
            for (y in 40 - ringWidth until 40 + glyphHeight + ringWidth) {
                for (x in left - ringWidth until left + glyphWidth + ringWidth) paint(x, y, ring)
            }
        }
        for (index in 0 until 5) {
            val left = 60 + index * (glyphWidth + gap)
            for (y in 40 until 40 + glyphHeight) {
                for (x in left until left + glyphWidth) paint(x, y, fill)
            }
        }
    }

    private fun ringedStyle(
        bubbleArgb: Int,
        fill: Int,
        ring: Int,
        glyphWidth: Int = 8,
        glyphHeight: Int = 34,
        gap: Int = 6,
        ringWidth: Int = 6,
    ): LetteringStyle {
        val image = ArgbImage.filled(width, height, bubbleArgb)
        ringedGlyphs(
            paint = { x, y, argb ->
                if (x in 0 until width && y in 0 until height) image.set(x, y, argb)
            },
            fill = fill,
            ring = ring,
            glyphWidth = glyphWidth,
            glyphHeight = glyphHeight,
            gap = gap,
            ringWidth = ringWidth,
        )
        return LetteringStyler.measure(image, maskOf(image, background = bubbleArgb))
    }

    @Test
    fun `a thin stroke is its own colour, not the average of it and its edge`() {
        // A two-pixel stroke of #51565F, as small-thin writes, carries three soft rings of +20 per
        // channel on each side. They sit inside DISTINCT_INK of the ink, so the cluster is the ink
        // plus its edges and the mean of it reads #60656E — 26 levels light, which is what every
        // Vietnamese line in that page was written in.
        val ink = Colors.opaque(81, 86, 95)
        val edge = Colors.opaque(101, 106, 115)
        val image = blank()
        for (index in 0 until 6) {
            val left = 40 + index * 30
            for (y in 60 until 100) {
                for (step in 0 until 3) {
                    image.set(left - 1 - step, y, edge)
                    image.set(left + 2 + step, y, edge)
                }
                for (x in left until left + 2) image.set(x, y, ink)
            }
            for (x in left - 3..left + 4) {
                for (step in 0 until 3) {
                    image.set(x, 59 - step, edge)
                    image.set(x, 100 + step, edge)
                }
            }
        }

        val style = LetteringStyler.measure(image, maskOf(image))
        val drift = Colors.distance(style.ink, ink)

        assertTrue(drift <= 4f, "the stroke was read as ${Integer.toHexString(style.ink)}, $drift off")
        assertEquals(0, style.outline, "the edge of the stroke was read as a ring")
    }

    @Test
    fun `the soft edge of thin lettering is not an outline`() {
        // Two-pixel strokes have no pixel of pure ink: the anti-aliased edge is a darker skin
        // around a light core, it wraps the core on every side, and it was lettered as a ring two
        // pixels thick. On small-thin's 11px grey captions that ring was #676B73 around #94979E —
        // a page whose lettering has no outline at all.
        val style = ringedStyle(
            bubbleArgb = Colors.opaque(246, 246, 246),
            fill = Colors.opaque(148, 151, 158),
            ring = Colors.opaque(103, 107, 115),
            glyphWidth = 2,
            glyphHeight = 20,
            gap = 6,
            ringWidth = 2,
        )

        assertEquals(0, style.outline, "the fringe of the letters was read as a ring")
        assertEquals(
            Colors.opaque(148, 151, 158),
            style.ink,
            "the core of the letters should still be the ink",
        )
    }

    @Test
    fun `lettering inside its own ring is the colour the ring encloses`() {
        // Cream lettering in a brown ring, on a bubble within a few levels of the cream: the eraser
        // never masks the fill, so the only ink measured is the ring, and the block was lettered
        // brown on brown with no outline. manhwa-pale's "Hold on to me." read #5E5249 and no ring
        // where the page has cream letters in a 4px brown ring.
        val bubble = Colors.opaque(247, 233, 220)
        val cream = Colors.opaque(240, 230, 216)
        val brown = Colors.opaque(90, 78, 68)

        val style = ringedStyle(bubble, cream, brown, glyphWidth = 8, glyphHeight = 34, gap = 6, ringWidth = 6)

        assertEquals(cream, style.ink, "the ring was read as the ink")
        assertEquals(brown, style.outline, "the ring was lost")
        assertTrue(style.outlineWidthPx >= 3f, "the ring is ${style.outlineWidthPx}px thick")
    }

    @Test
    fun `a lighter shade of solid lettering is not taken for a fill inside a ring`() {
        // Red lettering on a light panel: its anti-aliased edge is a lighter red, which closes
        // around the letters the way a ring closes around a fill. It is the same ink at a lower
        // coverage, not another colour, and reading it as a fill turned #8A3131 into #9F5B5C.
        val panel = Colors.opaque(246, 248, 251)
        val red = Colors.opaque(138, 49, 49)
        val edge = Colors.opaque(159, 91, 92)

        val style = ringedStyle(panel, edge, red, glyphWidth = 6, glyphHeight = 20, gap = 8, ringWidth = 2)

        assertEquals(edge, style.ink, "the letters' own shade should stay the ink")
        assertEquals(0, style.outline, "a lighter shade of the letters was read as a ring")
    }

    @Test
    fun `light letters in a dark ring are light with a dark outline, not dark`() {
        // The ring and the white core reach as deep as each other where the rings run together, so
        // the deepest pixel cannot tell them apart. Reading the ring as the ink drew the whole block
        // black on black: the user's "màu chữ lệch / không lấy được màu chữ gốc".
        val white = Colors.opaque(249, 249, 251)
        val black = Colors.opaque(11, 11, 13)
        val greyBubble = Colors.opaque(140, 140, 146)
        val redBubble = Colors.opaque(179, 38, 30)

        for (bubble in listOf(greyBubble, redBubble)) {
            val style = ringedStyle(bubble, white, black)

            assertEquals(white, style.ink, "the ring was read as the ink on ${Integer.toHexString(bubble)}")
            assertEquals(black, style.outline, "the ring was lost on ${Integer.toHexString(bubble)}")
            assertTrue(style.outlineShare > 0.2f, "the ring covers ${style.outlineShare} of the block")
            assertEquals(
                black,
                LetteringStyler.usableOutline(style, bubble),
                "a black ring around white letters is a border the reader can follow",
            )
        }
    }

    @Test
    fun `a ring the paper can see past is not read as the ink`() {
        // The same light letters with a thin ring: the letters stay light, the thin ring is found,
        // and the block keeps the shape the designer drew.
        val white = Colors.opaque(249, 249, 251)
        val black = Colors.opaque(11, 11, 13)
        val bubble = Colors.opaque(140, 140, 146)

        val style = ringedStyle(bubble, white, black, gap = 3, ringWidth = 4)

        assertEquals(white, style.ink)
        assertEquals(black, style.outline)
    }

    @Test
    fun `dark letters in a light ring keep their own ink`() {
        // The same design inverted: black letters carrying a white ring on a dark plate. The fill is
        // the ink inside the ring whichever way round the two colours are.
        val ink = Colors.opaque(8, 8, 12)
        val ring = Colors.opaque(246, 246, 248)
        val darkPlate = Colors.opaque(48, 48, 54)

        val style = ringedStyle(darkPlate, ink, ring)

        assertEquals(ink, style.ink, "the light ring was read as the ink")
        assertEquals(ring, style.outline, "the light ring was lost")
        assertEquals(ring, LetteringStyler.usableOutline(style, darkPlate))
    }

    @Test
    fun `plain letters with no ring are still their own ink with no outline`() {
        for (ink in listOf(Colors.opaque(20, 20, 24), Colors.opaque(176, 176, 182))) {
            val image = ArgbImage.filled(width, height, paper)
            bars(image, ink)
            val style = LetteringStyler.measure(image, maskOf(image))

            assertEquals(ink, style.ink)
            assertEquals(0, style.outline, "nothing was drawn around the letters")
        }
    }

    /**
     * A page drawn the way a comic page draws a shout: the bundled bold face, stroked with a black
     * ring and filled white, on a coloured bubble. Real anti-aliasing leaves blends of the fill and
     * its ring along every glyph, which are what the fringes below are about.
     */
    private fun renderedRingPage(bubbleArgb: Int, fillArgb: Int, ringArgb: Int): ArgbImage {
        val image = java.awt.image.BufferedImage(
            width,
            height,
            java.awt.image.BufferedImage.TYPE_INT_ARGB,
        )
        val graphics = image.createGraphics()
        graphics.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.setRenderingHint(
            java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
            java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON,
        )
        graphics.color = java.awt.Color(bubbleArgb, true)
        graphics.fillRect(0, 0, width, height)
        val face = java.awt.Font.createFont(
            java.awt.Font.TRUETYPE_FONT,
            java.io.File("../app/src/main/assets/fonts/manhwa_sans_bold.ttf"),
        )
        graphics.font = face.deriveFont(34f)
        val text = "THE GATE OPENS"
        val glyphs = graphics.font.createGlyphVector(graphics.fontRenderContext, text)
        val shape = glyphs.getOutline(
            ((width - glyphs.visualBounds.width) / 2f).toFloat(),
            (height / 2f + glyphs.visualBounds.height / 2f).toFloat(),
        )
        graphics.color = java.awt.Color(ringArgb, true)
        graphics.stroke = java.awt.BasicStroke(4.5f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
        graphics.draw(shape)
        graphics.color = java.awt.Color(fillArgb, true)
        graphics.fill(shape)
        graphics.dispose()
        val pixels = IntArray(width * height)
        image.getRGB(0, 0, width, height, pixels, 0, width)
        return ArgbImage(width, height, pixels)
    }

    @Test
    fun `a rendered ring is taken from the ring, not from the blend beside it`() {
        // The edge where the fill meets its ring is a blend of exactly those two inks, it hugs the
        // fill more closely than the ring itself, and there are as many of its pixels as there are
        // letters. Taking it as the ring drew a grey outline around a black-ringed block.
        val fill = Colors.opaque(249, 249, 251)
        val ring = Colors.opaque(11, 11, 13)
        for (bubbleArgb in listOf(Colors.opaque(140, 140, 146), Colors.opaque(179, 38, 30))) {
            val image = renderedRingPage(bubbleArgb, fill, ring)
            val box = RectI(30, 40, width - 30, height - 40)
            val region = TextRegion(id = 0, box = box, lines = listOf(TextLine(box, "TEXT")))
            val mask = com.manhwatranslate.core.erase.TextMaskBuilder().build(image, region)
            assertTrue(mask != null, "the ringed letters produced no mask")
            val style = LetteringStyler.measure(image, mask!!)

            assertTrue(
                Colors.luminance(style.ink) > 200f,
                "the letters were measured as ${Integer.toHexString(style.ink)}",
            )
            assertTrue(
                Colors.distance(style.outline, ring) <= 24f,
                "the outline came out as ${Integer.toHexString(style.outline)}, not the ring",
            )
        }
    }
}
