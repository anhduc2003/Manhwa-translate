package com.manhwatranslate.core.image

import kotlin.math.floor
import kotlin.math.sqrt

/**
 * How to decode a page: [width] x [height] is the bitmap the pipeline should end up with, and
 * [pixels] is its pixel count under the caller's budget.
 *
 * A page larger than the budget is not sampled down to it. Subsampling throws detail away in
 * factors of four, so a strip just past twice the budget used to come out half as wide as the
 * budget allowed, and the WebView then stretched that narrow bitmap over the reading column.
 * Instead the source is decoded in row bands ([regionDecode]) at native resolution and each band
 * is scaled to [width]; only a decoder that cannot read regions falls back to [sample].
 */
data class ImagePlan(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val width: Int,
    val height: Int,
    val pixels: Int,
    val sample: Int,
    val regionDecode: Boolean,
)

/**
 * How to decode a page under [maxPixels]. The plan keeps the source's aspect ratio: the target is
 * the largest uniform scale of the source that fits the budget, not a power-of-two subsample that
 * then happens to fit. A source at most twice the budget is decoded in one call; anything larger
 * is read in row bands so the transient decode stays small while the width stays as close to the
 * source as the budget allows.
 */
fun planImage(sourceWidth: Int, sourceHeight: Int, maxPixels: Int): ImagePlan {
    require(sourceWidth > 0 && sourceHeight > 0) { "Image must be non-empty, got ${sourceWidth}x$sourceHeight" }
    require(maxPixels > 0) { "Pixel budget must be positive, got $maxPixels" }
    val sourcePixels = sourceWidth.toLong() * sourceHeight.toLong()
    val budget = maxPixels.toLong()
    if (sourcePixels <= budget) {
        return ImagePlan(
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            width = sourceWidth,
            height = sourceHeight,
            pixels = sourcePixels.toInt(),
            sample = 1,
            regionDecode = false,
        )
    }
    val scale = sqrt(budget.toDouble() / sourcePixels.toDouble())
    var width = floor(sourceWidth * scale).toInt().coerceIn(1, sourceWidth)
    var height = floor(sourceHeight * scale).toInt().coerceIn(1, sourceHeight)
    // A page thinner than one pixel after scaling must not spend the width allowance on a
    // dimension that no longer fits: cap the long edge so the target never exceeds the budget.
    if (width.toLong() > budget) width = budget.toInt()
    if (width.toLong() * height > budget) {
        height = (budget / width).toInt().coerceAtLeast(1)
    }
    // A decoder that cannot read regions has to hold the whole source at once, so it is sampled
    // until the transient bitmap is no larger than twice the target. This is only the fallback;
    // BitmapRegionDecoder is what keeps a tall strip at its native width.
    var sample = 1
    while (sampledPixels(sourceWidth, sourceHeight, sample) > budget * 2) {
        sample *= 2
    }
    return ImagePlan(
        sourceWidth = sourceWidth,
        sourceHeight = sourceHeight,
        width = width,
        height = height,
        pixels = (width.toLong() * height.toLong()).toInt(),
        sample = sample,
        regionDecode = sourcePixels > budget * 2,
    )
}

private fun sampledPixels(sourceWidth: Int, sourceHeight: Int, sample: Int): Long {
    val width = (sourceWidth - 1) / sample + 1
    val height = (sourceHeight - 1) / sample + 1
    return width.toLong() * height.toLong()
}
