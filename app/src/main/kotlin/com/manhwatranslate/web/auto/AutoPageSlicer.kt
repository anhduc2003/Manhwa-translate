package com.manhwatranslate.web.auto

import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.web.PageMemory
import com.manhwatranslate.core.web.PageSlicer

/** A native-width slice plan for a tall webtoon strip that would otherwise be downscaled. */
data class AutoSlicePlan(
    val slices: Int,
    val slicePixels: Int,
    val stitchMb: Int,
    val maxSliceHeight: Int,
)

/**
 * Plans native-width slices for the rewritten reader.
 *
 * A tall strip that does not fit the page budget is cut at quiet rows instead of being scaled
 * down, so the OCR and erase stages keep the source's own glyph size. The stitched page stays
 * inside the same memory reservation as the slices.
 */
object AutoPageSlicer {

    private const val MB = 1024L * 1024L
    private const val MAX_NATIVE_SLICE_PIXELS = 20_000_000L

    fun plan(
        sourceWidth: Int,
        sourceHeight: Int,
        downscaledWidth: Int,
        pageBudgetMb: Int,
        requiredWidth: Int,
        speed: TranslationSpeedPreset,
    ): AutoSlicePlan? {
        if (sourceWidth <= 0 || sourceHeight <= 0) return null
        if (speed == TranslationSpeedPreset.FAST) return null
        if (downscaledWidth >= sourceWidth) return null
        if (sourceWidth.toLong() * sourceHeight > MAX_NATIVE_SLICE_PIXELS) return null
        val stitchMb = ((sourceWidth.toLong() * sourceHeight * PageMemory.BYTES_PER_PIXEL + MB - 1) / MB)
            .toInt()
        val sliceBudgetMb = pageBudgetMb - stitchMb
        if (sliceBudgetMb <= 0) return null
        val slicePixels = (sliceBudgetMb.toLong() * MB /
            (PageMemory.BYTES_PER_PIXEL * PageMemory.READING_COPIES))
            .toInt()
            .coerceAtMost(8_500_000)
        if (slicePixels <= 0) return null
        val slices = PageSlicer.sliceCount(
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            maxSlicePixels = slicePixels,
            downscaledWidth = downscaledWidth,
            requiredWidth = requiredWidth,
            maxSlices = if (speed == TranslationSpeedPreset.QUALITY) 8 else 6,
        ) ?: return null
        val maxSliceHeight = slicePixels / sourceWidth
        if (maxSliceHeight < PageSlicer.MIN_SLICE_HEIGHT) return null
        return AutoSlicePlan(
            slices = slices,
            slicePixels = slicePixels,
            stitchMb = stitchMb,
            maxSliceHeight = maxSliceHeight,
        )
    }

    fun cutRows(
        preview: com.manhwatranslate.core.image.ArgbImage,
        sourceHeight: Int,
        plan: AutoSlicePlan,
    ): List<Int> = PageSlicer.cutRows(
        preview = preview,
        sourceHeight = sourceHeight,
        count = plan.slices,
        maxSliceHeight = plan.maxSliceHeight,
    )

    fun bounds(cuts: List<Int>, sourceHeight: Int): List<IntRange> {
        val edges = ArrayList<Int>(cuts.size + 2)
        edges += 0
        edges += cuts
        edges += sourceHeight
        return edges.zipWithNext().map { (top, bottom) -> top until bottom }
    }
}
