package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class QuarterTurnTest {

    private val cropWidth = 100
    private val cropHeight = 300

    @Test
    fun `a clockwise turn is undone back onto the crop`() {
        // Source box 20 px wide, 100 px tall. Turned clockwise it sits 100 px wide, 20 px tall,
        // mirrored to the far side of the crop's height.
        val turned = RectI(cropHeight - 120, 10, cropHeight - 20, 30)

        val source = QuarterTurn.toSource(turned, clockwise = true, cropWidth = cropWidth, cropHeight = cropHeight)

        assertEquals(RectI(10, 20, 30, 120), source)
    }

    @Test
    fun `a counter-clockwise turn is undone back onto the crop`() {
        val turned = RectI(20, cropWidth - 30, 120, cropWidth - 10)

        val source = QuarterTurn.toSource(turned, clockwise = false, cropWidth = cropWidth, cropHeight = cropHeight)

        assertEquals(RectI(10, 20, 30, 120), source)
    }

    @Test
    fun `a quarter turn swaps the box's own sides`() {
        val whole = RectI(0, 0, cropHeight, cropWidth)

        val source = QuarterTurn.toSource(whole, clockwise = true, cropWidth = cropWidth, cropHeight = cropHeight)

        assertEquals(0, source.left)
        assertEquals(0, source.top)
        assertEquals(cropWidth, source.right)
        assertEquals(cropHeight, source.bottom)
    }
}
