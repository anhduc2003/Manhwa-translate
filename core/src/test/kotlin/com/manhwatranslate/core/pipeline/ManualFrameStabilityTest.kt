package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.edit.TextEditOperations
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.layout.TextAlignment
import com.manhwatranslate.core.layout.TextLayoutEngine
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.ceil

/**
 * A hand-drawn OCR frame in the canvas has to behave like a text box: a fixed text size while it is
 * dragged, lines that always wrap inside its width, a stable frame that does not jump when its
 * height changes, and a frame that grows to hold every line and descender.
 */
class ManualFrameStabilityTest {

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

    private val options = PipelineOptions(script = SourceScript.LATIN)
    private val text = "Ngược lại để lo lắng của tôi, vấn đề về chồng sếp và những chuyện hằng ngày " +
        "của chúng tôi vẫn thế, chẳng có gì đổi thay cả"

    private fun region(
        box: RectI,
        text: String = this.text,
        sizePx: Float = 22f,
        override: RegionStyleOverride = RegionStyleOverride(frameIsContainer = true),
    ) = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box, text)),
        text = text,
        script = SourceScript.LATIN,
        originalTextSizePx = sizePx,
        styleOverride = override,
    )

    private fun widthOf(layoutLine: String, layout: com.manhwatranslate.core.layout.TextLayout): Float =
        measurer.measureWidth(layoutLine, layout.textSizePx, layout.font)

    @Test
    fun `narrowing a frame past the line budget wraps instead of shrinking the text`() {
        val long = (1..80).joinToString(" ") { "chữ" }
        val narrow = RectI(100, 100, 190, 160)
        val wide = RectI(100, 100, 360, 160)

        val narrowLayout = pipeline.layoutFor(region(narrow, long), long, options)
        val wideLayout = pipeline.layoutFor(region(wide, long), long, options)

        assertEquals(22f, narrowLayout.textSizePx, 0.01f, "narrow frame changed the font size")
        assertEquals(22f, wideLayout.textSizePx, 0.01f, "wide frame changed the font size")
        assertTrue(narrowLayout.lines.size > 20, "the test needs more than the old line budget, was ${narrowLayout.lines.size}")
        assertTrue(narrowLayout.lines.size > wideLayout.lines.size)
        narrowLayout.lines.forEach { line ->
            assertTrue(
                widthOf(line, narrowLayout) <= narrowLayout.availableWidth + 0.5f,
                "line '$line' spills out of the frame",
            )
        }
        assertFalse(narrowLayout.fits, "the block is taller than the narrow frame it was dragged into")
        assertTrue(narrowLayout.requiredHeightPx > narrow.height)
    }

    @Test
    fun `a fractional frame size still fits and keeps its size`() {
        val box = RectI(100, 100, 460, 500)
        val layout = pipeline.layoutFor(region(box, sizePx = 22.5f), text, options)

        assertEquals(22.5f, layout.textSizePx, 0.001f)
        assertTrue(layout.fits, "a roomy frame should report the block fits")
        layout.lines.forEach { line ->
            assertTrue(widthOf(line, layout) <= layout.availableWidth + 0.5f)
        }
    }

    @Test
    fun `changing frame height keeps the size, wrapping and padding`() {
        val short = pipeline.layoutFor(region(RectI(100, 100, 360, 240)), text, options)
        val tall = pipeline.layoutFor(region(RectI(100, 100, 360, 560)), text, options)

        assertEquals(short.textSizePx, tall.textSizePx, 0.001f)
        assertEquals(short.lines, tall.lines)
        assertEquals(short.padding, tall.padding, 0.001f)
        assertEquals(tall.box.centerY.toFloat(), tall.anchorY!!, 0.01f, "a tall frame should recentre its block")
    }

    @Test
    fun `a syllable wider than the frame is broken inside it at the same size`() {
        val word = "Nghiêngnghiêngnghiêng"
        val layout = pipeline.layoutFor(region(RectI(100, 100, 170, 420), word), word, options)

        assertEquals(22f, layout.textSizePx, 0.01f)
        assertTrue(layout.lines.size > 1, "the oversized word was not broken")
        layout.lines.forEach { line ->
            assertTrue(
                widthOf(line, layout) <= layout.availableWidth + 0.5f,
                "broken line '$line' spills out of the frame",
            )
        }
    }

    @Test
    fun `a frame whose source size was never measured still keeps one size`() {
        val unmeasured = region(RectI(100, 100, 320, 180), sizePx = 0f)
        val short = pipeline.layoutFor(unmeasured, text, options)
        val tall = pipeline.layoutFor(unmeasured.copy(box = RectI(100, 100, 320, 500)), text, options)

        assertEquals(short.textSizePx, tall.textSizePx, 0.001f, "font size followed the box height")

        val resized = TextEditOperations.resizeRegion(unmeasured, RectI(100, 100, 320, 260), 1000, 2000)
        assertTrue(resized.originalTextSizePx > 0f, "the resize did not record a stable size")
        val again = TextEditOperations.resizeRegion(resized, RectI(100, 100, 320, 420), 1000, 2000)
        assertEquals(resized.originalTextSizePx, again.originalTextSizePx, 0.001f)
    }

    @Test
    fun `manual line breaks on an overlong line wrap inside the frame`() {
        val oneLongLine = "Một câu rất dài được giữ xuống dòng thủ công nhưng rộng hơn khung"
        val manual = region(
            RectI(100, 100, 220, 420),
            text = oneLongLine,
            override = RegionStyleOverride(frameIsContainer = true, autoWrap = false),
        )
        val layout = pipeline.layoutFor(manual, oneLongLine, options)

        assertEquals(22f, layout.textSizePx, 0.01f)
        assertTrue(layout.lines.size > 1, "the long manual line was not wrapped")
        layout.lines.forEach { line ->
            assertTrue(
                widthOf(line, layout) <= layout.availableWidth + 0.5f,
                "manual line '$line' spills out of the frame",
            )
        }
        assertEquals(TextAlignment.CENTER, layout.alignment)
    }

    @Test
    fun `forcing the region box keeps text inside the OCR frame even when the page shows a wider bubble`() {
        val page = ArgbImage(720, 400, IntArray(720 * 400) { 0xFF202020.toInt() })
        for (y in 60 until 340) {
            for (x in 80 until 640) page.set(x, y, 0xFFFFFFFF.toInt())
        }
        val frame = RectI(200, 120, 320, 240)
        val plain = region(frame, override = RegionStyleOverride())
        val forced = pipeline.layoutFor(plain, text, options.copy(forceRegionBoxContainer = true), page)

        assertEquals(frame, forced.box, "the OCR frame is the container")
        forced.lines.forEach { line ->
            assertTrue(
                widthOf(line, forced) <= forced.availableWidth + 0.5f,
                "line '$line' spills out of the OCR frame",
            )
        }
        val bottom = forced.baselineFor(forced.lines.lastIndex) + measurer.descent(forced.textSizePx, forced.font)
        assertTrue(bottom <= frame.bottom + 0.01f, "descenders reach $bottom, past the frame ${frame.bottom}")
    }

    @Test
    fun `frame growth holds the block and stays on the page`() {
        val layout = pipeline.layoutFor(region(RectI(100, 100, 300, 140)), text, options)
        val needed = ceil(layout.requiredHeightPx).toInt()

        val down = TextEditOperations.fitFrameToLayout(
            region = region(RectI(100, 100, 300, 140)),
            layout = layout,
            pageHeight = 2000,
        )
        assertTrue(down.box.height >= needed, "grown frame ${down.box} is shorter than $needed")
        assertEquals(100, down.box.top)
        assertEquals(300, down.box.right)

        val nearBottom = TextEditOperations.fitFrameToLayout(
            region = region(RectI(100, 900, 300, 940)),
            layout = layout,
            pageHeight = 1000,
        )
        assertTrue(nearBottom.box.height >= needed, "near-bottom frame ${nearBottom.box} is shorter than $needed")
        assertTrue(nearBottom.box.bottom <= 1000, "frame left the page: ${nearBottom.box}")
        assertTrue(nearBottom.box.top < 900, "frame should have grown upward at the page bottom")

        val rotated = TextEditOperations.fitFrameToLayout(
            region = region(RectI(100, 100, 300, 140)).copy(
                rotationDegrees = -12f,
                uprightWidthPx = 200,
                uprightHeightPx = 40,
            ),
            layout = layout,
            pageHeight = 2000,
            growUp = true,
        )
        assertEquals(rotated.box.width, rotated.uprightWidthPx)
        assertEquals(rotated.box.height, rotated.uprightHeightPx)
    }

    @Test
    fun `reboxing a fitted frame matches laying it out again`() {
        val raw = region(RectI(100, 100, 300, 140))
        val rawLayout = pipeline.layoutFor(raw, text, options)
        val fitted = TextEditOperations.fitFrameToLayout(raw, rawLayout, pageHeight = 2000)
        assertTrue(fitted != raw, "the test needs a frame that grew")
        val reboxed = rawLayout.reboxed(fitted.uprightBox())
        val direct = pipeline.layoutFor(fitted, text, options)
        assertEquals(direct.lines, reboxed.lines)
        assertEquals(direct.textSizePx, reboxed.textSizePx, 0.001f)
        assertEquals(direct.box, reboxed.box)
        assertEquals(direct.anchorY!!, reboxed.anchorY!!, 0.01f)
        assertEquals(direct.fits, reboxed.fits)
        for (index in direct.lines.indices) {
            val width = measurer.measureWidth(direct.lines[index], direct.textSizePx, direct.font)
            assertEquals(direct.leftFor(width, index), reboxed.leftFor(width, index), 0.01f)
            assertEquals(direct.baselineFor(index), reboxed.baselineFor(index), 0.01f)
        }

        val cramped = TextEditOperations.fitFrameToLayout(raw, rawLayout, pageHeight = 150)
        val crampedReboxed = rawLayout.reboxed(cramped.uprightBox())
        val crampedDirect = pipeline.layoutFor(cramped, text, options)
        assertEquals(crampedDirect.fits, crampedReboxed.fits)
        assertEquals(crampedDirect.anchorY!!, crampedReboxed.anchorY!!, 0.01f)
        assertEquals(crampedDirect.baselineFor(0), crampedReboxed.baselineFor(0), 0.01f)
    }

    @Test
    fun `a layout planned from the page is the one frame growth measures`() {
        val page = ArgbImage.filled(720, 500, 0xFFF4F4F4.toInt())
        val manual = region(RectI(100, 100, 320, 200))
        val translated = com.manhwatranslate.core.model.RegionTranslation(
            regionId = manual.id,
            sourceText = "x",
            translatedText = text,
        )
        val planned = pipeline.planItem(
            cleaned = page,
            region = manual,
            translation = translated,
            options = options,
            pageLetteringPx = 22f,
            pageStrokeRatio = 0.16f,
        )!!
        val direct = pipeline.layoutFor(manual, text, options, page, 22f, 0.16f)
        assertEquals(planned.layout.lines, direct.lines)
        assertEquals(planned.layout.textSizePx, direct.textSizePx, 0.001f)
        assertEquals(planned.layout.requiredHeightPx, direct.requiredHeightPx, 0.001f)
        assertTrue(TextLayoutEngine(measurer).layout(text, RectI(0, 0, 200, 100)).lines.isNotEmpty())
    }
}
