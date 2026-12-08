package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontSpec
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderStyle
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.RegionTranslator
import com.manhwatranslate.core.translate.TranslationBatchResult
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.layout.TextMeasurer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContainerLetteringTest {

    private fun item(box: RectI, family: FontFamilyKind, size: Float) = RenderItem(
        layout = TextLayout(
            lines = listOf("mot dong"),
            textSizePx = size,
            lineHeightPx = size * 1.2f,
            blockHeightPx = size * 1.2f,
            box = box,
            padding = 0f,
            font = FontSpec(family = family),
            fits = true,
        ),
        style = RenderStyle(),
    )

    @Test
    fun `blocks of one bubble share one lettering design`() {
        val pipeline = TranslationPipeline(
            recognizer = object : TileRecognizer {
                override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
                    emptyList()
            },
            translationService = object : RegionTranslator {
                override suspend fun translateRegions(
                    regions: List<TextRegion>,
                    script: SourceScript,
                    target: TranslationLanguage,
                    minLetterCount: Int,
                    context: TranslationContext?,
                    onProgress: (Float) -> Unit,
                ) = TranslationBatchResult(emptyList())
            },
            measurer = object : TextMeasurer {
                override fun measureWidth(text: String, sizePx: Float, font: FontSpec): Float =
                    text.length * sizePx * 0.5f

                override fun lineHeight(sizePx: Float, font: FontSpec): Float = sizePx * 1.2f

                override fun capHeight(sizePx: Float, font: FontSpec): Float = sizePx * 0.7f

                override fun breakIndex(text: String, sizePx: Float, font: FontSpec, maxWidth: Float): Int {
                    val perChar = (sizePx * 0.5f).coerceAtLeast(1f)
                    return (maxWidth / perChar).toInt().coerceIn(1, text.length.coerceAtLeast(1))
                }
            },
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
        )
        val upper = item(RectI(100, 100, 300, 130), FontFamilyKind.SANS, 24f)
        val lower = item(RectI(110, 140, 320, 176), FontFamilyKind.SERIF, 30f)
        val far = item(RectI(100, 900, 300, 940), FontFamilyKind.MONOSPACE, 26f)

        val unified = pipeline.unifyContainerLetteringForTest(listOf(upper, lower, far))

        assertEquals(unified[0].layout.font.family, unified[1].layout.font.family)
        assertEquals(0, unified[1].originalTextColorArgb)
        assertEquals(30f, unified[1].layout.textSizePx, "the fitted size of each block is kept")
        assertEquals(FontFamilyKind.MONOSPACE, unified[2].layout.font.family)
    }
}
