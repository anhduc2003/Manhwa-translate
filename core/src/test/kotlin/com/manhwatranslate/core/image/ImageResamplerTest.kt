package com.manhwatranslate.core.image

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ImageResamplerTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int = (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun `a constant page keeps its exact colour when it is shrunk`() {
        val colour = argb(255, 33, 120, 200)
        val source = ArgbImage.filled(64, 120, colour)
        val scaled = ImageResampler.resize(source, 17, 32)
        assertEquals(17, scaled.width)
        assertEquals(32, scaled.height)
        for (pixel in scaled.pixels) assertEquals(colour, pixel)
    }

    @Test
    fun `shrinking averages the source pixels a destination pixel covers`() {
        // Two reds and two blues in a 2x2 page halve to one pixel that is the mean of all four,
        // which is what a box filter promises and what a bilinear sample cannot produce.
        val red = argb(255, 200, 0, 0)
        val blue = argb(255, 0, 0, 200)
        val scaled = ImageResampler.resize(
            ArgbImage(2, 2, intArrayOf(red, blue, blue, red)),
            1,
            1,
        )
        val expected = argb(255, 100, 0, 100)
        assertEquals(expected, scaled.get(0, 0))
    }

    @Test
    fun `a fractional downscale weights the part of each source pixel it covers`() {
        // Four greys shrunk to three: the middle destination pixel takes two thirds of two
        // neighbours, so the old whole-pixel buckets (which returned 255 there) were aliasing.
        val row = intArrayOf(argb(255, 0, 0, 0), argb(255, 255, 255, 255), argb(255, 0, 0, 0), argb(255, 255, 255, 255))
        val scaled = ImageResampler.resize(ArgbImage(4, 1, row), 3, 1)
        val reds = scaled.pixels.map { (it shr 16) and 0xFF }
        assertTrue(reds[0] in 1..254, "first pixel was ${reds[0]}: a fully black sample survived")
        assertTrue(reds[1] in 100..150, "middle pixel was ${reds[1]}, expected the coverage mean ~127")
        assertTrue(reds[2] in 1..254, "last pixel was ${reds[2]}: a fully white sample survived")
        assertTrue(reds[0] < reds[1] && reds[1] < reds[2], "the gradient must stay monotonic: $reds")
    }

    @Test
    fun `a thin dark line still darkens the pixel it lands in after a downscale`() {
        val paper = argb(255, 250, 250, 250)
        val ink = argb(255, 20, 20, 20)
        val width = 8
        val height = 8
        val pixels = IntArray(width * height) { paper }
        for (y in 0 until height) pixels[y * width + 3] = ink
        val scaled = ImageResampler.resize(ArgbImage(width, height, pixels), 6, 6)
        val darkest = scaled.pixels.minOf { (it shr 16) and 0xFF }
        assertTrue(darkest < 200, "the line was dropped entirely (darkest pixel $darkest)")
    }

    @Test
    fun `an enlargement interpolates instead of repeating the nearest pixel`() {
        val left = argb(255, 0, 0, 0)
        val right = argb(255, 255, 255, 255)
        val scaled = ImageResampler.resize(ArgbImage(2, 1, intArrayOf(left, right)), 4, 1)
        val reds = scaled.pixels.map { (it shr 16) and 0xFF }
        // The two middle pixels sit between black and white, so neither may be one of the ends.
        assertTrue(reds[1] in 1..254, "second pixel was ${reds[1]}")
        assertTrue(reds[2] in 1..254, "third pixel was ${reds[2]}")
        assertTrue(reds.zipWithNext().all { (a, b) -> a <= b }, "the gradient must stay monotonic: $reds")
    }

    @Test
    fun `scaling into an offset leaves the rest of the page buffer untouched`() {
        val target = IntArray(30) { -1 }
        val white = argb(255, 255, 255, 255)
        ImageResampler.resizeInto(
            src = IntArray(4) { white },
            srcWidth = 2,
            srcHeight = 2,
            dst = target,
            dstWidth = 2,
            dstHeight = 2,
            dstOffset = 6,
        )
        assertTrue(target.take(6).all { it == -1 }, "rows before the offset were written")
        assertTrue(target.drop(6).take(4).all { it == white }, "the 2x2 block was not written at the offset")
        assertTrue(target.drop(10).all { it == -1 }, "rows after the block were written")
    }

    @Test
    fun `a page scaled to its own size is copied unchanged`() {
        val pixels = IntArray(12) { index -> argb(255, index * 10, 0, 0) }
        val copy = ImageResampler.resize(ArgbImage(4, 3, pixels), 4, 3)
        assertTrue(pixels.contentEquals(copy.pixels))
    }
}
