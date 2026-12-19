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
    fun `ink the colour of the bubble is not a colour the artist chose`() {
        // A crimson caption on a crimson bubble, the page that came back unreadable.
        val bubble = 0xFFB01010.toInt()
        val palette = RenderPalette.forBlock(
            page(bubble),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0xFFC81818.toInt(),
        )

        assertTrue(
            Colors.contrastRatio(palette.text, bubble) >= 2f,
            "ink ${Integer.toHexString(palette.text)} on a $bubble bubble cannot be read",
        )
        assertEquals(0xFFF6F6F6.toInt(), palette.text)
    }

    @Test
    fun `a line colour too close to the paper keeps the block ink`() {
        // A pale teal reads on white only barely; the block's own ink is the safer lettering.
        val block = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), originalTextColorArgb = 0)
        val pale = 0xFF9BD8CB.toInt()

        assertEquals(block, RenderPalette.forLine(block, RenderStyle(), pale))
    }

    @Test
    fun `a line keeps the block color unless its own ink is a colour the artist chose`() {
        val block = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), originalTextColorArgb = 0)
        val crimson = 0xFFC0392B.toInt()

        assertEquals(block, RenderPalette.forLine(block, RenderStyle(), 0xFF202020.toInt()))
        assertEquals(crimson, RenderPalette.forLine(block, RenderStyle(), crimson).text)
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

    private fun inkFor(sourceInk: Int, background: Int = 0xFFFFFFFF.toInt()): Int = RenderPalette.forBlock(
        page(background),
        layout,
        RenderStyle(),
        originalTextColorArgb = sourceInk,
    ).text

    @Test
    fun `a colour the artist chose is kept, the page's own black and grey are not`() {
        val standard = RenderStyle().textColor
        val table = listOf(
            // Every one of these is visibly more colourful than the white bubble it sits on, so it
            // is a colour somebody picked and the translation is lettered in it.
            0xFFC0392B.toInt() to 0xFFC0392B.toInt(),
            0xFFD4AF37.toInt() to 0xFFD4AF37.toInt(),
            0xFF2E8B57.toInt() to 0xFF2E8B57.toInt(),
            0xFF6A4C93.toInt() to 0xFF6A4C93.toInt(),
            0xFFB03A2E.toInt() to 0xFFB03A2E.toInt(),
            0xFF6C4A94.toInt() to 0xFF6C4A94.toInt(),
            0xFF70489A.toInt() to 0xFF70489A.toInt(),
            0xFF1E5FD0.toInt() to 0xFF1E5FD0.toInt(),
            // Dark blues are colours too: this is the navy a real page was lettered in, and
            // re-lettering it in black was the bug the reader reported.
            0xFF2B488C.toInt() to 0xFF2B488C.toInt(),
            0xFF2C569E.toInt() to 0xFF2C569E.toInt(),
            0xFF2C3E8C.toInt() to 0xFF2C3E8C.toInt(),
            0xFF3A6EA5.toInt() to 0xFF3A6EA5.toInt(),
            0xFF2E4A73.toInt() to 0xFF2E4A73.toInt(),
            // Greys, near-blacks and a steel blue too colourless to be anything but the page's ink.
            0xFF7A8FA8.toInt() to standard,
            0xFF404040.toInt() to standard,
            0xFF111111.toInt() to standard,
        )
        for ((source, expected) in table) {
            assertEquals(
                expected,
                inkFor(source),
                "source ${Integer.toHexString(source)} should letter as ${Integer.toHexString(expected)}, " +
                    "chroma ${Colors.chroma(source)}, hue ${Colors.hueDegrees(source)}",
            )
        }
    }

    @Test
    fun `a tinted page lifts its lettering with it, so a cast is not a choice`() {
        // The same navy twice. On a white bubble the artist chose it; on a page whose paper is
        // tinted nearly as blue, the lettering is only blue because the page is, and it has to come
        // out in the standard ink or a reader thinks the original text is still there.
        val navy = 0xFF2E4A73.toInt()
        assertEquals(navy, inkFor(navy, background = 0xFFFFFFFF.toInt()))
        assertEquals(
            RenderStyle().textColor,
            inkFor(navy, background = 0xFFA8C0E8.toInt()),
            "a navy lifted by the page's own cast is the page's ink",
        )
        assertTrue(
            Colors.chroma(0xFFA8C0E8.toInt()) > 18f,
            "the tinted page has chroma of its own: ${Colors.chroma(0xFFA8C0E8.toInt())}",
        )
    }

    @Test
    fun `the page's own ink on a dark bubble comes out light`() {
        // A near-black and a washed-out grey: neither is a colour, so both take the standard ink,
        // which on this paper is the light one.
        assertEquals(0xFFF6F6F6.toInt(), inkFor(0xFF111111.toInt(), background = 0xFF15151B.toInt()))
        assertEquals(0xFFF6F6F6.toInt(), inkFor(0xFFEDEDED.toInt(), background = 0xFF15151B.toInt()))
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

        // A plain light grey is still the page's ink and still comes out in the standard tone.
        val grey = RenderPalette.forBlock(
            page(dark),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = 0xFFEDEDED.toInt()),
        )
        assertEquals(0xFFF6F6F6.toInt(), grey.text)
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
                assertTrue(
                    Colors.contrastRatio(palette.text, palette.backgroundArgb) >= 1.35f,
                    "$name / $source: #%08X cannot be read on #%08X".format(palette.text, palette.backgroundArgb),
                )
                if (palette.stroke != 0) {
                    assertTrue(
                        Colors.contrastRatio(palette.stroke, palette.text) >= 1.35f,
                        "$name / $source: the ring is a shade of the ink it surrounds",
                    )
                    assertTrue(
                        Colors.contrastRatio(palette.stroke, palette.backgroundArgb) >= 1.35f,
                        "$name / $source: the ring is a shade of the paper under it",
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

        // On white paper the same source is lettered in the dark standard ink, and the ring that was
        // a border around white letters is now the ink's own colour: it would only thicken them.
        val onWhite = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), 0, lettering = source)
        assertEquals(RenderStyle().textColor, onWhite.text)
        assertEquals(0, onWhite.stroke, "a black ring around black letters separates nothing")
    }

    @Test
    fun `a pale ink the paper cannot carry becomes the standard ink on every pale paper`() {
        for (paper in listOf(0xFFFFFFFF.toInt(), 0xFFF7F6F2.toInt(), 0xFFEDEDEF.toInt(), 0xFFF4E3A1.toInt())) {
            val palette = RenderPalette.forBlock(
                page(paper),
                layout,
                RenderStyle(),
                originalTextColorArgb = 0,
                lettering = LetteringStyle(ink = 0xFFFFE9A8.toInt()),
            )
            assertEquals(
                RenderStyle().textColor,
                palette.text,
                "pale yellow on #%08X has to come out in the standard ink".format(paper),
            )
        }
    }

    @Test
    fun `light source lettering on a coloured bubble stays light`() {
        // White dialogue on a dusty rose panel. Black would score a higher ratio there, but the
        // artist lettered the bubble light and the translation is lettered light too.
        val rose = 0xFFC97E8E.toInt()
        val palette = RenderPalette.forBlock(
            page(rose),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = 0xFFFFFFFF.toInt()),
        )

        assertEquals(0xFFF6F6F6.toInt(), palette.text)
    }

    @Test
    fun `a washed out pale ink on white paper still lands on the dark ink`() {
        val palette = RenderPalette.forBlock(
            page(0xFFFFFFFF.toInt()),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = LetteringStyle(ink = 0xFFB0B0B0.toInt()),
        )

        assertEquals(RenderStyle().textColor, palette.text, "a pale ink cannot choose the light tone on white paper")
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
        val gold = 0xFFD4AF37.toInt()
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
