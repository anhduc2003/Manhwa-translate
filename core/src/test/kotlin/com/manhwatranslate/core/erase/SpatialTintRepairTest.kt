package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpatialTintRepairTest {
    @Test
    fun `repairs modest local colour drift without changing pixels outside mask`() {
        val image = ArgbImage.filled(90, 60, Colors.opaque(220, 210, 200))
        for (y in 0 until image.height) for (x in 0 until image.width) {
            image.set(x, y, Colors.opaque(190 + x / 3, 180 + x / 4, 170 + x / 5))
        }
        val maskData = ByteArray(60 * 50)
        for (y in 10 until 40) for (x in 10 until 50) maskData[y * 60 + x] = 1
        val mask = TextMask(15, 5, 60, 50, maskData, Colors.opaque(210, 195, 180), 20f)
        for (y in 15 until 45) for (x in 25 until 65) {
            val p = image.get(x, y)
            image.set(x, y, Colors.opaque(
                (Colors.red(p) + 8).coerceAtMost(255),
                (Colors.green(p) + 6).coerceAtMost(255),
                (Colors.blue(p) + 4).coerceAtMost(255),
            ))
        }
        val outsideBefore = image.get(10, 10)

        val report = SpatialTintRepair.repair(image, mask)

        assertTrue(report.correctedPixels > 0)
        assertTrue(report.sampledCells > 0)
        assertEquals(outsideBefore, image.get(10, 10), "repair must never paint outside the mask")
        val center = image.get(45, 30)
        val expected = Colors.opaque(205, 191, 179)
        assertTrue(Colors.distance(center, expected) < 6f, "local tint correction should bring the fill back toward its surrounding gradient")
    }

    @Test
    fun `leaves a strongly mismatched fill alone`() {
        val image = ArgbImage.filled(80, 60, Colors.opaque(220, 220, 220))
        val maskData = ByteArray(50 * 40)
        for (y in 10 until 30) for (x in 10 until 40) maskData[y * 50 + x] = 1
        for (y in 20 until 40) for (x in 25 until 55) image.set(x, y, Colors.opaque(20, 20, 20))
        val mask = TextMask(15, 10, 50, 40, maskData, Colors.opaque(220, 220, 220), 0f)
        val before = image.get(40, 30)

        val report = SpatialTintRepair.repair(image, mask)

        assertTrue(report.skipped)
        assertEquals(before, image.get(40, 30))
    }

}
