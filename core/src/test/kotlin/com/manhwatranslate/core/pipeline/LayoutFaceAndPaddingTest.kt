package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.layout.FontMode
import com.manhwatranslate.core.layout.ManhwaFonts
import com.manhwatranslate.core.model.RegionStyleOverride
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderStyle
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The face a sentence-cased line is drawn in and the margin a block keeps when the page showed no
 * bubble. Both decide whether a Vietnamese translation reads as handwriting in a balloon or as
 * capitals painted over the artwork.
 */
class LayoutFaceAndPaddingTest {

    private val box = RectI(200, 160, 500, 240)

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
        measurer = FakeMonospaceMeasurer(),
        compositor = object : PageCompositor {
            override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
        },
    )

    private fun region(text: String, override: RegionStyleOverride? = null) = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box, text)),
        text = text,
        script = SourceScript.LATIN,
        originalTextSizePx = 22f,
        styleOverride = override,
    )

    @Test
    fun `a sentence-cased line is drawn in the lowercase dialogue face`() {
        val layout = pipeline.layoutFor(
            region("HELLO"),
            "Xam-bô cứ tăng đơn hàng.",
            PipelineOptions(script = SourceScript.LATIN),
        )
        assertEquals(ManhwaFonts.DIALOGUE_LOWERCASE, layout.facePath)
        assertEquals(ManhwaFonts.DIALOGUE_LOWERCASE, layout.font.customFacePath)
    }

    @Test
    fun `a bold original stays bold in the lowercase face`() {
        // The pack's lowercase dialogue face ships in one weight, and the swap used to force the
        // style back to regular: the app measured a bold line and then drew it thin, which is the
        // font not following the artwork at all. The renderer emboldens the single-weight face.
        val bold = region("HELLO").copy(
            font = com.manhwatranslate.core.layout.FontSpec(
                weight = com.manhwatranslate.core.layout.FontWeightLevel.BOLD,
            ),
        )
        val layout = pipeline.layoutFor(
            bold,
            "Xam-bô cứ tăng đơn hàng.",
            PipelineOptions(script = SourceScript.LATIN),
        )
        assertEquals(ManhwaFonts.DIALOGUE_LOWERCASE, layout.facePath)
        assertEquals(
            com.manhwatranslate.core.layout.FontWeightLevel.BOLD,
            layout.font.weight,
            "a bold original was drawn at ${layout.font.weight}",
        )
    }

    @Test
    fun `a line the lettering really shouts keeps the bundled caps face`() {
        val layout = pipeline.layoutFor(
            region("HELLO"),
            "ĐỦ RỒI!",
            PipelineOptions(script = SourceScript.LATIN),
        )
        assertTrue(
            layout.facePath?.startsWith("fonts/manhwa_sans") == true,
            "an all-caps line should keep the page's face, was ${layout.facePath}",
        )
        assertEquals(null, layout.font.customFacePath)
    }

    @Test
    fun `a face the reader pinned is never replaced`() {
        val pinned = "fonts/library/AnimeAce-Bold.ttf"
        val layout = pipeline.layoutFor(
            region("HELLO", RegionStyleOverride(customAssetPath = pinned)),
            "Xam-bô cứ tăng đơn hàng.",
            PipelineOptions(script = SourceScript.LATIN),
        )
        assertEquals(pinned, layout.facePath)
    }

    @Test
    fun `a bundled face the settings pin is not swapped under it`() {
        val pinned = "fonts/manhwa_sans_bold.ttf"
        val layout = pipeline.layoutFor(
            region("HELLO"),
            "Xam-bô cứ tăng đơn hàng.",
            PipelineOptions(
                script = SourceScript.LATIN,
                render = RenderStyle(fontMode = FontMode.CUSTOM, facePath = pinned),
            ),
        )
        assertEquals(pinned, layout.facePath)
    }

    @Test
    fun `a plate that does not surround the box is not the container`() {
        // The band renderer hands layout a region whose box moved to the band's slice while the
        // plate was measured in another space. Trusting it drew the block at the plate's old
        // place, on the artwork and over nothing that had been erased.
        val elsewhere = com.manhwatranslate.core.geometry.RectI(200, 1160, 500, 1240)
        val layout = pipeline.layoutFor(
            region("HELLO").copy(plate = elsewhere),
            "Xam-bô cứ tăng đơn hàng.",
            PipelineOptions(script = SourceScript.LATIN),
        )
        assertTrue(layout.padding >= 3f, "the block was laid out in the stray plate")
        assertTrue(
            layout.box.bottom <= box.bottom,
            "the block was drawn below its own box: ${layout.box}",
        )
    }

    @Test
    fun `a plate is used when it surrounds the lettering`() {
        val plate = box.expanded(12)
        val layout = pipeline.layoutFor(
            region("HELLO").copy(plate = plate),
            "Xam-bô cứ tăng đơn hàng.",
            PipelineOptions(script = SourceScript.LATIN),
        )
        assertTrue(layout.box.width >= box.width, "the plate was ignored: ${layout.box}")
        assertTrue(plate.contains(layout.box), "the block left its plate: ${layout.box}")
    }

    @Test
    fun `moving a region moves the plate and the parts with it`() {
        val part = com.manhwatranslate.core.model.TextPart(box, "HE")
        val withBoxes = region("HELLO").copy(
            lines = listOf(TextLine(box, "HELLO").copy(parts = listOf(part))),
            plate = box.expanded(10),
            ruby = listOf(com.manhwatranslate.core.model.RubySpan(box, "よ")),
        )
        val moved = withBoxes.translated(0, -400)
        assertEquals(withBoxes.plate!!.top - 400, moved.plate!!.top)
        assertEquals(box.top - 400, moved.lines.single().parts.single().box.top)
        assertEquals(box.top - 400, moved.ruby.single().box.top)
    }

    @Test
    fun `a block with no measured bubble keeps a margin from its box`() {
        val layout = pipeline.layoutFor(
            region("HELLO"),
            "Xam-bô cứ tăng đơn hàng.",
            PipelineOptions(script = SourceScript.LATIN),
            cleaned = null,
        )
        assertTrue(layout.padding >= 3f, "padding was ${layout.padding}")
        assertTrue(
            layout.availableWidth <= box.width - 6,
            "the lines may run to the box edge: ${layout.availableWidth} of ${box.width}",
        )
        assertTrue(
            layout.container!!.maxWidth <= box.width - 6,
            "the widest row is the whole box: ${layout.container!!.maxWidth}",
        )
    }

    @Test
    fun `the drawn face survives a full page render`() = runBlocking {
        val page = ArgbImage.filled(700, 400, 0xFFFFFFFF.toInt())
        val face = pipeline.render(
            cleaned = page,
            regions = listOf(region("HELLO")),
            translations = listOf(
                com.manhwatranslate.core.model.RegionTranslation(
                    regionId = 0,
                    sourceText = "HELLO",
                    translatedText = "Xam-bô cứ tăng đơn hàng.",
                ),
            ),
            options = PipelineOptions(script = SourceScript.LATIN),
        )
        assertEquals(ManhwaFonts.DIALOGUE_LOWERCASE, face.faces[0])
    }
}
