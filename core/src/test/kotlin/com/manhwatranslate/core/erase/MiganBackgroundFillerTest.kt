package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.roundToInt

/**
 * The tiled neural fill, exercised through a stand-in network so the tiling, the blending and the
 * reporting can be checked without the shipped model. The network here echoes the pixels it was
 * given as known and paints the hole a colour it is told to, which is exactly the contract the real
 * one has to meet.
 */
class MiganBackgroundFillerTest {

    private class EchoModel(
        private val holeColor: Float,
        private val fail: Boolean = false,
    ) : InpaintModel {
        override val inputWidth: Int = 256
        override val inputHeight: Int = 128
        var runs: Int = 0
            private set

        override fun run(input: FloatArray): FloatArray? {
            if (fail) return null
            runs++
            val plane = inputWidth * inputHeight
            val out = FloatArray(3 * plane)
            for (index in 0 until plane) {
                val known = input[index] > 0f
                for (channel in 0 until 3) {
                    out[channel * plane + index] = if (known) input[(channel + 1) * plane + index] else holeColor
                }
            }
            return out
        }
    }

    /** Answers with the paper's own grain instead of a flat colour, the way a trained fill does. */
    private class GrainModel(
        private val level: Float,
        private val amplitude: Float,
    ) : InpaintModel {
        override val inputWidth: Int = 256
        override val inputHeight: Int = 128

        override fun run(input: FloatArray): FloatArray? {
            val plane = inputWidth * inputHeight
            val out = FloatArray(3 * plane)
            for (index in 0 until plane) {
                val known = input[index] > 0f
                val x = index % inputWidth
                val y = index / inputWidth
                val wobble = if ((x / 2 + y / 2) % 2 == 0) amplitude else -amplitude
                for (channel in 0 until 3) {
                    out[channel * plane + index] =
                        if (known) input[(channel + 1) * plane + index] else (level + wobble).coerceIn(0f, 1f)
                }
            }
            return out
        }
    }

