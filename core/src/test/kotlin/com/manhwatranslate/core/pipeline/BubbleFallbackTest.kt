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
 * Where a translation is allowed to be set.
 *
 * A bubble the page still shows lends its interior to the translation, which is the whole point of
 * the analyzer. A bubble it does not show — the eraser took a stretch of the outline, the artwork
 * covers a side — has no interior to lend, and the grown frame a reader may have asked for is then
 * the wrong thing to fall back on: on a bubble that hugs its lettering, 115% of that lettering is
 * already over the outline.
 */
class BubbleFallbackTest {

    private val width = 420
    private val height = 320

    private fun page(outline: Boolean): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(250, 250, 250))
        val bubble = RectI(70, 70, 350, 250)
        for (y in bubble.top until bubble.bottom) {
            for (x in bubble.left until bubble.right) {
                val edge = x < bubble.left + 6 || x >= bubble.right - 6 ||
                    y < bubble.top + 6 || y >= bubble.bottom - 6
                if (edge) image.set(x, y, Colors.opaque(20, 20, 24))
            }
        }
        if (!outline) {
            // The eraser took the left, top and bottom of the outline with it: one wall is left.
            for (y in bubble.top until bubble.bottom) {
                for (x in bubble.left until bubble.left + 6) image.set(x, y, Colors.opaque(250, 250, 250))
            }
            for (x in bubble.left until bubble.right) {
                for (y in bubble.top until bubble.top + 6) image.set(x, y, Colors.opaque(250, 250, 250))
                for (y in bubble.bottom - 6 until bubble.bottom) image.set(x, y, Colors.opaque(250, 250, 250))
            }
        }
        return image
    }

    private fun region(): TextRegion = TextRegion(
        id = 0,
        box = RectI(120, 130, 300, 200),
        lines = listOf(TextLine(RectI(120, 130, 300, 160), "A"), TextLine(RectI(140, 170, 280, 200), "B")),
        text = "A B",
        originalTextSizePx = 26f,
    )

    private class NullCompositor : PageCompositor {
        override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
    }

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
                ): List<String> = texts
            },
        ),
        measurer = FakeMonospaceMeasurer(),
        compositor = NullCompositor(),
    )

    private val text = "KHÔNG, HÃY BẬT BUỘC NGAY BÂY GIỜ ĐI THÔI"

    @Test
    fun `a bubble the page does not show keeps the text in the source's own box`() {
        val region = region()
        val layout = pipeline().layoutFor(
            region,
            text,
            PipelineOptions(script = SourceScript.LATIN, boxExpansion = 1.15f),
            page(outline = false),
        )

        assertEquals(
            region.box,
            layout.box,
            "with no walls to read, the only area known to be inside the bubble is the lettering's",
        )
    }

    @Test
    fun `a bubble the page shows lends the translation its interior`() {
        val region = region()
        val layout = pipeline().layoutFor(
            region,
            text,
            PipelineOptions(script = SourceScript.LATIN, boxExpansion = 1.15f),
            page(outline = true),
        )

        assertTrue(
            layout.box.width > region.box.width + 20,
            "the whole bubble is usable, not just the lettering box: ${layout.box}",
        )
    }

    @Test
    fun `a line straddling a flat bubble wall is laid out inside the bubble`() {
        val image = ArgbImage.filled(width, height, Colors.opaque(0, 0, 0))
        val cx = 210f
        val cy = 160f
        val rx = 150f
        val ry = 90f
        for (y in 0 until height) {
            for (x in 0 until width) {
                val u = (x - cx) / rx
                val v = (y - cy) / ry
                if (u * u + v * v <= 1f) image.set(x, y, Colors.opaque(255, 255, 255))
            }
        }
        val region = TextRegion(
            id = 0,
            box = RectI(120, 220, 320, 260),
            lines = listOf(TextLine(RectI(120, 220, 320, 260), "WHY ARE THEY LAUGHING")),
            text = "WHY ARE THEY LAUGHING",
            originalTextSizePx = 28f,
        )
        val layout = pipeline().layoutFor(
            region,
            "Sao họ lại cười...?",
            PipelineOptions(script = SourceScript.LATIN, boxExpansion = 1.15f),
            image,
        )
        assertTrue(
            layout.box.bottom <= 250,
            "the translation must stay inside the bubble wall, got ${layout.box}",
        )
        assertTrue(
            layout.box.width > region.box.width,
            "the bubble's own width is usable, got ${layout.box}",
        )
    }
}
