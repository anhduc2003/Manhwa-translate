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
import com.manhwatranslate.core.render.RenderPalette
import com.manhwatranslate.core.render.RenderStyle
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
    fun `registry exposes exactly 160 unique numbered editor tools across 10 categories`() {
        assertEquals(160, EditorTool.entries.size)
        assertEquals((1..160).toList(), EditorTool.entries.map { it.number })
        assertEquals(10, ToolCategory.entries.size)
        assertTrue(EditorTool.entries.all { it.title.isNotBlank() && it.shortLabel.isNotBlank() && it.description.isNotBlank() })
    }

    @Test
    fun `extended text and layout operations transform Vietnamese manhwa dialogue cleanly`() {
        assertEquals("Thần Kiếm Vô Song", TextEditOperations.toTitleCase("thần kiếm vô song"))
        assertEquals("— Chào anh\n— Em đây", TextEditOperations.insertDialogueDash("Chào anh\n— Em đây"))
        assertEquals("Cái gì…", TextEditOperations.cycleEndingPunctuation("Cái gì."))
        assertEquals("Cái gì!", TextEditOperations.cycleEndingPunctuation("Cái gì…"))
        assertEquals("「Nghĩ thầm」", TextEditOperations.wrapWithBrackets("Nghĩ thầm", "「", "」"))
        assertEquals("Nghĩ thầm", TextEditOperations.wrapWithBrackets("「Nghĩ thầm」", "「", "」"))
        assertEquals(
            "Tớ sẽ đi với Cậu ngay",
            TextEditOperations.applyPronounPairs("Tôi sẽ đi với Bạn ngay", listOf("tôi" to "tớ", "bạn" to "cậu")),
        )
        val wrapped2 = TextEditOperations.wrapBalancedLines("Đây là một câu thoại khá dài cần chia đều", 2)
        assertEquals(2, wrapped2.split('\n').size)
        val wrapped3 = TextEditOperations.wrapBalancedLines("Đây là một câu thoại khá dài cần chia làm ba dòng", 3)
        assertEquals(3, wrapped3.split('\n').size)
        assertEquals("Một hai ba", TextEditOperations.joinSingleLine("Một\nhai\n  ba"))
    }

    @Test
    fun `extended retouch and image FX tools modify and undo cleanly`() {
        val white = Colors.opaque(255, 255, 255)
        val dark = Colors.opaque(30, 30, 30)
        val img = ArgbImage.filled(100, 100, white)
        val src = ArgbImage.filled(100, 100, dark)

        // Flood fill & restore rect
        assertNotNull(CanvasRetouch.drawBoxClean(img, RectI(10, 10, 60, 60), rounded = true))
        assertNotNull(CanvasRetouch.floodFillBucket(img, 30, 30, Colors.opaque(200, 220, 255)))
        assertEquals(Colors.opaque(200, 220, 255), img.get(30, 30))
        assertNotNull(CanvasRetouch.drawSpeechTail(img, PointF2(40f, 60f), PointF2(70f, 90f)))
        assertNotNull(CanvasRetouch.pixelateStroke(img, listOf(PointF2(30f, 30f)), 10f))
        assertNotNull(CanvasRetouch.toneBrushStroke(img, listOf(PointF2(30f, 30f)), 8f, delta = -20))
        assertNotNull(CanvasRetouch.adjustBrightness(img, RectI(10, 10, 50, 50), 10))
        assertNotNull(CanvasRetouch.adjustContrast(img, RectI(10, 10, 50, 50), 1.2f))
        assertNotNull(CanvasRetouch.sharpen(img, RectI(10, 10, 50, 50)))
        assertNotNull(CanvasRetouch.denoise(img, RectI(10, 10, 50, 50)))
        assertNotNull(CanvasRetouch.toGrayscale(img, RectI(10, 10, 50, 50)))
        assertNotNull(CanvasRetouch.toSepia(img, RectI(10, 10, 50, 50)))
        assertNotNull(CanvasRetouch.invertColors(img, RectI(10, 10, 50, 50)))

        // Restore region to original source pixels
        val restorePatch = CanvasRetouch.restoreRectFromSource(img, src, RectI(20, 20, 40, 40), paddingPx = 2)
        assertNotNull(restorePatch)
        assertEquals(dark, img.get(30, 30))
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

    @Test
    fun `vietnamese accented pronouns, halftone spray, explicit stroke and shadow, and dark plate contrast all work`() {
        val swapped = TextEditOperations.applyPronounPairs(
            "Tại hạ khuyên đệ đừng tin tớ, anh sẽ giúp em.",
            listOf("tại hạ" to "bổn tọa", "đệ" to "ngươi", "tớ" to "ta", "anh" to "em", "em" to "anh"),
        )
        assertEquals("Bổn tọa khuyên ngươi đừng tin ta, em sẽ giúp anh.", swapped)

        val img = ArgbImage.filled(80, 80, Colors.opaque(240, 240, 240))
        img.set(40, 40, Colors.opaque(20, 20, 20))
        val halftonePatch = CanvasRetouch.sprayHalftoneStroke(img, listOf(PointF2(40f, 40f)), radiusPx = 8f)
        assertNotNull(halftonePatch)
        assertNotEquals(Colors.opaque(20, 20, 20), img.get(40, 40))
        halftonePatch!!.applyBefore(img)
        assertEquals(Colors.opaque(20, 20, 20), img.get(40, 40))

        val whitePage = ArgbImage.filled(120, 80, Colors.opaque(255, 255, 255))
        val redStrokePalette = RenderPalette.forBox(
            page = whitePage,
            box = RectI(10, 10, 110, 70),
            textSizePx = 22f,
            style = RenderStyle(
                autoContrast = true,
                strokeColor = Colors.opaque(220, 38, 38),
                strokeWidthFactor = 0.14f,
                shadowEnabled = true,
                explicitStroke = true,
                explicitShadow = true,
            ),
            originalTextColorArgb = 0,
            lettering = null,
        )
        assertEquals(Colors.opaque(220, 38, 38), redStrokePalette.stroke)
        assertNotEquals(0, redStrokePalette.shadow)

        val darkPlatePalette = RenderPalette.forBox(
            page = whitePage,
            box = RectI(10, 10, 110, 70),
            textSizePx = 22f,
            style = RenderStyle(
                autoContrast = true,
                textColor = Colors.opaque(255, 255, 255),
                plateColorArgb = Colors.opaque(15, 23, 42),
            ),
            originalTextColorArgb = 0,
            lettering = null,
        )
        assertTrue(Colors.luminance(darkPlatePalette.text) > 200f, "white or light ink expected over dark plate")
    }
}
