package com.manhwatranslate.core.web

import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.scan.ImageTiler

/**
 * The pipeline profile the web reader runs.
 *
 * A chapter queues dozens of strips, so the web profile trades the extra reads that help a single
 * page for throughput: the two tilted OCR passes and the full-page ONNX lettering detector are
 * only worth their cost when the user picked [TranslationSpeedPreset.QUALITY]. The detector alone
 * opens three graphs and sweeps every page before OCR even starts, which is most of the delay
 * between a page finishing its download and its translation appearing.
 *
 * The erase stage is the other half of that trade, and the larger one: rebuilding the paper under
 * every bubble is what a page spends most of its cleaning time on. The patch search that keeps a
 * streaky page looking like itself is bounded per page by time, so the faster presets shorten it
 * (and skip the neural windows entirely at [TranslationSpeedPreset.FAST]) while the geometric fill
 * answers the rest. QUALITY keeps every millisecond the single-page pipeline spends.
 */
object WebPipelineProfile {

    /** Patch search a page may spend at each speed, in milliseconds. */
    internal fun patchBudgetMillis(speed: TranslationSpeedPreset): Long = when (speed) {
        TranslationSpeedPreset.QUALITY -> 2_000L
        TranslationSpeedPreset.FAST -> 400L
        else -> 1_200L
    }

    /** Neural fill a page may spend at each speed, in milliseconds. 0 never opens the model. */
    internal fun modelBudgetMillis(speed: TranslationSpeedPreset): Long = when (speed) {
        TranslationSpeedPreset.QUALITY -> 600L
        TranslationSpeedPreset.FAST -> 0L
        else -> 250L
    }

    fun options(
        base: PipelineOptions,
        speed: TranslationSpeedPreset,
        pageHeight: Int,
    ): PipelineOptions {
        val tileHeight = tileHeightFor(pageHeight)
        val budgets = base.copy(
            erasePatchBudgetMillis = patchBudgetMillis(speed),
            eraseModelBudgetMillis = modelBudgetMillis(speed),
        )
        if (speed == TranslationSpeedPreset.QUALITY) {
            return budgets.copy(maxTileHeight = tileHeight)
        }
        return budgets.copy(
            rotationAngles = emptyList(),
            detectMissedText = false,
            // A strip with no lettering would be read twice at half-tile size, and webtoon chapters
            // are full of panels that hold none. The single-page flow still pays for that second
            // sweep; a chapter of dozens of strips does not.
            retryEmptyTiles = false,
            maxBandHeight = 4800,
            maxTileHeight = tileHeight,
            tileOverlap = 80,
            ocrPixelBudget = 1_800_000,
        )
    }

    /** Tiles no taller than the OCR engines handle well, and never below one readable strip. */
    fun tileHeightFor(height: Int): Int =
        minOf(ImageTiler.DEFAULT_MAX_TILE_HEIGHT, maxOf(600, height / 2))
}
