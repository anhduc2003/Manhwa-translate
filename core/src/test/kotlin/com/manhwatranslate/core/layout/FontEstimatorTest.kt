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
    fun `a real lean in the original sets the bubble in italic`() {
        // A real chapter's italic face measured 0.20 of shear on every one of its lines; at the old
        // seventeen-degree threshold that page was drawn upright, which is the miss a reader sees.
        val result = FontEstimator.estimate(
            region = region("Đừng động vào cô ấy", RectI(0, 0, 300, 40)),
            metrics = InkMetrics(coverage = 0.25f, strokeWidthPx = 5f, slant = 0.22f, inkCount = 300),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )
        assertTrue(result.font.italic, "a 0.22 lean stayed upright")
    }

    @Test
    fun `a couple of hundredths of lean stays upright`() {
        // Upright lettering on the same chapter measured 0.00 to 0.10; that is the noise the
        // threshold has to sit above, not the lean of a face drawn at an angle.
        val result = FontEstimator.estimate(
            region = region("Đừng động vào cô ấy", RectI(0, 0, 300, 40)),
            metrics = InkMetrics(coverage = 0.25f, strokeWidthPx = 5f, slant = 0.10f, inkCount = 300),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )
        assertFalse(result.font.italic, "a 0.10 lean set the bubble in italic")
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
        // A column is one glyph wide, so the size is the column width — not a pitch measured on it,
        // which would set every vertical Japanese block a quarter smaller than its lettering.
        assertEquals(0.9f * 18f, result.estimatedTextSizePx, 0.6f, "an 18px column is an 18px glyph")
    }

    @Test
    fun `a region box grown past its lettering does not inflate the estimated size`() {
        // Two lines of 30px lettering on a 46px pitch. The erase stage grew the region box down
        // over the bubble, so the box is 154px tall where the lettering itself is 76px: dividing the
        // box by the line count put the lettering at 60px, and every translation in that bubble was
        // drawn at nearly twice the size of the original.
        val lines = listOf(
            TextLine(RectI(15, 243, 575, 273), "first line"),
            TextLine(RectI(149, 290, 441, 319), "second line"),
        )
        val region = TextRegion(
            id = 0,
            box = RectI(13, 227, 577, 381),
            lines = lines,
            text = "first line second line",
        )

        val result = FontEstimator.estimate(
            region = region,
            metrics = InkMetrics(coverage = 0.3f, strokeWidthPx = 4f, slant = 0f, inkCount = 400),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )

        assertTrue(
            result.estimatedTextSizePx in 30f..40f,
            "the grown box set the lettering at ${result.estimatedTextSizePx}px",
        )
    }

    @Test
    fun `a line with nothing below the baseline is sized from its ascender`() {
        // Uppercase lettering sits on the baseline, so its line box is the ascender alone — about
        // four fifths of the size, not the nine tenths a line with a descender spans. Reading it
        // with the descender share set it a tenth under the original: a 28px line whose box is
        // 20px was drawn at 22px.
        val region = TextRegion(
            id = 0,
            box = RectI(94, 51, 306, 71),
            lines = listOf(TextLine(RectI(94, 51, 306, 71), "THE SEAL BROKE")),
            text = "THE SEAL BROKE",
        )

        val result = FontEstimator.estimate(
            region = region,
            metrics = InkMetrics(coverage = 0.3f, strokeWidthPx = 3f, slant = 0f, inkCount = 200),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )

        assertTrue(
            result.estimatedTextSizePx in 23f..26f,
            "a 20px ascender box is a ${result.estimatedTextSizePx}px face",
        )
    }

    @Test
    fun `a line that hangs below the baseline keeps the descender share`() {
        val region = TextRegion(
            id = 0,
            box = RectI(94, 51, 306, 71),
            lines = listOf(TextLine(RectI(94, 51, 306, 71), "broke open.")),
            text = "broke open.",
        )

        val result = FontEstimator.estimate(
            region = region,
            metrics = InkMetrics(coverage = 0.3f, strokeWidthPx = 3f, slant = 0f, inkCount = 200),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )

        assertTrue(
            result.estimatedTextSizePx in 21f..24f,
            "a 20px line box with a descender is a ${result.estimatedTextSizePx}px face",
        )
    }

    @Test
    fun `a line of capitals inside a ring is sized from its letters, not from the ring`() {
        // The pipeline takes the ring back off a line that hangs below the baseline, because such a
        // line fills its em box; a line of capitals keeps its ring in the box it hands over. A 22px
        // line in a 4.8px brown ring measured 23px of box and was set at 28px — 28% larger than
        // the lettering it replaced.
        val region = TextRegion(
            id = 0,
            box = RectI(648, 1457, 811, 1480),
            lines = listOf(TextLine(RectI(648, 1457, 811, 1480), "Hold on to me.")),
            text = "Hold on to me.",
            lettering = LetteringStyle(
                outline = 0xFF5A4E44.toInt(),
                outlineWidthPx = 4.8f,
                fillInsideRing = true,
            ),
        )

        val result = FontEstimator.estimate(
            region = region,
            metrics = InkMetrics(coverage = 0.4f, strokeWidthPx = 4f, slant = 0f, inkCount = 300),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )

        assertTrue(
            result.estimatedTextSizePx in 21f..24f,
            "a 23px box around a 4.8px ring is a 22px face, not ${result.estimatedTextSizePx}px",
        )
    }

    @Test
    fun `a line that hangs below the baseline is not cut a second time for its ring`() {
        // The pipeline hands this one over with the ring already off the box.
        val region = TextRegion(
            id = 0,
            box = RectI(94, 51, 306, 74),
            lines = listOf(TextLine(RectI(94, 51, 306, 74), "broke open.")),
            text = "broke open.",
            lettering = LetteringStyle(outline = 0xFF5A4E44.toInt(), outlineWidthPx = 4.8f),
        )

        val result = FontEstimator.estimate(
            region = region,
            metrics = InkMetrics(coverage = 0.3f, strokeWidthPx = 3f, slant = 0f, inkCount = 200),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )

        assertTrue(
            result.estimatedTextSizePx in 24f..27f,
            "a 23px box with a descender is a 26px face, not ${result.estimatedTextSizePx}px",
        )
    }

    @Test
    fun `a single line is sized by its own line box, not by the region box`() {
        // A 28px line of lettering inside a region box the scan stage grew to 75px tall: the box
        // alone reads the lettering as 58px and every translation on the page came out at 52px,
        // nearly twice the original. The line box is 25px of ink, which is a 28px face.
        val region = TextRegion(
            id = 0,
            box = RectI(94, 51, 306, 126),
            lines = listOf(TextLine(RectI(94, 51, 306, 76), "Chương 12")),
            text = "Chương 12",
        )

        val result = FontEstimator.estimate(
            region = region,
            metrics = InkMetrics(coverage = 0.3f, strokeWidthPx = 3f, slant = 0f, inkCount = 200),
            preferredFamily = null,
            maxSizePx = 96f,
            minSizePx = 11f,
        )

        assertTrue(
            result.estimatedTextSizePx in 26f..31f,
            "a 25px line box is a 28px face, not a ${result.estimatedTextSizePx}px one",
        )
    }
}
