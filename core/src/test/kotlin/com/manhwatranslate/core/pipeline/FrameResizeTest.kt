package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.edit.TextEditOperations
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.model.RegionStyleOverride
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A frame the reader drags is the space the text is set in.
 *
 * The block used to keep the bubble's width, so narrowing the frame neither re-wrapped the text nor
 * kept it inside the frame: the translation spilled over the box the reader had just drawn, and the
 * engine answered the narrower box by shrinking the text instead of adding a line.
 */
class FrameResizeTest {

    private val measurer = FakeMonospaceMeasurer()

    private val pipeline = TranslationPipeline(
        recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> = emptyList()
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
        measurer = measurer,
        compositor = object : PageCompositor {
            override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
        },
    )

    private val text = "Ngược lại để lo lắng của tôi, vấn đề về chồng sếp"

    private fun region(box: RectI, text: String = this.text) = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box, text)),
        text = text,
        script = SourceScript.LATIN,
        originalTextSizePx = 22f,
        styleOverride = RegionStyleOverride(frameIsContainer = true),
    )

    private fun layout(box: RectI) = pipeline.layoutFor(region(box), text, PipelineOptions(script = SourceScript.LATIN))

    @Test
    fun `a narrower frame re-wraps the text instead of shrinking it`() {
        val wide = layout(RectI(100, 100, 500, 260))
        val narrow = layout(RectI(100, 100, 300, 260))

        assertEquals(wide.textSizePx, narrow.textSizePx, 0.01f, "the frame keeps the block's size")
        assertTrue(
            narrow.lines.size > wide.lines.size,
            "a narrower frame takes more lines, was ${wide.lines.size} then ${narrow.lines.size}",
        )
    }

    @Test
    fun `a narrow frame keeps the size instead of trading it for fewer lines`() {
        // A long line in a narrow frame: the search would rather set two lines at half the size
        // than six at the size the block is set at, which is the squeeze the reader reported.
        val long = "Ngược lại để lo lắng của tôi, vấn đề về chồng sếp và những chuyện hằng ngày " +
            "của chúng tôi vẫn thế, chẳng có gì đổi thay cả"
        val box = RectI(100, 100, 260, 400)
        val layout = pipeline.layoutFor(region(box, long), long, PipelineOptions(script = SourceScript.LATIN))
        assertEquals(22f, layout.textSizePx, 0.01f, "the frame keeps the block's size")
        assertTrue(layout.lines.size >= 4, "the long line takes several lines, was ${layout.lines.size}")
    }

    @Test
    fun `every line stays inside the frame the reader drew`() {
        val box = RectI(100, 100, 300, 260)
        val layout = layout(box)
        val widest = layout.lines.maxOf { measurer.measureWidth(it, layout.textSizePx, layout.font) }
        assertTrue(
            widest <= layout.availableWidth + 0.5f,
            "widest line $widest does not fit ${layout.availableWidth}",
        )
    }

    @Test
    fun `a hand-drawn frame is not pulled back to fit`() {
        // The frame is the last word on the block's size: a block that still overflows it is drawn
        // as it is, because shrinking it is what squeezed the text the reader had just framed.
        val tiny = layout(RectI(100, 100, 140, 130))
        assertEquals(1f, tiny.scaleToFit(tiny.availableWidth), 0.001f)
    }

    @Test
    fun `a hand-drawn frame wins over the bubble the page shows`() {
        // The page's bubble is wider than the frame the reader dragged. Reading the bubble instead
        // is what kept the block at the old width and spilled it over the frame.
        val page = ArgbImage(720, 400, IntArray(720 * 400) { 0xFF202020.toInt() })
        for (y in 60 until 340) {
            for (x in 80 until 640) page.set(x, y, 0xFFFFFFFF.toInt())
        }
        val frame = RectI(200, 120, 320, 240)
        val options = PipelineOptions(script = SourceScript.LATIN)
        val manual = pipeline.layoutFor(region(frame), text, options, page)
        val bubble = pipeline.layoutFor(
            region(frame).copy(styleOverride = RegionStyleOverride()),
            text,
            options,
            page,
        )

        assertEquals(frame.width, manual.box.width, "the hand-drawn frame is the container")
        assertTrue(
            bubble.box.width > manual.box.width,
            "the page's bubble is wider than the frame, was ${bubble.box.width} against ${manual.box.width}",
        )
    }

    @Test
    fun `the line spacing does not change with the frame`() {
        // The source pitch is measured from the region's own line boxes, and a resize scales those
        // boxes, so reading it back made the spacing change every time the frame was dragged.
        val threeLines = TextRegion(
            id = 0,
            box = RectI(100, 100, 500, 300),
            lines = listOf(
                TextLine(RectI(100, 100, 500, 160), text),
                TextLine(RectI(100, 170, 500, 230), text),
                TextLine(RectI(100, 240, 500, 300), text),
            ),
            text = text,
            script = SourceScript.LATIN,
            originalTextSizePx = 22f,
        )
        val options = PipelineOptions(script = SourceScript.LATIN)
        val wideRegion = TextEditOperations.resizeRegion(threeLines, RectI(100, 100, 500, 300), 1000, 1000)
        val narrowRegion = TextEditOperations.resizeRegion(wideRegion, RectI(100, 100, 300, 300), 1000, 1000)
        val wide = pipeline.layoutFor(wideRegion, text, options)
        val narrow = pipeline.layoutFor(narrowRegion, text, options)
        assertEquals(wide.lineHeightPx, narrow.lineHeightPx, 0.01f)
    }

    @Test
    fun `a hand-drawn frame centres its lines`() {
        val layout = layout(RectI(100, 100, 300, 300))
        assertEquals(com.manhwatranslate.core.layout.TextAlignment.CENTER, layout.alignment)
    }

    @Test
    fun `a single block is planned the way the page plans it`() {
        // The editor redraws one block while the reader drags its frame, and that block has to be
        // the size and face the page's own pass gives it, or the text jumps when the page lands.
        val page = ArgbImage(720, 400, IntArray(720 * 400) { 0xFFF4F4F4.toInt() })
        val first = region(RectI(100, 60, 420, 200))
        val second = region(RectI(100, 240, 420, 360)).copy(id = 1, originalTextSizePx = 30f)
        val translations = listOf(first, second).map {
            com.manhwatranslate.core.model.RegionTranslation(
                regionId = it.id,
                sourceText = "x",
                translatedText = text,
            )
        }
        val options = PipelineOptions(script = SourceScript.LATIN)
        val rendered = pipeline.render(page, listOf(first, second), translations, options)
        val planned = pipeline.planItem(
            cleaned = page,
            region = first,
            translation = translations[0],
            options = options,
            pageLetteringPx = rendered.pageLetteringPx,
            pageStrokeRatio = rendered.pageStrokeRatio,
        )
        val fromPage = rendered.items.first { it.layout.box == first.box }
        assertEquals(fromPage.layout.textSizePx, planned!!.layout.textSizePx, 0.01f)
        assertEquals(fromPage.layout.lines, planned.layout.lines)
        assertEquals(fromPage.layout.facePath, planned.layout.facePath)
    }

    @Test
    fun `resizing a region marks its frame as the container`() {
        val plain = TextRegion(
            id = 0,
            box = RectI(100, 100, 400, 200),
            lines = listOf(TextLine(RectI(100, 100, 400, 200), text)),
            text = text,
            script = SourceScript.LATIN,
            originalTextSizePx = 22f,
        )
        val resized = TextEditOperations.resizeRegion(plain, RectI(100, 100, 260, 200), 1000, 1000)
        assertTrue(resized.styleOverride?.frameIsContainer == true)
    }
}
