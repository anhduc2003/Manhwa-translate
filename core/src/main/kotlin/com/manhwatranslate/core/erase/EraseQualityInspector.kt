package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextRegion

/**
 * Deterministic diagnostics for a generated erase mask. This inspector never changes a mask and
 * never decides whether a region is safe to erase; it reports measurable warning signs so the
 * pipeline can surface suspicious regions without silently discarding valid lettering.
 */
object EraseQualityInspector {
    data class Options(
        /** Warn when more than this share of marked pixels lies outside the OCR region box. */
        val maxOutsideRegionShare: Float = 0.35f,
        /** Warn when this share of marked pixels touches the crop boundary. */
        val maxCropEdgeShare: Float = 0.18f,
        /** A mask this dense is more likely to include a panel/background than glyph strokes. */
        val maxCoverage: Float = 0.62f,
        /** Ignore tiny masks when evaluating edge contact; a few pixels are naturally edge-heavy. */
        val minMarkedPixelsForEdgeCheck: Int = 12,
    )

    data class Report(
        val markedPixels: Int,
        val coverage: Float,
        val outsideRegionShare: Float,
        val cropEdgeShare: Float,
        val pagePixelsInMask: Int,
        val warnings: List<String>,
    ) {
        val hasWarnings: Boolean get() = warnings.isNotEmpty()
    }

    fun inspect(
        mask: TextMask,
        region: TextRegion,
        options: Options = Options(),
    ): Report {
        val marked = mask.markedCount()
        val total = mask.width * mask.height
        if (marked == 0 || total == 0) {
            return Report(marked, 0f, 0f, 0f, mask.pagePixelsInMask, listOf("empty mask"))
        }

        var outside = 0
        var edge = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val pageX = mask.left + x
                val pageY = mask.top + y
                if (!region.box.contains(pageX, pageY)) outside++
                if (x == 0 || y == 0 || x == mask.width - 1 || y == mask.height - 1) edge++
            }
        }

        val coverage = marked.toFloat() / total
        val outsideShare = outside.toFloat() / marked
        val edgeShare = edge.toFloat() / marked
        val warnings = ArrayList<String>(4)
        if (coverage > options.maxCoverage) warnings += "mask coverage is unusually dense"
        if (marked >= options.minMarkedPixelsForEdgeCheck && edgeShare > options.maxCropEdgeShare) {
            warnings += "mask touches crop boundary"
        }
        if (outsideShare > options.maxOutsideRegionShare) warnings += "many mask pixels lie outside detected text box"
        if (mask.pagePixelsInMask > 0) warnings += "mask includes page-paper pixels"

        return Report(
            markedPixels = marked,
            coverage = coverage,
            outsideRegionShare = outsideShare,
            cropEdgeShare = edgeShare,
            pagePixelsInMask = mask.pagePixelsInMask,
            warnings = warnings,
        )
    }
}
