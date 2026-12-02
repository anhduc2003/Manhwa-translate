package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The container a translation is set in has to be able to hold the box the lettering was found in.
 * A fitted interior that cannot is a wall the analyzer misread, not a small bubble.
 */
class TextContainerCoverageTest {

    @Test
    fun `a plain rectangle accepts all of the box it was made from`() {
        val box = RectI(100, 80, 300, 200)
        assertEquals(1f, TextContainer.rectangle(box).coverageOf(box))
        assertEquals(1f, TextContainer.rectangle(box).coverageOf(RectI(120, 90, 260, 190)))
    }

    @Test
    fun `a container narrower than the box reports the share it really takes`() {
        val box = RectI(0, 0, 200, 100)
        // Every row accepts only the middle 40 pixels of a 200 pixel box.
        val sliver = TextContainer.ofSpans(
            bounds = RectI(80, 0, 120, 100),
            paddingPx = 0f,
            outlinePx = 2f,
            foundOutline = true,
            lefts = IntArray(100) { 80 },
            rights = IntArray(100) { 120 },
        )
        assertEquals(0.2f, sliver.coverageOf(box), 0.001f)
    }

    @Test
    fun `rows outside the container count as no coverage`() {
        val box = RectI(0, 0, 100, 100)
        val half = TextContainer.ofSpans(
            bounds = RectI(0, 50, 100, 100),
            paddingPx = 0f,
            outlinePx = 0f,
            foundOutline = true,
            lefts = IntArray(50) { 0 },
            rights = IntArray(50) { 100 },
        )
        assertEquals(0.5f, half.coverageOf(box), 0.001f)
    }

    @Test
    fun `an empty box is no coverage at all`() {
        val container = TextContainer.rectangle(RectI(0, 0, 10, 10))
        assertTrue(container.coverageOf(RectI(5, 5, 5, 20)) == 0f)
    }
}
