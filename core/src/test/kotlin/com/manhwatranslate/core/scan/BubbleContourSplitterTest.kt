package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.LetteringOrientation
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BubbleContourSplitterTest {

    private fun page(): ArgbImage = ArgbImage.filled(400, 400, Colors.opaque(252, 252, 252))

    private fun outline(image: ArgbImage, topAt: (Int) -> Int) {
        for (x in 80 until 320) {
            val y = topAt(x)
            for (dy in 0 until 3) image.set(x, y + dy, Colors.opaque(12, 12, 12))
        }
    }

    private fun column(x: Int, text: String) = TextLine(RectI(x, 140, x + 20, 300), text)

    private fun region(lines: List<TextLine>) = TextRegion(
        id = 0,
        box = lines.map { it.box }.reduce { left, right -> left.union(right) },
        lines = lines,
        text = lines.joinToString("") { it.text },
        orientation = LetteringOrientation.VERTICAL,
    )

    @Test
    fun `a notch over a real column gap splits two overlapping balloons`() {
        val image = page()
        // Two balloon tops meet in a V at x=200; the front balloon hides the seam below it.
        outline(image) { x -> if (x in 185..215) 190 else 130 }
        val lines = listOf(column(120, "あ"), column(150, "い"), column(250, "う"), column(280, "え"))

        val split = BubbleContourSplitter.split(image, listOf(region(lines)))

        assertEquals(2, split.size, split.joinToString { it.text })
        assertEquals("あい", split[0].text)
        assertEquals("うえ", split[1].text)
        assertEquals(RectI(120, 140, 170, 300), split[0].box)
        assertEquals(RectI(250, 140, 300, 300), split[1].box)
    }

    @Test
    fun `a single balloon with a wide column gap stays one region`() {
        val image = page()
        outline(image) { 130 }
        val lines = listOf(column(120, "あ"), column(150, "い"), column(250, "う"), column(280, "え"))

        val split = BubbleContourSplitter.split(image, listOf(region(lines)))

        assertEquals(1, split.size)
        assertEquals("あいうえ", split.single().text)
    }

    @Test
    fun `a decorative notch without a column gap stays one region`() {
        val image = page()
        outline(image) { x -> if (x in 175..185) 190 else 130 }
        val lines = listOf(column(120, "あ"), column(140, "い"), column(160, "う"), column(180, "え"))

        val split = BubbleContourSplitter.split(image, listOf(region(lines)))

        assertEquals(1, split.size, "a notch over lettering is not a balloon seam")
    }

    @Test
    fun `a tiny ruby run between columns does not hide the seam`() {
        val image = page()
        outline(image) { x -> if (x in 185..215) 190 else 130 }
        val ruby = TextLine(RectI(205, 150, 220, 180), "そら")
        val lines = listOf(
            column(120, "あ"),
            column(150, "い"),
            ruby,
            column(250, "う"),
            column(280, "え"),
        )

        val split = BubbleContourSplitter.split(image, listOf(region(lines)))

        assertEquals(2, split.size, split.joinToString { it.text })
        assertTrue(split[0].text.contains("あい"))
        assertTrue(split[1].text.contains("うえ"))
    }
}
