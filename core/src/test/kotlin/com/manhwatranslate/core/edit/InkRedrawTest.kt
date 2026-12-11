package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class InkRedrawTest {

    private val paper = Colors.opaque(250, 250, 250)
    private val ink = Colors.opaque(20, 20, 24)

    @Test
    fun `a stroke broken by an erase is drawn back across the gap`() {
        val source = ArgbImage.filled(160, 80, paper)
        for (x in 10 until 150) for (y in 38 until 42) source.set(x, y, ink)
        val cleaned = source.copy()
        // Simulate lettering erased over the line: a 30px hole in the middle of the stroke.
        for (x in 65 until 95) for (y in 30 until 50) cleaned.set(x, y, paper)

        val patch = InkRedraw.redrawErasedStrokes(
            cleaned,
            source,
            RectI(40, 20, 120, 60),
            InkRedraw.Options(reachPx = 40),
        )
        assertNotNull(patch)
        val redrawn = Colors.luminance(cleaned.get(80, 40))
        assertTrue(redrawn < 140f, "the erased part of the line should be drawn back, got luminance $redrawn")
        assertEquals(paper, cleaned.get(80, 10), "pixels the source had no ink on must stay untouched")
    }

    @Test
    fun `nothing is drawn where the source had no ink, so a bubble stays empty`() {
        val source = ArgbImage.filled(120, 120, paper)
        val cleaned = source.copy()
        // A round outline survives; the empty interior was never ink, so it must never gain a line.
        for (x in 20 until 100) {
            cleaned.set(x, 20, ink)
            cleaned.set(x, 100, ink)
        }
        for (y in 20 until 100) {
            cleaned.set(20, y, ink)
            cleaned.set(100, y, ink)
        }
        assertNull(InkRedraw.redrawErasedStrokes(cleaned, source, RectI(10, 10, 110, 110)))
        assertEquals(paper, cleaned.get(60, 60))
    }

    @Test
    fun `an erase that cut nothing returns no patch`() {
        val page = ArgbImage.filled(80, 80, paper)
        assertNull(InkRedraw.redrawErasedStrokes(page, page.copy(), RectI(0, 0, 80, 80)))
    }

    @Test
    fun `the redraw records an undoable patch`() {
        val source = ArgbImage.filled(100, 60, paper)
        for (x in 10 until 90) for (y in 28 until 32) source.set(x, y, ink)
        val cleaned = source.copy()
        for (x in 40 until 60) for (y in 20 until 40) cleaned.set(x, y, paper)
        val patch = InkRedraw.redrawErasedStrokes(cleaned, source, null)
        assertNotNull(patch)
        patch!!.applyBefore(cleaned)
        assertEquals(paper, cleaned.get(50, 30))
    }
}
