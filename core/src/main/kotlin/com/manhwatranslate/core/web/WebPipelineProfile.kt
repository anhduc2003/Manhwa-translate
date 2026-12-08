package com.manhwatranslate.core.web

import com.manhwatranslate.core.erase.EraseMode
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

    /**
     * Neural fill a page may spend at each speed, in milliseconds. 0 never opens the model.
     *
     * The graph runs one window at a time behind a lock, so on a phone a probe plus the fill a
     * winning probe asks for costs seconds and none of it overlaps the other blocks. The reader
     * keeps that money for the preset that promises the best picture; Balanced and Fast rebuild
     * the bubbles with the geometric fill, which the erase harness scores within a level of it.
     */
    internal fun modelBudgetMillis(speed: TranslationSpeedPreset): Long = when (speed) {
        TranslationSpeedPreset.QUALITY -> 600L
        else -> 0L
    }

    fun options(
        base: PipelineOptions,
        speed: TranslationSpeedPreset,
        pageHeight: Int,
    ): PipelineOptions {
        val tileHeight = tileHeightFor(pageHeight)
        // The reader's automatic fill is the geometric one below Quality. The patch search that
        // keeps a streaky page looking like itself is what a strip spends most of its cleaning
        // time on (the width of the search, not OCR or the translation API), and the erase
        // harness scores the geometric fill within about a level of it on the pages it measures.
        // Quality keeps the search, the neural windows and the model's own choice.
        val eraseMode = if (speed == TranslationSpeedPreset.QUALITY || base.eraseMode != EraseMode.AUTO) {
            base.eraseMode
        } else {
            EraseMode.DIFFUSION
        }
        val budgets = base.copy(
            eraseMode = eraseMode,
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
