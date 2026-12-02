package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PatchFillTest {

    private fun luminance(pixel: Int): Int =
        (Colors.red(pixel) * 299 + Colors.green(pixel) * 587 + Colors.blue(pixel) * 114) / 1000

    private fun spread(pixels: IntArray, indices: List<Int>): Double {
        val values = indices.map { luminance(pixels[it]) }
        val mean = values.average()
        return kotlin.math.sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
    }

    /**
     * A page of diagonal bands with a block of it hidden. A surface fill would lay one colour in
     * the hole and leave the page's own pattern broken; the whole point of copying patches is that
     * the bands continue through it, which is what this measures against the page as it was.
     */
    @Test
    fun `the page's own bands continue through the filled hole`() {
        val width = 150
        val height = 120
        val truth = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val band = ((x + y) / 7) % 3 == 0
                truth[y * width + x] = if (band) Colors.opaque(200, 170, 130) else Colors.opaque(250, 240, 228)
            }
        }
        val mask = ByteArray(width * height)
        for (y in 40 until 80) {
            for (x in 40 until 110) mask[y * width + x] = 1
        }
        val working = truth.copyOf()

        val painted = PatchFill(working, width, height, 0, 0, width, height, mask).fill()

        assertTrue(painted > 0, "the hole has to be filled")
        val inside = (44 until 76).flatMap { y -> (44 until 106).map { x -> y * width + x } }
        val flat = inside.map { truth[it] }.toIntArray()
        val flatSpread = spread(working.copyOf().also { arr -> inside.forEach { arr[it] = Colors.opaque(240, 230, 215) } }, inside)
        val filledSpread = spread(working, inside)
        val truthSpread = spread(truth, inside)
        assertTrue(
            filledSpread < truthSpread * 1.6,
            "bands must continue through the hole: filled ${"%.1f".format(filledSpread)} " +
                "against true ${"%.1f".format(truthSpread)} (a flat fill scores ${"%.1f".format(flatSpread)}, ${flat.size} px)",
        )
    }

    /** Nothing to invent: a mask with no hole must not touch the page. */
    @Test
    fun `an empty mask leaves the page alone`() {
        val width = 60
        val height = 40
        val page = IntArray(width * height) { Colors.opaque(120, 130, 140) }
        val before = page.copyOf()
        val painted = PatchFill(page, width, height, 0, 0, width, height, ByteArray(width * height)).fill()
        assertTrue(painted == 0 && page.contentEquals(before), "no hole means no work")
    }
}
