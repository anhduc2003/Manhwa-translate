package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The container is the shape a bubble leaves free, not its bounding box. These tests use outlines
 * that are broken the way a real page breaks them — a tail's opening, a stretch the eraser took
 * with it — and check that a long translation still uses the interior and still stays inside it.
 */
class BubbleInteriorTest {

    private val measurer = FakeMonospaceMeasurer()
    private val engine = TextLayoutEngine(measurer)

    /** White bubble on a black page, with the right-hand arc of its outline missing. */
    private fun brokenBubble(gapDegrees: IntRange = 0..14): ArgbImage {
        val image = ArgbImage.filled(360, 260, Colors.opaque(0, 0, 0))
        for (y in 0 until 260) {
            for (x in 0 until 360) {
                val dx = (x - 180) / 140f
                val dy = (y - 130) / 90f
                val distance = dx * dx + dy * dy
                if (distance <= 1f) image.set(x, y, Colors.opaque(255, 255, 255))
                val degrees = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toInt()
                val inGap = degrees in gapDegrees
                if (abs(distance - 1f) < 0.06f && !inGap) image.set(x, y, Colors.opaque(12, 12, 12))
            }
        }
        return image
    }

    private val longText = "Cánh cổng này đã đóng suốt trăm năm rồi, chưa một ai quay về còn sống cả."

    @Test
    fun `an interior is handed back at the lettering's own scale`() {
        // A one-line caption in a bubble many times its size. Handing the whole bubble back is the
        // shape a missed wall also describes, so the caller refuses it and the block is set in its
        // own line box: 12px lettering in a bubble that holds 24px.
        val image = brokenBubble()
        val base = RectI(150, 119, 210, 141)
        val container = BubbleAnalyzerHelper.interior(image, base)

        assertTrue(container.foundOutline, "the bubble walls should be found")
        assertTrue(
            container.bounds.height <= base.height * 4 + 1,
            "a ${base.height}px line was handed a ${container.bounds.height}px interior",
        )
        assertTrue(
            container.bounds.height > base.height * 2,
            "the interior shrank to ${container.bounds}, no room for the translation",
        )
        assertTrue(container.coverageOf(base) > 0.99f, "the lettering is not inside ${container.bounds}")
    }

    @Test
    fun `a broken outline still gives the translation the whole interior`() {
        val image = brokenBubble()
        val base = RectI(150, 116, 210, 144)
        val container = BubbleAnalyzerHelper.interior(image, base)
        assertTrue(container.foundOutline, "the walls that are there should be found")
        assertTrue(
            container.bounds.width > base.width * 2,
            "interior hit only ${container.bounds}, the OCR box was $base",
        )

        val layout = engine.layout(longText, container, LayoutStyle(maxTextSizePx = 26f, preferredLines = 2))
        assertTrue(layout.lines.size >= 2)
        assertEveryLineInside(container, layout)
    }

    @Test
    fun `no line of a fitted translation touches the outline`() {
        val image = brokenBubble()
        val container = BubbleAnalyzerHelper.interior(image, RectI(150, 116, 210, 144))
        val layout = engine.layout(
            "Ngươi nghĩ mình có thể chạy thoát khỏi ta sao? Đừng mơ tới chuyện đó nữa.",
            container,
            LayoutStyle(maxTextSizePx = 30f, preferredLines = 2),
        )
        assertEveryLineInside(container, layout)
        for ((index, line) in layout.lines.withIndex()) {
            val width = measurer.measureWidth(line, layout.textSizePx, layout.font)
            val left = layout.leftFor(width, index)
            val baseline = layout.baselineFor(index)
            // Every row the glyphs occupy must be paper, never the dark ring.
            for (x in left.toInt()..(left + width).toInt() step 3) {
                for (y in (baseline - layout.capHeightPx).toInt()..baseline.toInt()) {
                    if (x !in 0 until image.width || y !in 0 until image.height) continue
                    assertTrue(
                        Colors.luminance(image.get(x, y)) > 100f,
                        "line $index touches the outline at ($x,$y): '$line'",
                    )
                }
            }
        }
    }

    @Test
    fun `a turned bubble keeps its interior instead of being skipped`() {
        val image = brokenBubble(gapDegrees = 88..104)
        val base = RectI(150, 116, 210, 144)
        val upright = BubbleAnalyzerHelper.interior(image, base, rotationDegrees = 24f)
        assertTrue(upright.foundOutline, "a rotated region must still find its walls")
        assertTrue(upright.bounds.width > base.width * 2, "interior was only ${upright.bounds}")
        val layout = engine.layout(longText, upright, LayoutStyle(maxTextSizePx = 24f, preferredLines = 2))
        assertEveryLineInside(upright, layout)
    }

