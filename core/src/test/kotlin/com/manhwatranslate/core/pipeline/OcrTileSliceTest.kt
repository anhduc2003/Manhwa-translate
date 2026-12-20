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
import java.util.Collections

/**
 * The pipeline's half of the OCR resolution work: a tall strip is handed to the recogniser in
 * shorter slices when the caller asks for it, and whole when it does not.
 */
class OcrTileSliceTest {

    private fun grainyPage(width: Int, height: Int): ArgbImage {
        val random = java.util.Random(3)
        return ArgbImage(width, height, IntArray(width * height) {
            val shade = 140 + random.nextInt(40)
            Colors.opaque(shade, shade, shade)
        })
    }

    private fun pipeline(recognizer: TileRecognizer): TranslationPipeline = TranslationPipeline(
        recognizer = recognizer,
        translationService = TranslationService(
            object : TranslationProvider {
                override val id = "test"
                override val displayName = "Test"
                override suspend fun translate(
                    texts: List<String>,
                    sourceLanguage: SourceScript,
                    target: TranslationLanguage,
                ): List<String> = texts.map { "XIN CHAO" }
            },
        ),
        measurer = FakeMonospaceMeasurer(),
        compositor = object : PageCompositor {
            override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
        },
    )

    private fun recordingRecognizer(heights: MutableList<Int>) = object : TileRecognizer {
        override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
            heights += tile.image.height
            val at = RectI(
                tile.rect.left + 20,
                tile.rect.top + 30,
                tile.rect.left + 500,
                tile.rect.top + 70,
            )
            return listOf(
                TextRegion(
                    id = 0,
                    box = at,
                    lines = listOf(TextLine(at, "HELLO THERE FRIEND")),
                    text = "HELLO THERE FRIEND",
                    script = SourceScript.LATIN,
                ),
            )
        }
    }

    @Test
    fun `a tall strip is read in shorter slices when the caller asks for the resolution`() = runBlocking {
        val heights = Collections.synchronizedList(ArrayList<Int>())
        pipeline(recordingRecognizer(heights)).process(
            grainyPage(800, 3000),
            PipelineOptions(
                script = SourceScript.LATIN,
                maxTileHeight = 3000,
                rotationAngles = emptyList(),
                ocrTileAspect = 1.25f,
            ),
        )
        assertTrue(heights.size >= 3, "expected the strip to be cut, saw ${heights.size} read(s) of $heights")
        assertTrue(heights.all { it <= 1000 }, "a slice kept the whole strip's height: $heights")
    }

    @Test
    fun `without the resolution setting the strip is read whole`() = runBlocking {
        val heights = Collections.synchronizedList(ArrayList<Int>())
        pipeline(recordingRecognizer(heights)).process(
            grainyPage(800, 3000),
            PipelineOptions(
                script = SourceScript.LATIN,
                maxTileHeight = 3000,
                rotationAngles = emptyList(),
            ),
        )
        assertEquals(listOf(3000), heights.toList())
    }
}
