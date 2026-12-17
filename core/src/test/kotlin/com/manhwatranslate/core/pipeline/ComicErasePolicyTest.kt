package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.model.ComicMode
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

class ComicErasePolicyTest {

    private val box = RectI(100, 100, 200, 140)

    private fun page(): ArgbImage {
        val image = ArgbImage.filled(320, 320, Colors.opaque(250, 250, 250))
        for (y in box.top until box.bottom) {
            for (x in box.left until box.right) image.set(x, y, Colors.opaque(18, 18, 18))
        }
        return image
    }

    private fun pipeline(): TranslationPipeline {
        val provider = object : TranslationProvider {
            override val id = "test"
            override val displayName = "Test"
            override suspend fun translate(
                texts: List<String>,
                sourceLanguage: SourceScript,
                target: TranslationLanguage,
            ): List<String> = texts.map { "BẢN DỊCH" }
        }
        val recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> = listOf(
                TextRegion(
                    id = 0,
                    box = box,
                    lines = listOf(TextLine(box, "TEXT BLOCK")),
                    text = "TEXT BLOCK",
                    script = SourceScript.LATIN,
                ),
            )
        }
        return TranslationPipeline(
            recognizer = recognizer,
            translationService = TranslationService(provider),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
        )
    }

    @Test
    fun `a manga block on white paper is erased to the paper colour`() = runBlocking {
        val result = pipeline().process(
            page(),
            PipelineOptions(comicMode = ComicMode.MANGA, script = SourceScript.LATIN),
        )

        val erased = result.cleanedImage
        for (point in listOf(
            box.left + 8 to box.centerY,
            box.centerX to box.centerY,
            box.right - 8 to box.centerY,
        )) {
            val colour = erased.get(point.first, point.second)
            assertTrue(
                Colors.luminance(colour) > 220f,
                "paper under the manga block at $point came back as #%08X".format(colour),
            )
            assertTrue(
                Colors.saturation(colour) < 20,
                "paper under the manga block at $point was tinted #%08X".format(colour),
            )
        }
        assertTrue(erased.pixels.contentEquals(page().pixels).not(), "the source block must be gone")
    }

    @Test
    fun `a manga block never erases the artwork outside its plate`() = runBlocking {
        val source = page()
        val result = pipeline().process(
            source,
            PipelineOptions(comicMode = ComicMode.MANGA, script = SourceScript.LATIN),
        )

        val probe = 30 to 30
        assertTrue(
            Colors.distance(result.cleanedImage.get(probe.first, probe.second), source.get(probe.first, probe.second)) == 0f,
            "the fill escaped the block's plate",
        )
    }
}
