package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OcrLineLayoutTest {

    @Test
    fun `joins word boxes on one row into a single line`() {
        val boxes = listOf(
            RectI(10, 10, 40, 30),
            RectI(45, 11, 80, 29),
            RectI(85, 10, 120, 30),
        )
        val lines = OcrLineLayout.group(boxes)
        assertEquals(1, lines.size)
        assertEquals(RectI(10, 10, 120, 30), lines.single())
    }

    @Test
    fun `does not join a display sound effect to smaller dialogue beside it`() {
        val boxes = listOf(
            RectI(10, 0, 120, 90),
            RectI(130, 40, 220, 80),
        )
        val lines = OcrLineLayout.group(boxes)
        assertEquals(2, lines.size, "a 2x height difference is two blocks, not one row")
    }

    @Test
    fun `keeps separate rows apart`() {
        val boxes = listOf(
            RectI(10, 10, 120, 30),
            RectI(10, 50, 120, 70),
        )
        val lines = OcrLineLayout.group(boxes)
        assertEquals(2, lines.size)
    }

    @Test
    fun `splits a multi-line block by its ink rows and trims the side margin`() {
        val image = whiteImage(200, 100)
        paintRect(image, 20, 10, 180, 25)
        paintRect(image, 20, 40, 180, 55)
        val lines = OcrLineLayout.splitLines(image, RectI(0, 0, 200, 70))
        assertEquals(2, lines.size)
        assertTrue(lines[0].top <= 12 && lines[0].bottom >= 24)
        assertTrue(lines[1].top <= 42 && lines[1].bottom >= 54)
        assertTrue(lines[0].left >= 17 && lines[0].right <= 185, "line=${lines[0]}")
    }

    @Test
    fun `splits two lines bridged by a few sparse descender rows`() {
        val image = whiteImage(200, 100)
        paintRect(image, 20, 10, 180, 25)
        paintRect(image, 20, 31, 180, 46)
        // Descenders and ascenders leave a few pixels in the gap; they are not a third line.
        for (y in 25 until 31) {
            for (x in 40 until 46) image.set(x, y, 0xFF000000.toInt())
        }
        val lines = OcrLineLayout.splitLines(image, RectI(0, 0, 200, 60))
        assertEquals(2, lines.size)
        assertTrue(lines[0].bottom <= 27, "line=${lines[0]}")
        assertTrue(lines[1].top >= 29, "line=${lines[1]}")
    }

    @Test
    fun `trims a bubble wall caught on the left of a line`() {
        val image = whiteImage(120, 40)
        paintRect(image, 0, 0, 3, 40)
        paintRect(image, 20, 10, 90, 28)
        val trimmed = OcrLineLayout.trimHorizontally(image, RectI(0, 0, 120, 40))
        assertTrue(trimmed.left >= 17)
        assertTrue(trimmed.right <= 95)
    }


    @Test
    fun `keeps words separated by a wide space while trimming the side wall`() {
        val image = whiteImage(200, 40)
        paintRect(image, 0, 0, 3, 40)
        paintRect(image, 20, 10, 60, 28)
        paintRect(image, 120, 10, 180, 28)
        val trimmed = OcrLineLayout.trimHorizontally(image, RectI(0, 0, 200, 40))
        assertTrue(trimmed.left <= 20, "line=$trimmed")
        assertTrue(trimmed.right >= 180, "line=$trimmed")
    }

    @Test
    fun `layout drops a tiny fragment and keeps the real lines`() {
        val image = whiteImage(200, 120)
        paintRect(image, 20, 10, 180, 28)
        paintRect(image, 20, 40, 180, 58)
        paintRect(image, 20, 62, 180, 65)
        val lines = OcrLineLayout.layout(image, listOf(RectI(0, 0, 200, 70)))
        assertEquals(2, lines.size)
    }

    @Test
    fun `deduplicates overlapping line boxes`() {
        val image = whiteImage(200, 100)
        paintRect(image, 20, 10, 180, 25)
        val lines = OcrLineLayout.layout(
            image,
            listOf(RectI(0, 0, 200, 40), RectI(5, 5, 195, 35)),
        )
        assertEquals(1, lines.size)
    }

    private fun whiteImage(width: Int, height: Int): ArgbImage =
        ArgbImage.filled(width, height, 0xFFFFFFFF.toInt())

    private fun paintRect(image: ArgbImage, left: Int, top: Int, right: Int, bottom: Int) {
        for (y in top until bottom) {
            for (x in left until right) image.set(x, y, 0xFF000000.toInt())
        }
    }

    @Test
    fun `a tall box spanning two lines does not join them`() {
        val boxes = listOf(
            RectI(20, 10, 180, 40),
            RectI(20, 80, 180, 110),
            RectI(80, 10, 100, 110),
        )
        val lines = OcrLineLayout.group(boxes)
        assertEquals(2, lines.size, "the tall slice bridged two rows: $lines")
        assertTrue(lines[0].bottom <= 40)
        assertTrue(lines[1].top >= 80)
    }

    @Test
    fun `a tall slice widens the rows it crosses`() {
        val boxes = listOf(
            RectI(120, 10, 300, 40),
            RectI(20, 80, 300, 110),
            RectI(20, 10, 60, 110),
        )
        val lines = OcrLineLayout.group(boxes)
        assertEquals(2, lines.size)
        assertEquals(20, lines[0].left, "the left edge of the first row was lost")
        assertEquals(20, lines[1].left)
    }

    @Test
    fun `a tall block is re-detected inside its own crop`() {
        val image = whiteImage(300, 200)
        var calls = 0
        val refined = OcrLineLayout.refineTallBlocks(
            image = image,
            boxes = listOf(RectI(10, 10, 210, 160)),
        ) { crop ->
            calls++
            assertEquals(200, crop.width)
            assertEquals(150, crop.height)
            listOf(RectI(0, 0, 200, 70), RectI(0, 80, 200, 150))
        }
        assertEquals(1, calls)
        assertEquals(2, refined.size)
        assertEquals(RectI(10, 10, 210, 80), refined[0])
        assertEquals(RectI(10, 90, 210, 160), refined[1])
    }

    @Test
    fun `a single-line block is not re-detected`() {
        val image = whiteImage(300, 200)
        var calls = 0
        val boxes = listOf(RectI(10, 10, 210, 40))
        val refined = OcrLineLayout.refineTallBlocks(image, boxes) {
            calls++
            emptyList()
        }
        assertEquals(0, calls)
        assertEquals(boxes, refined)
    }

    @Test
    fun `a tall block whose re-detection finds nothing is kept`() {
        val image = whiteImage(300, 200)
        val boxes = listOf(RectI(10, 10, 210, 160))
        val refined = OcrLineLayout.refineTallBlocks(image, boxes) { emptyList() }
        assertEquals(boxes, refined)
    }
}
