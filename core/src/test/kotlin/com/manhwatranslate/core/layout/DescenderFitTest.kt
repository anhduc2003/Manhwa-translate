package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Descenders are ink. The block's cap band ends at the last baseline, but the letters reach
 * below it, and a box that only holds the cap band draws the last line's tails over its bottom
 * edge — the "g", "y", "ờ" of a translation hanging out of the frame the reader sees.
 */
class DescenderFitTest {

    private val deep = FakeMonospaceMeasurer(descentFactor = 0.5f)

    private fun inkBottom(layout: TextLayout, measurer: TextMeasurer): Float =
        layout.baselineFor(layout.lines.lastIndex) + measurer.descent(layout.textSizePx, layout.font)

    @Test
    fun `the last line's descenders stay inside the box when the block is pulled down`() {
        val box = RectI(0, 0, 300, 100)
        val layout = TextLayoutEngine(deep).layout(
            "Một dòng chữ có chân",
            box,
            LayoutStyle(maxTextSizePx = 60f, capBandCenterYPx = box.bottom.toFloat()),
        )
        assertTrue(layout.fits)
        val bottom = inkBottom(layout, deep)
        assertTrue(bottom <= box.bottom + 0.01f, "descenders reach $bottom, past the box bottom ${box.bottom}")
        assertTrue(bottom >= box.bottom - 0.5f, "the block should sit as low as the box allows, got $bottom")
    }

    @Test
    fun `a block whose ink is taller than its line boxes is not accepted`() {
        // Line boxes are 1.0x the size, but the cap band plus the descenders is 1.2x: a box that
        // holds the line box still cuts the descenders off.
        val measurer = FakeMonospaceMeasurer(heightFactor = 1.0f, descentFactor = 0.5f)
        val box = RectI(0, 0, 400, 100)
        val layout = TextLayoutEngine(measurer).layout(
            "Một dòng",
            box,
            LayoutStyle(maxTextSizePx = 100f, maxLines = 1, preferredLines = 1),
        )
        assertTrue(layout.fits, "a readable size should fit the box")
        assertTrue(layout.inkHeightPx <= box.height + 0.5f, "ink ${layout.inkHeightPx} exceeds ${box.height}")
        assertTrue(inkBottom(layout, measurer) <= box.bottom + 0.01f)
    }

    @Test
    fun `the descender is counted when the block is scaled to fit`() {
        val measurer = FakeMonospaceMeasurer(heightFactor = 1.0f, descentFactor = 0.5f)
        val box = RectI(0, 0, 200, 34)
        val layout = TextLayoutEngine(measurer).layout(
            "Một dòng chữ rất dài không thể vừa khung",
            box,
            LayoutStyle(
                minTextSizePx = 30f,
                maxTextSizePx = 30f,
                minTextSizeRatio = 1f,
                preserveLineBreaks = true,
            ),
        )
        assertTrue(!layout.fits)
        val availableHeight = box.height - 2f * layout.padding
        val expected = availableHeight / layout.inkHeightPx
        assertEquals(expected, layout.scaleToFit(layout.availableWidth), 0.001f)
        assertTrue(layout.inkHeightPx > layout.blockHeightPx, "the test needs ink taller than the line box")
    }

    @Test
    fun `a deep descender keeps the block centred when the ink is taller than the box`() {
        val box = RectI(0, 0, 300, 30)
        val layout = TextLayoutEngine(deep).layout(
            "Một dòng chữ có chân",
            box,
            LayoutStyle(
                minTextSizePx = 30f,
                maxTextSizePx = 30f,
                minTextSizeRatio = 1f,
                preserveLineBreaks = true,
            ),
        )
        val top = layout.baselineFor(0) - layout.capHeightPx
        val bottom = inkBottom(layout, deep)
        assertEquals((box.top + box.bottom) / 2f, (top + bottom) / 2f, 0.5f, "the ink should be centred in the box")
    }
}
