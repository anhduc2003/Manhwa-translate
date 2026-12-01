package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Line balancing: the block is scored as a whole, so the ragged edge of a greedy fill — one long
 * line above a stub — does not survive. What a reader sees is a block whose lines carry roughly
 * the same weight, ending on a line with more than one word on it.
 */
class LineBalanceTest {

    private val measurer = FakeMonospaceMeasurer()
    private val engine = TextLayoutEngine(measurer)

    private fun widths(layout: TextLayout): List<Float> =
        layout.lines.map { measurer.measureWidth(it, layout.textSizePx, layout.font) }

    @Test
    fun `a long sentence comes out with lines of similar weight`() {
        val text = "Tôi đã không nghĩ rằng mọi chuyện lại kết thúc như thế này cả, thật đấy."
        val layout = engine.layout(text, RectI(0, 0, 240, 240), LayoutStyle(maxTextSizePx = 26f))
        val lineWidths = widths(layout)
        assertTrue(layout.lines.size >= 3, "expected a block, got ${layout.lines}")
        val widest = lineWidths.max()
        assertTrue(
            lineWidths.all { it >= widest * 0.62f },
            "lines are ragged: ${layout.lines} $lineWidths",
        )
    }

    @Test
    fun `the last line is never a lone word when the text can avoid it`() {
        val text = "Ngươi nghĩ rằng mình có thể chạy thoát khỏi ta sao, đồ ngốc."
        val layout = engine.layout(text, RectI(0, 0, 220, 200), LayoutStyle(maxTextSizePx = 24f))
        val lastLine = layout.lines.last()
        assertTrue(layout.lines.size >= 2)
        assertTrue(
            lastLine.trim().split(Regex("\\s+")).size >= 3,
            "the block ends on '$lastLine', which is a widow: ${layout.lines}",
        )
    }

    @Test
    fun `a centred block keeps its widest line balanced inside the box`() {
        val layout = engine.layout(
            "Chuyện này thật sự rất quan trọng nên đừng có mà bỏ qua nó.",
            RectI(10, 20, 250, 220),
            LayoutStyle(maxTextSizePx = 22f),
        )
        val lineWidths = widths(layout)
        val widest = lineWidths.max()
        assertTrue(widest <= layout.box.width)
        // A centred line is centred on the box, not pushed to one side.
        val centerOfWidest = layout.leftFor(widest, lineWidths.indexOf(widest)) + widest / 2f
        assertEquals(layout.box.centerX.toFloat(), centerOfWidest, 1.5f)
    }

    @Test
    fun `a one-word translation is set on one line, not spread out`() {
        val layout = engine.layout("Chạy!", RectI(0, 0, 200, 120), LayoutStyle(maxTextSizePx = 24f))
        assertEquals(listOf("Chạy!"), layout.lines)
    }

    @Test
    fun `the same page lays out identically every time`() {
        val box = RectI(0, 0, 260, 200)
        val text = "Đừng động vào cô ấy, cô ấy không phải người xấu đâu."
        val first = engine.layout(text, box, LayoutStyle(maxTextSizePx = 27f, preferredLines = 3))
        val second = engine.layout(text, box, LayoutStyle(maxTextSizePx = 27f, preferredLines = 3))
        assertEquals(first, second)
    }

    @Test
    fun `balanced multi-line wrap avoids a column of one-word interior stub lines`() {
        val text = "Theo mô tả, đây về cơ bản là thôi miên mục tiêu."
        val layout = engine.layout(text, RectI(0, 0, 260, 180), LayoutStyle(maxTextSizePx = 22f, preferredLines = 3))
        assertTrue(layout.lines.size <= 3, "expected balanced 2-3 lines, got ${layout.lines}")
        val interiorStubs = layout.lines.dropLast(1).count { line ->
            line.trim().split(Regex("\\s+")).size <= 1
        }
        assertEquals(0, interiorStubs, "unexpected single-word interior lines in ${layout.lines}")
    }
}
