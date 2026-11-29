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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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

    /** A disc of [radius] px at ([cx], [cy]) in [ink], marked in the mask when asked. */
    private fun disc(
        image: ArgbImage,
        data: ByteArray?,
        cx: Int,
        cy: Int,
        radius: Int,
        ink: Int,
    ) {
        for (y in cy - radius..cy + radius) {
            for (x in cx - radius..cx + radius) {
                if (x !in 0 until width || y !in 0 until height) continue
                val dx = x - cx
                val dy = y - cy
                if (dx * dx + dy * dy > radius * radius) continue
                image.set(x, y, ink)
                data?.set(y * width + x, 1)
            }
        }
    }

    @Test
    fun `a second ink offset down and right reads as a drop shadow`() {
        val image = blank()
        val data = ByteArray(width * height)
        // Letters with an outline, and the same letters again a few pixels down and right.
        disc(image, null, 154, 106, 34, Colors.opaque(120, 120, 126))
        disc(image, null, 150, 100, 34, Colors.opaque(20, 20, 24))
        disc(image, data, 150, 100, 34, Colors.opaque(20, 20, 24))
        for (y in 70..142) {
            for (x in 112..192) {
                if (Colors.distance(image.get(x, y), Colors.opaque(255, 255, 255)) >= 40f) data[y * width + x] = 1
            }
        }
        val style = LetteringStyler.measure(image, mask(data))
        val drop = style.shadow
        assertNotNull(drop, "the offset copy should be measured as a shadow, got $style")
        assertTrue(drop!!.offsetX > 1f && drop.offsetY > 1f, "shadow read at ${drop.offsetX}, ${drop.offsetY}")
        assertTrue(
            Colors.distance(drop.argb, Colors.opaque(120, 120, 126)) < 60f,
            "shadow colour read as ${Integer.toHexString(drop.argb)}",
        )
    }

    @Test
    fun `an outline drawn evenly around the letters is not a shadow`() {
        val image = blank()
        val data = ByteArray(width * height)
        disc(image, data, 150, 100, 40, Colors.opaque(200, 40, 40))
        disc(image, data, 150, 100, 26, Colors.opaque(20, 20, 24))
        val style = LetteringStyler.measure(image, mask(data))
        assertNull(style.shadow, "an even ring is an outline, not a shadow, got $style")
        assertEquals(Colors.opaque(200, 40, 40), style.outline)
        assertEquals(Colors.opaque(20, 20, 24), style.ink)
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

    /**
     * The report from a phone: translated lines came out at an angle on a page whose lettering is
     * level. A short line, or one whose mask carries a stray mark at one end, fits a slope out of
     * noise; the translation then inherits it.
     */
    @Test
    fun `a stray mark at the end of a level line does not tilt it`() {
        val image = blank()
        val data = ByteArray(width * height)
        bar(image, data, 140.0, 100.0, 0.0, length = 150)
        // A blob beside the line's right end, the way a bubble tail or a clipped neighbour lands in
        // the mask: it pulls those columns down without the lettering leaning at all.
        for (y in 112 until 132) {
            for (x in 205 until 225) {
                if (x !in 0 until width || y !in 0 until height) continue
                image.set(x, y, Colors.opaque(20, 20, 24))
                data[y * width + x] = 1
            }
        }
        val region = TextRegion(
            id = 0,
            box = RectI(60, 88, 230, 135),
            lines = listOf(TextLine(RectI(60, 88, 230, 138), "MOT")),
            text = "MOT",
        )

        val rotations = SourceLetteringEstimator.lineRotations(mask(data), region)

        assertTrue(rotations.all { it == 0f }, "a level line with one stray mark was tilted to $rotations")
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
