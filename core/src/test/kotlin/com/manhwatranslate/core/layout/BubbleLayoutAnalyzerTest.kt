package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BubbleLayoutAnalyzerTest {

    @Test
    fun `inferAlignment detects left, right, and centered multi-line paragraphs`() {
        val leftRegion = TextRegion(
            id = 0,
            box = RectI(20, 20, 200, 90),
            lines = listOf(
                TextLine(RectI(20, 20, 190, 40), "Line one is long"),
                TextLine(RectI(21, 50, 95, 70), "Short"),
            ),
            text = "Line one is long Short",
        )
        val rightRegion = TextRegion(
            id = 1,
            box = RectI(20, 20, 200, 90),
            lines = listOf(
                TextLine(RectI(25, 20, 200, 40), "Line one is long"),
                TextLine(RectI(120, 50, 199, 70), "Short"),
            ),
            text = "Line one is long Short",
        )
        val centerRegion = TextRegion(
            id = 2,
            box = RectI(20, 20, 200, 90),
            lines = listOf(
                TextLine(RectI(30, 20, 190, 40), "Centered long"),
                TextLine(RectI(75, 50, 145, 70), "Short"),
            ),
            text = "Centered long Short",
        )
        assertEquals(TextAlignment.LEFT, BubbleLayoutAnalyzer.inferAlignment(leftRegion))
        assertEquals(TextAlignment.RIGHT, BubbleLayoutAnalyzer.inferAlignment(rightRegion))
        assertEquals(TextAlignment.CENTER, BubbleLayoutAnalyzer.inferAlignment(centerRegion))
    }

    @Test
    fun `constrainToContainer stops expanded box before dark speech bubble outline`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(255, 255, 255))
        // Draw dark rectangular container borders at x=60, x=240, y=40, y=160.
        for (y in 40..160) {
            for (x in 58..61) image.set(x, y, Colors.opaque(10, 10, 10))
            for (x in 238..241) image.set(x, y, Colors.opaque(10, 10, 10))
        }
        for (x in 60..240) {
            for (y in 38..41) image.set(x, y, Colors.opaque(10, 10, 10))
            for (y in 158..161) image.set(x, y, Colors.opaque(10, 10, 10))
        }

        val base = RectI(85, 65, 215, 135)
        val expanded = RectI(20, 10, 280, 190)
        val constrained = BubbleLayoutAnalyzer.constrainToContainer(image, base, expanded)
        assertTrue(constrained.left >= 62, "left crossed border: ${constrained.left}")
        assertTrue(constrained.right <= 238, "right crossed border: ${constrained.right}")
        assertTrue(constrained.top >= 42, "top crossed border: ${constrained.top}")
        assertTrue(constrained.bottom <= 158, "bottom crossed border: ${constrained.bottom}")
    }

    @Test
    fun `constrainToContainer shrinks a base box that runs past a round bubble`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(0, 0, 0))
        for (y in 0 until 200) {
            for (x in 0 until 300) {
                val dx = (x - 150) / 100f
                val dy = (y - 100) / 60f
                if (dx * dx + dy * dy <= 1f) image.set(x, y, Colors.opaque(255, 255, 255))
            }
        }
        val base = RectI(30, 60, 270, 140)
        val expanded = RectI(16, 50, 284, 150)
        val constrained = BubbleLayoutAnalyzer.constrainToContainer(image, base, expanded)
        assertTrue(constrained.left >= 48, "left spilled past the bubble: ${constrained.left}")
        assertTrue(constrained.right <= 252, "right spilled past the bubble: ${constrained.right}")
        assertTrue(constrained.top >= 38, "top spilled past the bubble: ${constrained.top}")
        assertTrue(constrained.bottom <= 162, "bottom spilled past the bubble: ${constrained.bottom}")
    }

    @Test
    fun `constrainToContainer expands a tight OCR box into a safe oval interior`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(255, 255, 255))
        for (y in 0 until 200) {
            for (x in 0 until 300) {
                val dx = (x - 150) / 100f
                val dy = (y - 100) / 60f
                if (kotlin.math.abs(dx * dx + dy * dy - 1f) < 0.05f) {
                    image.set(x, y, Colors.opaque(10, 10, 10))
                }
            }
        }
        for (y in 151..180) {
            val inset = (y - 151) * 20 / 29
            image.set(130 + inset, y, Colors.opaque(10, 10, 10))
            image.set(170 - inset, y, Colors.opaque(10, 10, 10))
        }

        val base = RectI(130, 92, 170, 108)
        val desired = RectI(124, 90, 176, 110)
        val interior = BubbleLayoutAnalyzer.constrainToContainer(image, base, desired)

        assertTrue(interior.width > desired.width * 1.5f, "bubble space was not used: $interior")
        assertTrue(interior.height > desired.height * 2, "bubble space was not used: $interior")
        for ((x, y) in listOf(
                interior.left to interior.top,
                interior.right to interior.top,
                interior.left to interior.bottom,
                interior.right to interior.bottom,
            )
        ) {
            assertTrue(Colors.distance(image.get(x, y), Colors.opaque(255, 255, 255)) < 48f)
        }
    }

    @Test
    fun `constrainToContainer finds an oval outline with erased side segments`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(238, 238, 238))
        for (y in 0 until 200) {
            for (x in 0 until 300) {
                val dx = (x - 150) / 100f
                val dy = (y - 100) / 60f
                val distance = dx * dx + dy * dy
                if (distance <= 1f) image.set(x, y, Colors.opaque(255, 255, 255))
                if (kotlin.math.abs(distance - 1f) < 0.05f) image.set(x, y, Colors.opaque(10, 10, 10))
            }
        }
        for (y in 92..108) {
            for (x in 49..52) image.set(x, y, Colors.opaque(255, 255, 255))
            for (x in 248..251) image.set(x, y, Colors.opaque(255, 255, 255))
        }

        val base = RectI(130, 92, 170, 108)
        val desired = RectI(124, 90, 176, 110)
        val interior = BubbleLayoutAnalyzer.constrainToContainer(image, base, desired)

        assertTrue(interior.width > desired.width, "bubble space was not used: $interior")
        assertTrue(interior.height > desired.height, "bubble space was not used: $interior")
        assertTrue(interior.left >= 50, "left crossed the bubble edge: $interior")
        assertTrue(interior.right <= 250, "right crossed the bubble edge: $interior")
    }

    @Test
    fun `sortPanelReadingOrder groups panels across white gutter before left-to-right sorting`() {
        val page = ArgbImage.filled(400, 400, Colors.opaque(255, 255, 255))
        // Top panel: right region first in input, left region higher or same row.
        val topLeft = TextRegion(0, RectI(30, 30, 140, 80), emptyList(), "TopLeft")
        val topRight = TextRegion(1, RectI(220, 35, 350, 85), emptyList(), "TopRight")
        // Gutter between y=100 and y=200 is clean white.
        val bottomLeft = TextRegion(2, RectI(40, 230, 160, 280), emptyList(), "BottomLeft")
        val ordered = BubbleLayoutAnalyzer.sortPanelReadingOrder(page, listOf(bottomLeft, topRight, topLeft))
        assertEquals(listOf("TopLeft", "TopRight", "BottomLeft"), ordered.map { it.text })
    }

    @Test
    fun `manga panels read right to left inside each band`() {
        val page = ArgbImage.filled(400, 400, Colors.opaque(255, 255, 255))
        val topLeft = TextRegion(0, RectI(30, 30, 140, 80), emptyList(), "TopLeft")
        val topRight = TextRegion(1, RectI(220, 35, 350, 85), emptyList(), "TopRight")
        val ordered = BubbleLayoutAnalyzer.sortPanelReadingOrder(
            page,
            listOf(topLeft, topRight),
            rightToLeft = true,
        )
        assertEquals(listOf("TopRight", "TopLeft"), ordered.map { it.text })
    }

    @Test
    fun `inferAlignment keeps curved oval speech bubbles centered even with right-leaning OCR lines`() {
        val region = TextRegion(
            id = 0,
            box = RectI(100, 80, 260, 170),
            lines = listOf(
                TextLine(RectI(150, 80, 258, 100), "RIGHT NOW"),
                TextLine(RectI(130, 110, 259, 130), "CANT BE SEEN"),
                TextLine(RectI(100, 140, 260, 160), "IN A CROWDED PLACE"),
            ),
            text = "RIGHT NOW CANT BE SEEN IN A CROWDED PLACE",
        )
        val bounds = RectI(70, 50, 290, 200)
        val lefts = IntArray(bounds.height)
        val rights = IntArray(bounds.height)
        for (y in 0 until bounds.height) {
            val ny = ((y.toFloat() / (bounds.height - 1)) * 2f - 1f)
            val inset = (kotlin.math.abs(ny) * 55f).toInt()
            lefts[y] = bounds.left + inset
            rights[y] = bounds.right - inset
        }
        val ovalContainer = TextContainer(
            bounds = bounds,
            paddingPx = 8f,
            outlinePx = 3f,
            foundOutline = true,
            lefts = lefts,
            rights = rights,
        )
        assertEquals(TextAlignment.CENTER, BubbleLayoutAnalyzer.inferAlignment(region, ovalContainer))
    }
}
