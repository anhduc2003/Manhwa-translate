package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.TextAlignment
import com.manhwatranslate.core.model.RegionStyleOverride
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EditorCanvasCoreTest {

    @Test
    fun `registry exposes exactly 50 unique numbered editor tools across 6 categories`() {
        assertEquals(50, EditorTool.entries.size)
        assertEquals((1..50).toList(), EditorTool.entries.map { it.number })
        assertEquals(6, ToolCategory.entries.size)
        assertTrue(EditorTool.entries.all { it.title.isNotBlank() && it.shortLabel.isNotBlank() && it.description.isNotBlank() })
    }

    @Test
    fun `text edit operations transform Vietnamese case, punctuation, and find-replace`() {
        assertEquals("C-ANH…?! XIN CHÀO!", TextEditOperations.cleanManhwaPunctuation("C-ANH ... ? !   XIN  CHÀO !"))
        assertEquals("ĐÂY LÀ ĐÂU?!", TextEditOperations.toUpperCase("Đây là đâu?!"))
        assertEquals("đây là đâu?!", TextEditOperations.toLowerCase("ĐÂY LÀ ĐÂU?!"))
        assertEquals("Chào anh. Em đây!", TextEditOperations.toSentenceCase("CHÀO ANH. EM ĐÂY!"))

        val translations = listOf(
            RegionTranslation(0, "src", "Tôi sẽ đi với tôi"),
            RegionTranslation(1, "src2", "Không có gì"),
        )
        val replaced = TextEditOperations.findAndReplaceAll(translations, "tôi", "em", ignoreCase = true)
        assertEquals(1, replaced.replacedRegions)
        assertEquals(2, replaced.replacedOccurrences)
        assertEquals("em sẽ đi với em", replaced.translations[0].translatedText)
        assertEquals(TranslationStatus.EDITED, replaced.translations[0].status)
    }

    @Test
    fun `region geometry operations move, resize, center, duplicate, merge, and split cleanly`() {
        val r0 = TextRegion(
            id = 0,
            box = RectI(20, 20, 120, 100),
            lines = listOf(TextLine(RectI(20, 20, 120, 55), "A"), TextLine(RectI(20, 60, 120, 100), "B")),
            text = "A B",
        )
        val t0 = RegionTranslation(0, "A B", "Dòng 1\nDòng 2")

        val moved = TextEditOperations.moveRegion(r0, 50, 40, 400, 400)
        assertEquals(RectI(70, 60, 170, 140), moved.box)

        val centered = TextEditOperations.centerHorizontally(moved, 400)
        assertEquals(150, centered.box.left)

        val resized = TextEditOperations.resizeRegion(r0, RectI(10, 10, 210, 130), 400, 400)
        assertEquals(RectI(10, 10, 210, 130), resized.box)

        val (dup, dupTr) = TextEditOperations.duplicateRegion(r0, t0, newId = 5, pageWidth = 400, pageHeight = 400)
        assertEquals(5, dup.id)
        assertEquals("Dòng 1\nDòng 2", dupTr.translatedText)

        val split = TextEditOperations.splitRegion(r0, t0, nextIdStart = 10)
        assertNotNull(split)
        assertEquals(2, split!!.first.size)
        assertEquals("Dòng 1", split.second[0].translatedText)
        assertEquals("Dòng 2", split.second[1].translatedText)

        val (merged, mergedTr) = TextEditOperations.mergeRegions(split.first[0], split.first[1], split.second[0], split.second[1])
        assertEquals("Dòng 1\nDòng 2", mergedTr.translatedText)
        assertEquals(RectI(20, 20, 120, 100), merged.box)
    }

    @Test
    fun `canvas retouch brush, restore, clone, fill, bubble, blur, inpaint, and undo-redo work`() {
        val white = Colors.opaque(255, 255, 255)
        val red = Colors.opaque(220, 30, 30)
        val blue = Colors.opaque(30, 80, 220)
        val source = ArgbImage.filled(160, 160, white)
        for (y in 20..40) for (x in 20..40) source.set(x, y, blue)

        val cleaned = ArgbImage.filled(160, 160, white)
        val history = EditorHistory()
        val r0 = listOf(TextRegion(0, RectI(10, 10, 50, 50), text = "hi"))
        val t0 = listOf(RegionTranslation(0, "hi", "chào"))

        // Brush paint red
        val paintPatch = CanvasRetouch.paintBrushStroke(cleaned, listOf(PointF2(30f, 30f), PointF2(45f, 30f)), 6f, red)
        assertNotNull(paintPatch)
        assertEquals(red, cleaned.get(30, 30))
        history.record(EditorStep(r0, t0, r0, t0, paintPatch))

        // Undo reverts red paint
        assertNotNull(history.undo(cleaned))
        assertEquals(white, cleaned.get(30, 30))

        // Redo brings red paint back
        assertNotNull(history.redo(cleaned))
        assertEquals(red, cleaned.get(30, 30))

        // Restore from source brings blue square back
        val restorePatch = CanvasRetouch.restoreFromSourceStroke(cleaned, source, listOf(PointF2(30f, 30f)), 6f)
        assertNotNull(restorePatch)
        assertEquals(blue, cleaned.get(30, 30))

        // Clone stamp copies blue square to (100, 100)
        val clonePatch = CanvasRetouch.cloneStampStroke(cleaned, listOf(PointF2(100f, 100f)), -70f, -70f, 6f)
        assertNotNull(clonePatch)
        assertEquals(blue, cleaned.get(100, 100))

        // Smart inpaint cleans a dark spot inside white
        cleaned.set(80, 80, Colors.opaque(10, 10, 10))
        val inpaintPatch = CanvasRetouch.smartInpaintStroke(cleaned, listOf(PointF2(80f, 80f)), 4f)
        assertNotNull(inpaintPatch)
        assertTrue(Colors.luminance(cleaned.get(80, 80)) > 200f)

        // Draw speech bubble
        val bubblePatch = CanvasRetouch.drawSpeechBubble(cleaned, RectI(10, 80, 70, 140))
        assertNotNull(bubblePatch)
        assertEquals(white, cleaned.get(40, 110))
        assertNotEquals(white, cleaned.get(40, 81))

        // Blur & sample
        assertNotNull(CanvasRetouch.blurStroke(cleaned, listOf(PointF2(40f, 81f)), 5f))
        assertEquals(white, CanvasRetouch.sampleColor(cleaned, 40, 110))
        assertNotNull(CanvasRetouch.fillRect(cleaned, RectI(120, 120, 140, 140), red))
        assertEquals(red, cleaned.get(130, 130))
    }

    @Test
    fun `pipeline honors RegionStyleOverride for hidden, manual breaks, color, font, size, plate, and zero stroke`() {
        val page = ArgbImage.filled(300, 200, Colors.opaque(255, 255, 255))
        val visibleRegion = TextRegion(
            id = 0,
            box = RectI(20, 20, 240, 120),
            lines = listOf(TextLine(RectI(20, 20, 240, 120), "hello")),
            text = "hello",
            styleOverride = RegionStyleOverride(
                fontFamily = FontFamilyKind.SERIF,
                fontWeight = FontWeightLevel.BLACK,
                italic = true,
                fontSizePx = 28f,
                alignment = TextAlignment.LEFT,
                textColorArgb = Colors.opaque(200, 20, 20),
                strokeColorArgb = Colors.opaque(250, 250, 250),
                strokeWidthFactor = 0f,
                shadowEnabled = false,
                opacity = 0.65f,
                backgroundColorArgb = Colors.opaque(255, 245, 200),
                autoContrast = false,
                autoWrap = false,
            ),
        )
        val hiddenRegion = TextRegion(
            id = 1,
            box = RectI(20, 130, 180, 180),
            lines = listOf(TextLine(RectI(20, 130, 180, 180), "skip")),
            text = "skip",
            styleOverride = RegionStyleOverride(hidden = true),
        )

        val outItems = ArrayList<RenderItem>()
        val recordingPipeline = TranslationPipeline(
            recognizer = object : TileRecognizer {
                override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> = emptyList()
            },
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "t"
                    override val displayName = "t"
                    override suspend fun translate(texts: List<String>, sourceLanguage: SourceScript, target: TranslationLanguage) = texts
                },
            ),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
                    outItems += items
                    return page
                }
            },
        )
        recordingPipeline.recompose(
            cleaned = page,
            regions = listOf(visibleRegion, hiddenRegion),
            translations = listOf(
                RegionTranslation(0, "hello", "Dòng 1\nDòng 2"),
                RegionTranslation(1, "skip", "Ẩn"),
            ),
            options = PipelineOptions(),
        )
        assertEquals(1, outItems.size)
        val item = outItems.single()
        assertEquals(listOf("Dòng 1", "Dòng 2"), item.layout.lines)
        assertEquals(28f, item.layout.textSizePx)
        assertEquals(TextAlignment.LEFT, item.layout.alignment)
        assertEquals(FontFamilyKind.SERIF, item.layout.font.family)
        assertTrue(item.layout.font.italic)
        assertEquals(0f, item.strokeWidthFactor)
        assertTrue(item.explicitStrokeWidth)
        assertFalse(item.style.shadowEnabled)
        assertFalse(item.style.autoContrast)
        assertEquals(0.65f, item.style.opacity)
        assertEquals(Colors.opaque(200, 20, 20), item.style.textColor)
        assertEquals(Colors.opaque(255, 245, 200), item.plateColorArgb)
    }
}
