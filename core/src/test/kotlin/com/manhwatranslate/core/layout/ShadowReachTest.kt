package com.manhwatranslate.core.layout

import com.manhwatranslate.core.erase.InkMetrics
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
 * Where a drop shadow stops being a shadow.
 *
 * A real three-line bubble measured its next line as a shadow 46 px below the fill, and the renderer
 * painted that as a light-blue smear behind the translation: 4 469 px of the shadow's colour landed
 * on the page where the source had 1 112. A shadow is drawn to match the weight of the letters, so
 * it sits within a few strokes of them; ink further away than that is another line of lettering the
 * mask covered.
 */
class ShadowReachTest {

    private val width = 240
    private val height = 200
    private val ink = Colors.opaque(39, 51, 90)
    private val nextLineInk = Colors.opaque(90, 110, 160)
    private val fringe = Colors.opaque(150, 165, 190)
    private val paper = Colors.opaque(252, 252, 252)

    /**
     * A line of letter-like bars at [top], each with a band of the second ink that overlaps its
     * right half and reaches 4 px past its bottom: the shape a drop shadow has, and the shape the
     * next line of a bubble takes once the mask has covered it too.
     */
    private fun row(
        image: ArgbImage,
        data: ByteArray,
        top: Int,
        barWidth: Int,
        colour: Int,
        maskLetters: Boolean = true,
    ) {
        var x = 20
        while (x + barWidth + 16 <= width - 20) {
            for (y in top until top + 20) {
                for (px in x until x + barWidth) image.set(px, y, colour)
            }
            for (y in top + 8 until top + 24) {
                for (px in x + barWidth - 6 until x + barWidth + 6) image.set(px, y, fringe)
            }
            if (maskLetters) {
                for (y in top until top + 20) {
                    for (px in x until x + barWidth) data[y * width + px] = 1
                }
            }
            for (y in top + 8 until top + 24) {
                for (px in x + barWidth - 6 until x + barWidth + 6) data[y * width + px] = 1
            }
            x += barWidth + 16
        }
    }

    private fun maskOf(data: ByteArray): TextMask {
        val marked = data.count { it.toInt() != 0 }
        return TextMask(
            left = 0,
            top = 0,
            width = width,
            height = height,
            data = data,
            backgroundArgb = paper,
            backgroundContrast = 0f,
            inkArgb = ink,
            metrics = InkMetrics(
                coverage = marked.toFloat() / data.size.toFloat(),
                strokeWidthPx = 3f,
                slant = 0f,
                inkCount = marked,
            ),
        )
    }

    private fun area() = RectI(0, 0, width, height)

    @Test
    fun `an ink just behind the letters is a shadow`() {
        val image = ArgbImage.filled(width, height, paper)
        val data = ByteArray(width * height)
        row(image, data, top = 40, barWidth = 24, colour = ink)

        val style = LetteringStyler.measure(image, maskOf(data), area())

        val shadow = style.shadow
        assertNotNull(shadow, "a 4px band behind the letters was not measured as a shadow at all")
        assertTrue(shadow!!.offsetY in 2f..6f, "a 4px shadow measured at ${shadow.offsetY}px")
        assertEquals(ink, style.ink)
    }

    @Test
    fun `an ink far below the letters is not their shadow`() {
        val image = ArgbImage.filled(width, height, paper)
        val data = ByteArray(width * height)
        row(image, data, top = 40, barWidth = 24, colour = ink)
        // The next line of the same bubble, in the shade the page's gradient gave it: a separate
        // ink by colour, far enough below the first that its band cannot be that line's shadow.
        row(image, data, top = 106, barWidth = 20, colour = nextLineInk, maskLetters = false)

        val style = LetteringStyler.measure(image, maskOf(data), area())

        assertNull(
            style.shadow,
            "a band 70px below the fill measured as a shadow at ${style.shadow?.offsetY}px, " +
                "which is the next line of lettering",
        )
        assertEquals(ink, style.ink, "the fill colour is still the letters' own ink")
    }
}
