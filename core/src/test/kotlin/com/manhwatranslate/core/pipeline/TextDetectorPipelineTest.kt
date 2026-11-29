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
import com.manhwatranslate.core.scan.TextProposal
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
            override fun detect(image: ArgbImage): List<TextProposal> = listOf(TextProposal(missedBox))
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

    @Test
    fun `detectMissedText recovers a slanted missed proposal even when upright bubbles suppress tiled pass`() = runBlocking {
        val page = ArgbImage.filled(400, 500, Colors.opaque(255, 255, 255))
        // Paint two upright bubbles and a missed slanted proposal lower down.
        val up1 = RectI(40, 30, 180, 70)
        val up2 = RectI(40, 100, 180, 140)
        val slantedBox = RectI(120, 300, 260, 380)
        for (rect in listOf(up1, up2)) {
            for (y in rect.top + 8 until rect.bottom - 8) {
                for (x in rect.left + 8 until rect.right - 8) page.set(x, y, Colors.opaque(20, 20, 20))
            }
        }
        // Paint a 20-degree slanted bar inside slantedBox.
        val rad = Math.toRadians(20.0)
        for (step in -50..50) {
            val x = 190 + (step * kotlin.math.cos(rad)).toInt()
            val y = 340 + (step * kotlin.math.sin(rad)).toInt()
            for (t in -3..3) page.set(x, y + t, Colors.opaque(20, 20, 20))
        }

        val detector = object : TextDetector {
            override fun detect(image: ArgbImage): List<TextProposal> =
                listOf(TextProposal(up1), TextProposal(up2), TextProposal(slantedBox))
        }
        val recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                // Full tile returns 2 upright regions (so tile-wide tilted pass is skipped).
                if (tile.rect.width >= 350) {
                    return listOf(
                        TextRegion(0, up1, listOf(TextLine(up1, "LEVEL ONE")), "LEVEL ONE"),
                        TextRegion(1, up2, listOf(TextLine(up2, "LEVEL TWO")), "LEVEL TWO"),
                    )
                }
                // Focused crop only reads the slanted bar once a rotation pass levels it horizontally.
                var minY = Int.MAX_VALUE
                var maxY = -1
                var minX = Int.MAX_VALUE
                var maxX = -1
                for (y in 0 until tile.image.height) {
                    for (x in 0 until tile.image.width) {
                        if (Colors.luminance(tile.image.get(x, y)) < 120f) {
                            if (y < minY) minY = y
                            if (y > maxY) maxY = y
                            if (x < minX) minX = x
                            if (x > maxX) maxX = x
                        }
                    }
                }
                if (maxY < 0 || (maxY - minY) > 22 || (maxX - minX) < 60) return emptyList()
                val b = RectI(minX - 2, minY - 4, maxX + 2, maxY + 4)
                return listOf(TextRegion(0, b, listOf(TextLine(b, "SLANTED")), "SLANTED"))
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
            options = PipelineOptions(
                script = SourceScript.LATIN,
                detectMissedText = true,
                rotationAngles = listOf(-20f, 20f),
                sfxSensitivity = com.manhwatranslate.core.scan.SfxSensitivity.OFF,
            ),
        )
        assertTrue(
            result.regions.any { it.text == "SLANTED" && it.rotationDegrees != 0f },
            "missed slanted bubble should be recovered with rotation, got ${result.regions}",
        )
    }

    @Test
    fun `a turned proposal is levelled before the reader sees it`() = runBlocking {
        val page = ArgbImage.filled(400, 500, Colors.opaque(255, 255, 255))
        val slantedBox = RectI(120, 300, 260, 380)
        val rad = Math.toRadians(20.0)
        for (step in -50..50) {
            val x = 190 + (step * kotlin.math.cos(rad)).toInt()
            val y = 340 + (step * kotlin.math.sin(rad)).toInt()
            for (t in -3..3) page.set(x, y + t, Colors.opaque(20, 20, 20))
        }

        // The detector measured the slant itself, so no tilted OCR pass is configured here.
        val detector = object : TextDetector {
            override fun detect(image: ArgbImage): List<TextProposal> =
                listOf(TextProposal(slantedBox, angleDegrees = 20f))
        }
        val recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                if (tile.rect.width >= 350) return emptyList()
                var minY = Int.MAX_VALUE
                var maxY = -1
                var minX = Int.MAX_VALUE
                var maxX = -1
                for (y in 0 until tile.image.height) {
                    for (x in 0 until tile.image.width) {
                        if (Colors.luminance(tile.image.get(x, y)) < 120f) {
                            if (y < minY) minY = y
                            if (y > maxY) maxY = y
                            if (x < minX) minX = x
                            if (x > maxX) maxX = x
                        }
                    }
                }
                // Only a levelled bar reads: a slanted one is too tall for one line.
                if (maxY < 0 || (maxY - minY) > 22 || (maxX - minX) < 60) return emptyList()
                val b = RectI(minX - 2, minY - 4, maxX + 2, maxY + 4)
                return listOf(TextRegion(0, b, listOf(TextLine(b, "SLANTED")), "SLANTED"))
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
            options = PipelineOptions(
                script = SourceScript.LATIN,
                detectMissedText = true,
                rotationAngles = emptyList(),
                sfxSensitivity = com.manhwatranslate.core.scan.SfxSensitivity.OFF,
            ),
        )

        val recovered = result.regions.firstOrNull { it.text == "SLANTED" }
        assertTrue(recovered != null, "the turned proposal should be read, got ${result.regions}")
        assertEquals(20f, recovered!!.rotationDegrees, 0.5f)
        assertTrue(
            recovered.uprightWidthPx > recovered.uprightHeightPx,
            "the levelled line should be wider than it is tall, got ${recovered.uprightWidthPx}x${recovered.uprightHeightPx}",
        )
    }
}
