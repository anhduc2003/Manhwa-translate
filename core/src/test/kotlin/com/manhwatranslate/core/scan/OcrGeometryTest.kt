package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OcrGeometryTest {

    @Test
    fun `a scaled box is divided before the tile offset is added`() {
        val measured = RectI(100, 200, 300, 260)
        val page = OcrGeometry.toPage(measured, scale = 2f, offsetX = 0, offsetY = 5000)
        assertEquals(RectI(50, 5100, 150, 5130), page)
    }

    @Test
    fun `a single band at native size keeps its coordinates`() {
        val measured = RectI(40, 60, 200, 100)
        assertEquals(measured, OcrGeometry.toPage(measured, 1f, 0, 0))
    }

    @Test
    fun `a zero scale is treated as native size`() {
        assertEquals(RectI(1, 2, 3, 4), OcrGeometry.toPage(RectI(1, 2, 3, 4), 0f, 0, 0))
    }

    @Test
    fun `a turned line is measured back to the size it was drawn at`() {
        // A 400x40 line set at 12 degrees has an axis-aligned box of 400*cos+40*sin by
        // 400*sin+40*cos. Using that box as the line's size made a tilted caption look three times
        // as tall as it is, and the layout then set the translation at three times the size.
        val radians = Math.toRadians(12.0)
        val width = (400 * Math.cos(radians) + 40 * Math.sin(radians)).toInt()
        val height = (400 * Math.sin(radians) + 40 * Math.cos(radians)).toInt()

        val (uprightWidth, uprightHeight) = OcrGeometry.uprightSize(RectI(100, 200, 100 + width, 200 + height), 12f)

        assertTrue(kotlin.math.abs(uprightWidth - 400) <= 3, "width $uprightWidth")
        assertTrue(kotlin.math.abs(uprightHeight - 40) <= 3, "height $uprightHeight")
    }
}
