package com.manhwatranslate.core.colorize

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.render.RenderStyle
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PaletteStabilityTest {

    private fun white(color: Int = Colors.opaque(248, 248, 248), width: Int = 120, height: Int = 60): ArgbImage {
        val image = ArgbImage.filled(width, height, color)
        for (y in 20 until 40) for (x in 20 until 100) image.set(x, y, Colors.opaque(24, 24, 24))
        return image
    }

    private val box = PaletteStability.Box(RectI(10, 10, 110, 50), 20f)
    private val style = RenderStyle()

    @Test
    fun `a gentle tint keeps every box's palette`() {
        val original = white()
        val tinted = white(Colors.opaque(240, 244, 250))
        val result = PaletteStability.measure(original, tinted, listOf(box), style)

        assertTrue(result.stable, result.summary())
        assertTrue(result.minContrast > 85f, "contrast must stay above the palette's own floor: ${result.minContrast}")
    }

    @Test
    fun `a recolour that flips the ink is reported, not accepted`() {
        val original = white()
        val dark = white(Colors.opaque(40, 44, 60))
        val result = PaletteStability.measure(original, dark, listOf(box), style)

        assertFalse(result.stable, "a dark bubble must flip the ink and be reported")
        assertTrue(result.summary().contains("1 of 1"), result.summary())
        assertTrue(result.changes.single().before != result.changes.single().after)
    }

    @Test
    fun `no boxes is not a failure`() {
        val result = PaletteStability.measure(white(), white(), emptyList(), style)
        assertTrue(result.stable)
        assertTrue(result.summary().contains("no text boxes"))
    }
}
