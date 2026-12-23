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
    fun `the web reader shapes the page the same way`() {
        val fast = WebPipelineProfile.options(base, TranslationSpeedPreset.FAST, pageHeight = 6000)
        assertTrue(fast.rotationAngles.isEmpty())
        assertFalse(fast.detectMissedText)
    }
}
