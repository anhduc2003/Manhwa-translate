package com.manhwatranslate.core.layout

import com.manhwatranslate.core.erase.InkMetrics
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FontEstimatorTest {

    private fun region(text: String, box: RectI, lines: Int = 1) = TextRegion(
        id = 0,
        box = box,
        lines = List(lines) { index ->
            TextLine(
                RectI(box.left, box.top + index * (box.height / lines), box.right, box.top + (index + 1) * (box.height / lines)),
                text,
            )
        },
        text = text,
    )

    @Test
    fun `thick strokes select a black weight`() {
        val result = FontEstimator.estimate(
            region = region("Hello", RectI(0, 0, 300, 40)),
            metrics = InkMetrics(coverage = 0.4f, strokeWidthPx = 14f, slant = 0f, inkCount = 500),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )
        assertEquals(FontWeightLevel.BLACK, result.font.weight)
        assertTrue(result.strokeRatio > 0.3f)
    }

    @Test
    fun `thin strokes select a regular weight`() {
        val result = FontEstimator.estimate(
            region = region("Hello there", RectI(0, 0, 300, 40)),
            metrics = InkMetrics(coverage = 0.2f, strokeWidthPx = 2.5f, slant = 0f, inkCount = 300),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )
        assertEquals(FontWeightLevel.REGULAR, result.font.weight)
        assertFalse(result.font.italic)
    }

    @Test
    fun `slant produces an italic font`() {
        val result = FontEstimator.estimate(
            region = region("Narration line", RectI(0, 0, 300, 40)),
            metrics = InkMetrics(coverage = 0.25f, strokeWidthPx = 5f, slant = 0.4f, inkCount = 300),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )
        assertTrue(result.font.italic)
    }

    @Test
    fun `a slight lean in the original stays upright`() {
        // A leaning face measured at about a fifth of a pixel per row reads as upright lettering to
        // a reader. Setting the whole bubble in italic to match it is the warped look a real page
        // reported, so only an unmistakable slant switches the face.
        val result = FontEstimator.estimate(
            region = region("Đừng động vào cô ấy", RectI(0, 0, 300, 40)),
            metrics = InkMetrics(coverage = 0.25f, strokeWidthPx = 5f, slant = 0.22f, inkCount = 300),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )
        assertFalse(result.font.italic, "a 0.22 lean set the bubble in italic")
    }

    @Test
    fun `a short heavy shout still sets in the dialogue face`() {
        // The display face is decorative: it has no lower case and reads as a title. Dialogue is
        // dialogue however short and heavy it is, so the automatic pick stays on the dialogue
        // family and the display face is only used when it is chosen by name.
        val result = FontEstimator.estimate(
            region = region("BOOM", RectI(0, 0, 300, 60)),
            metrics = InkMetrics(coverage = 0.4f, strokeWidthPx = 20f, slant = 0f, inkCount = 600),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )
        assertEquals(FontFamilyKind.SANS, result.font.family)
        assertEquals(FontWeightLevel.BLACK, result.font.weight)
    }

    @Test
    fun `caps dialogue that is not a shout keeps the dialogue family`() {
        val result = FontEstimator.estimate(
            region = region("ARE YOU A DESTROYER?", RectI(0, 0, 300, 60)),
            metrics = InkMetrics(coverage = 0.3f, strokeWidthPx = 6f, slant = 0f, inkCount = 300),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )
        assertEquals(FontFamilyKind.SANS, result.font.family)
    }

    @Test
    fun `a pinned family wins over the heuristic`() {
        val result = FontEstimator.estimate(
            region = region("BOOM", RectI(0, 0, 300, 60)),
            metrics = InkMetrics(coverage = 0.3f, strokeWidthPx = 8f, slant = 0f, inkCount = 300),
            preferredFamily = FontFamilyKind.SERIF,
            maxSizePx = 96f,
            minSizePx = 11f,
        )
        assertEquals(FontFamilyKind.SERIF, result.font.family)
    }

    @Test
    fun `estimated size follows the original line height`() {
        val result = FontEstimator.estimate(
            region = region("Line one\nLine two", RectI(0, 0, 300, 80), lines = 2),
            metrics = InkMetrics(coverage = 0.2f, strokeWidthPx = 4f, slant = 0f, inkCount = 200),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )
        assertTrue(result.estimatedTextSizePx in 25f..40f, "size ${result.estimatedTextSizePx}")
    }

@Test
    fun `a japanese column block is sized by its column width`() {
        val columns = (0 until 5).map { index ->
            TextLine(RectI(10 + index * 20, 10, 28 + index * 20, 310), "あ")
        }
        val region = TextRegion(
            id = 0,
            box = RectI(10, 10, 110, 310),
            lines = columns,
            text = "あああああ",
        )
        val result = FontEstimator.estimate(
            region = region,
            metrics = InkMetrics(coverage = 0.2f, strokeWidthPx = 2f, slant = 0f, inkCount = 300),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 6f,
        )
        assertTrue(result.estimatedTextSizePx < 25f, "column width, not a 300px bubble: ${result.estimatedTextSizePx}")
    }
}
