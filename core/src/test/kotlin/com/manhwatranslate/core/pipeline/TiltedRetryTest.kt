package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The turned OCR pass has to run on a page that is not blank of upright lettering.
 *
 * A detector that runs a mask over the strokes finds a slanted line without caring about its
 * angle, so what it returns is the axis-aligned corner of that line with the text already read: a
 * tall rectangle, `rotationDegrees = 0`. Counting boxes then said "this tile is upright" and the
 * turned pass never ran, which is exactly what the corpus page of tilted bubbles showed — it had
 * every line read and no angle measured.
 */
class TiltedRetryTest {

    private val width = 640
    private val height = 520

    /** A bar of text-sized ink across [length] pixels, turned [degrees] around its centre. */
    private fun page(bars: List<Triple<Double, Double, Double>>): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(252, 252, 250))
        for ((cx, cy, degrees) in bars) drawBar(image, cx, cy, degrees)
        return image
    }

    private fun tallPage(barY: Double): ArgbImage {
        val image = ArgbImage.filled(width, 2000, Colors.opaque(252, 252, 250))
        drawBar(image, 330.0, barY, 20.0)
        return image
    }

    private fun drawBar(image: ArgbImage, cx: Double, cy: Double, degrees: Double, length: Double = 220.0) {
        val radians = Math.toRadians(degrees)
        val half = length / 2.0
        var step = -half
        while (step <= half) {
            val x = cx + step * cos(radians)
            val y = cy + step * sin(radians)
            for (thick in -9..9) {
                val px = (x - thick * sin(radians)).toInt()
                val py = (y + thick * cos(radians)).toInt()
                if (px in 0 until image.width && py in 0 until image.height) {
                    image.set(px, py, Colors.opaque(18, 18, 22))
                }
            }
            step += 1.0
        }
    }

    /**
     * Reads a band of ink the way the bundled models do: the detector finds a slanted line too, but
     * the recogniser behind it expects a straight baseline, so a turned band comes back as its
     * axis-aligned corner with only part of the text read, and a level one reads whole.
     */
    private class LevelOnlyRecognizer(private val text: String) : TileRecognizer {
        override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
            val image = tile.image
            val seen = Array(image.height) { BooleanArray(image.width) }
            val regions = ArrayList<TextRegion>()
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    if (seen[y][x] || !ink(image, x, y)) continue
                    var minX = x
                    var maxX = x
                    var minY = y
                    var maxY = y
                    val stack = ArrayDeque<Pair<Int, Int>>()
                    stack.addLast(x to y)
                    seen[y][x] = true
                    while (stack.isNotEmpty()) {
                        val (cx, cy) = stack.removeLast()
                        minX = minOf(minX, cx)
                        maxX = maxOf(maxX, cx)
                        minY = minOf(minY, cy)
                        maxY = maxOf(maxY, cy)
                        for (dx in -1..1) {
                            for (dy in -1..1) {
                                val nx = cx + dx
                                val ny = cy + dy
                                if (nx < 0 || ny < 0 || nx >= image.width || ny >= image.height) continue
                                if (seen[ny][nx] || !ink(image, nx, ny)) continue
                                seen[ny][nx] = true
                                stack.addLast(nx to ny)
                            }
                        }
                    }
                    if (maxX - minX < 60 || maxY - minY < 8) continue
                    val slope = slantOf(image, minX, maxX, minY, maxY)
                    val level = abs(slope) < 0.12f
                    val read = if (level) text else text.take(3)
                    val box = RectI(
                        minX + tile.rect.left,
                        minY + tile.rect.top,
                        maxX + tile.rect.left + 1,
                        maxY + tile.rect.top + 1,
                    )
                    regions += TextRegion(
                        id = regions.size,
                        box = box,
                        lines = listOf(TextLine(box, read)),
                        text = read,
                    )
                }
            }
            return regions
        }

        private fun ink(image: ArgbImage, x: Int, y: Int): Boolean =
            Colors.luminance(image.get(x, y)) < 120f

        /** The blob's ink axis, as a slope: what a recogniser reading a level line decides on. */
        private fun slantOf(image: ArgbImage, minX: Int, maxX: Int, minY: Int, maxY: Int): Float {
            var count = 0L
            var sumX = 0.0
            var sumY = 0.0
            for (y in minY..maxY) {
                for (x in minX..maxX) {
                    if (!ink(image, x, y)) continue
                    count++
                    sumX += x
                    sumY += y
                }
            }
            if (count < 24) return 0f
            val meanX = sumX / count
            val meanY = sumY / count
            var sxx = 0.0
            var syy = 0.0
            var sxy = 0.0
            for (y in minY..maxY) {
                for (x in minX..maxX) {
                    if (!ink(image, x, y)) continue
                    val dx = x - meanX
                    val dy = y - meanY
                    sxx += dx * dx
                    syy += dy * dy
                    sxy += dx * dy
                }
            }
            if (sxx <= 0.0 && syy <= 0.0) return 0f
            return kotlin.math.tan(0.5 * kotlin.math.atan2(2.0 * sxy, sxx - syy)).toFloat()
        }

    }

    private class CapturingCompositor : PageCompositor {
        val items = ArrayList<RenderItem>()
        override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
            this.items += items
            return page
        }
    }

    private fun pipeline(recognizer: TileRecognizer, compositor: PageCompositor) = TranslationPipeline(
        recognizer = recognizer,
        translationService = TranslationService(
            object : TranslationProvider {
                override val id = "test"
                override val displayName = "Test"
                override suspend fun translate(
                    texts: List<String>,
                    sourceLanguage: SourceScript,
                    target: TranslationLanguage,
                ): List<String> = texts.map { "XIN CHÀO" }
            },
        ),
        measurer = FakeMonospaceMeasurer(),
        compositor = compositor,
    )

    private fun options(rotations: List<Float>) = PipelineOptions(
        script = SourceScript.LATIN,
        rotationAngles = rotations,
        maxTileHeight = 2000,
        sfxSensitivity = com.manhwatranslate.core.scan.SfxSensitivity.OFF,
    )

    /** Two upright bars and one turned bar, all readable at zero degrees. */
    private fun mixedPage(): ArgbImage = page(
        listOf(
            Triple(170.0, 90.0, 0.0),
            Triple(170.0, 200.0, 0.0),
            Triple(330.0, 360.0, 20.0),
        ),
    )

    @Test
    fun `a tile whose level pass already found boxes is still read again when one looks slanted`() {
        val compositor = CapturingCompositor()
        val result = runBlocking {
            pipeline(LevelOnlyRecognizer("HELLO"), compositor).process(mixedPage(), options(listOf(-24f, 24f)))
        }

        val tilted = result.regions.filter { it.rotationDegrees != 0f }
        assertEquals(1, tilted.size, "the turned bar should carry its angle: ${result.regions.map { it.box }}")
        val region = tilted.first()
        assertTrue(
            abs(region.rotationDegrees - 24f) < 1f,
            "the turned pass read it at 24 degrees, reported ${region.rotationDegrees}",
        )
        assertTrue(
            region.uprightHeightPx > 0 && region.uprightHeightPx < region.box.height,
            "the read should carry the lettering's upright height, not its corner: $region",
        )
    }

    @Test
    fun `the turned read replaces the level corner of the same line instead of duplicating it`() {
        val result = runBlocking {
            pipeline(LevelOnlyRecognizer("HELLO"), CapturingCompositor())
                .process(mixedPage(), options(listOf(-24f, 24f)))
        }

        assertEquals(3, result.regions.size, "two upright bars and one turned: ${result.regions.map { it.box }}")
        val boxes = result.regions.map { it.box }
        for (index in boxes.indices) {
            for (other in index + 1 until boxes.size) {
                val overlap = boxes[index].let { a ->
                    val b = boxes[other]
                    val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
                    val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
                    if (w <= 0 || h <= 0) 0f else (w * h).toFloat() / minOf(a.area, b.area).toFloat()
                }
                assertTrue(overlap < 0.4f, "boxes $index and $other are the same line twice: $boxes")
            }
        }
    }

    @Test
    fun `a page of level lines is not read again, and keeps its angles at zero`() {
        val flat = page(
            listOf(
                Triple(170.0, 90.0, 0.0),
                Triple(170.0, 200.0, 0.0),
                Triple(170.0, 310.0, 0.0),
            ),
        )
        val result = runBlocking {
            pipeline(LevelOnlyRecognizer("HELLO"), CapturingCompositor()).process(flat, options(listOf(-24f, 24f)))
        }

        assertEquals(3, result.regions.size)
        assertTrue(
            result.regions.all { it.rotationDegrees == 0f },
            "nothing on this page is turned: ${result.regions.map { it.rotationDegrees }}",
        )
    }

    @Test
    fun `a turned line in a later band stays at its page position`() {
        val compositor = CapturingCompositor()
        val result = runBlocking {
            pipeline(LevelOnlyRecognizer("HELLO"), compositor).process(
                tallPage(1800.0),
                options(listOf(-24f, 24f)).copy(
                    maxBandHeight = 1000,
                    bandSearchPx = 0,
                ),
            )
        }

        val tilted = result.regions.filter { it.rotationDegrees != 0f }
        assertEquals(1, tilted.size, "the turned bar should be read once")
        val region = tilted.first()
        assertTrue(
            abs(region.box.centerY - 1800) < 80,
            "the turned line must stay at its page position, got ${region.box}",
        )
        assertTrue(
            result.cleanedImage.get(330, 1800).let { Colors.luminance(it) } > 200f,
            "the original turned line should be erased at its page position",
        )
        assertTrue(
            result.cleanedImage.get(330, 1120).let { Colors.luminance(it) } > 200f,
            "the band-local duplicate must not erase artwork above the line",
        )
    }
}
