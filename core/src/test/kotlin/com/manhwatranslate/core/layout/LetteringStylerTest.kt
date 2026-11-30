package com.manhwatranslate.core.layout

import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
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
    private fun maskOf(image: ArgbImage, ink: Int = 0): TextMask {
        val data = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (Colors.distance(image.get(x, y), paper) >= 40f) data[y * width + x] = 1
            }
        }
        return TextMask(
            left = 0,
            top = 0,
            width = width,
            height = height,
            data = data,
            backgroundArgb = paper,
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
    fun `a neutral source ink is lettered in the standard ink and says so`() {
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

        assertTrue(palette.usedStandardInk, "the source ink was not a colour the artist chose")
        assertTrue(!palette.fellBackToAutoContrast, "nothing was dropped for being unreadable")
        assertEquals(com.manhwatranslate.core.render.RenderStyle().textColor, palette.text)
        assertEquals(style.ink, palette.measuredInk, "the report still knows what the source used")
    }

    @Test
    fun `a coloured ink the paper would swallow falls back to the standard one`() {
        // A brown-orange ink on a paper of almost the same tone: a colour worth keeping, but not
        // on this page.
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

        assertTrue(palette.fellBackToAutoContrast, "the measurement was dropped and the report says so")
        assertTrue(palette.text != style.ink, "the block is drawn in a colour that can be read")
    }
}

