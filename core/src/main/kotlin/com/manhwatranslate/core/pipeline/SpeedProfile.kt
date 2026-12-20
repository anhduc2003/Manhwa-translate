package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.model.TranslationSpeedPreset

/**
 * What each speed preset actually buys. The preset used to only reach the web reader, so picking
 * "Nhanh" while translating an image changed nothing; both flows now shape the page the same way.
 */
object SpeedProfile {

    /**
     * Tile shape the deep preset reads at: no more than a quarter taller than wide. A recogniser
     * works on an input of a fixed size, so a 1800-pixel-tall strip of an 800-pixel-wide page puts
     * a line of dialogue in a fifth of the picture and a shorter slice of the same page puts it in
     * an eighth: the same strokes, twice the glyph height once the input is scaled to fit. The
     * price is one more recogniser call per slice, which is why only this preset pays it.
     */
    const val QUALITY_TILE_ASPECT = 1.25f

    /** Pixels a tile may be scaled to on the deep preset: room for a slice read at the full upscale. */
    const val QUALITY_OCR_PIXEL_BUDGET = 3_200_000

    fun options(base: PipelineOptions, speed: TranslationSpeedPreset): PipelineOptions = when (speed) {
        // One straight pass: no slanted re-reads, no second detector. The tile keeps the height the
        // callers configured, which is what a page of many strips can afford.
        TranslationSpeedPreset.FAST -> base.copy(
            rotationAngles = emptyList(),
            detectMissedText = false,
            ocrPixelBudget = 1_800_000,
            ocrTileAspect = 0f,
        )
        TranslationSpeedPreset.BALANCED -> base
        // The user asked for coverage, so the detector stays on even if it was switched off, and
        // the reading is bought in the resolution and the fill time that actually recover it.
        TranslationSpeedPreset.QUALITY -> base.copy(
            detectMissedText = true,
            ocrPixelBudget = QUALITY_OCR_PIXEL_BUDGET,
            ocrTileAspect = QUALITY_TILE_ASPECT,
            erase = base.erase.copy(
                modelBudgetMillis = 1_200,
                patchBudgetMillis = 4_000,
                patchWorkSide = 560,
                patchMaxPixels = 420_000,
                diffusionPasses = 5,
            ),
        )
    }
}
