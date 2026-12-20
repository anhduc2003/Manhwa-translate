package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The OCR resolution arithmetic: how much a tile is enlarged, and when a tall tile is read in
 * shorter slices so the recogniser sees the letters larger.
 */
class OcrResolutionTest {

    private fun tile(width: Int, height: Int, top: Int = 0): ImageTile = ImageTile(
        index = 0,
        rect = RectI(0, top, width, top + height),
        image = ArgbImage.filled(width, height, Colors.opaque(240, 240, 240)),
    )

    @Test
    fun `a narrow strip is read at the detector width unless memory stops it first`() {
        // 800 wide is brought up to 1180, which is 1.475x; 800x1800 is 1.44MP and a 2.2MP budget
        // only carries 1.236x. The smaller of the two is what the tile is read at.
        assertEquals(1.236f, OcrResolution.scale(800, 1800, 2_200_000), 0.005f)
        // The same page cut in half has the whole budget for half the pixels, so the width is what
        // stops it — not the budget.
        assertEquals(1.475f, OcrResolution.scale(800, 900, 2_200_000), 0.005f)
    }

    @Test
    fun `a tile already wider than the detector input is not enlarged`() {
        assertEquals(1f, OcrResolution.scale(1440, 900, 2_200_000), 0.001f)
        assertEquals(1.475f, OcrResolution.naturalScale(800), 0.005f)
        assertEquals(1f, OcrResolution.naturalScale(1180), 0.001f)
    }

    @Test
    fun `a tall strip is cut into slices that are read at the wider scale`() {
        val slices = OcrResolution.slices(tile(800, 1800), 2_200_000, maxAspect = 1.25f, overlap = 96)
        assertEquals(2, slices.size)
        val whole = OcrResolution.scale(800, 1800, 2_200_000)
        for (slice in slices) {
            val at = OcrResolution.scale(slice.image.width, slice.image.height, 2_200_000)
            assertTrue(at > whole, "slice ${slice.rect} was read at $at, the whole tile at $whole")
        }
    }

    @Test
    fun `slices cover the tile from top to bottom and overlap by the configured amount`() {
        val tall = tile(800, 3000, top = 1200)
        val slices = OcrResolution.slices(tall, 2_200_000, maxAspect = 1.25f, overlap = 96)
        assertTrue(slices.size >= 2, "expected a cut, got ${slices.size} slice(s)")
        assertEquals(tall.rect.top, slices.first().rect.top)
        assertEquals(tall.rect.bottom, slices.last().rect.bottom)
        for (index in 1 until slices.size) {
            val previous = slices[index - 1].rect
            val current = slices[index].rect
            assertTrue(current.top < previous.bottom, "slice $index does not overlap the one before it")
        }
        for (slice in slices) {
            assertEquals(slice.rect.height, slice.image.height)
            assertEquals(slice.rect.width, slice.image.width)
        }
    }

    @Test
    fun `a page-tall tile costs at most the configured number of reads`() {
        val slices = OcrResolution.slices(tile(800, 12_000), 2_200_000, maxAspect = 1.25f, overlap = 96, maxSlices = 4)
        assertTrue(slices.size in 2..4, "expected at most four slices, got ${slices.size}")
        assertEquals(12_000, slices.last().rect.bottom)
    }

    @Test
    fun `a tile that is already short enough is handed over untouched`() {
        val short = tile(800, 600)
        val slices = OcrResolution.slices(short, 2_200_000, maxAspect = 1.25f, overlap = 96)
        assertEquals(1, slices.size)
        assertEquals(short.rect, slices.first().rect)
        assertTrue(slices.first().image === short.image)
    }

    @Test
    fun `turning the cut off keeps every tile whole`() {
        val tall = tile(800, 3000)
        val slices = OcrResolution.slices(tall, 2_200_000, maxAspect = 0f, overlap = 96)
        assertEquals(1, slices.size)
        assertEquals(tall.rect, slices.first().rect)
    }

    @Test
    fun `a slice shorter than the minimum is not worth another recogniser call`() {
        // A tile 900 tall against an aspect target of 0.5 would cut at 400 pixels, which is under
        // the minimum; the extra call reads less context per letter than the tile it replaces.
        val slices = OcrResolution.slices(tile(800, 900), 2_200_000, maxAspect = 0.5f, overlap = 96)
        assertEquals(1, slices.size)
    }

    @Test
    fun `memory limits how tall a slice may be at the detector width`() {
        // 800 wide at 1.475x costs 800 * 2.176 = 1.74k pixels per row, so 2.2MP carries 1264 rows.
        assertEquals(1264, OcrResolution.memorySliceHeight(800, 2_200_000))
    }
}
