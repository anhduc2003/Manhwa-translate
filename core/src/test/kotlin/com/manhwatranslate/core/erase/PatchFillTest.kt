package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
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

    /** A crop narrower than the patch radius must not ask for an empty global range. */
    @Test
    fun `a tiny crop still fills without an empty random range`() {
        val width = 14
        val height = 14
        val page = IntArray(width * height) { Colors.opaque(210, 190, 180) }
        val mask = ByteArray(width * height)
        for (y in 4 until 10) {
            for (x in 4 until 10) mask[y * width + x] = 1
        }

        val painted = PatchFill(page, width, height, 0, 0, width, height, mask).fill()

        assertTrue(painted > 0, "the tiny hole must be filled")
        assertTrue(page.all { Colors.luminance(it) > 100f }, "the fill must stay on the paper")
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

    /**
     * A hole wider than the working grid must come back as a surface, not as cells of the working
     * grid. The fill runs on a reduced copy, and reading that copy back with the nearest pixel
     * paints the hole in flat squares — the mosaic a reader sees as soon as the page has a
     * gradient, because every square steps the tone at once.
     */
    @Test
    fun `a large hole is not painted in squares of the working grid`() {
        val width = 480
        val height = 360
        val truth = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val tone = 190 + (x * 40) / width + (y * 25) / height
                truth[y * width + x] = Colors.opaque(tone, tone - 8, tone - 20)
            }
        }
        val mask = ByteArray(width * height)
        for (y in 60 until 300) {
            for (x in 60 until 420) mask[y * width + x] = 1
        }
        val working = truth.copyOf()

        val painted = PatchFill(working, width, height, 0, 0, width, height, mask).fill()

        assertTrue(painted > 0, "the hole has to be filled")
        // Reading the working copy back with the nearest pixel paints the hole in cells: on this
        // page the step across a cell edge measured 239 levels and 15% of the fill stepped by more
        // than 12, against 22 and 0.5% when the estimate is interpolated.
        var worst = 0
        var over = 0
        var total = 0
        var sum = 0L
        for (y in 90 until 270) {
            for (x in 90 until 390) {
                val here = luminance(working[y * width + x])
                val right = luminance(working[y * width + x + 1])
                val down = luminance(working[(y + 1) * width + x])
                val step = maxOf(kotlin.math.abs(here - right), kotlin.math.abs(here - down))
                worst = maxOf(worst, step)
                sum += step
                total++
                if (step > 12) over++
            }
        }
        val mean = sum.toDouble() / total
        assertTrue(worst <= 40, "the fill must not step at cell edges: worst neighbour step $worst")
        assertTrue(mean <= 4.0, "the fill must not step at cell edges: mean neighbour step ${"%.1f".format(mean)}")
        assertTrue(
            over * 100 <= total * 2,
            "the fill must not step at cell edges: $over of $total pixels step by more than 12",
        )
    }

    /**
     * A bubble whose lettering runs right up to its own wall — the way a full bubble is set. The wall is
     * dark on the hole's own edge, so a search that scores its patches on every clean pixel beside the
     * hole takes the wall as the best continuation of the rim and copies it inward, painting a dark band
     * through the paper. That band is what a reader sees as a broken or doubled outline.
     */
    @Test
    fun `the bubble wall beside the lettering is never copied into the hole`() {
        val width = 360
        val height = 260
        val tube = RectI(30, 20, 330, 240)
        val wall = 4
        val paper = Colors.opaque(250, 250, 251)
        val page = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            when {
                x < tube.left || x >= tube.right || y < tube.top || y >= tube.bottom -> Colors.opaque(104, 106, 114)
                x < tube.left + wall || x >= tube.right - wall ||
                    y < tube.top + wall || y >= tube.bottom - wall -> Colors.opaque(22, 22, 26)
                else -> paper
            }
        }
        val before = page.copyOf()
        val hole = RectI(tube.left + wall, tube.top + 60, tube.right - wall, tube.top + 130)
        val margin = 12
        val crop = RectI(hole.left - margin, hole.top - margin, hole.right + margin, hole.bottom + margin)
        val mask = ByteArray(crop.width * crop.height)
        for (y in hole.top until hole.bottom) {
            for (x in hole.left until hole.right) {
                if ((x / 5) % 3 == 2) continue
                mask[(y - crop.top) * crop.width + (x - crop.left)] = 1
            }
        }

        val painted = PatchFill(
            pixels = page,
            pageWidth = width,
            pageHeight = height,
            cropLeft = crop.left,
            cropTop = crop.top,
            cropWidth = crop.width,
            cropHeight = crop.height,
            mask = mask,
        ).fill()

        assertTrue(painted > 0, "the hole has to be filled")
        // A fill that copied the wall leaves a dark band along the hole's own edge. The paper is 250, so
        // a band that still averages 240 is the seam; a smear of the wall averages barely 100.
        var bandSum = 0L
        var bandCount = 0
        var interiorDark = 0
        for (y in hole.top until hole.bottom) {
            for (x in hole.left until hole.right) {
                if (mask[(y - crop.top) * crop.width + (x - crop.left)].toInt() == 0) continue
                val value = luminance(page[y * width + x])
                val edge = minOf(x - hole.left, hole.right - 1 - x, y - hole.top, hole.bottom - 1 - y)
                if (edge < 4) {
                    bandSum += value
                    bandCount++
                } else if (value < 230) {
                    interiorDark++
                }
            }
        }
        val band = bandSum.toDouble() / bandCount.coerceAtLeast(1)
        assertTrue(band > 240, "the wall must not be smeared along the hole: the 4px band inside reads ${"%.1f".format(band)}")
        assertTrue(interiorDark == 0, "the hole's interior must be paper: $interiorDark pixels came back dark")
        for (y in 0 until height) {
            for (x in 0 until width) {
                val onWall = x in tube.left until tube.right && y in tube.top until tube.bottom &&
                    (x < tube.left + wall || x >= tube.right - wall || y < tube.top + wall || y >= tube.bottom - wall)
                if (!onWall) continue
                assertTrue(page[y * width + x] == before[y * width + x], "the wall itself is never painted at ($x,$y)")
            }
        }
    }

    /**
     * A crop too small for the search to place one patch. Every masked cell then comes back without a
     * colour, and a cell that keeps the lettering it replaced is a black speck painted into the paper —
     * the fill has to take the paper around it instead.
     */
    @Test
    fun `a cell no patch could reach takes the paper instead of the lettering`() {
        val width = 12
        val height = 12
        val paper = Colors.opaque(210, 190, 180)
        val page = IntArray(width * height) { paper }
        val mask = ByteArray(width * height)
        for (y in 4 until 8) {
            for (x in 4 until 8) {
                page[y * width + x] = Colors.opaque(20, 20, 22)
                mask[y * width + x] = 1
            }
        }

        val painted = PatchFill(page, width, height, 0, 0, width, height, mask).fill()

        assertTrue(painted == 16, "the whole hole is written, got $painted")
        for (index in 0 until width * height) {
            assertTrue(
                luminance(page[index]) > 150,
                "no masked pixel may keep its ink: pixel ${index % width},${index / width} read ${luminance(page[index])}",
            )
        }
    }
}
