package com.manhwatranslate.core.web

import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.scan.ImageTiler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebPipelineProfileTest {

    private val base = PipelineOptions(
        rotationAngles = listOf(-20f, 20f),
        detectMissedText = true,
        maxBandHeight = 6000,
        maxTileHeight = ImageTiler.DEFAULT_MAX_TILE_HEIGHT,
        tileOverlap = ImageTiler.DEFAULT_OVERLAP,
    )

    @Test
    fun `fast and balanced web profiles skip the detector and tilted OCR passes`() {
        listOf(TranslationSpeedPreset.FAST, TranslationSpeedPreset.BALANCED).forEach { speed ->
            val options = WebPipelineProfile.options(base, speed, pageHeight = 12000)
            assertTrue(options.rotationAngles.isEmpty(), "tilted passes still run at $speed")
            assertFalse(options.detectMissedText, "the full-page detector still runs at $speed")
            assertEquals(4800, options.maxBandHeight)
            assertEquals(80, options.tileOverlap)
            assertEquals(1_800_000, options.ocrPixelBudget)
        }
    }

    @Test
    fun `a web page's fill budget shrinks with the speed preset`() {
        val fast = WebPipelineProfile.options(base, TranslationSpeedPreset.FAST, pageHeight = 12000)
        val balanced = WebPipelineProfile.options(base, TranslationSpeedPreset.BALANCED, pageHeight = 12000)
        val quality = WebPipelineProfile.options(base, TranslationSpeedPreset.QUALITY, pageHeight = 12000)
        assertTrue(
            fast.erasePatchBudgetMillis < balanced.erasePatchBudgetMillis &&
                balanced.erasePatchBudgetMillis < quality.erasePatchBudgetMillis,
            "patch budgets must fall with speed: ${fast.erasePatchBudgetMillis} " +
                "${balanced.erasePatchBudgetMillis} ${quality.erasePatchBudgetMillis}",
        )
        assertEquals(0L, fast.eraseModelBudgetMillis, "the fastest preset must not run neural windows")
        assertTrue(quality.eraseModelBudgetMillis > fast.eraseModelBudgetMillis)
        assertEquals(PipelineOptions().erasePatchBudgetMillis, quality.erasePatchBudgetMillis)
        assertEquals(PipelineOptions().eraseModelBudgetMillis, quality.eraseModelBudgetMillis)
    }

    @Test
    fun `the faster presets take the geometric fill for an automatic erase mode`() {
        listOf(TranslationSpeedPreset.FAST, TranslationSpeedPreset.BALANCED).forEach { speed ->
            val options = WebPipelineProfile.options(base, speed, pageHeight = 4000)
            assertEquals(
                com.manhwatranslate.core.erase.EraseMode.DIFFUSION,
                options.eraseMode,
                "an automatic erase mode should take the cheaper fill at $speed",
            )
        }
        assertEquals(
            com.manhwatranslate.core.erase.EraseMode.AUTO,
            WebPipelineProfile.options(base, TranslationSpeedPreset.QUALITY, pageHeight = 4000).eraseMode,
            "quality keeps the app's own choice of fill",
        )
        val pinned = base.copy(eraseMode = com.manhwatranslate.core.erase.EraseMode.MODEL)
        assertEquals(
            com.manhwatranslate.core.erase.EraseMode.MODEL,
            WebPipelineProfile.options(pinned, TranslationSpeedPreset.FAST, pageHeight = 4000).eraseMode,
            "a fill the reader picked themselves is never replaced",
        )
    }

    @Test
    fun `a strip with no lettering is not read twice unless quality was asked for`() {
        listOf(TranslationSpeedPreset.FAST, TranslationSpeedPreset.BALANCED).forEach { speed ->
            val options = WebPipelineProfile.options(base, speed, pageHeight = 4000)
            assertFalse(options.retryEmptyTiles, "the empty-page re-read still runs at $speed")
        }
        assertTrue(
            WebPipelineProfile.options(base, TranslationSpeedPreset.QUALITY, pageHeight = 4000)
                .retryEmptyTiles,
            "quality keeps the second sweep that finds small lettering",
        )
    }

    @Test
    fun `quality keeps the detector, the tilted passes and the page's own banding`() {
        val options = WebPipelineProfile.options(base, TranslationSpeedPreset.QUALITY, pageHeight = 12000)
        assertEquals(listOf(-20f, 20f), options.rotationAngles)
        assertTrue(options.detectMissedText)
        assertEquals(6000, options.maxBandHeight)
        assertEquals(ImageTiler.DEFAULT_OVERLAP, options.tileOverlap)
        assertEquals(2_200_000, options.ocrPixelBudget)
    }

    @Test
    fun `tiles never exceed what the OCR engines handle and never go below a readable strip`() {
        assertEquals(1800, WebPipelineProfile.tileHeightFor(20000))
        assertEquals(1800, WebPipelineProfile.tileHeightFor(6000))
        assertEquals(600, WebPipelineProfile.tileHeightFor(100))
    }
}
