package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A bubble whose lines sit on two grounds is the case that used to come back as a flat patch: the
 * top line on the white page, the bottom on a shaded panel. The fill has to follow each line's own
 * ground, not one median for the block.
 */
class LineGradientFillTest {

    private val white = Colors.opaque(252, 252, 252)
    private val panel = Colors.opaque(170, 150, 155)

    private fun page(): ArgbImage {
        val image = ArgbImage.filled(200, 120, white)
        for (y in 60 until 120) {
            for (x in 0 until 200) image.set(x, y, panel)
        }
        return image
    }

    private fun mask(first: RectI, second: RectI): TextMask {
        val width = 200
        val height = 120
        val data = ByteArray(width * height)
        for (box in listOf(first, second)) {
            for (y in box.top until box.bottom) {
                for (x in box.left until box.right) data[y * width + x] = 1
            }
        }
        return TextMask(
            left = 0,
            top = 0,
            width = width,
            height = height,
            data = data,
            backgroundArgb = white,
            backgroundContrast = 40f,
            lineTints = listOf(LineTint(first, white), LineTint(second, panel)),
            lineBoxes = listOf(first, second),
        )
    }

    @Test
    fun `the lower line takes its panel's tone instead of the page's white`() {
        val page = page()
        val upper = RectI(20, 20, 180, 40)
        val lower = RectI(20, 75, 180, 95)
        TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(page, mask(upper, lower))

        val upperColour = page.get(100, 30)
        val lowerColour = page.get(100, 85)
        assertTrue(Colors.luminance(upperColour) > 240f, "the upper line left the page white")
        assertEquals(panel, lowerColour, "the lower line took the page's white instead of the panel")
    }

    @Test
    fun `a glyph outside every line box is filled with the nearest line's ground`() {
        val page = page()
        val upper = RectI(20, 20, 180, 40)
        val lower = RectI(20, 75, 180, 95)
        val mask = mask(upper, lower)
        // A leading "I" OCR left outside the line box is still in the mask.
        mask.data[30 * 200 + 10] = 1
        page.set(10, 30, Colors.opaque(12, 12, 12))
        TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(page, mask)

        assertTrue(
            Colors.luminance(page.get(10, 30)) > 240f,
            "the glyph outside the line box was left dark: #%08X".format(page.get(10, 30)),
        )
    }

    @Test
    fun `the fill does not stop at the bottom of one line`() {
        val page = page()
        val upper = RectI(20, 20, 180, 40)
        val lower = RectI(20, 75, 180, 95)
        TextEraser(EraseOptions(mode = EraseMode.SOLID)).erase(page, mask(upper, lower))

        for (y in lower.top until lower.bottom) {
            for (x in lower.left until lower.right) {
                assertTrue(Colors.luminance(page.get(x, y)) < 235f, "page white survived at ($x,$y)")
            }
        }
    }
}
