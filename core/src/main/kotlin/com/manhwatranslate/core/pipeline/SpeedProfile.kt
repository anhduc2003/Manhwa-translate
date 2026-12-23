package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.model.TranslationSpeedPreset

/**
 * What each speed preset actually buys. The preset used to only reach the web reader, so picking
 * "Nhanh" while translating an image changed nothing; both flows now shape the page the same way.
 */
object SpeedProfile {

    fun options(base: PipelineOptions, speed: TranslationSpeedPreset): PipelineOptions = when (speed) {
        // One straight pass: no slanted re-reads, no second detector.
        TranslationSpeedPreset.FAST -> base.copy(
            rotationAngles = emptyList(),
            detectMissedText = false,
            ocrPixelBudget = 1_800_000,
        )
        TranslationSpeedPreset.BALANCED -> base
        // The user asked for coverage, so the detector stays on even if it was switched off.
        TranslationSpeedPreset.QUALITY -> base.copy(detectMissedText = true)
    }
}
