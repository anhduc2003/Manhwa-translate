package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.web.WebPipelineProfile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpeedProfileTest {

    private val base = PipelineOptions(
        rotationAngles = listOf(-20f, 20f),
        detectMissedText = true,
    )

    @Test
    fun `nhanh keeps one straight pass so a page is read once`() {
        val options = SpeedProfile.options(base, TranslationSpeedPreset.FAST)
        assertTrue(options.rotationAngles.isEmpty())
        assertFalse(options.detectMissedText)
        assertEquals(1_800_000, options.ocrPixelBudget)
    }

    @Test
    fun `can bang leaves the page as configured`() {
        assertEquals(base, SpeedProfile.options(base, TranslationSpeedPreset.BALANCED))
    }

    @Test
    fun `chuan sau keeps the missed-text detector on even when it was off`() {
        val options = SpeedProfile.options(base.copy(detectMissedText = false), TranslationSpeedPreset.QUALITY)
        assertTrue(options.detectMissedText)
        assertEquals(listOf(-20f, 20f), options.rotationAngles)
    }

    @Test
    fun `chuan sau reads the page in shorter slices so the letters are larger`() {
        val options = SpeedProfile.options(base, TranslationSpeedPreset.QUALITY)
        assertEquals(SpeedProfile.QUALITY_TILE_ASPECT, options.ocrTileAspect)
        assertEquals(SpeedProfile.QUALITY_OCR_PIXEL_BUDGET, options.ocrPixelBudget)
        assertTrue(options.ocrPixelBudget > base.ocrPixelBudget)
    }

    @Test
    fun `chuan sau buys the fill its detail and its time`() {
        val options = SpeedProfile.options(base, TranslationSpeedPreset.QUALITY)
        assertTrue(options.erase.patchWorkSide > base.erase.patchWorkSide)
        assertTrue(options.erase.patchMaxPixels > base.erase.patchMaxPixels)
        assertTrue(options.erase.patchBudgetMillis > base.erase.patchBudgetMillis)
        assertTrue(options.erase.diffusionPasses > base.erase.diffusionPasses)
    }

    @Test
    fun `nhanh keeps every tile as it is and can bang leaves the fill alone`() {
        assertEquals(0f, SpeedProfile.options(base, TranslationSpeedPreset.FAST).ocrTileAspect)
        val balanced = SpeedProfile.options(base, TranslationSpeedPreset.BALANCED)
        assertEquals(0f, balanced.ocrTileAspect)
        assertEquals(base.erase, balanced.erase)
    }

    @Test
    fun `the web reader shapes the page the same way`() {
        val fast = WebPipelineProfile.options(base, TranslationSpeedPreset.FAST, pageHeight = 6000)
        assertTrue(fast.rotationAngles.isEmpty())
        assertFalse(fast.detectMissedText)
    }
}
