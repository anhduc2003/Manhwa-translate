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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * How big a line of lettering with an outline is.
 *
 * The detector reports one band for a line: the fill and the ring drawn around it. Read as ink,
 * that band is taller than the lettering by the ring on both sides, so a line that fills its em box
 * — one with something hanging below the baseline — is estimated taller than the original and drawn
 * that way wherever its bubble has room. The ring the style measured is what says how much of the
 * band is not lettering.
 */
class RingSizeTest {

    private val width = 420
    private val height = 240
    private val ring = 6
    private val band = RectI(100, 100, 280, 128)

    /** A line of white lettering in a black ring, on paper. */
    private fun page(): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(58, 69, 82))
        val outer = band.expanded(ring)
        for (y in outer.top until outer.bottom) {
            for (x in outer.left until outer.right) image.set(x, y, Colors.opaque(10, 10, 12))
        }
        for (y in band.top until band.bottom) {
            for (x in band.left until band.right) image.set(x, y, Colors.opaque(246, 244, 240))
        }
        return image
    }

    /** The detection box of a line in a ring: the ring's outer edge, as a detector reports it. */
    private fun ringedBox(): RectI = band.expanded(ring)

    private fun region(box: RectI = ringedBox()): TextRegion = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box, "hãy chạy")),
        text = "hãy chạy",
    )

    private class NullCompositor : PageCompositor {
        override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
    }

    private fun pipeline(region: TextRegion): TranslationPipeline = TranslationPipeline(
        recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
                listOf(region.translated(tile.rect.left, tile.rect.top))
        },
        translationService = TranslationService(
            object : TranslationProvider {
                override val id = "test"
                override val displayName = "Test"
                override suspend fun translate(
                    texts: List<String>,
                    sourceLanguage: SourceScript,
                    target: TranslationLanguage,
                ): List<String> = texts
            },
        ),
        measurer = FakeMonospaceMeasurer(),
        compositor = NullCompositor(),
    )

    @Test
    fun `a line in a ring is sized from its lettering, not from the ring around it`() {
        val result = runBlocking {
            pipeline(region()).process(page(), PipelineOptions(script = SourceScript.LATIN))
        }
        val region = result.regions.first()
        // The box is the ring's outer edge: half the ring comes off each side before the size is
        // read, so the estimate lands on the lettering's own height.
        val box = ringedBox()
        assertTrue(
            region.originalTextSizePx <= (box.height - ring) * 1.12f * 1.05f,
            "a ${box.height}px box holding a ${band.height}px line in a ${ring}px ring is not " +
                "${box.height}px of lettering: sized ${region.originalTextSizePx}",
        )
    }

    @Test
    fun `a box the detector stopped at the lettering keeps the ring outside it`() {
        // The detector trimmed the ring away: the box holds the fill alone, so cutting a ring off
        // it would take away lettering. The estimate stays on the box it was given.
        val result = runBlocking {
            pipeline(region(box = band)).process(page(), PipelineOptions(script = SourceScript.LATIN))
        }
        val region = result.regions.first()
        assertTrue(
            region.originalTextSizePx >= band.height * 1.12f * 0.95f,
            "a ${band.height}px box of lettering should stay near it: sized ${region.originalTextSizePx}",
        )
    }
}
