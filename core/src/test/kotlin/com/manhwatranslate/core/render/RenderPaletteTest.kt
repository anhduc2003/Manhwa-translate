package com.manhwatranslate.core.render

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.InkGradient
import com.manhwatranslate.core.layout.InkStop
import com.manhwatranslate.core.layout.LetteringStyle
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.layout.TextLayoutEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RenderPaletteTest {

    private companion object {
        /** The floor a small block is drawn to, as the palette applies it. */
        const val SMALL_TEXT_FLOOR = 4.5f
    }

    private val layout = TextLayoutEngine(FakeMonospaceMeasurer()).layout("Xin chào", RectI(10, 10, 90, 50))

    private fun page(color: Int) = ArgbImage(100, 60, IntArray(100 * 60) { color })

    @Test
    fun `dark bubbles get light text`() {
        val palette = RenderPalette.forBlock(page(0xFF15151B.toInt()), layout, RenderStyle(), originalTextColorArgb = 0)

        assertEquals(0xFFF6F6F6.toInt(), palette.text)
    }

    @Test
    fun `white bubbles keep the configured dark text`() {
        val style = RenderStyle()
        val palette = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, style, originalTextColorArgb = 0)

        assertEquals(style.textColor, palette.text)
    }

    @Test
    fun `vivid lettering keeps its own color on a plain bubble`() {
        val red = 0xFFC82020.toInt()
        val palette = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), originalTextColorArgb = red)

        assertEquals(red, palette.text)
    }

    @Test
    fun `an ink the colour of its own bubble is moved just enough to read, keeping its hue`() {
        // A crimson caption on a crimson bubble: still the artist's colour, so it is lifted along
        // its own lightness until it reads instead of being swapped for this app's off-white.
        val bubble = 0xFFB01010.toInt()
        val crimson = 0xFFC81818.toInt()
        val palette = RenderPalette.forBlock(
            page(bubble),
            layout,
            RenderStyle(),
            originalTextColorArgb = crimson,
        )

        assertTrue(
            Colors.contrastRatio(palette.text, bubble) >= 4.5f,
            "ink ${Integer.toHexString(palette.text)} on a $bubble bubble still cannot be read",
        )
        assertTrue(
            Colors.red(palette.text) > Colors.green(palette.text) && Colors.red(palette.text) > Colors.blue(palette.text),
            "the ink is still a red: ${Integer.toHexString(palette.text)}",
        )
    }

    @Test
    fun `a line colour too close to the paper is darkened, not dropped`() {
        // A pale teal on white: the line's own colour is the artist's, so it is darkened until it
        // reads rather than re-lettered in the block's ink.
        val block = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), originalTextColorArgb = 0)
        val pale = 0xFF9BD8CB.toInt()
        val line = RenderPalette.forLine(block, RenderStyle(), pale)

        assertTrue(
            Colors.contrastRatio(line.text, block.backgroundArgb) >= block.contrastFloor,
            "the line still cannot be read: ${Integer.toHexString(line.text)}",
        )
        assertTrue(Colors.green(line.text) > Colors.red(line.text), "the line is still a teal")
    }

    @Test
    fun `a line's own ink from the source is drawn as it is when it reads`() {
        val block = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), originalTextColorArgb = 0)
        val crimson = 0xFFC0392B.toInt()

        assertEquals(0xFF202020.toInt(), RenderPalette.forLine(block, RenderStyle(), 0xFF202020.toInt()).text)
        assertEquals(crimson, RenderPalette.forLine(block, RenderStyle(), crimson).text)
        assertEquals(block, RenderPalette.forLine(block, RenderStyle(), originalTextColorArgb = 0))
    }

    private fun pageWithShadow() = LetteringStyle(
        // A colour the palette is willing to keep, so the measured style — shadow included — is used.
        ink = 0xFFC0392B.toInt(),
        shadow = com.manhwatranslate.core.layout.ShadowStyle(
            offsetX = 3f,
            offsetY = 5f,
            spreadPx = 4f,
            argb = 0xFF6E6E70.toInt(),
        ),
    )

    private fun shadowAt(sourceSize: Float, drawnSize: Float) = RenderPalette.forBlock(
        page(0xFFFFFFFF.toInt()),
        layout.copy(textSizePx = drawnSize),
        RenderStyle(),
        originalTextColorArgb = 0,
        lettering = pageWithShadow(),
        sourceTextSizePx = sourceSize,
    ).shadowStyle

    @Test
    fun `the shadow scales with the size the block is drawn at`() {
        // The measurement is in source pixels; a block set smaller keeps a smaller shadow.
        val smaller = shadowAt(sourceSize = 30f, drawnSize = 18f)
        assertNotNull(smaller)
        assertEquals(3f * 0.6f, smaller!!.offsetX, 0.01f)
        assertEquals(5f * 0.6f, smaller.offsetY, 0.01f)
        assertEquals(4f * 0.6f, smaller.spreadPx, 0.01f)

        val larger = shadowAt(sourceSize = 30f, drawnSize = 48f)
        assertNotNull(larger)
        assertEquals(3f * 1.6f, larger!!.offsetX, 0.01f)
        assertEquals(5f * 1.6f, larger.offsetY, 0.01f)
        assertEquals(4f * 1.6f, larger.spreadPx, 0.01f)

        // Drawn at the source's own size, nothing moves.
        val same = shadowAt(sourceSize = 30f, drawnSize = 30f)
        assertNotNull(same)
        assertEquals(3f, same!!.offsetX, 0.001f)
        assertEquals(5f, same.offsetY, 0.001f)
        assertEquals(4f, same.spreadPx, 0.001f)

        // A source size nobody measured keeps the shadow as it was measured.
        val unmeasured = shadowAt(sourceSize = 0f, drawnSize = 18f)
        assertNotNull(unmeasured)
        assertEquals(3f, unmeasured!!.offsetX, 0.001f)
    }

    private fun inkFor(
        sourceInk: Int,
        background: Int = 0xFFFFFFFF.toInt(),
        textSizePx: Float = layout.textSizePx,
    ): Int = RenderPalette.forBlock(
        page(background),
        layout.copy(textSizePx = textSizePx),
        RenderStyle(),
        originalTextColorArgb = sourceInk,
    ).text

    @Test
    fun `every measured ink that reads is drawn exactly as the artist set it`() {
        // Colours, navy, greys and near-blacks alike: the page's ink is the page's, so a translation
        // is lettered in it and not in this app's own black.
        val table = listOf(
            0xFFC0392B.toInt(),
            0xFF6A4C93.toInt(),
            0xFFB03A2E.toInt(),
            0xFF1E5FD0.toInt(),
            0xFF2B488C.toInt(),
            0xFF2C569E.toInt(),
            0xFF3A6EA5.toInt(),
            0xFF2E4A73.toInt(),
            0xFF404040.toInt(),
            0xFF111111.toInt(),
        )
        for (source in table) {
            assertEquals(
                source,
                inkFor(source),
                "source ${Integer.toHexString(source)} should be drawn as it is, " +
                    "contrast ${Colors.contrastRatio(source, 0xFFFFFFFF.toInt())}",
            )
        }
    }

    @Test
    fun `an ink is moved only as far as the floor demands`() {
        // The move is minimal in lightness: the drawn ink sits on the contrast floor, not below it
        // and no further below than the rounding of a colour can help.
        val white = 0xFFFFFFFF.toInt()
        val pale = 0xFFE8C0A0.toInt()
        val drawn = inkFor(pale, background = white)
        val floor = RenderPaletteTest.SMALL_TEXT_FLOOR
        val target = (1.05f / floor) - 0.05f

        assertTrue(Colors.contrastRatio(drawn, white) >= floor, "the ink has to read")
        assertEquals(
            target,
            Colors.relativeLuminance(drawn),
            0.02f,
            "the ink was moved past the floor: #%08X".format(drawn),
        )
    }

    @Test
    fun `the floor only drops for lettering the size of a caption`() {
        assertEquals(4.5f, TextPalette.contrastFloorAt(19f))
        assertEquals(3.0f, TextPalette.contrastFloorAt(TextPalette.LARGE_TEXT_PX))
        assertEquals(3.0f, TextPalette.contrastFloorAt(42f))
    }

    @Test
    fun `the same ink is moved for small lettering and kept for large`() {
        // A mid grey reads at 3.28 on white: enough for lettering 18 pt and up, not enough for
        // ordinary text. The floor is what changes the drawing, not the ink.
        val grey = 0xFF8E8E8E.toInt()
        val small = inkFor(grey, textSizePx = 19f)
        val large = inkFor(grey, textSizePx = 26f)

        assertEquals(grey, large, "a large block keeps the page's grey")
        assertTrue(small != grey, "a small block moves it")
        assertTrue(
            Colors.contrastRatio(small, 0xFFFFFFFF.toInt()) >= TextPalette.SMALL_TEXT_CONTRAST,
            "and moves it all the way to the small-text floor: #%08X".format(small),
        )
    }

    @Test
    fun `only a block with no measured ink falls back to this app's ink`() {
        val white = RenderPalette.forBlock(
            page(0xFFFFFFFF.toInt()),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = null,
        )
        assertEquals(0xFF101010.toInt(), white.text)
        assertTrue(!white.usedStandardInk, "nothing was measured, so nothing was replaced")

        val dark = RenderPalette.forBlock(
            page(0xFF15151B.toInt()),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = null,
        )
        assertEquals(0xFFF6F6F6.toInt(), dark.text)
    }

    @Test
    fun `an ink too pale to read on white is darkened until it reads, keeping its hue`() {
        // Gold, sea green and steel blue on a white bubble are all below the floor: each is moved
        // along its own lightness and comes out the same colour, only darker.
        val table = listOf(0xFFD4AF37.toInt(), 0xFF2E8B57.toInt(), 0xFF7A8FA8.toInt())
        for (source in table) {
            val drawn = inkFor(source)
            assertTrue(
                Colors.contrastRatio(drawn, 0xFFFFFFFF.toInt()) >= 4.5f,
                "source ${Integer.toHexString(source)} drew ${Integer.toHexString(drawn)} and still cannot be read",
            )
            assertTrue(
                Colors.distance(drawn, source) in 0.5f..160f,
                "the ink is the source colour, only darkened as far as the floor asks: ${Integer.toHexString(drawn)}",
            )
            val hueDrift = kotlin.math.abs(Colors.hueDegrees(drawn) - Colors.hueDegrees(source))
            assertTrue(
                hueDrift < 3f || Colors.chroma(source) < 12f,
                "the hue was kept: ${Colors.hueDegrees(drawn)} vs ${Colors.hueDegrees(source)}",
            )
        }
    }

    @Test
    fun `a page cast does not repaint the lettering`() {
        // The same navy twice: on a white bubble and on a page whose paper is tinted nearly as blue.
        // Either way the artist lettered navy, and the translation is lettered navy.
        val navy = 0xFF2E4A73.toInt()
        assertEquals(navy, inkFor(navy, background = 0xFFFFFFFF.toInt()))
        assertEquals(navy, inkFor(navy, background = 0xFFA8C0E8.toInt()), "the cast is the page's, not the ink's")
        assertTrue(
            Colors.chroma(0xFFA8C0E8.toInt()) > 18f,
            "the tinted page has chroma of its own: ${Colors.chroma(0xFFA8C0E8.toInt())}",
        )
    }

    @Test
    fun `a dark ink on a dark bubble is lifted until it reads, keeping its tone`() {
        // A near-black lifted along its own lightness until it reads; a light grey that already
        // reads is left exactly as the artist set it.
        val lifted = inkFor(0xFF111111.toInt(), background = 0xFF15151B.toInt())
        assertTrue(
            Colors.contrastRatio(lifted, 0xFF15151B.toInt()) >= 4.5f,
            "the lifted ink still cannot be read: ${Integer.toHexString(lifted)}",
        )
        assertTrue(Colors.distance(lifted, 0xFF111111.toInt()) > 60f, "the ink was lifted, not kept dark")
        assertEquals(0xFFEDEDED.toInt(), inkFor(0xFFEDEDED.toInt(), background = 0xFF15151B.toInt()))
    }

    @Test
    fun `a coloured gradient keeps its stops, a neutral one flattens to the standard ink`() {
        fun paletteWith(lettering: LetteringStyle) = RenderPalette.forBlock(
            page(0xFFFFFFFF.toInt()),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = lettering,
        )

        val gold = paletteWith(
            LetteringStyle(
                ink = 0xFFFEA050.toInt(),
                gradient = InkGradient(
                    dx = 0f,
                    dy = 1f,
                    stops = listOf(InkStop(0f, 0xFFFCCF79.toInt()), InkStop(1f, 0xFFFE8437.toInt())),
                ),
            ),
        )
        assertEquals(2, gold.gradient?.stops?.size, "a gold gradient is a design and survives")

        val blueGradient = paletteWith(
            LetteringStyle(
                ink = 0xFF2B488C.toInt(),
                gradient = InkGradient(
                    dx = 0f,
                    dy = 1f,
                    stops = listOf(InkStop(0f, 0xFF2B488C.toInt()), InkStop(1f, 0xFF4A6B9A.toInt())),
                ),
            ),
        )
        assertEquals(2, blueGradient.gradient?.stops?.size, "a blue lettering gradient is a design too")

        val greyGradient = paletteWith(
            LetteringStyle(
                ink = 0xFF404040.toInt(),
                gradient = InkGradient(
                    dx = 0f,
                    dy = 1f,
                    stops = listOf(InkStop(0f, 0xFF202020.toInt()), InkStop(1f, 0xFF808080.toInt())),
                ),
            ),
        )
        assertEquals(null, greyGradient.gradient, "a grey gradient is shading, not a design")
    }

    private fun paletteWith(lettering: LetteringStyle?, originalTextColorArgb: Int = 0) =
        RenderPalette.forBlock(
            page(0xFFFFFFFF.toInt()),
            layout,
            RenderStyle(),
            originalTextColorArgb = originalTextColorArgb,
            lettering = lettering,
        )

    @Test
    fun `a source with no outline is lettered without an invented one`() {
        // Pure black on a white bubble: the page's own ink. The old palette drew a white ring around
        // it, which is invisible on white paper and eats the counters of every small letter.
        val palette = paletteWith(LetteringStyle(ink = 0xFF101010.toInt()))

        assertEquals(RenderStyle().textColor, palette.text)
        assertEquals(0, palette.stroke)
        assertEquals(0f, palette.strokeScale, 0.001f)
    }

    @Test
    fun `an outline the colour of its ink is not drawn`() {
        // The reader's block: dark red letters with a dark red ring. Drawing that ring adds its
        // width to every glyph, which is the "black text with a black outline" that reads too heavy.
        val palette = paletteWith(
            LetteringStyle(ink = 0xFFC0392B.toInt(), outline = 0xFFB0301F.toInt()),
        )

        assertEquals(0xFFC0392B.toInt(), palette.text, "the artist's ink is still kept")
        assertEquals(0, palette.stroke, "a ring that is a shade of the ink is not a ring")
        assertEquals(0f, palette.strokeScale, 0.001f)
    }

    @Test
    fun `an outline the colour of the paper is not drawn`() {
        val palette = paletteWith(
            LetteringStyle(ink = 0xFFC0392B.toInt(), outline = 0xFFFAFAFA.toInt()),
        )

        assertEquals(0, palette.stroke, "a ring nobody can see only thickens the letters")
    }

    @Test
    fun `a source outline that does separate the letters is kept at its measured weight`() {
        val black = 0xFF101010.toInt()
        val palette = paletteWith(LetteringStyle(ink = 0xFFC0392B.toInt(), outline = black))

        assertEquals(black, palette.stroke)
        assertEquals(1f, palette.strokeScale, 0.001f)
    }

    @Test
    fun `a light grey source outline on a light grey bubble is not drawn`() {
        val greyPage = page(0xFFEDEDED.toInt())
        val palette = RenderPalette.forBlock(
            greyPage,
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = 0xFFC0392B.toInt(), outline = 0xFFDCDCDC.toInt()),
        )

        assertEquals(0, palette.stroke, "a ring a shade off the bubble cannot be seen")
    }

    @Test
    fun `a source ring that separates the ink from the art survives near the paper`() {
        // lettering-over-art #3: gold letters with a brown 7px ring on grey artwork. The ring is
        // the only thing separating the gold from the page, but it is close to the paper in
        // luminance — the palette used to call it invisible and letter the block bare.
        val gold = 0xFFF7CC47.toInt()
        val brown = 0xFF554119.toInt()
        val grey = 0xFF525153.toInt()
        val palette = RenderPalette.forBlock(
            page(grey),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = gold, outline = brown, outlineWidthPx = 7f),
        )

        assertEquals(gold, palette.text)
        assertEquals(brown, palette.stroke, "the ring still writes a warm line between the ink and the grey")
        assertEquals(1f, palette.strokeScale, 0.001f)
    }

    @Test
    fun `a cream tone the artist lettered a dark panel with is kept`() {
        // styled-title #4/#5: cream lettering on a dark panel is the artist's colour, not the
        // page's ordinary ink. Re-lettering it in this app's off-white lost the warmth.
        val cream = 0xFFE2DCCC.toInt()
        val dark = 0xFF23222A.toInt()
        val palette = RenderPalette.forBlock(
            page(dark),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = cream),
        )

        assertEquals(cream, palette.text)

        // A plain light grey that reads on the panel is the page's ink too, drawn as measured.
        val grey = RenderPalette.forBlock(
            page(dark),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = 0xFFEDEDED.toInt()),
        )
        assertEquals(0xFFEDEDED.toInt(), grey.text)
    }

    @Test
    fun `as picked, black text is never ringed in black`() {
        // Automatic contrast off, with the black-on-black pair the app used to hand the palette.
        val fixed = RenderStyle(
            autoContrast = false,
            textColor = 0xFF101010.toInt(),
            strokeColor = 0xFF0A0A0A.toInt(),
        )
        val palette = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, fixed, originalTextColorArgb = 0)

        assertEquals(fixed.textColor, palette.text, "the reader's ink is kept")
        assertEquals(0f, palette.strokeScale, 0.001f, "the reader's ring is dropped rather than fattened")
    }

    @Test
    fun `every kind of paper gets readable lettering and no ring that would not show`() {
        // The papers a manhwa page actually uses, and the ink an artist letters each of them with.
        // What is asserted for all of them: the drawn ink can be read on the paper it lands on, and
        // any ring that survives is visible against both the ink it surrounds and that paper.
        val papers = listOf(
            "trắng" to 0xFFFFFFFF.toInt(),
            "trắng ngà" to 0xFFF7F6F2.toInt(),
            "xám rất nhạt" to 0xFFEDEDEF.toInt(),
            "xám trung" to 0xFF8C8C90.toInt(),
            "xám đậm" to 0xFF2B2B31.toInt(),
            "đen" to 0xFF0E0E12.toInt(),
            "navy" to 0xFF1B2A4A.toInt(),
            "hồng nhạt" to 0xFFF6D6DE.toInt(),
            "hồng đậm" to 0xFFC97E8E.toInt(),
            "đỏ" to 0xFFB3261E.toInt(),
            "vàng" to 0xFFF4E3A1.toInt(),
            "xanh lá" to 0xFF2E8B57.toInt(),
            "tím" to 0xFF6D4B9C.toInt(),
        )
        for ((name, paper) in papers) {
            val page = page(paper)
            val dark = RenderPalette.forBlock(page, layout, RenderStyle(), originalTextColorArgb = 0)
            val light = RenderPalette.forBlock(
                page,
                layout,
                RenderStyle(),
                originalTextColorArgb = 0,
                lettering = LetteringStyle(ink = 0xFFFDFDFD.toInt()),
            )
            for ((source, palette) in listOf("giấy" to dark, "chữ sáng" to light)) {
                // The guarantee the policy makes: whatever ink was measured, what is drawn reads
                // on the paper it lands on.
                assertTrue(
                    Colors.contrastRatio(palette.text, palette.backgroundArgb) >= palette.contrastFloor,
                    "$name / $source: #%08X reads at %.2f on #%08X, under the %.1f floor".format(
                        palette.text,
                        Colors.contrastRatio(palette.text, palette.backgroundArgb),
                        palette.backgroundArgb,
                        palette.contrastFloor,
                    ),
                )
                if (palette.stroke != 0) {
                    assertTrue(
                        Colors.contrastRatio(palette.stroke, palette.text) >= 1.35f,
                        "$name / $source: the ring is a shade of the ink it surrounds",
                    )
                    assertTrue(
                        Colors.contrastRatio(palette.stroke, palette.backgroundArgb) >= 1.35f ||
                            Colors.distance(palette.stroke, palette.backgroundArgb) >= 40f,
                        "$name / $source: the ring cannot be seen on the paper under it",
                    )
                }
            }
        }
    }

    @Test
    fun `a ring the source drew survives where it still separates the ink`() {
        val red = 0xFFB3261E.toInt()
        val black = 0xFF180A0A.toInt()
        // White letters ringed in black, the way a coloured panel is lettered.
        val source = LetteringStyle(ink = 0xFFFDFDFD.toInt(), outline = black)

        val onRed = RenderPalette.forBlock(page(red), layout, RenderStyle(), 0, lettering = source)
        assertEquals(black, onRed.stroke, "a black ring around white letters on a red bubble is a design")

        // On white paper the same white ink is darkened until it reads, and the ring that was a
        // border around white letters is now a shade of the ink: it would only thicken them.
        val onWhite = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), 0, lettering = source)
        assertTrue(Colors.contrastRatio(onWhite.text, 0xFFFFFFFF.toInt()) >= 4.5f)
        // The ring reads here only because the ink was darkened: a black ring around a near-black
        // ink is that ink drawn twice, and the palette drops it.
        if (onWhite.stroke != 0) {
            assertTrue(
                Colors.contrastRatio(onWhite.stroke, onWhite.text) >= 2f,
                "the surviving ring is a shade of the ink",
            )
        }
    }

    @Test
    fun `dark letters ringed in white on a dark sign keep their ink and ring`() {
        val paper = 0xFF454552.toInt()
        val ink = 0xFF090909.toInt()
        val outline = 0xFFF9F9F9.toInt()
        val palette = RenderPalette.forBlock(
            page(paper),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = ink, outline = outline),
        )

        assertEquals(ink, palette.text, "the white ring carries the contrast, so the dark fill stays")
        assertEquals(outline, palette.stroke)
        assertEquals(ink, RenderPalette.forLine(palette, RenderStyle(), ink).text)
    }

    @Test
    fun `a pale ink the paper cannot carry is darkened on every pale paper, keeping its yellow`() {
        for (paper in listOf(0xFFFFFFFF.toInt(), 0xFFF7F6F2.toInt(), 0xFFEDEDEF.toInt(), 0xFFF4E3A1.toInt())) {
            val palette = RenderPalette.forBlock(
                page(paper),
                layout,
                RenderStyle(),
                originalTextColorArgb = 0,
                lettering = LetteringStyle(ink = 0xFFFFE9A8.toInt()),
            )
            assertTrue(
                Colors.contrastRatio(palette.text, paper) >= palette.contrastFloor,
                "pale yellow on #%08X still cannot be read: #%08X".format(paper, palette.text),
            )
            assertTrue(
                Colors.red(palette.text) >= Colors.blue(palette.text) && Colors.green(palette.text) >= Colors.blue(palette.text),
                "the ink is still a yellow on #%08X: #%08X".format(paper, palette.text),
            )
        }
    }

    @Test
    fun `light source lettering on a dark panel is kept exactly, and lifted only where it must be`() {
        // White dialogue on a dusty rose panel: large lettering clears the lower floor and is left
        // exactly as the artist set it; small lettering is lifted just far enough to read.
        val rose = 0xFFC97E8E.toInt()
        val large = RenderPalette.forBlock(
            page(rose),
            layout.copy(textSizePx = 30f),
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = 0xFFFFFFFF.toInt()),
        )
        assertEquals(0xFFFFFFFF.toInt(), large.text, "large white lettering on the rose panel is kept")
        assertTrue(Colors.contrastRatio(large.text, rose) >= 3f)

        val small = RenderPalette.forBlock(
            page(rose),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = 0xFFFFFFFF.toInt()),
        )
        assertTrue(
            Colors.contrastRatio(small.text, rose) >= small.contrastFloor,
            "small white lettering has to be moved to read: #%08X".format(small.text),
        )
    }

    @Test
    fun `a washed out pale ink on white paper is darkened, and stays grey`() {
        val palette = RenderPalette.forBlock(
            page(0xFFFFFFFF.toInt()),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = 0xFFB0B0B0.toInt()),
        )

        assertTrue(
            Colors.contrastRatio(palette.text, 0xFFFFFFFF.toInt()) >= palette.contrastFloor,
            "the ink still cannot be read: #%08X".format(palette.text),
        )
        assertEquals(Colors.red(palette.text), Colors.green(palette.text), "a grey stays grey")
        assertEquals(Colors.green(palette.text), Colors.blue(palette.text), "a grey stays grey")
    }

    @Test
    fun `a default shadow is not drawn under the ink it matches`() {
        // The style's black drop shadow under near-black letters is the ink drawn twice, a pixel
        // and a half down: it only thickens the block, so it is dropped.
        val palette = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), originalTextColorArgb = 0)

        assertEquals(0, palette.shadow, "a black shadow under black ink separates nothing")
    }

    @Test
    fun `a default shadow is kept over an ink it separates from`() {
        val gold = 0xFFC0392B.toInt()
        val palette = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), originalTextColorArgb = gold)

        assertEquals(gold, palette.text)
        assertEquals(RenderStyle().shadowColor, palette.shadow, "a black shadow lifts gold lettering off white paper")
    }

    @Test
    fun `a shadow the reader turned off is not drawn even when the source had one`() {
        // The shadow switch in the reader's settings is the reader's, not the artwork's: a page
        // whose original lettering had a drop shadow still comes out flat when shadows are off.
        val measured = LetteringStyle(
            ink = 0xFFC0392B.toInt(),
            shadow = com.manhwatranslate.core.layout.ShadowStyle(
                offsetX = 3f,
                offsetY = 5f,
                spreadPx = 4f,
                argb = 0xFF6E6E70.toInt(),
            ),
        )
        val palette = RenderPalette.forBlock(
            page(0xFFFFFFFF.toInt()),
            layout,
            RenderStyle(shadowEnabled = false),
            originalTextColorArgb = 0,
            lettering = measured,
        )

        assertEquals(0, palette.shadow, "the reader switched every shadow off")
        assertEquals(null, palette.shadowStyle, "a shadow the block does not draw is not handed to the compositor")
    }

    @Test
    fun `a measured shadow is kept when the reader left shadows on`() {
        val measured = LetteringStyle(
            ink = 0xFFC0392B.toInt(),
            shadow = com.manhwatranslate.core.layout.ShadowStyle(
                offsetX = 3f,
                offsetY = 5f,
                spreadPx = 4f,
                argb = 0xFF6E6E70.toInt(),
            ),
        )
        val palette = RenderPalette.forBlock(
            page(0xFFFFFFFF.toInt()),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = measured,
        )

        assertEquals(0xFF6E6E70.toInt(), palette.shadow)
        assertNotNull(palette.shadowStyle)
    }

    @Test
    fun `a box that reaches over a dark border still letters on the bubble`() {
        // Three quarters bubble, one quarter black border: the average of the box is a grey nothing
        // on the page has, and ink chosen for that grey comes out light where the bubble is white.
        val page = ArgbImage(100, 60, IntArray(100 * 60) { index ->
            val x = index % 100
            if (x < 75) 0xFFFFFFFF.toInt() else 0xFF101010.toInt()
        })
        val palette = RenderPalette.forBlock(page, layout, RenderStyle(), originalTextColorArgb = 0)

        assertEquals(RenderStyle().textColor, palette.text, "the bubble is white, so the ink is dark")
        assertTrue(Colors.distance(palette.backgroundArgb, 0xFFFFFFFF.toInt()) < 24f, "paper brought along: ${palette.backgroundArgb}")
    }

    @Test
    fun `a dyed gradient that shifts by a few dozen levels survives`() {
        val palette = RenderPalette.forBlock(
            page(0xFFFFFFFF.toInt()),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(
                ink = 0xFF345082.toInt(),
                gradient = InkGradient(
                    dx = 0f,
                    dy = 1f,
                    stops = listOf(InkStop(0f, 0xFF4A6FA8.toInt()), InkStop(1f, 0xFF1E325C.toInt())),
                ),
            ),
        )

        assertEquals(2, palette.gradient?.stops?.size, "a navy shade is design, not noise")
        assertEquals(0xFF4A6FA8.toInt(), palette.gradient?.stops?.first()?.argb)
    }

    @Test
    fun `a line takes the block's ring only when the ring separates it`() {
        val block = TextPalette(
            text = 0xFFC0392B.toInt(),
            stroke = 0xFF101010.toInt(),
            shadow = 0,
            strokeScale = 1f,
            backgroundArgb = 0xFFFFFFFF.toInt(),
        )
        val crimsonLine = RenderPalette.forLine(block, RenderStyle(), 0xFF1E5FD0.toInt())
        assertEquals(0xFF101010.toInt(), crimsonLine.stroke, "a black ring still separates a royal blue")

        val ringFree = block.copy(stroke = 0, strokeScale = 0f)
        val line = RenderPalette.forLine(ringFree, RenderStyle(), 0xFF1E5FD0.toInt())
        assertEquals(0f, line.strokeScale, 0.001f, "a block with no ring does not grow one on one line")
        assertEquals(0, line.stroke)
    }
}
