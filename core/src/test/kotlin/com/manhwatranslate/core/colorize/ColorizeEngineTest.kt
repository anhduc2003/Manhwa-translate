package com.manhwatranslate.core.colorize

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class ColorizeEngineTest {

    private fun greyPage(width: Int = 160, height: Int = 160, shade: Int = 245): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(shade, shade, shade))
        for (y in 40 until 120) {
            for (x in 40 until 120) {
                image.set(x, y, Colors.opaque(20, 20, 20))
            }
        }
        return image
    }

    /** Answers with a constant colour, so the merge can be checked without a graph. */
    private class FlatField(private val r: Float, private val g: Float, private val b: Float) : ColorFieldModel {
        override val longSide: Int = 64
        var calls = 0
            private set

        override fun colorize(luma: FloatArray, width: Int, height: Int): FloatArray? {
            calls++
            val plane = width * height
            val out = FloatArray(3 * plane)
            for (i in 0 until plane) {
                out[i] = r
                out[plane + i] = g
                out[2 * plane + i] = b
            }
            return out
        }
    }

    @Test
    fun `a grayscale page gains colour and keeps every pixel's lightness`() {
        val page = greyPage()
        val before = IntArray(page.pixels.size) { page.pixels[it] }
        val stats = ColorizeEngine(FlatField(0.2f, 0.5f, 0.9f)).colorize(page)

        assertTrue(stats.applied, "a grey page with a model must be colorized: ${stats.failure}")
        assertTrue(stats.meanChroma > 0f, "some chroma must be added")
        assertTrue(stats.lightnessShiftPeak <= 0.5f, "line art lightness must not move: ${stats.lightnessShiftPeak}")
        for (i in page.pixels.indices) {
            val was = LabColor.fromRgb(
                Colors.red(before[i]).toFloat(), Colors.green(before[i]).toFloat(), Colors.blue(before[i]).toFloat(),
            ).l
            val now = LabColor.fromRgb(
                Colors.red(page.pixels[i]).toFloat(),
                Colors.green(page.pixels[i]).toFloat(),
                Colors.blue(page.pixels[i]).toFloat(),
            ).l
            assertTrue(abs(now - was) <= 0.5f, "pixel $i moved from L*$was to L*$now")
        }
        // The paper and the ink keep their luma too, so the page does not turn into a wash.
        assertTrue(stats.darkBandShift <= 0.5f, "the darkest band moved: ${stats.darkBandShift}")
        assertTrue(stats.lightBandShift <= 0.5f, "the lightest band moved: ${stats.lightBandShift}")
    }

    @Test
    fun `a page that already has colour is left exactly as it was`() {
        val page = ArgbImage.filled(120, 120, Colors.opaque(30, 140, 210))
        val before = page.pixels.copyOf()
        val field = FlatField(1f, 0f, 0f)
        val stats = ColorizeEngine(field).colorize(page)

        assertFalse(stats.applied, "a coloured page must not be colorized")
        assertEquals(0, field.calls, "the model must not even run")
        assertTrue(before.contentEquals(page.pixels), "a skipped page must be untouched")
        assertNotNull(stats.failure)
    }

    @Test
    fun `a vanishing amount of colour still makes a page coloured`() {
        val page = greyPage()
        for (y in 0 until page.height step 4) {
            for (x in 0 until page.width step 4) {
                page.set(x, y, Colors.opaque(220, 30, 30))
            }
        }
        val gate = GrayscaleGate.measure(page)
        assertFalse(gate.grayscale, "a tinted page must be measured as coloured: ${gate.reason}")
    }

    @Test
    fun `a missing model is reported instead of silently skipping`() {
        val stats = ColorizeEngine(null).colorize(greyPage())
        assertFalse(stats.applied)
        assertEquals("no colorization model", stats.failure)
        assertTrue(stats.gate.grayscale, "the gate must still say what the page was")
    }

    @Test
    fun `a model that answers nothing is reported`() {
        val silent = object : ColorFieldModel {
            override val longSide: Int = 64
            override fun colorize(luma: FloatArray, width: Int, height: Int): FloatArray? = null
        }
        val stats = ColorizeEngine(silent).colorize(greyPage())
        assertFalse(stats.applied)
        assertEquals("model produced no colour", stats.failure)
    }

    @Test
    fun `chroma is capped so one answer cannot repaint a page`() {
        val page = greyPage()
        val stats = ColorizeEngine(FlatField(0f, 1f, 0f), ColorizeEngine.Options(maxChroma = 12f)).colorize(page)
        assertTrue(stats.applied, "${stats.failure}")
        assertTrue(stats.meanChroma <= 12.5f, "the cap must bind: ${stats.meanChroma}")
    }

    @Test
    fun `lab round trips a colour`() {
        val original = Colors.opaque(37, 190, 128)
        val lab = LabColor.fromRgb(
            Colors.red(original).toFloat(),
            Colors.green(original).toFloat(),
            Colors.blue(original).toFloat(),
        )
        val back = requireNotNull(lab.toArgbInGamut())
        assertTrue(abs(Colors.red(back) - 37) <= 2, "red drifted")
        assertTrue(abs(Colors.green(back) - 190) <= 2, "green drifted")
        assertTrue(abs(Colors.blue(back) - 128) <= 2, "blue drifted")
    }

    @Test
    fun `an impossible chroma is reduced instead of clipped`() {
        // A saturated red at a lightness where sRGB cannot hold it: the answer must stay in range and
        // keep the lightness rather than clipping a channel.
        val lab = LabColor(20f, 90f, 60f)
        val colour = requireNotNull(lab.toArgbInGamut())
        assertTrue(abs(Colors.luminance(colour) - 20) <= 3, "the lightness moved to ${Colors.luminance(colour)}")
        for (channel in listOf(Colors.red(colour), Colors.green(colour), Colors.blue(colour))) {
            assertTrue(channel in 0..255, "channel out of range: $channel")
        }
    }

    @Test
    fun `the gate reports what it measured on a gray page`() {
        val result = GrayscaleGate.measure(greyPage())
        assertTrue(result.grayscale)
        assertTrue(result.vividShare <= 0.001f, "a grey page has no vivid pixels: ${result.vividShare}")
        assertTrue(result.reason.startsWith("grayscale"))
    }
}
