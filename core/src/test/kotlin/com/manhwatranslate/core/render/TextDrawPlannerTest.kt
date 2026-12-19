package com.manhwatranslate.core.render

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.layout.ShadowStyle
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.layout.TextLayoutEngine
import com.manhwatranslate.core.model.PlateShape
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The numbers both compositors draw with. Every one of them used to be worked out twice — once in
 * the Android canvas, once in the Java2D harness — and the two answers had drifted apart.
 */
class TextDrawPlannerTest {

    private val measurer = FakeMonospaceMeasurer()

    private fun layoutIn(box: RectI = RectI(10, 10, 90, 50)) =
        TextLayoutEngine(measurer).layout("Xin chào", box)

    private fun item(
        layout: TextLayout = layoutIn(),
        style: RenderStyle = RenderStyle(),
        plateColorArgb: Int = 0,
        plateShape: PlateShape = PlateShape.ROUNDED,
        platePaddingPx: Float = 0f,
    ) = RenderItem(
        layout = layout,
        style = style,
        plateColorArgb = plateColorArgb,
        plateShape = plateShape,
        platePaddingPx = platePaddingPx,
    )

    private fun palette(
        text: Int = 0xFF101010.toInt(),
        stroke: Int = 0,
        strokeScale: Float = 0f,
        shadow: Int = 0,
        shadowStyle: ShadowStyle? = null,
    ) = TextPalette(
        text = text,
        stroke = stroke,
        shadow = shadow,
        strokeScale = strokeScale,
        backgroundArgb = 0xFFFFFFFF.toInt(),
        shadowStyle = shadowStyle,
    )

    private fun measuredShadow() = ShadowStyle(offsetX = 3f, offsetY = 5f, spreadPx = 4f, argb = 0xFF6E6E70.toInt())

    @Test
    fun `a block too wide for its box is squeezed, a block that fits is not`() {
        val overflowing = layoutIn().copy(fits = false)
        val fits = layoutIn().copy(fits = true)

        assertEquals(1f, TextDrawPlanner.fitScale(item(fits), maxLineWidthPx = 500f), 0.0001f)
        assertEquals(
            overflowing.scaleToFit(400f),
            TextDrawPlanner.fitScale(item(overflowing), maxLineWidthPx = 400f),
            0.0001f,
        )
    }

    @Test
    fun `a shadow the palette dropped is never drawn`() {
        // The palette decides ink, ring and shadow; a shadow it answered zero for is not the
        // compositor's to bring back, whatever the source had measured.
        val dropped = palette(shadow = 0, shadowStyle = measuredShadow())

        assertNull(TextDrawPlanner.shadow(item(), dropped))
    }

    @Test
    fun `a measured shadow is drawn where and how thick the source had it`() {
        val layout = layoutIn().copy(textSizePx = 20f)
        val plan = TextDrawPlanner.shadow(
            item(layout),
            palette(shadow = 0xFF6E6E70.toInt(), shadowStyle = measuredShadow()),
        )

        assertNotNull(plan)
        assertEquals(0xFF6E6E70.toInt(), plan!!.argb)
        assertEquals(3f, plan.dx, 0.0001f)
        assertEquals(5f, plan.dy, 0.0001f)
        assertEquals(4f, plan.radiusPx, 0.0001f)
    }

    @Test
    fun `a style shadow with nothing measured follows the text size`() {
        val layout = layoutIn().copy(textSizePx = 30f)
        val plan = TextDrawPlanner.shadow(item(layout), palette(shadow = 0x55000000))

        assertNotNull(plan)
        assertEquals(30f * 0.03f, plan!!.dx, 0.0001f)
        assertEquals(30f * 0.05f, plan.dy, 0.0001f)
        assertEquals(30f * 0.06f, plan.radiusPx, 0.0001f)
    }

    @Test
    fun `the ring is the source's measured weight, and nothing when the palette drew no ring`() {
        val layout = layoutIn().copy(textSizePx = 20f)
        val style = RenderStyle(strokeWidthFactor = 0.06f)

        val ringed = TextDrawPlanner.ringWidthPx(
            item(layout, style).copy(strokeWidthFactor = 0.09f),
            palette(stroke = 0xFF101010.toInt(), strokeScale = 1f),
        )
        assertEquals(20f * 0.09f * 2f, ringed, 0.0001f, "the measured weight wins over the style's")

        assertEquals(
            0f,
            TextDrawPlanner.ringWidthPx(item(layout, style), palette(text = 0xFFC0392B.toInt())),
            0.0001f,
            "a block the palette lettered without a ring is not stroked",
        )
    }

    @Test
    fun `the plate pad and its corner are the same on both platforms`() {
        val layout = layoutIn(RectI(40, 20, 240, 120))
        val plate = TextDrawPlanner.plate(item(layout, plateColorArgb = 0x66000000, platePaddingPx = 8f))

        assertNotNull(plate)
        assertEquals(40f - 8f, plate!!.left, 0.0001f)
        assertEquals(20f - 8f, plate.top, 0.0001f)
        assertEquals(240f + 8f, plate.right, 0.0001f)
        assertEquals(120f + 8f, plate.bottom, 0.0001f)
        assertEquals(PlateShape.ROUNDED, plate.shape)
        // A radius, not a diameter: Java2D took the arc width from the same number and drew
        // corners twice as round as the phone.
        assertEquals(minOf(layout.box.width, layout.box.height) * 0.22f, plate.cornerRadiusPx, 0.0001f)

        val square = TextDrawPlanner.plate(
            item(layout, plateColorArgb = 0x66000000, plateShape = PlateShape.RECTANGLE),
        )
        assertNotNull(square)
        assertEquals(0f, square!!.cornerRadiusPx, 0.0001f)

        assertNull(TextDrawPlanner.plate(item(layout)), "a block with no plate draws none")
    }

    @Test
    fun `a fully transparent block draws nothing, an opaque one draws solid`() {
        assertEquals(0, TextDrawPlanner.layerAlpha(RenderStyle(opacity = 0f)))
        assertEquals(255, TextDrawPlanner.layerAlpha(RenderStyle(opacity = 1f)))
        assertEquals(127, TextDrawPlanner.layerAlpha(RenderStyle(opacity = 0.5f)))
        assertEquals(255, TextDrawPlanner.layerAlpha(RenderStyle(opacity = 4f)), "opacity is clamped")
    }
}
