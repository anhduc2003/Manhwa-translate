package com.manhwatranslate.core.render

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.BubbleLayoutAnalyzer
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.layout.TextContainer
import com.manhwatranslate.core.layout.TextLayoutEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A block laid out level and then turned by the compositor takes more room than the layout
 * measured: its corners swing out of the box, and on a round bubble they swing onto the wall. The
 * fit here is what keeps a tilted line inside the bubble it was fitted to.
 */
class RotationFitTest {

    private val measurer = FakeMonospaceMeasurer()
    private val box = RectI(10, 10, 210, 110)

    private fun layoutOf(text: String = "Xin chào", inBox: RectI = box) =
        TextLayoutEngine(measurer).layout(text, inBox)

    private fun item(
        degrees: Float,
        width: Float = 180f,
        height: Float = 60f,
        layout: com.manhwatranslate.core.layout.TextLayout = layoutOf(),
    ) = RenderItem(
        layout = layout.copy(
            // A block whose lettering fills the height it is given: line boxes and cap band agree.
            blockHeightPx = height,
            lineHeightPx = height,
            capHeightPx = height,
        ),
        style = RenderStyle(),
        rotationDegrees = degrees,
    )

    /** A dark page with a white round bubble on it, the shape every tilted caption has to stay in. */
    private fun bubblePage(width: Int = 716, height: Int = 700) = ArgbImage(
        width,
        height,
        IntArray(width * height) { index ->
            val x = index % width - 358f
            val y = index / width - 350f
            val inside = (x * x) / (200f * 200f) + (y * y) / (120f * 120f) <= 1f
            if (inside) 0xFFFFFFFF.toInt() else 0xFF2A2A32.toInt()
        },
    )

    @Test
    fun `a level block is drawn at its own size`() {
        assertEquals(1f, RotationFit.scale(item(0f), 190f), 0.0001f)
    }

    @Test
    fun `a block turned over a round bubble is squeezed into the bubble, not just its box`() {
        val page = bubblePage()
        // The box is the rotated-text page's own: 398x218 around the ellipse's centre, holding a
        // 357x57 block level and turned. The ellipse narrows the rows the block's corners reach.
        val roundBox = RectI(160, 241, 558, 459)
        val interior = BubbleLayoutAnalyzer.interior(page, roundBox, roundBox, -14f)
        assertTrue(interior.foundOutline, "the probe page has a wall to measure")
        val turned = item(-14f, width = 357f, height = 57f, layout = layoutOf(inBox = roundBox).copy(container = interior))

        assertEquals(
            1f,
            RotationFit.scale(
                turned.copy(layout = turned.layout.copy(container = TextContainer.rectangle(roundBox))),
                357f,
            ),
            0.0001f,
            "a plain box asks for no squeeze",
        )
        val scale = RotationFit.scale(turned, 357f)
        assertTrue(scale < 0.98f, "the ellipse narrows the rows the turned corners reach, got $scale")

        // Every probed point of the drawn block lands on bubble paper.
        val radians = Math.toRadians(-14.0)
        val cosine = cos(radians).toFloat()
        val sine = sin(radians).toFloat()
        val halfWidth = 357f * scale / 2f
        val halfHeight = 57f * scale / 2f
        val centerX = roundBox.centerX.toFloat()
        val centerY = roundBox.centerY.toFloat()
        for (step in 0..40) {
            val t = 2f * step / 40 - 1f
            for ((u, v) in listOf(t * halfWidth to -halfHeight, t * halfWidth to halfHeight)) {
                val x = centerX + u * cosine - v * sine
                val y = centerY + u * sine + v * cosine
                val span = interior.spanAt(y)
                assertTrue(
                    x >= span.left - 0.5f && x <= span.right + 0.5f,
                    "turned corner ($x, $y) left the bubble interior ${span.left}..${span.right}",
                )
                assertTrue(
                    !Colors.isDark(page.get(x.toInt().coerceIn(0, page.width - 1), y.toInt().coerceIn(0, page.height - 1))),
                    "turned corner ($x, $y) landed on the artwork",
                )
            }
        }
    }

    @Test
    fun `a block that already fits the bubble keeps its size`() {
        val interior = BubbleLayoutAnalyzer.interior(bubblePage(), box, box, 0f)
        val small = item(-14f, width = 40f, height = 20f, layout = layoutOf().copy(container = interior))
        assertEquals(1f, RotationFit.scale(small, 40f), 0.0001f)
    }

    @Test
    fun `an empty block asks for no scaling`() {
        assertEquals(1f, RotationFit.scale(item(-30f), 0f), 0.0001f)
    }
}
