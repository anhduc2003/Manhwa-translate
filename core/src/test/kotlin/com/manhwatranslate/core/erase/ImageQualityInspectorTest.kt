package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ImageQualityInspectorTest {
    @Test
    fun `does not warn for a uniformly repaired flat bubble`() {
        val original = ArgbImage.filled(12, 12, Colors.opaque(255, 255, 255))
        val processed = original.copy()
        val data = ByteArray(6 * 6) { 1 }
        val mask = TextMask(3, 3, 6, 6, data, Colors.opaque(255, 255, 255), 0f,
            inkArgb = Colors.opaque(20, 20, 20))
        val report = ImageQualityInspector.inspect(original, processed, mask)
        assertEquals(0f, report.residualInkShare)
        assertTrue(report.warnings.isEmpty())
    }

    @Test
    fun `reports remaining original ink inside repaired region`() {
        val paper = Colors.opaque(255, 255, 255)
        val ink = Colors.opaque(20, 20, 20)
        val original = ArgbImage.filled(12, 12, paper)
        val processed = original.copy()
        val data = ByteArray(6 * 6) { 1 }
        for (y in 3..5) for (x in 3..5) processed.set(x, y, ink)
        val mask = TextMask(3, 3, 6, 6, data, paper, 0f, inkArgb = ink)
        val report = ImageQualityInspector.inspect(original, processed, mask)
        assertTrue(report.residualInkShare > 0.08f)
        assertTrue("possible residual original lettering" in report.warnings)
    }

    @Test
    fun `reports strong colour seam without modifying image`() {
        val paper = Colors.opaque(255, 255, 255)
        val patch = Colors.opaque(100, 100, 100)
        val original = ArgbImage.filled(12, 12, paper)
        val processed = original.copy()
        val data = ByteArray(6 * 6)
        for (y in 1..4) for (x in 1..4) {
            data[y * 6 + x] = 1
            processed.set(3 + x, 3 + y, patch)
        }
        val before = processed.pixels.copyOf()
        val mask = TextMask(3, 3, 6, 6, data, paper, 0f)
        val report = ImageQualityInspector.inspect(original, processed, mask)
        assertTrue(report.meanBoundaryColorDistance > 30f)
        assertTrue("visible colour discontinuity near erase boundary" in report.warnings)
        assertTrue(before.contentEquals(processed.pixels))
    }
}
