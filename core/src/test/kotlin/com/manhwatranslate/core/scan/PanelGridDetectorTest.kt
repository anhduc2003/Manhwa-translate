package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PanelGridDetectorTest {

    private val paper = Colors.opaque(252, 252, 252)
    private val ink = Colors.opaque(18, 18, 18)
    private val shade = Colors.opaque(145, 145, 145)

    private fun ArgbImage.outline(rect: RectI) {
        for (y in rect.top until rect.bottom) {
            for (x in rect.left until rect.right) {
                if (x < rect.left + 4 || x >= rect.right - 4 || y < rect.top + 4 || y >= rect.bottom - 4) {
                    set(x, y, ink)
                }
            }
        }
    }

    private fun page(): ArgbImage {
        val image = ArgbImage.filled(600, 900, paper)
        val top = RectI(50, 50, 550, 300)
        val midLeft = RectI(50, 340, 250, 600)
        val midRight = RectI(280, 340, 550, 600)
        val bottom = RectI(50, 640, 550, 850)
        listOf(top, midLeft, midRight, bottom).forEach { image.outline(it) }
        // A little art inside each panel so the interior is not a blank sheet.
        for (rect in listOf(top, midLeft, midRight, bottom)) {
            for (y in rect.top + 20 until rect.bottom - 20 step 8) {
                for (x in rect.left + 20 until rect.right - 20 step 8) {
                    if ((x + y) % 3 == 0) image.set(x, y, shade)
                }
            }
        }
        return image
    }

    @Test
    fun `panels are split by their borders and read right to left`() {
        val panels = PanelGridDetector.detect(page())
        assertEquals(4, panels.size, panels.joinToString())
        assertTrue(panels[0].top < panels[1].top)
        assertTrue(panels[1].left > panels[2].left, "right panel must come before left: $panels")
        assertTrue(panels[3].top > panels[1].top)
    }

    @Test
    fun `a page without a panel border falls back to no panel map`() {
        val image = ArgbImage.filled(600, 900, paper)
        for (y in 100 until 800) for (x in 100 until 500) image.set(x, y, shade)
        assertTrue(PanelGridDetector.detect(image).isEmpty())
    }
}
