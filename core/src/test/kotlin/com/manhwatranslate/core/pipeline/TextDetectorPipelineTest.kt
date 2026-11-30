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
import com.manhwatranslate.core.scan.TextDetector
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextDetectorPipelineTest {

    @Test
    fun `detectMissedText offers missed proposals back to recognizer`() = runBlocking {
        val page = ArgbImage.filled(400, 400, Colors.opaque(255, 255, 255))
        val missedBox = RectI(120, 220, 240, 270)
        // Paint dark lettering inside missedBox so masking succeeds.
        for (y in 230 until 260) {
            for (x in 135 until 225) {
                page.set(x, y, Colors.opaque(15, 15, 15))
            }
        }

        val detector = object : TextDetector {
            override fun detect(image: ArgbImage): List<RectI> = listOf(missedBox)
        }
        val recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                // Full-page pass returns nothing; focused crop inside missedBox returns text.
                return if (tile.rect.width < 260) {
                    val b = RectI(missedBox.left, missedBox.top, missedBox.right, missedBox.bottom)
                    listOf(TextRegion(0, b, listOf(TextLine(b, "MISSED LINE")), "MISSED LINE"))
                } else {
                    emptyList()
                }
            }
        }
        val translator = object : TranslationProvider {
            override val id = "test"
            override val displayName = "Test"
            override suspend fun translate(
                texts: List<String>,
                sourceLanguage: SourceScript,
                target: TranslationLanguage,
            ): List<String> = texts.map { "DA DICH" }
        }
        val pipeline = TranslationPipeline(
            recognizer = recognizer,
            translationService = TranslationService(translator),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
            textDetector = detector,
        )

        val result = pipeline.process(
            page = page,
            options = PipelineOptions(detectMissedText = true, rotationAngles = emptyList()),
        )
        assertEquals(1, result.regions.size)
        assertTrue(result.regions.first().text.contains("MISSED"))
        assertEquals("DA DICH", result.translations.first().translatedText)
    }
}
