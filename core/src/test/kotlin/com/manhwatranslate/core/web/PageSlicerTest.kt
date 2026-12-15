package com.manhwatranslate.core.web

import com.manhwatranslate.core.image.ArgbImage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageSlicerTest {

    @Test
    fun `a tall 720 strip is cut into native-width slices when the plan would shrink it`() {
        // 720x16196 = 11.7 MP, the OmegaScans strip that came back pixelated at 537 px wide.
        val count = PageSlicer.sliceCount(
            sourceWidth = 720,
            sourceHeight = 16196,
            maxSlicePixels = 5_000_000,
            downscaledWidth = 537,
        )
        assertEquals(3, count)
    }

    @Test
    fun `balanced keeps a page downscaled to three quarters as one page`() {
        val count = PageSlicer.sliceCount(
            sourceWidth = 720,
            sourceHeight = 16196,
            maxSlicePixels = 5_000_000,
            downscaledWidth = 541,
            minWidthPercent = 70,
        )
        assertEquals(null, count)
    }

    @Test
    fun `a page narrower than the screen keeps its native width even at a small loss`() {
        // 720 px shown on a 1100-device-pixel column: keeping 87% still looks soft once the
        // WebView stretches it, so the page is cut into native-width slices instead.
        val count = PageSlicer.sliceCount(
            sourceWidth = 720,
            sourceHeight = 16196,
            maxSlicePixels = 5_000_000,
            downscaledWidth = 626,
            requiredWidth = 1100,
        )
        assertEquals(3, count)
    }

    @Test
    fun `a screen narrower than the source accepts a plan down to the display width`() {
        // A 1600 px scan shown at 900 device pixels: 900 px of output is already sharp, so the
        // extra OCR passes and translation calls of slicing buy nothing.
        assertNull(
            PageSlicer.sliceCount(
                sourceWidth = 1600,
                sourceHeight = 9000,
                maxSlicePixels = 4_000_000,
                downscaledWidth = 1000,
                requiredWidth = 900,
            ),
        )
    }

    @Test
    fun `an unknown display width falls back to the source width percentage`() {
        val count = PageSlicer.sliceCount(
            sourceWidth = 720,
            sourceHeight = 16196,
            maxSlicePixels = 5_000_000,
            downscaledWidth = 600,
            requiredWidth = 0,
        )
        assertEquals(3, count)
    }

    @Test
    fun `a page that would only shrink slightly is not sliced`() {
        assertNull(
            PageSlicer.sliceCount(
                sourceWidth = 720,
                sourceHeight = 16196,
                maxSlicePixels = 5_000_000,
                downscaledWidth = 650,
            ),
        )
    }

    @Test
    fun `a page the single-page plan keeps at native width is not sliced`() {
        assertNull(
            PageSlicer.sliceCount(
                sourceWidth = 720,
                sourceHeight = 1200,
                maxSlicePixels = 5_000_000,
                downscaledWidth = 720,
            ),
        )
    }

    @Test
    fun `a page that would need more slices than the cap stays on the one-call path`() {
        assertNull(
            PageSlicer.sliceCount(
                sourceWidth = 720,
                sourceHeight = 60_000,
                maxSlicePixels = 3_000_000,
                downscaledWidth = 400,
            ),
        )
    }

    @Test
    fun `a slice too narrow to hold a panel is rejected`() {
        assertNull(
            PageSlicer.sliceCount(
                sourceWidth = 10_000,
                sourceHeight = 20_000,
                maxSlicePixels = 5_000_000,
                downscaledWidth = 4000,
            ),
        )
    }

    @Test
    fun `cuts avoid the lettering and stay inside the slice bounds`() {
        // A 60x6000 preview with a white gutter around row 2000 and 4000 of the source.
        val width = 60
        val height = 6000
        val ink = 0xFF202020.toInt()
        val paper = 0xFFF8F8F8.toInt()
        val pixels = IntArray(width * height) { paper }
        for (y in 0 until height) {
            val gutter = (y in 1950..2050) || (y in 3950..4050)
            if (gutter) continue
            for (x in 0 until width) pixels[y * width + x] = ink
        }
        val preview = ArgbImage(width, height, pixels)
        val cuts = PageSlicer.cutRows(
            preview = preview,
            sourceHeight = height,
            count = 3,
            maxSliceHeight = 2400,
        )
        assertEquals(2, cuts.size)
        assertTrue(cuts[0] in 1900..2100, "first cut was ${cuts[0]}")
        assertTrue(cuts[1] in 3900..4100, "second cut was ${cuts[1]}")
        assertTrue(cuts[0] < cuts[1])
        assertTrue(cuts[0] <= 2400)
        assertTrue(cuts[0] >= 1200)
        assertTrue(height - cuts[1] <= 2400)
    }

    @Test
    fun `cuts score only rows that map inside the allowed range`() {
        // The feasible first cut is 6000..7000. A white gutter at 5700 is outside it; the old
        // clamping scored that gutter and then returned 6000, which crosses lettering.
        val width = 20
        val height = 13_000
        val ink = 0xFF202020.toInt()
        val paper = 0xFFFFFFFF.toInt()
        val pixels = IntArray(width * height) { paper }
        for (y in 0 until height) {
            val gutter = (y in 5650..5750) || (y in 6450..6550)
            if (gutter) continue
            for (x in 0 until width) pixels[y * width + x] = ink
        }
        val cuts = PageSlicer.cutRows(
            preview = ArgbImage(width, height, pixels),
            sourceHeight = height,
            count = 2,
            maxSliceHeight = 7000,
        )
        assertEquals(1, cuts.size)
        assertTrue(cuts[0] in 6450..6550, "cut was ${cuts[0]}")
    }

    @Test
    fun `an impossible slice plan returns no cuts so the caller can fall back`() {
        val preview = ArgbImage.filled(20, 100, 0xFFFFFFFF.toInt())
        assertTrue(
            PageSlicer.cutRows(preview, sourceHeight = 10_000, count = 3, maxSliceHeight = 1200).isEmpty(),
        )
    }
}
