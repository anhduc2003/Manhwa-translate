package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.LetteringOrientation
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ComicLayoutTest {

    private fun pipeline(): TranslationPipeline {
        val provider = object : TranslationProvider {
            override val id = "test"
            override val displayName = "Test"
            override suspend fun translate(
                texts: List<String>,
                sourceLanguage: SourceScript,
                target: TranslationLanguage,
            ): List<String> = texts
        }
        val recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> = emptyList()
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
    fun `a tall Japanese bubble gets several lines, not one`() {
        val lines = (0 until 3).map { index ->
            TextLine(RectI(120 + index * 34, 100, 146 + index * 34, 480), "残った")
        }
        val region = TextRegion(
            id = 0,
            box = RectI(120, 100, 220, 480),
            lines = lines,
            text = "残った残った残った",
            orientation = LetteringOrientation.VERTICAL,
            originalTextSizePx = 22f,
        )
        val text = "Toàn bộ kỵ sĩ tinh nhuệ của Phalmus đã mất tích trong cuộc xâm lược."

        val layout = pipeline().layoutFor(region, text, PipelineOptions(comicMode = ComicMode.MANGA))

        assertTrue(layout.lines.size > 1, "a tall bubble was laid out as one line: ${layout.lines}")
        assertTrue(layout.lines.size <= 8, "too many lines: ${layout.lines}")
        assertTrue(layout.textSizePx >= 11f, "text too small: ${layout.textSizePx}")
        assertTrue(layout.fits, "translation does not fit")
    }

    @Test
    fun `a manhwa plate keeps a compact line count`() {
        val line = TextLine(RectI(100, 100, 300, 130), "IT'LL BE A MISSION")
        val region = TextRegion(
            id = 0,
            box = RectI(100, 100, 300, 130),
            lines = listOf(line),
            text = "IT'LL BE A MISSION",
            plate = RectI(80, 80, 320, 160),
        )
        val layout = pipeline().layoutFor(
            region,
            "Đây sẽ là một nhiệm vụ khó khăn.",
            PipelineOptions(comicMode = ComicMode.MANHWA),
        )
        assertTrue(layout.lines.size <= 3, "plate text took too many lines: ${layout.lines}")
        assertTrue(layout.fits)
    }
}
