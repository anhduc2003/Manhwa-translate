package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontLibrary
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.ManhwaFonts
import com.manhwatranslate.core.layout.FontMode
import com.manhwatranslate.core.layout.FontSpec
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderStyle
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The characters the pipeline puts on a page have to be characters the face it chose can draw.
 *
 * A translation is written by a translator, so this app does not choose what comes back: on a real
 * page the Vietnamese for a shout line ended in an ellipsis, the block was set in the display face,
 * and that face has no U+2026 — which draws as a blank box in the middle of a bubble. The layout now
 * settles the text on what the face can draw before it is measured, so the width it works out is
 * the width it draws.
 */
class FaceFallbackTest {

    private val box = RectI(100, 100, 400, 180)

    private fun pipeline(): TranslationPipeline = TranslationPipeline(
        recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
                emptyList()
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
        compositor = object : PageCompositor {
            override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
        },
    )

    private fun page(): ArgbImage = ArgbImage(500, 400, IntArray(500 * 400))

    private fun region(family: FontFamilyKind) = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box, "YOUR FACE...")),
        text = "YOUR FACE...",
        font = FontSpec(family = family),
    )

    @Test
    fun `an ellipsis is set in three periods when the face has no glyph for it`() {
        val options = PipelineOptions(render = RenderStyle(fontMode = FontMode.CONDENSED))

        val layout = pipeline().layoutFor(region(FontFamilyKind.CONDENSED), "Với cái vẻ mặt này thì…", options)

        val drawn = layout.lines.joinToString(" ")
        assertTrue(drawn.contains("..."), "the ellipsis was not settled on something drawable: $drawn")
        assertFalse(drawn.contains('…'), "the display face cannot draw U+2026 but it was laid out anyway: $drawn")
    }

    @Test
    fun `a pinned library face is drawn as picked, whatever the estimator measured`() {
        // Settings -> font mode Custom plus a library face pins that file on every bubble: the
        // family becomes CUSTOM, the renderer draws the picked asset, and neither the estimated
        // family nor the estimated slant chooses anything. A reader who saved such a preference
        // before this release gets the face they picked, italic file and all, which is exactly the
        // look a real phone reported. This test pins the bypass so the settings path cannot drift
        // into the estimator's hands unnoticed.
        val picked = FontLibrary.faces.first { it.italic }
        val options = PipelineOptions(
            render = RenderStyle(fontMode = FontMode.CUSTOM, facePath = picked.assetPath),
        )

        val layout = pipeline().layoutFor(region(FontFamilyKind.SANS), "Đừng động vào cô ấy", options)

        assertEquals(FontFamilyKind.CUSTOM, layout.font.family)
        assertTrue(layout.font.tracking >= 0f, "a pinned face was tightened to ${layout.font.tracking}em")
    }


    @Test
    fun `a layout carries the face it will be drawn in`() {
        // The face is decided inside layoutFor; without it on the layout, nothing outside the
        // pipeline can say what a page came out in without guessing from the settings.
        val layout = pipeline().layoutFor(
            region(FontFamilyKind.SANS),
            "Đừng động vào cô ấy",
            PipelineOptions(render = RenderStyle(fontMode = FontMode.AUTO)),
        )

        // A sentence-cased Vietnamese line is drawn in the pack's lowercase face, so a bundled
        // small-caps face reports as replaced rather than as the face the family would pick. The
        // swap changes the file, not the style: the weight the page was matched to travels with it,
        // and the renderer emboldens the single-weight face when the original was bold.
        assertEquals(ManhwaFonts.DIALOGUE_LOWERCASE, layout.facePath)
        assertEquals(FontWeightLevel.BOLD, layout.font.weight)
    }

    @Test
    fun `a page reports the face every drawn block was set in`() {
        val regions = listOf(
            region(FontFamilyKind.SANS),
            region(FontFamilyKind.SANS).copy(id = 7, box = RectI(100, 200, 400, 280)),
        )
        val translations = regions.map {
            RegionTranslation(
                regionId = it.id,
                sourceText = it.text,
                translatedText = "Đừng động vào cô ấy",
                status = TranslationStatus.DONE,
            )
        }

        val render = pipeline().render(
            cleaned = page(),
            regions = regions,
            translations = translations,
            options = PipelineOptions(render = RenderStyle(fontMode = FontMode.AUTO)),
        )

        assertEquals(setOf(0, 7), render.faces.keys)
        assertEquals(ManhwaFonts.DIALOGUE_LOWERCASE, render.faces[7])
    }

    @Test
    fun `a blank translation is not reported as a drawn block`() {
        val regions = listOf(region(FontFamilyKind.SANS))
        val translations = listOf(
            RegionTranslation(
                regionId = 0,
                sourceText = regions[0].text,
                translatedText = "",
                status = TranslationStatus.SKIPPED,
            ),
        )

        val render = pipeline().render(
            cleaned = page(),
            regions = regions,
            translations = translations,
            options = PipelineOptions(render = RenderStyle(fontMode = FontMode.AUTO)),
        )

        assertTrue(render.faces.isEmpty(), "a block that draws nothing reported ${render.faces}")
    }

    @Test
    fun `a face that has the glyph keeps the translator's ellipsis`() {
        val options = PipelineOptions(render = RenderStyle(fontMode = FontMode.SANS))

        val layout = pipeline().layoutFor(region(FontFamilyKind.SANS), "Với cái vẻ mặt này thì…", options)

        assertTrue(
            layout.lines.joinToString(" ").contains('…'),
            "the dialogue face draws a real ellipsis and should have kept it",
        )
    }

    @Test
    fun `a reader's own face is guarded too`() {
        // RangSun has no digits: without the guard, "45%" set in it draws three blank boxes.
        val options = PipelineOptions(
            render = RenderStyle(fontMode = FontMode.CUSTOM, facePath = "fonts/library/RangSun-Regular.ttf"),
        )
        val pipeline = TranslationPipeline(
            recognizer = object : TileRecognizer {
                override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
                    emptyList()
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
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
            faceCoverage = com.manhwatranslate.core.layout.FaceCoverage.of { path ->
                java.io.File("../app/src/main/assets", path).takeIf { it.isFile }?.readBytes()
            },
        )

        val drawn = pipeline.layoutFor(region(FontFamilyKind.CUSTOM), "45% rồi", options).lines.joinToString(" ")

        assertFalse(drawn.any { it in '0'..'9' }, "RangSun cannot draw digits but they were laid out: $drawn")
        assertTrue(drawn.contains('?'), "a digit with no equivalent should become a fallback mark: $drawn")
    }

    @Test
    fun `Vietnamese is set as written in every face the pipeline picks`() {
        val text = "Đừng có giả vờ không hứng thú với chuyện này nữa, Jiyoung-ssi!"
        val pipeline = pipeline()
        for (mode in listOf(FontMode.SANS, FontMode.SERIF, FontMode.CONDENSED)) {
            val options = PipelineOptions(render = RenderStyle(fontMode = mode))
            val drawn = pipeline.layoutFor(region(FontFamilyKind.SANS), text, options).lines.joinToString(" ")
            assertFalse(drawn.contains('?'), "$mode replaced a Vietnamese letter with a fallback: $drawn")
            val missing = text.filter { it.isLetter() }.toSet() - drawn.toSet()
            assertTrue(missing.isEmpty(), "$mode dropped Vietnamese letters: $missing")
        }
    }
}
