package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * The contrast pass that runs before OCR: what it measures, when it leaves a tile alone, and what
 * it is allowed to change.
 */
class OcrTileEnhancerTest {

    /** Paper at [paper] with a band of [ink] lettering across the middle. */
    private fun page(paper: Int, ink: Int, width: Int = 200, height: Int = 120): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(paper, paper, paper))
        for (y in 40 until 80) {
            for (x in 20 until 180) {
                if ((x / 6) % 2 == 0) image.set(x, y, Colors.opaque(ink, ink, ink))
            }
        }
        return image
    }

    private fun spread(image: ArgbImage): Int {
        var low = 255
        var high = 0
        for (pixel in image.pixels) {
            val lum = Colors.luminance(pixel).toInt()
            if (lum < low) low = lum
            if (lum > high) high = lum
        }
        return high - low
    }

    @Test
    fun `a washed out page gets its ink to paper distance back`() {
        val washed = page(paper = 235, ink = 205)
        val result = OcrTileEnhancer.enhance(washed)
        assertTrue(result.enhanced, "expected a correction, gain ${result.gain}")
        assertTrue(spread(result.image) > spread(washed) * 2, "spread ${spread(result.image)} from ${spread(washed)}")
    }

    @Test
    fun `a page that already spans the range is returned untouched`() {
        val strong = page(paper = 245, ink = 25)
        val result = OcrTileEnhancer.enhance(strong)
        assertFalse(result.enhanced)
        assertSame(strong, result.image, "a tile with contrast must not be copied through the enhancer")
    }

    @Test
    fun `a flat margin is not turned into noise`() {
        val flat = ArgbImage.filled(200, 120, Colors.opaque(210, 210, 210))
        val result = OcrTileEnhancer.enhance(flat)
        assertFalse(result.enhanced)
        assertSame(flat, result.image)
    }

    @Test
    fun `the correction moves every channel together so a tinted bubble keeps its tint`() {
        // Warm paper with warm ink: the same distance on each channel is what preserves the hue.
        val image = ArgbImage.filled(120, 80, Colors.opaque(232, 222, 212))
        for (y in 20 until 60) {
            for (x in 20 until 100) {
                if ((x / 5) % 2 == 0) image.set(x, y, Colors.opaque(206, 196, 186))
            }
        }
        val result = OcrTileEnhancer.enhance(image)
        assertTrue(result.enhanced, "expected a correction, gain ${result.gain}")
        val paper = result.image.get(5, 5)
        val ink = result.image.get(20, 20)
        val paperDelta = Colors.red(paper) - 232
        val inkDelta = Colors.red(ink) - 206
        assertTrue(abs(Colors.green(paper) - 222 - paperDelta) <= 1, "green moved off red on the paper")
        assertTrue(abs(Colors.blue(paper) - 212 - paperDelta) <= 1, "blue moved off red on the paper")
        assertTrue(abs(Colors.green(ink) - 196 - inkDelta) <= 1, "green moved off red on the ink")
    }

    @Test
    fun `the gain is capped so a uniform panel is not stretched into noise`() {
        val washed = page(paper = 130, ink = 126)
        val result = OcrTileEnhancer.enhance(washed)
        assertTrue(result.gain <= 2.2f, "gain ${result.gain} exceeds the cap")
        assertFalse(result.enhanced && spread(result.image) > 40, "a four-level tile cannot become a sharp one")
    }

    @Test
    fun `alpha is preserved and the result keeps the tile's size`() {
        val image = ArgbImage(60, 40, IntArray(60 * 40) { index ->
            val shade = if (index % 3 == 0) 200 else 220
            Colors.opaque(shade, shade, shade)
        })
        val result = OcrTileEnhancer.enhance(image)
        assertEquals(image.width, result.image.width)
        assertEquals(image.height, result.image.height)
        for (pixel in result.image.pixels) assertEquals(255, pixel ushr 24 and 0xFF)
    }
}
