package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextLayoutEngineTest {

    private val measurer = FakeMonospaceMeasurer()
    private val engine = TextLayoutEngine(measurer)

    @Test
    fun `short text keeps a large font size inside a big bubble`() {
        val layout = engine.layout("Hi there", RectI(0, 0, 400, 300), LayoutStyle(maxTextSizePx = 60f))
        assertTrue(layout.fits)
        assertTrue(layout.textSizePx > 30f, "expected a large size, got ${layout.textSizePx}")
        assertEquals(1, layout.lines.size)
    }

    @Test
    fun `long text shrinks until it fits`() {
        val box = RectI(0, 0, 200, 90)
        val short = engine.layout("Hello", box, LayoutStyle(maxTextSizePx = 48f))
        val long = engine.layout(
            "This sentence is much longer than the bubble and must wrap across several lines",
            box,
            LayoutStyle(maxTextSizePx = 48f),
        )
        assertTrue(short.textSizePx > long.textSizePx)
        assertTrue(long.lines.size > 1)
    }

    @Test
    fun `no line exceeds the available width`() {
        val box = RectI(10, 20, 310, 260)
        val text = "Tôi chưa từng nghĩ mọi chuyện lại kết thúc như thế này cả"
        val layout = engine.layout(text, box, LayoutStyle(maxTextSizePx = 70f))
        val limit = layout.availableWidth
        for (line in layout.lines) {
            val width = measurer.measureWidth(line, layout.textSizePx, layout.font)
            assertTrue(width <= limit + 0.5f, "line '$line' is ${width}px > $limit")
        }
    }

    @Test
    fun `block height stays inside the bubble`() {
        val box = RectI(0, 0, 260, 120)
        val layout = engine.layout(
            "Cánh cổng này đã đóng suốt trăm năm rồi. Chưa ai quay về còn sống cả.",
            box,
            LayoutStyle(maxTextSizePx = 64f),
        )
        assertTrue(layout.blockHeightPx <= box.height, "block ${layout.blockHeightPx} > ${box.height}")
    }

    @Test
    fun `cjk text wraps without spaces`() {
        val layout = engine.layout(
            "この門は百年も閉ざされている",
            RectI(0, 0, 120, 200),
            LayoutStyle(maxTextSizePx = 40f),
        )
        assertTrue(layout.lines.size >= 2)
        assertTrue(layout.lines.all { it.isNotEmpty() })
    }

    @Test
    fun `a single huge word is broken by characters`() {
        val layout = engine.layout(
            "Supercalifragilisticexpialidocious",
            RectI(0, 0, 80, 200),
            LayoutStyle(maxTextSizePx = 40f),
        )
        assertTrue(layout.lines.size >= 2)
        val limit = layout.availableWidth
        layout.lines.forEach { line ->
            assertTrue(measurer.measureWidth(line, layout.textSizePx, layout.font) <= limit + 0.5f)
        }
    }

    @Test
    fun `text that can never fit is reported as not fitting`() {
        val layout = engine.layout(
            "word ".repeat(120),
            RectI(0, 0, 40, 40),
            LayoutStyle(maxTextSizePx = 40f, minTextSizePx = 20f, maxLines = 3),
        )
        assertFalse(layout.fits)
        assertTrue(layout.lines.size > 3)
        val widest = layout.lines.maxOf { measurer.measureWidth(it, layout.textSizePx, layout.font) }
        assertTrue(widest * layout.scaleToFit(widest) <= layout.availableWidth + 0.01f)
    }

    @Test
    fun `blank text produces an empty layout`() {
        val layout = engine.layout("   ", RectI(0, 0, 100, 100))
        assertTrue(layout.lines.isEmpty())
        assertEquals(0f, layout.blockHeightPx)
    }

    @Test
    fun `baselines are evenly spaced and start inside the box`() {
        val box = RectI(0, 100, 300, 400)
        val layout = engine.layout("one two three four five six seven eight nine ten", box, LayoutStyle(maxTextSizePx = 40f))
        assertTrue(layout.lines.size > 2)
        val spacing = layout.baselineFor(1) - layout.baselineFor(0)
        assertEquals(layout.lineHeightPx, spacing, 0.01f)
        assertTrue(layout.baselineFor(0) > box.top)
        assertTrue(layout.baselineFor(layout.lines.lastIndex) < box.bottom)
    }

    @Test
    fun `left and right aligned lines respect bubble padding`() {
        val box = RectI(20, 30, 220, 130)
        val left = engine.layout("Short line", box, LayoutStyle(alignment = TextAlignment.LEFT))
        val right = engine.layout("Short line", box, LayoutStyle(alignment = TextAlignment.RIGHT))
        val leftWidth = measurer.measureWidth(left.lines.single(), left.textSizePx, left.font)
        val rightWidth = measurer.measureWidth(right.lines.single(), right.textSizePx, right.font)

        assertEquals(box.left + left.padding, left.leftFor(leftWidth), 0.01f)
        assertEquals(box.right - right.padding, right.leftFor(rightWidth) + rightWidth, 0.01f)
    }

    @Test
    fun `the capitals of a block are centred vertically in its box`() {
        val box = RectI(0, 0, 200, 300)
        for (text in listOf("NGẮN", "Một câu dài hơn để xuống nhiều dòng hơn nữa")) {
            val layout = engine.layout(text, box, LayoutStyle(maxTextSizePx = 40f))
            val top = layout.baselineFor(0) - layout.capHeightPx
            val bottom = layout.baselineFor(layout.lines.lastIndex)
            assertEquals(box.centerY.toFloat(), (top + bottom) / 2f, 0.01f, "block of \"$text\" is off centre")
        }
    }

    @Test
    fun `a tall bubble uses the lines its height allows instead of the source's few`() {
        // A manhwa bubble can be twice as tall as it is wide while the Korean it held was two short
        // columns. The translation is longer than the source, and the block that fits the bubble at
        // a readable size needs six lines; stopping the search three lines past the source left it
        // at four lines of half the size, with the bottom half of the bubble empty.
        val text = "Tôi không thể tin nổi chuyện này lại xảy ra ngay trước mắt mình"
        val box = RectI(0, 0, 180, 420)
        val style = { preferred: Int ->
            LayoutStyle(minTextSizePx = 11f, maxTextSizePx = 30f, preferredLines = preferred)
        }

        val free = engine.layout(text, box, style(0))
        val oneLineSource = engine.layout(text, box, style(1))
        val twoLineSource = engine.layout(text, box, style(2))

        assertEquals(free.textSizePx, oneLineSource.textSizePx, 0.01f, "the shape hint shrank the block")
        assertEquals(free.lines.size, oneLineSource.lines.size)
        assertEquals(free.textSizePx, twoLineSource.textSizePx, 0.01f)
        assertTrue(
            oneLineSource.blockHeightPx >= box.height * 0.4f,
            "the block uses ${oneLineSource.blockHeightPx} of ${box.height}px",
        )
    }

    @Test
    fun `a roomy bubble still follows the line count of the original lettering`() {
        val text = "Chuyện này thật sự rất quan trọng nên đừng có mà bỏ qua nó."
        val layout = engine.layout(
            text,
            RectI(0, 0, 300, 220),
            LayoutStyle(maxTextSizePx = 22f, preferredLines = 2, preferredSizePx = 20f),
        )

        assertTrue(layout.lines.size <= 3, "a roomy bubble was filled with ${layout.lines.size} lines")
        assertTrue(layout.textSizePx >= 18f, "the block was set at ${layout.textSizePx}px")
    }

    @Test
    fun `wrapped Vietnamese lines are balanced without exceeding the bubble width`() {
        val lines = engine.wrap("Mình cứ nghĩ mọi chuyện sẽ kết thúc như thế này", 10f, 100f)

        assertEquals(listOf("Mình cứ nghĩ mọi", "chuyện sẽ kết", "thúc như thế này"), lines)
        for (line in lines) {
            assertTrue(measurer.measureWidth(line, 10f, FontSpec.Default) <= 100f)
        }
    }

    @Test
    fun `a long translation never spills out of a small box`() {
        val layout = engine.layout(
            "Tôi đã không nghĩ rằng bước bước trên phanh trong giữa nói chuyện lại kết thúc như thế này",
            RectI(0, 0, 190, 90),
            LayoutStyle(maxTextSizePx = 34f, minTextSizePx = 11f, preferredLines = 2),
        )
        assertTrue(layout.fits, "layout should fit, size ${layout.textSizePx} lines ${layout.lines.size}")
        assertTrue(layout.blockHeightPx <= 90f, "block ${layout.blockHeightPx} exceeds the box")
        for (line in layout.lines) {
            assertTrue(
                measurer.measureWidth(line, layout.textSizePx, layout.font) <= layout.box.width,
                "line '$line' is wider than the box",
            )
        }
    }

    @Test
    fun `the shape of the original lettering is respected`() {
        val text = "Tôi đã không nghĩ rằng bước bước trên phanh trong."
        val wide = engine.layout(text, RectI(0, 0, 420, 120), LayoutStyle(maxTextSizePx = 40f, preferredLines = 2))
        val tall = engine.layout(text, RectI(0, 0, 420, 240), LayoutStyle(maxTextSizePx = 40f, preferredLines = 4))
        assertTrue(wide.lines.size <= 3, "two original lines gave ${wide.lines.size} lines")
        assertTrue(wide.textSizePx >= tall.textSizePx * 0.5f)
    }

    @Test
    fun `a small shrink keeps the line count of the original lettering`() {
        val text = "aaaa bbbb cccc dddd"
        val perChar = measurer.measureWidth("a", 1f, FontSpec.Default)
        val box = RectI(0, 0, (text.length * 20f * perChar + 10f).toInt() + 1, 100)

        val free = engine.layout(text, box, LayoutStyle(maxTextSizePx = 22f, preferredLines = 2))
        val matched = engine.layout(text, box, LayoutStyle(maxTextSizePx = 22f, preferredLines = 1))

        assertEquals(2, free.lines.size)
        assertEquals(1, matched.lines.size)
        assertTrue(matched.textSizePx >= 22f * 0.85f, "shrank too far: ${matched.textSizePx}")
    }

    @Test
    fun `the line count is not forced when it would shrink the text too far`() {
        val text = "aaaa bbbb cccc dddd"
        val perChar = measurer.measureWidth("a", 1f, FontSpec.Default)
        val box = RectI(0, 0, (text.length * 12f * perChar + 10f).toInt(), 100)

        val matched = engine.layout(text, box, LayoutStyle(maxTextSizePx = 22f, preferredLines = 1))

        assertTrue(matched.lines.size > 1)
        assertTrue(matched.textSizePx > 12f * 1.2f, "text collapsed to ${matched.textSizePx}")
    }

    @Test
    fun `a long word shrinks the text instead of being cut across lines`() {
        val text = "ĐỌC SỚM TẠI OMEGASCANS.ORG"
        val perChar = measurer.measureWidth("a", 1f, FontSpec.Default)
        val longestWord = "OMEGASCANS.ORG"
        val box = RectI(0, 0, (longestWord.length * 24f * perChar + 10f).toInt(), 160)

        val layout = engine.layout(text, box, LayoutStyle(maxTextSizePx = 40f))

        assertTrue(layout.lines.any { it.contains(longestWord) }, "word was split: ${layout.lines}")
    }

    @Test
    fun `the outline is reserved so stroked text stays inside`() {
        val text = "Ngươi nghĩ mình có thể chạy thoát khỏi ta sao"
        val layout = engine.layout(
            text,
            RectI(0, 0, 240, 100),
            LayoutStyle(maxTextSizePx = 32f, strokeWidthFactor = 0.09f),
        )
        val widest = layout.lines.maxOf { measurer.measureWidth(it, layout.textSizePx, layout.font) }
        assertTrue(widest + layout.textSizePx * 0.09f * 2f <= layout.box.width, "outline spills past the box")
    }

    @Test
    fun `centered lines follow the bubble body axis when an upper row has a side indent`() {
        val bounds = RectI(60, 40, 240, 180)
        val lefts = IntArray(bounds.height) { row -> if (row < 42) 108 else 60 }
        val rights = IntArray(bounds.height) { 240 }
        val container = TextContainer(
            bounds = bounds,
            paddingPx = 6f,
            outlinePx = 2f,
            foundOutline = true,
            lefts = lefts,
            rights = rights,
        )
        val layout = engine.layout(
            "NHUNG HIEN\nTAI TAO KHONG\nTHE DE BI THAY O CHON\nDONG NGUOI",
            container,
            LayoutStyle(
                minTextSizePx = 12f,
                maxTextSizePx = 16f,
                preserveLineBreaks = true,
                alignment = TextAlignment.CENTER,
            ),
        )
        assertEquals(4, layout.lines.size)
        val centers = layout.lines.mapIndexed { index, line ->
            val w = measurer.measureWidth(line, layout.textSizePx, layout.font)
            layout.leftFor(w, index) + w / 2f
        }
        // Top line should stay near the body center (~150) rather than shifting far right (~174).
        assertTrue(
            kotlin.math.abs(centers[0] - centers[2]) <= 6f,
            "top line drifted away from body axis: centers=$centers",
        )
    }
}
