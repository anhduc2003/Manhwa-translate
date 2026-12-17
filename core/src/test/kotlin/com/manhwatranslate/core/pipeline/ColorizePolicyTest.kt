package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.colorize.ColorFieldModel
import com.manhwatranslate.core.colorize.ColorizeEngine
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ColorizePolicyTest {

    private class GreyModel : ColorFieldModel {
        override val longSide: Int = 64
        override fun colorize(luma: FloatArray, width: Int, height: Int): FloatArray =
            FloatArray(width * height * 3) { 0.45f }
    }

    private fun pipeline(): TranslationPipeline {
        val provider = object : TranslationProvider {
            override val id = "test"
            override val displayName = "Test"
            override suspend fun translate(
                texts: List<String>,
                sourceLanguage: SourceScript,
                target: com.manhwatranslate.core.model.TranslationLanguage,
            ): List<String> = texts
        }
        val recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<com.manhwatranslate.core.model.TextRegion> = emptyList()
        }
        return TranslationPipeline(
            recognizer = recognizer,
            translationService = TranslationService(provider),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
            colorizer = ColorizeEngine(GreyModel()),
        )
    }

    private fun page(): ArgbImage = ArgbImage.filled(64, 64, Colors.opaque(245, 245, 245))

    @Test
    fun `a manga page is not colorized by default`() = runBlocking {
        val pipeline = pipeline()
        pipeline.process(page(), PipelineOptions(comicMode = ComicMode.MANGA))
        assertNull(pipeline.lastColorize)
    }

    @Test
    fun `a colour page is colorized only when the page is not manga`() = runBlocking {
        val pipeline = pipeline()
        pipeline.process(page(), PipelineOptions(comicMode = ComicMode.MANHWA))
        assertNotNull(pipeline.lastColorize)
    }
}
