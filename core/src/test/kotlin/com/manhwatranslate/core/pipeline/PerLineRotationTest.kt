package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.SfxSensitivity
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
 * Lettering that is not level line by line — a shout drawn along a curve, a caption set on a slant
 * — has to reach the compositor with each line's own angle, not just the block's.
 */
class PerLineRotationTest {

    private val width = 360
    private val height = 260

    private fun bar(image: ArgbImage, cx: Double, cy: Double, degrees: Double, length: Int = 100, thickness: Int = 5) {
        val radians = Math.toRadians(degrees)
        for (step in -length / 2..length / 2) {
            for (thick in -thickness..thickness) {
                val x = (cx + step * cos(radians) - thick * sin(radians)).toInt()
                val y = (cy + step * sin(radians) + thick * cos(radians)).toInt()
                if (x in 0 until width && y in 0 until height) image.set(x, y, Colors.opaque(18, 18, 22))
            }
        }
    }

    private fun page(): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(250, 250, 250))
        bar(image, 150.0, 90.0, 9.0)
        // Inside the second box (170..215) rather than at its top edge: the estimator reads the ink
        // of each line inside its own box, and a stroke hugging the edge is not measurable.
        bar(image, 190.0, 192.0, -7.0)
        return image
    }

    private object TwoLineRecognizer : TileRecognizer {
        override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
            if (tile.rect.left != 0 || tile.rect.top != 0) return emptyList()
            val first = RectI(95, 70, 205, 110)
            // Two lines a bubble apart, not two lines of one bubble: the gap is 60px on 45px
            // lettering (1.33x). Raising the splitter's gap ratio must not turn this page into one
            // region, or the test would stop measuring per-line rotation at all.
            val second = RectI(135, 170, 245, 215)
            return listOf(
                TextRegion(
                    id = 0,
                    box = RectI(95, 70, 245, 215),
                    lines = listOf(TextLine(first, "MOT"), TextLine(second, "HAI")),
                    text = "MOT HAI",
                ),
            )
        }
    }

    private class CapturingCompositor : PageCompositor {
        val items = ArrayList<RenderItem>()
        override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
            this.items += items
            return page
        }
    }

    @Test
    fun `each source line carries its own angle into the render item`() {
        val compositor = CapturingCompositor()
        val pipeline = TranslationPipeline(
            recognizer = TwoLineRecognizer,
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "MỘT HAI" }
                },
            ),
            measurer = com.manhwatranslate.core.layout.FakeMonospaceMeasurer(),
            compositor = compositor,
        )

        val result = runBlocking {
            pipeline.process(
                page(),
                PipelineOptions(
                    script = SourceScript.LATIN,
                    sfxSensitivity = SfxSensitivity.OFF,
                    maxTileHeight = 400,
                ),
            )
        }

        assertTrue(result.regions.isNotEmpty())
        assertTrue(result.regions.all { it.rotationDegrees == 0f }, "a level region stays level")
        assertTrue(compositor.items.isNotEmpty())
        // The block is level, so every per-line angle is the line's own tilt.
        val rotations = compositor.items.flatMap { it.lineRotationsDegrees }
        assertEquals(2, rotations.size, "both source lines should be measured: $rotations")
        assertTrue(rotations.any { abs(it - 9f) < 3f }, "no line read as the +9 degree one: $rotations")
        assertTrue(rotations.any { abs(it + 7f) < 3f }, "no line read as the -7 degree one: $rotations")
    }

    @Test
    fun `level lettering draws without per-line rotation`() {
        val image = ArgbImage.filled(width, height, Colors.opaque(250, 250, 250))
        bar(image, 150.0, 90.0, 0.0)
        bar(image, 150.0, 192.0, 0.0)
        val compositor = CapturingCompositor()
        val pipeline = TranslationPipeline(
            recognizer = TwoLineRecognizer,
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "MỘT HAI" }
                },
            ),
            measurer = com.manhwatranslate.core.layout.FakeMonospaceMeasurer(),
            compositor = compositor,
        )
        runBlocking {
            pipeline.process(
                image,
                PipelineOptions(script = SourceScript.LATIN, sfxSensitivity = SfxSensitivity.OFF, maxTileHeight = 400),
            )
        }
        val rotations = compositor.items.firstOrNull()?.lineRotationsDegrees.orEmpty()
        assertTrue(rotations.all { it == 0f }, "level lines should not be turned: $rotations")
    }

    @Test
    fun `slanted multi-line source maps its angle to every wrapped translated line`() {
        val image = ArgbImage.filled(width, height, Colors.opaque(250, 250, 250))
        bar(image, 150.0, 90.0, 8.0)
        bar(image, 190.0, 192.0, 8.0)
        val compositor = CapturingCompositor()
        val pipeline = TranslationPipeline(
            recognizer = TwoLineRecognizer,
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "MỘT HAI BA BỐN NĂM SÁU BẢY TÁM CHÍN MƯỜI" }
                },
            ),
            measurer = com.manhwatranslate.core.layout.FakeMonospaceMeasurer(),
            compositor = compositor,
        )
        runBlocking {
            pipeline.process(
                image,
                PipelineOptions(script = SourceScript.LATIN, sfxSensitivity = SfxSensitivity.OFF, maxTileHeight = 400),
            )
        }
        val item = compositor.items.firstOrNull()
        assertTrue(item != null && item.layout.lines.size >= 3, "expected wrapped translation >= 3 lines, got ${item?.layout?.lines}")
        val rotations = item!!.lineRotationsDegrees
        assertEquals(item.layout.lines.size, rotations.size)
        assertTrue(rotations.all { abs(it - 8f) < 2.5f }, "every wrapped line should keep the ~8° slant: $rotations")
    }
}
