package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors

/**
 * Read-only post-erase diagnostics. It measures leftover ink-like pixels and colour jumps
 * across the mask boundary; it never edits the image or rejects a region on its own.
 */
object ImageQualityInspector {
    data class Options(
        val maxResidualInkShare: Float = 0.08f,
        val maxBoundaryColorDistance: Float = 30f,
        val minPixels: Int = 8,
        val inkMatchDistance: Float = 42f,
        val minPaperSeparation: Float = 36f,
    )

    data class Report(
        val sampledPixels: Int,
        val residualInkShare: Float,
        val boundarySamples: Int,
        val meanBoundaryColorDistance: Float,
        val warnings: List<String>,
    ) {
        val hasWarnings: Boolean get() = warnings.isNotEmpty()
    }

    fun inspect(
        original: ArgbImage,
        processed: ArgbImage,
        mask: TextMask,
        options: Options = Options(),
    ): Report {
        require(original.width == processed.width && original.height == processed.height) {
            "Original and processed image dimensions must match"
        }
        val inks = (mask.inkColours + listOf(mask.inkArgb, mask.secondaryInkArgb))
            .filter { it != 0 }.distinct()
        var sampled = 0
        var residual = 0
        var boundaryCount = 0
        var boundaryDistance = 0f

        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val px = mask.left + x
                val py = mask.top + y
                if (px !in 0 until processed.width || py !in 0 until processed.height) continue
                val pixel = processed.get(px, py)
                val paper = mask.surface?.argbAt(x, y) ?: mask.backgroundArgb
                sampled++
                if (inks.isNotEmpty() && Colors.distance(pixel, paper) >= options.minPaperSeparation &&
                    inks.any { Colors.distance(pixel, it) <= options.inkMatchDistance }) {
                    residual++
                }

                // Compare each masked boundary pixel with adjacent unmasked pixels. Restricting
                // the comparison to the mask crop avoids sampling unrelated distant artwork.
                var neighbours = 0
                var localDistance = 0f
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    val ny = y + dy
                    if (nx !in 0 until mask.width || ny !in 0 until mask.height || mask.at(nx, ny)) continue
                    val qx = mask.left + nx
                    val qy = mask.top + ny
                    if (qx !in 0 until processed.width || qy !in 0 until processed.height) continue
                    localDistance += Colors.distance(pixel, processed.get(qx, qy))
                    neighbours++
                }
                if (neighbours > 0) {
                    boundaryDistance += localDistance / neighbours
                    boundaryCount++
                }
            }
        }

        val residualShare = if (sampled == 0) 0f else residual.toFloat() / sampled
        val meanBoundary = if (boundaryCount == 0) 0f else boundaryDistance / boundaryCount
        val warnings = ArrayList<String>(2)
        if (sampled >= options.minPixels && inks.isNotEmpty() && residualShare > options.maxResidualInkShare) {
            warnings += "possible residual original lettering"
        }
        if (boundaryCount >= options.minPixels && meanBoundary > options.maxBoundaryColorDistance) {
            warnings += "visible colour discontinuity near erase boundary"
        }
        return Report(sampled, residualShare, boundaryCount, meanBoundary, warnings)
    }
}
