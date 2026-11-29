package com.manhwatranslate.core.layout

import com.manhwatranslate.core.erase.InkMetrics
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * What the artwork says about its own lettering: how heavy the outline should be, whether there
 * was a drop shadow, and how far each line leans. Getting these from the page is what makes the
 * lettering automatic — there is no setting for any of them.
 */
class SourceLetteringTest {

    private val width = 300
    private val height = 200

    private fun blank(): ArgbImage = ArgbImage.filled(width, height, Colors.opaque(255, 255, 255))

    /** Draws a bar [length] px long at [degrees], offset to ([cx], [cy]), and marks it in the mask. */
    private fun bar(
        image: ArgbImage,
        mask: ByteArray,
        cx: Double,
        cy: Double,
        degrees: Double,
        length: Int = 120,
        ink: Int = Colors.opaque(20, 20, 24),
        thickness: Int = 5,
    ) {
        val radians = Math.toRadians(degrees)
        for (step in -length / 2..length / 2) {
            for (thick in -thickness..thickness) {
                val x = (cx + step * cos(radians) - thick * sin(radians)).toInt()
                val y = (cy + step * sin(radians) + thick * cos(radians)).toInt()
                if (x !in 0 until width || y !in 0 until height) continue
                image.set(x, y, ink)
                mask[y * width + x] = 1
            }
        }
    }

    private fun mask(data: ByteArray, ink: Int = Colors.opaque(20, 20, 24), secondary: Int = 0) = TextMask(
        left = 0,
        top = 0,
        width = width,
        height = height,
        data = data,
        backgroundArgb = Colors.opaque(255, 255, 255),
        backgroundContrast = 200f,
        inkArgb = ink,
        secondaryInkArgb = secondary,
    )

    @Test
    fun `outline weight follows the thickness of the original strokes`() {
        val thin = SourceLetteringEstimator.strokeFactor(InkMetrics(0.1f, 2f, 0f, 100), 30f, 0.09f)
        val thick = SourceLetteringEstimator.strokeFactor(InkMetrics(0.1f, 6f, 0f, 100), 30f, 0.09f)
        assertTrue(thick > thin, "a heavier source should keep a heavier outline: $thin vs $thick")
        assertEquals(2f / 60f, thin, 0.001f)
        assertEquals(6f / 60f, thick, 0.001f)
    }

    @Test
    fun `a caller who moved the slider keeps its own weight as a bias`() {
        val neutral = SourceLetteringEstimator.strokeFactor(InkMetrics(0.1f, 4f, 0f, 100), 30f, 0.09f)
        val heavy = SourceLetteringEstimator.strokeFactor(InkMetrics(0.1f, 4f, 0f, 100), 30f, 0.18f)
        assertTrue(heavy > neutral * 1.5f, "the configured weight should bias the measured one")
    }

    @Test
    fun `an unmeasured source keeps the caller's own weight`() {
        assertEquals(0.09f, SourceLetteringEstimator.strokeFactor(InkMetrics.Empty, 30f, 0.09f))
    }

    @Test
    fun `a second ink offset down and right reads as a drop shadow`() {
        val image = blank()
        val data = ByteArray(width * height)
        val shadow = Colors.opaque(90, 90, 96)
        bar(image, data, 150.0, 100.0, 0.0, ink = Colors.opaque(20, 20, 24))
        // The same shape again, a few pixels down and to the right, in a second ink.
        val offsetMask = ByteArray(width * height)
        bar(image, offsetMask, 154.0, 105.0, 0.0, ink = shadow)
        for (index in offsetMask.indices) if (offsetMask[index].toInt() != 0) data[index] = 1
        assertTrue(SourceLetteringEstimator.hasDropShadow(image, mask(data, secondary = shadow)))
    }

    @Test
    fun `an outline drawn evenly around the letters is not a shadow`() {
        val image = blank()
        val data = ByteArray(width * height)
        val outline = Colors.opaque(200, 40, 40)
        bar(image, data, 150.0, 100.0, 0.0, ink = Colors.opaque(20, 20, 24))
        bar(image, data, 150.0, 100.0, 0.0, thickness = 9, ink = outline)
        assertFalse(SourceLetteringEstimator.hasDropShadow(image, mask(data, secondary = outline)))
    }

    @Test
    fun `each line reports its own angle`() {
        val image = blank()
        val data = ByteArray(width * height)
        bar(image, data, 90.0, 60.0, 10.0)
        bar(image, data, 190.0, 140.0, -8.0)
        val region = TextRegion(
            id = 0,
            box = RectI(20, 40, 260, 170),
            lines = listOf(
                TextLine(RectI(30, 50, 150, 75), "MOT"),
                TextLine(RectI(140, 125, 260, 160), "HAI"),
            ),
            text = "MOT HAI",
        )
        val rotations = SourceLetteringEstimator.lineRotations(mask(data), region)
        assertEquals(2, rotations.size)
        assertTrue(abs(rotations[0] - 10f) < 2.5f, "first line read as ${rotations[0]}")
        assertTrue(abs(rotations[1] + 8f) < 2.5f, "second line read as ${rotations[1]}")
    }

    @Test
    fun `level lettering reports no rotation at all`() {
        val image = blank()
        val data = ByteArray(width * height)
        bar(image, data, 150.0, 60.0, 0.0)
        bar(image, data, 150.0, 130.0, 0.0)
        val region = TextRegion(
            id = 0,
            box = RectI(60, 50, 240, 140),
            lines = listOf(TextLine(RectI(70, 52, 230, 72), "A"), TextLine(RectI(70, 120, 230, 140), "B")),
            text = "A B",
        )
        val rotations = SourceLetteringEstimator.lineRotations(mask(data), region)
        assertTrue(rotations.all { it == 0f }, "level lines reported $rotations")
    }

    /** The measurement must reach the compositor through the region, not be recomputed there. */
    @Test
    fun `a region carries its measured line rotation to the line it belongs to`() {
        val region = TextRegion(
            id = 3,
            box = RectI(0, 0, 100, 100),
            lines = listOf(TextLine(RectI(0, 0, 100, 40), "A"), TextLine(RectI(0, 50, 100, 90), "B")),
            text = "A B",
            lineAnglesDegrees = listOf(6f, 0f),
        )
        assertEquals(6f, region.lineRotation(0))
        assertEquals(0f, region.lineRotation(1))
        assertEquals(0f, region.lineRotation(7))
    }

    @Test
    fun `a layout that leaves its box is reported as overflowing`() {
        val engine = TextLayoutEngine(FakeMonospaceMeasurer())
        val box = RectI(0, 0, 40, 12)
        val text = "Supercalifragilisticexpialidocious"
        val squeezed = engine.layout(text, TextContainer.rectangle(box), LayoutStyle(maxTextSizePx = 40f, minTextSizePx = 30f, maxLines = 2))
        val stats = LetteringMetrics.of(squeezed, FakeMonospaceMeasurer())
        assertTrue(stats.overflows > 0, "a block that does not fit should report overflow: $stats")

        val roomy = engine.layout("Ngắn thôi", RectI(0, 0, 240, 140), LayoutStyle(maxTextSizePx = 26f))
        assertEquals(0, LetteringMetrics.of(roomy, FakeMonospaceMeasurer()).overflows)
    }
}
