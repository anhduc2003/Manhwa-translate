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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Which box a translation is set in, out of the three the page offers.
 *
 * The measured bubble interior is where the walls are; the plate is a rectangle an earlier stage
 * fitted around the paper; the region box is what the reader guessed. The page that exposed this
 * had all three pointing at different places — a caption plate stretched across the whole page,
 * a real bubble hugging the lettering, and a turned strip whose region box was only the corner of
 * it — so the choice between them is decided here, once, and these cases pin it down.
 */
class ContainerChoiceTest {

    private class NullCompositor : PageCompositor {
        override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
    }

    private val measurer = FakeMonospaceMeasurer()

    private fun pipeline(): TranslationPipeline = TranslationPipeline(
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
                ): List<String> = texts.map { "CÂU DỊCH NÀY DÀI HƠN BẢN GỐC KHÁ NHIỀU" }
            },
        ),
        measurer = measurer,
        compositor = NullCompositor(),
    )

    private val options = PipelineOptions(script = SourceScript.LATIN, boxExpansion = 1.15f)

    /** A page holding one walled rectangle — the bubble or panel the eraser left — on white paper. */
    private fun walledPage(width: Int, height: Int, wall: RectI, thickness: Int = 6): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(250, 250, 250))
        for (y in wall.top until wall.bottom) {
            for (x in wall.left until wall.right) {
                val edge = x < wall.left + thickness || x >= wall.right - thickness ||
                    y < wall.top + thickness || y >= wall.bottom - thickness
                if (edge) image.set(x, y, Colors.opaque(20, 20, 24))
            }
        }
        return image
    }

    /** A turned caption: the region box is the axis-aligned corner of the strip the letters run along. */
    private fun turnedRegion(box: RectI): TextRegion = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box, "NGƯƠI NGHĨ MÌNH CÓ THỂ CHẠY")),
        text = "NGƯƠI NGHĨ MÌNH CÓ THỂ CHẠY",
        rotationDegrees = -14f,
        uprightWidthPx = 285,
        uprightHeightPx = 62,
        originalTextSizePx = 30f,
    )

    @Test
    fun `a turned block is laid out in the strip its bubble measured, not in its corner of it`() {
        val strip = RectI(100, 90, 596, 408)
        val region = turnedRegion(RectI(196, 196, 499, 302))

        val layout = pipeline().layoutFor(region, region.text, options, walledPage(700, 500, strip))

        assertTrue(
            layout.container?.foundOutline == true,
            "the strip's walls were measured but did not reach the layout: ${layout.box}",
        )
        assertTrue(
            layout.box.width >= strip.width - 40,
            "a 303x106 corner of a 496x318 strip should lay out across the strip, got ${layout.box}",
        )
    }

    @Test
    fun `a caption on a wide panel is laid out in its own lettering, not across the panel`() {
        val panel = RectI(40, 40, 900, 620)
        val ink = RectI(360, 300, 540, 355)
        val region = TextRegion(
            id = 0,
            box = ink,
            lines = listOf(TextLine(ink, "3 NĂM SAU")),
            text = "3 NĂM SAU",
            originalTextSizePx = 28f,
        )

        val layout = pipeline().layoutFor(region, region.text, options, walledPage(940, 660, panel))

        assertTrue(
            layout.box.width <= ink.width * 1.2f,
            "a 180px caption is not a 860px panel: got ${layout.box}",
        )
    }

    @Test
    fun `a flat page with a border is not the block's bubble`() {
        // A white sheet with a dark border around it: the rays run to the page edge and the
        // interior becomes the page. Setting the translation in it laid the block out across the
        // whole page, wider than the region box the editor draws around it.
        val page = ArgbImage.filled(720, 1200, Colors.opaque(255, 255, 255))
        for (y in 0 until 1200) {
            for (x in 0 until 720) {
                if (x < 3 || y < 3 || x >= 717 || y >= 1197) page.set(x, y, Colors.opaque(0, 0, 0))
            }
        }
        val ink = RectI(67, 175, 653, 396)
        val region = TextRegion(
            id = 0,
            box = ink,
            lines = listOf(
                TextLine(RectI(67, 175, 653, 249), "x"),
                TextLine(RectI(67, 249, 653, 323), "x"),
                TextLine(RectI(67, 323, 653, 396), "x"),
            ),
            text = "x",
            originalTextSizePx = 70f,
        )
        val text = "Và tới nghĩ của chúng tôi cuộc sống hàng ngày sẽ trở về bình thường..."

        val layout = pipeline().layoutFor(region, text, PipelineOptions(script = SourceScript.LATIN), page)

        assertEquals(ink, layout.box, "the page is not the bubble: the block is set in its own box")
        val widest = layout.lines.maxOf { measurer.measureWidth(it, layout.textSizePx, layout.font) }
        assertTrue(widest <= layout.availableWidth + 0.5f, "widest line $widest does not fit ${layout.availableWidth}")
        val bottom = layout.baselineFor(layout.lines.lastIndex) + measurer.descent(layout.textSizePx, layout.font)
        assertTrue(bottom <= ink.bottom + 0.01f, "descenders reach $bottom, past the box bottom ${ink.bottom}")
    }

    @Test
    fun `a plate stretched across the page is not the caption's box`() {
        val ink = RectI(340, 340, 580, 430)
        val region = TextRegion(
            id = 0,
            box = ink,
            lines = listOf(TextLine(ink, "CÁNH CỔNG ĐÃ ĐÓNG")),
            text = "CÁNH CỔNG ĐÃ ĐÓNG",
            originalTextSizePx = 34f,
            plate = RectI(0, 300, 918, 470),
        )

        val layout = pipeline().layoutFor(region, region.text, options, cleaned = null)

        assertTrue(
            layout.box.width < 400,
            "a 918px plate around a 240px caption is the page, not the box: got ${layout.box}",
        )
    }

    @Test
    fun `a plate that hugs its caption still sets the block`() {
        val ink = RectI(340, 340, 580, 430)
        val plate = RectI(320, 318, 600, 452)
        val region = TextRegion(
            id = 0,
            box = ink,
            lines = listOf(TextLine(ink, "CÁNH CỔNG ĐÃ ĐÓNG")),
            text = "CÁNH CỔNG ĐÃ ĐÓNG",
            originalTextSizePx = 34f,
            plate = plate,
        )

        val layout = pipeline().layoutFor(region, region.text, options, cleaned = null)

        assertTrue(
            layout.box.width > ink.width,
            "a plate a little larger than the lettering is its box: got ${layout.box} for ink $ink",
        )
        assertTrue(layout.box.width <= plate.width, "the plate is the outer bound: ${layout.box} vs $plate")
    }

    @Test
    fun `a measured interior beats a plate stretched past the bubble`() {
        val bubble = RectI(300, 260, 700, 560)
        val ink = RectI(380, 330, 620, 420)
        val region = TextRegion(
            id = 0,
            box = ink,
            lines = listOf(TextLine(ink, "NGƯƠI NGHĨ MÌNH CHẠY THOÁT SAO")),
            text = "NGƯƠI NGHĨ MÌNH CHẠY THOÁT SAO",
            originalTextSizePx = 32f,
            plate = RectI(0, 240, 918, 470),
        )

        val layout = pipeline().layoutFor(region, region.text, options, walledPage(940, 660, bubble))

        assertEquals(true, layout.container?.foundOutline, "the bubble's interior should have been used")
        assertTrue(
            layout.box.width < 460,
            "the 400px bubble sets the block, not the 918px plate: got ${layout.box}",
        )
    }
}
