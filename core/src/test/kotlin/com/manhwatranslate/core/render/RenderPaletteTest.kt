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
    fun `colours the artist chose are kept, the source's own dark inks are not`() {
        val standard = RenderStyle().textColor
        val table = listOf(
            // A colour the artist chose is lettered in; the page's ordinary ink is not.
            0xFFC0392B.toInt() to 0xFFC0392B.toInt(),
            0xFFD4AF37.toInt() to 0xFFD4AF37.toInt(),
            0xFF2E8B57.toInt() to 0xFF2E8B57.toInt(),
            0xFF6A4C93.toInt() to 0xFF6A4C93.toInt(),
            0xFFB03A2E.toInt() to 0xFFB03A2E.toInt(),
            // At the boundary: moderate chroma inside the blue band is the page's own ink, and it
            // has to go black even though it is a pleasant blue.
            0xFF2B488C.toInt() to standard,
            0xFF2C569E.toInt() to standard,
            0xFF2C3E8C.toInt() to standard,
            0xFF3A6EA5.toInt() to standard,
            0xFF7A8FA8.toInt() to standard,
            0xFF404040.toInt() to standard,
            0xFF111111.toInt() to standard,
            // Moderate chroma just past the band is a purple somebody meant.
            0xFF6C4A94.toInt() to 0xFF6C4A94.toInt(),
            0xFF70489A.toInt() to 0xFF70489A.toInt(),
            // Unmistakable chroma wins over the hue band, so a royal blue stays royal blue.
            0xFF1E5FD0.toInt() to 0xFF1E5FD0.toInt(),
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
    fun `the boundary between page ink and chosen ink is measured, not assumed`() {
        // The two sides of the decision, named: a blue dark enough to be the page's own lettering
        // and a purple light enough to be grey-ish but meant. Their chroma is what separates them,
        // and it sits far apart — 45 against 47 with the hue band between.
        assertTrue(Colors.chroma(0xFF2C569E.toInt()) < 50f, "the borderline blue is moderate chroma")
        assertTrue(Colors.chroma(0xFF1E5FD0.toInt()) > 60f, "the royal blue is unmistakable chroma")
        assertEquals(RenderStyle().textColor, inkFor(0xFF2C569E.toInt()))
        assertEquals(0xFF1E5FD0.toInt(), inkFor(0xFF1E5FD0.toInt()))
        assertEquals(0xFF6C4A94.toInt(), inkFor(0xFF6C4A94.toInt()))
    }

    @Test
    fun `the same ink on a dark bubble comes out white`() {
        assertEquals(0xFFF6F6F6.toInt(), inkFor(0xFF2B488C.toInt(), background = 0xFF15151B.toInt()))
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

        val navyGradient = paletteWith(
            LetteringStyle(
                ink = 0xFF2B488C.toInt(),
                gradient = InkGradient(
                    dx = 0f,
                    dy = 1f,
                    stops = listOf(InkStop(0f, 0xFF2B488C.toInt()), InkStop(1f, 0xFF4A6B9A.toInt())),
                ),
            ),
        )
        assertEquals(null, navyGradient.gradient, "a navy gradient is the source's ink, not a design")
        assertEquals(RenderStyle().textColor, navyGradient.text)
        assertTrue(navyGradient.usedStandardInk)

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

    @Test
    fun `white lettering on a mid-tone panel keeps its light colour`() {
        val midBlue = 0xFF5D89B3.toInt() // luminance ~ 132 (between 118 and 210)
        val style = LetteringStyle(ink = 0xFFFFFFFF.toInt(), outline = 0xFF141414.toInt())
        val palette = RenderPalette.forBlock(
            page(midBlue),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0xFFFFFFFF.toInt(),
            lettering = style,
        )
        assertEquals(0xFFFFFFFF.toInt(), palette.text)
    }

    @Test
    fun `mixed light-to-vivid gradient keeps its gradient instead of flattening`() {
        val mixed = LetteringStyle(
            ink = 0xFFE63946.toInt(),
            gradient = InkGradient(
                dx = 0f,
                dy = 1f,
                stops = listOf(InkStop(0f, 0xFFFFF5F5.toInt()), InkStop(1f, 0xFFC0392B.toInt())),
            ),
        )
        val palette = RenderPalette.forBlock(
            page(0xFF202020.toInt()),
            layout,
            RenderStyle(),
            originalTextColorArgb = 0,
            lettering = mixed,
        )
        assertEquals(2, palette.gradient?.stops?.size)
    }
}