    @Test
    fun `a tail is not somewhere to set the last line`() {
        val image = ArgbImage.filled(340, 300, Colors.opaque(255, 255, 255))
        for (y in 0 until 300) {
            for (x in 0 until 340) {
                val dx = (x - 170) / 130f
                val dy = (y - 120) / 95f
                val distance = dx * dx + dy * dy
                if (distance <= 1f) image.set(x, y, Colors.opaque(255, 255, 255))
                if (abs(distance - 1f) < 0.05f) image.set(x, y, Colors.opaque(15, 15, 15))
            }
        }
        // A pointed tail hanging off the bottom, joined to the bubble through a gap in its wall.
        for (y in 210 until 285) {
            val width = (y - 210) * 18 / 75
            for (x in 160 - width..160 + width) {
                image.set(x, y, Colors.opaque(255, 255, 255))
                if (abs(x - (160 - width)) <= 1 || abs(x - (160 + width)) <= 1) {
                    image.set(x, y, Colors.opaque(15, 15, 15))
                }
            }
        }
        val container = BubbleAnalyzerHelper.interior(image, RectI(140, 100, 200, 130))
        assertTrue(container.foundOutline)
        assertTrue(
            container.bounds.bottom < 240,
            "the tail was taken into the container: ${container.bounds}",
        )
    }

    @Test
    fun `rectangular narration box keeps wide top and bottom rows instead of oval clipping`() {
        val image = ArgbImage.filled(420, 260, Colors.opaque(20, 40, 80))
        // White rectangular box from (40, 40) to (380, 220) with a 4px black border.
        for (y in 40 until 220) {
            for (x in 40 until 380) {
                val onBorder = x < 44 || x >= 376 || y < 44 || y >= 216
                image.set(x, y, if (onBorder) Colors.opaque(12, 12, 12) else Colors.opaque(255, 255, 255))
            }
        }
        val box = RectI(70, 70, 350, 190)
        val container = BubbleAnalyzerHelper.interior(image, box)
        assertTrue(container.foundOutline)
        val upperRowY = container.bounds.top + container.bounds.height * 0.15f
        val topSpan = container.spanAt(upperRowY)
        assertTrue(
            container.interiorShare >= 0.90f && topSpan.width >= 260f,
            "top row of rectangular box clipped too narrow (${topSpan.width}, share=${container.interiorShare}), bounds=${container.bounds}",
        )
    }

    @Test
    fun `a page-wide interior is the page, not a bubble`() {
        // A white sheet with a dark border around it. The rays run to the page edge, so the
        // interior spans the page while the lettering sits well inside it: that is the page, and
        // setting a translation in it lays the block out across the whole page.
        val image = ArgbImage.filled(720, 1200, Colors.opaque(255, 255, 255))
        for (y in 0 until 1200) {
            for (x in 0 until 720) {
                if (x < 3 || y < 3 || x >= 717 || y >= 1197) image.set(x, y, Colors.opaque(0, 0, 0))
            }
        }
        val base = RectI(67, 175, 653, 396)
        val container = BubbleAnalyzerHelper.interior(image, base)

        assertTrue(!container.foundOutline, "the page was taken for a bubble: ${container.bounds}")
        assertTrue(container.bounds == base, "the fallback is the lettering's own box, got ${container.bounds}")
    }

    private fun assertEveryLineInside(container: TextContainer, layout: TextLayout) {
        for ((index, line) in layout.lines.withIndex()) {
            val width = measurer.measureWidth(line, layout.textSizePx, layout.font)
            val left = layout.leftFor(width, index)
            val baseline = layout.baselineFor(index)
            assertTrue(
                container.contains(left, baseline - layout.capHeightPx, left + width, baseline),
                "line $index '$line' leaves the interior ${container.bounds}",
            )
        }
    }
}

/** Small helper so the tests read as intent rather than as constructor arguments. */
internal object BubbleAnalyzerHelper {
    fun interior(image: ArgbImage, box: RectI, rotationDegrees: Float = 0f): TextContainer =
        BubbleLayoutAnalyzer.interior(image, box, box, rotationDegrees)
}