    private fun page(width: Int = 520, height: Int = 200, shade: Int = 244): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(shade, shade, shade - 2))
        for (y in 0 until height) {
            for (x in 0 until width) {
                val wobble = ((x * 7 + y * 3) % 5) - 2
                image.set(x, y, Colors.opaque(shade + wobble, shade + wobble, shade - 2 + wobble))
            }
        }
        return image
    }

    private fun maskOf(image: ArgbImage, rect: RectI): TextMask {
        val region = TextRegion(0, rect, listOf(TextLine(rect, "hello world")), "hello world")
        return requireNotNull(TextMaskBuilder().build(image, region))
    }

    @Test
    fun `a hole wider than one window is covered by several native-resolution windows`() {
        val image = page()
        paintLetters(image, RectI(40, 70, 480, 120))
        val mask = maskOf(image, RectI(40, 70, 480, 120))
        val model = EchoModel(holeColor = 0.9f)
        val filler = MiganBackgroundFiller(model)

        val filled = requireNotNull(filler.fill(image, mask))

        assertTrue(model.runs >= 2, "a ${mask.width}px hole needs more than one 256px window, ran ${model.runs}")
        assertEquals(model.runs, filler.lastTiles)
        assertNull(filler.lastFailure)
        assertTrue(
            Colors.distance(filled.get(260, 95), image.get(260, 95)) > 4f,
            "the hole must actually be rewritten",
        )
    }

    @Test
    fun `a hole that fits one window costs one run`() {
        val image = page(300, 160)
        paintLetters(image, RectI(60, 60, 240, 100))
        val mask = maskOf(image, RectI(60, 60, 240, 100))
        val model = EchoModel(holeColor = 0.9f)
        val filler = MiganBackgroundFiller(model)

        requireNotNull(filler.fill(image, mask))

        assertEquals(1, model.runs, "a 180x40 hole fits in one 256x128 window")
    }

    @Test
    fun `the rim keeps the harmonic fill so no seam can show`() {
        val image = page()
        paintLetters(image, RectI(60, 70, 460, 120))
        val mask = maskOf(image, RectI(60, 70, 460, 120))
        val paper = mask.backgroundArgb
        val filler = MiganBackgroundFiller(EchoModel(holeColor = SHIFTED))

        val filled = requireNotNull(filler.fill(image, mask))

        var rimClose = 0
        var rimTotal = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                if (depth(mask, x, y) !in 1..3) continue
                rimTotal++
                if (Colors.distance(filled.get(mask.left + x, mask.top + y), paper) <= 4f) rimClose++
            }
        }
        assertTrue(rimTotal > 0, "the rim band must exist")
        assertTrue(rimClose * 2 >= rimTotal, "the rim must stay on the paper: $rimClose of $rimTotal")
    }

    @Test
    fun `the middle takes the network's answer where the paper itself deviates`() {
        // The blend believes an answer in proportion to the spread the paper already shows. The same
        // 20-level drift is therefore damped on flat paper and taken over hatched art, which is the
        // whole point of measuring the ring instead of trusting one fixed tolerance.
        val flat = page()
        paintLetters(flat, RectI(60, 70, 380, 120))
        val flatMask = maskOf(flat, RectI(60, 70, 380, 120))
        val flatMoved = moved(flat, flatMask)

        val hatched = hatch(520, 200)
        paintLetters(hatched, RectI(60, 70, 380, 120))
        val hatchMask = maskOf(hatched, RectI(60, 70, 380, 120))
        val hatchMoved = moved(hatched, hatchMask)

        assertTrue(flatMoved <= 2f, "a flat page must damp the drift: interior moved $flatMoved")
        assertTrue(
            hatchMoved > 4f && hatchMoved > 3f * flatMoved,
            "hatched art must take the drift: moved $hatchMoved against $flatMoved on flat paper",
        )
    }

    /** How far the deepest pixels travel when the network's answer rises 20 levels off the paper. */
    private fun moved(image: ArgbImage, mask: TextMask): Float {
        val anchor = Colors.red(mask.backgroundArgb)
        val low = anchor.toFloat() / 255f
        val high = minOf(anchor + 20, 255).toFloat() / 255f
        val before = interiorMean(image, mask, low)
        val after = interiorMean(image, mask, high)
        return Colors.distance(before, after)
    }

    /** Mean colour of the deepest masked pixels, where the harmonic fill has the least to go on. */
    private fun interiorMean(image: ArgbImage, mask: TextMask, answer: Float): Int {
        val filled = requireNotNull(MiganBackgroundFiller(EchoModel(holeColor = answer)).fill(image, mask))
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0
        var deepest = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val d = depth(mask, x, y)
                if (d > deepest) deepest = d
            }
        }
        val from = minOf(12, deepest - 1)
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                if (depth(mask, x, y) < from) continue
                val pixel = filled.get(mask.left + x, mask.top + y)
                r += Colors.red(pixel)
                g += Colors.green(pixel)
                b += Colors.blue(pixel)
                count++
            }
        }
        assertTrue(count > 0, "the interior band must exist, deepest depth $deepest")
        return Colors.opaque((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
    }

    /** A bubble with a soft highlight in the middle, the way a shaded one is painted. */
    private fun shaded(width: Int, height: Int): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(236, 236, 238))
        for (y in 0 until height) {
            for (x in 0 until width) {
                val dx = (x - width * 0.4f) / width
                val dy = (y - height * 0.4f) / height
                val tone = (250 - 60 * kotlin.math.hypot(dx, dy)).toInt().coerceIn(180, 255)
                image.set(x, y, Colors.opaque(tone, tone, (tone + 3).coerceAtMost(255)))
            }
        }
        return image
    }

    /** The same paper, hatched the way a screentone or a painted wall would be. */
    private fun hatch(width: Int, height: Int): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(232, 232, 230))
        for (y in 0 until height) {
            for (x in 0 until width) {
                val light = (x % 10) < 5
                val shade = if (light) 232 else 196
                image.set(x, y, Colors.opaque(shade, shade, shade - 2))
            }
        }
        return image
    }

    /** Distance, in pixels, from a masked pixel to the nearest clean one. */
    private fun depth(mask: TextMask, x: Int, y: Int): Int {
        var radius = 1
        while (radius <= 16) {
            for (ny in (y - radius).coerceAtLeast(0)..(y + radius).coerceAtMost(mask.height - 1)) {
                for (nx in (x - radius).coerceAtLeast(0)..(x + radius).coerceAtMost(mask.width - 1)) {
                    if (!mask.at(nx, ny)) return radius
                }
            }
            radius++
        }
        return 17
    }

    @Test
    fun `a network answer that contradicts the paper is mostly rejected`() {
        val image = page()
        paintLetters(image, RectI(60, 70, 460, 120))
        val mask = maskOf(image, RectI(60, 70, 460, 120))
        val paper = mask.backgroundArgb
        val filler = MiganBackgroundFiller(EchoModel(holeColor = 0.15f))

        val filled = requireNotNull(filler.fill(image, mask))

        var off = 0
        var total = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                total++
                if (Colors.distance(filled.get(mask.left + x, mask.top + y), paper) > 40f) off++
            }
        }
        assertTrue(total > 0)
        assertTrue(off * 10 < total, "a fill that paints the paper black must not be believed: $off of $total")
    }

    @Test
    fun `a network that returns nothing is reported instead of hidden`() {
        val image = page()
        paintLetters(image, RectI(60, 70, 300, 120))
        val mask = maskOf(image, RectI(60, 70, 300, 120))
        val filler = MiganBackgroundFiller(EchoModel(holeColor = 0.5f, fail = true))

        assertNull(filler.fill(image, mask))
        assertNotNull(filler.lastFailure)
    }

    @Test
    fun `the eraser records which fill ran and falls back visibly when the model fails`() {
        val image = page()
        paintLetters(image, RectI(60, 70, 300, 120))
        val mask = maskOf(image, RectI(60, 70, 300, 120))

        val working = image.copy()
        val okStats = TextEraser(
            EraseOptions(mode = EraseMode.MODEL),
            filler = MiganBackgroundFiller(EchoModel(holeColor = 0.9f)),
        ).erase(working, mask)
        assertEquals(EraseMode.MODEL, okStats.mode)
        assertTrue(okStats.modelTiles > 0)
        assertNull(okStats.modelFailure)

        val failing = image.copy()
        val badStats = TextEraser(
            EraseOptions(mode = EraseMode.MODEL),
            filler = MiganBackgroundFiller(EchoModel(holeColor = 0.5f, fail = true)),
        ).erase(failing, mask)
        assertEquals(EraseMode.SOLID, badStats.mode)
        assertTrue(badStats.fellBack)
        assertNotNull(badStats.modelFailure)
    }

    @Test
    fun `auto measures the network on every region and keeps the surface where it is exact`() {
        val flat = ArgbImage.filled(300, 140, Colors.opaque(250, 250, 250))
        paintLetters(flat, RectI(60, 50, 240, 90))
        val flatMask = maskOf(flat, RectI(60, 50, 240, 90))
        val flatModel = MiganBackgroundFiller(GrainModel(level = 0.98f, amplitude = 0.1f))
        val flatStats = TextEraser(EraseOptions(mode = EraseMode.AUTO), filler = flatModel)
            .erase(flat.copy(), flatMask)
        assertEquals(EraseMode.SOLID, flatStats.mode, "a flat page must score the surface exact: ${flatStats.choice}")
        assertEquals(0, flatStats.modelTiles, "the surface is measured exact, so no window is paid for")

        // Hatched art: the surface smooths the stripes away, so the region is filled from its own
        // patches instead. Once that fill carries the stripes it scores exact against the paper and
        // the network is not paid for — what has to hold is that the art survives the erase, which
        // the surface fill could not do.
        val hatched = hatch(300, 140)
        paintLetters(hatched, RectI(60, 50, 240, 90))
        val hatchMask = maskOf(hatched, RectI(60, 50, 240, 90))
        val hatchModel = MiganBackgroundFiller(GrainModel(level = 232f / 255f, amplitude = 0.028f))
        val hatchWorking = hatched.copy()
        val hatchStats = TextEraser(EraseOptions(mode = EraseMode.AUTO), filler = hatchModel)
            .erase(hatchWorking, hatchMask)
        assertEquals(
            EraseMode.PATCH,
            hatchStats.mode,
            "painted art must be filled from its own patches: ${hatchStats.choice}",
        )
        val hatchRing = stepMean(hatched, hatchMask, inside = false)
        val hatchFill = stepMean(hatchWorking, hatchMask, inside = true)
        assertTrue(
            hatchFill > hatchRing * 0.5f,
            "the fill must carry the art's own stripes: ${"%.1f".format(hatchFill)} " +
                "against ${"%.1f".format(hatchRing)} in the paper beside it",
        )
        val choice = requireNotNull(hatchStats.choice) { "AUTO must report how it chose" }
        assertTrue(choice.contains("surface"), "the surface score must be reported: $choice")
        assertTrue(
            choice.contains("model") || choice.contains("probe"),
            "the network's answer must be reported too: $choice",
        )
    }

    @Test
    fun `auto spends its page budget and says how many regions it dropped`() {
        val image = page(900, 400)
        paintLetters(image, RectI(40, 40, 420, 90))
        paintLetters(image, RectI(40, 140, 420, 190))
        paintLetters(image, RectI(40, 240, 420, 290))
        val boxes = listOf(RectI(40, 40, 420, 90), RectI(40, 140, 420, 190), RectI(40, 240, 420, 290))
        val eraser = TextEraser(
            EraseOptions(mode = EraseMode.AUTO, modelBudgetMillis = 0),
            filler = MiganBackgroundFiller(GrainModel(level = 0.96f, amplitude = 0.05f)),
        )
        val stats = boxes.map { box -> eraser.erase(image.copy(), maskOf(image, box)) }

        assertTrue(stats.all { it.budgetExhausted }, "a zero budget must stop the network on the first region")
        assertTrue(stats.all { it.modelTiles == 0 }, "no window may be paid for once the budget is gone")
        assertTrue(eraser.budgetSkips == boxes.size, "every region must be counted: ${eraser.budgetSkips}")
        assertEquals(0L, eraser.modelMillis)
    }

    @Test
    fun `auto probes one window before paying for the rest of the region`() {
        val image = page(900, 400, shade = 232)
        // Hatched art under the letters: the surface cannot carry it, so the probe must pass.
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val stripe = if ((x % 10) < 5) 0 else -34
                image.set(x, y, Colors.opaque(232 + stripe, 232 + stripe, 230 + stripe))
            }
        }
        paintLetters(image, RectI(40, 40, 820, 200))
        val mask = maskOf(image, RectI(40, 40, 820, 200))
        val eraser = TextEraser(
            EraseOptions(mode = EraseMode.AUTO),
            filler = MiganBackgroundFiller(GrainModel(level = 0.91f, amplitude = 0.06f)),
        )
        val stats = eraser.erase(image, mask)

        assertTrue(stats.modelTiles > 0, "a region the surface cannot fill must reach the network: ${stats.choice}")
        assertTrue(eraser.modelMillis > 0, "the time spent must be measured")
    }

    @Test
    fun `auto falls back to the surface and says why when the network fails`() {
        val image = page(400, 180)
        paintLetters(image, RectI(60, 60, 300, 110))
        val mask = maskOf(image, RectI(60, 60, 300, 110))
        val stats = TextEraser(
            EraseOptions(mode = EraseMode.AUTO),
            filler = MiganBackgroundFiller(EchoModel(holeColor = 0.5f, fail = true)),
        ).erase(image, mask)
        assertNotEquals(EraseMode.MODEL, stats.mode)
        assertTrue(stats.fellBack, "a failed network must be reported, not hidden")
        assertNotNull(stats.modelFailure)
    }

    private companion object {
        /**
         * `0.94` maps back to `(0.94 + 1) * 127.5 = 247` through the model codec: brighter than the
         * demo paper (244) by a few levels, which is the kind of small shift a real network shows.
         */
        const val SHIFTED = 0.94f
        const val ANSWER = 0.94f
    }

    private fun paintLetters(image: ArgbImage, rect: RectI) {
        for (y in rect.top until rect.bottom) {
            for (x in rect.left until rect.right) {
                if ((x / 6 + y / 6) % 3 == 0) continue
                image.set(x, y, Colors.opaque(18, 18, 20))
            }
        }
    }

    /** Mean pixel-to-pixel step inside the mask, or in the clean paper just outside it. */
    private fun stepMean(image: ArgbImage, mask: TextMask, inside: Boolean): Float {
        var sum = 0f
        var count = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val here = mask.at(x, y)
                if (inside != here) continue
                if (!inside && nearMask(mask, x, y)) continue
                if (x + 1 < mask.width && mask.at(x + 1, y) == here) {
                    sum += Colors.distance(image.get(mask.left + x, mask.top + y), image.get(mask.left + x + 1, mask.top + y))
                    count++
                }
                if (y + 1 < mask.height && mask.at(x, y + 1) == here) {
                    sum += Colors.distance(image.get(mask.left + x, mask.top + y), image.get(mask.left + x, mask.top + y + 1))
                    count++
                }
            }
        }
        return if (count > 0) sum / count else 0f
    }

    /** True for paper touching the mask, so the outside sample is the page rather than the seam. */
    private fun nearMask(mask: TextMask, x: Int, y: Int): Boolean {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val nx = x + dx
                val ny = y + dy
                if (nx < 0 || ny < 0 || nx >= mask.width || ny >= mask.height) continue
                if (mask.at(nx, ny)) return true
            }
        }
        return false
    }

    /**
     * A hole wider than the windows that covered it leaves cells the network never answered. Reading
     * those as black drags the fine band the blend is measured against, and the pixels beside them come
     * back brighter than the paper — a ghost of the lettering, which is exactly what the fill was paid
     * to remove.
     */
    @Test
    fun `cells no window answered leave no bright ghost of the lettering`() {
        // A shaded bubble, and a network whose answer follows it: the answer is believed, so whatever the
        // blend does with the cells no window reached is what the reader sees.
        val image = shaded(560, 220)
        paintLetters(image, RectI(40, 60, 520, 160))
        val mask = maskOf(image, RectI(40, 60, 520, 160))
        val paper = mask.backgroundArgb
        val filler = MiganBackgroundFiller(EchoModel(holeColor = (Colors.red(paper) / 255f) * 2f - 1f))

        val filled = requireNotNull(filler.fill(image, mask))

        var bright = 0
        var worst = 0f
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val gap = Colors.luminance(filled.get(mask.left + x, mask.top + y)) -
                    Colors.luminance(paper)
                if (gap > worst) worst = gap
                if (gap > 18) bright++
            }
        }
        assertTrue(
            bright == 0,
            "no masked pixel may come back brighter than the paper: $bright did, worst ${"%.1f".format(worst)} levels",
        )
    }

    /**
     * The paper's own grain is what the erase has to leave behind. A network that answers with a smooth
     * patch has no texture to give, so its answer is only the colour — taking it over the paper's own
     * high band is how a screentone bubble comes back airbrushed.
     */
    @Test
    fun `a network smoother than the paper keeps the paper's grain`() {
        val image = hatch(520, 200)
        paintLetters(image, RectI(50, 60, 470, 140))
        val mask = maskOf(image, RectI(50, 60, 470, 140))
        // The hatch's mean, and nothing else: the flat answer a smoothing network gives.
        val filler = MiganBackgroundFiller(EchoModel(holeColor = (214f / 255f) * 2f - 1f))

        val filled = requireNotNull(filler.fill(image, mask))

        val paperSteps = stepMean(image, mask, inside = false)
        val filledSteps = stepMean(filled, mask, inside = true)
        assertTrue(
            filledSteps > paperSteps * 0.6f,
            "the fill must carry the paper's grain: ${"%.1f".format(filledSteps)} inside " +
                "against ${"%.1f".format(paperSteps)} beside it",
        )
    }
}
