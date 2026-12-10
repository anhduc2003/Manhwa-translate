package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EraseQualityInspectorTest {
    @Test
    fun `reports mask pixels outside text box and crop edge contact`() {
        val data = ByteArray(5 * 5)
        data[0] = 1
        data[1] = 1
        data[2 * 5 + 2] = 1
        data[3 * 5 + 3] = 1
        val mask = TextMask(
            left = 10,
            top = 10,
            width = 5,
            height = 5,
            data = data,
            backgroundArgb = 0,
            backgroundContrast = 0f,
        )
        // Only the deepest marked pixel (page 13,13) falls inside the detected box, so three of the
        // four mask pixels sit outside it.
        val region = TextRegion(id = 7, box = RectI(13, 13, 15, 15), text = "test")

        val report = EraseQualityInspector.inspect(mask, region)

        assertEquals(4, report.markedPixels)
        assertEquals(0.16f, report.coverage, 0.0001f)
        assertEquals(0.75f, report.outsideRegionShare, 0.0001f)
        assertTrue("many mask pixels lie outside detected text box" in report.warnings)
        // Tiny masks intentionally skip the crop-edge heuristic to avoid noisy alerts.
        assertTrue("mask touches crop boundary" !in report.warnings)
    }

    @Test
    fun `reports page paper contamination without modifying the mask`() {
        val data = ByteArray(4 * 4) { if (it in 0..11) 1 else 0 }
        val mask = TextMask(
            left = 0,
            top = 0,
            width = 4,
            height = 4,
            data = data,
            backgroundArgb = 0,
            backgroundContrast = 0f,
            pagePixelsInMask = 3,
        )
        val region = TextRegion(id = 2, box = RectI(0, 0, 4, 4), text = "caption")
        val before = mask.data.copyOf()

        val report = EraseQualityInspector.inspect(mask, region)

        assertEquals(12, report.markedPixels)
        assertEquals(3, report.pagePixelsInMask)
        assertTrue("mask includes page-paper pixels" in report.warnings)
        assertTrue(before.contentEquals(mask.data))
    }
}
