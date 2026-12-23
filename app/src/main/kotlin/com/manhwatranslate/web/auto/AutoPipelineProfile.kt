package com.manhwatranslate.web.auto

import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.scan.ImageTiler

/**
 * Pipeline profile for the rewritten web reader. It keeps the webtoon path cheap for the default
 * speed presets and only pays for the extra OCR passes when the reader explicitly chose quality.
 */
object AutoPipelineProfile {

    fun options(
        base: PipelineOptions,
        speed: TranslationSpeedPreset,
        pageHeight: Int,
    ): PipelineOptions {
        val tileHeight = tileHeightFor(pageHeight)
        if (speed == TranslationSpeedPreset.QUALITY) {
            return base.copy(maxTileHeight = tileHeight)
        }
        return base.copy(
            rotationAngles = emptyList(),
            detectMissedText = false,
            maxBandHeight = 4800,
            maxTileHeight = tileHeight,
            tileOverlap = 80,
            ocrPixelBudget = 1_800_000,
        )
    }

    fun tileHeightFor(height: Int): Int =
        minOf(ImageTiler.DEFAULT_MAX_TILE_HEIGHT, maxOf(600, height / 2))
}
