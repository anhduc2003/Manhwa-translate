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
 */
object WebPipelineProfile {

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

    /** Tiles no taller than the OCR engines handle well, and never below one readable strip. */
    fun tileHeightFor(height: Int): Int =
        minOf(ImageTiler.DEFAULT_MAX_TILE_HEIGHT, maxOf(600, height / 2))
}
