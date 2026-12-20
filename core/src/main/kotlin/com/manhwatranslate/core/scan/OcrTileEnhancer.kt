package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors

/**
 * Puts back the contrast a compressed or over-brightened page lost before the recogniser reads it.
 *
 * A scan that has been through three re-encodes can come back with its lettering at 205 on paper at
 * 235: the gaps are there, but they are twenty levels wide and a detector trained on ordinary pages
 * reads them as one flat tone. The tiles that need this are rare, and knowing which is a
 * measurement, not a guess: the spread between the darkest 2% and the brightest 2% of the tile is
 * what the recogniser actually sees, and a tile that already spans most of the range is left
 * untouched — pixel for pixel, not copied.
 *
 * The correction is a single luminance offset per pixel, the same added to red, green and blue, so
 * a tinted bubble keeps its tint and only its ink-to-paper distance grows. Nothing here invents an
 * edge or sharpens: a soft upscale is the upscaler's business, and a sharpener run over compressed
 * lettering draws haloes the detector then reads as extra strokes.
 */
object OcrTileEnhancer {

    data class Options(
        /** Luminance spread below which a tile is too flat for a detector to separate ink from paper. */
        val minContrast: Float = 96f,
        /** Spread the correction aims for. Reaching it is capped by [maxGain]. */
        val targetContrast: Float = 150f,
        /** Largest stretch allowed, so a uniform panel is not turned into noise. */
        val maxGain: Float = 2.2f,
    )

    /** The tile to read, and the contrast gain applied to it; 1 means it was returned untouched. */
    data class Result(val image: ArgbImage, val gain: Float) {
        val enhanced: Boolean get() = gain > 1f
    }

    /** Pixels sampled for the histogram; a stride keeps a tall tile's measurement cheap. */
    private const val SAMPLE_STRIDE = 2

    /** Percentile of the histogram that is taken as ink, and as paper. */
    private const val LOW_PERCENTILE = 0.02f
    private const val HIGH_PERCENTILE = 0.98f

    /** Spread under which a tile has no lettering to separate — a margin or a flat panel. */
    private const val FLAT_SPREAD = 6

    fun enhance(image: ArgbImage, options: Options = Options()): Result {
        val histogram = IntArray(256)
        var sampled = 0
        var y = 0
        while (y < image.height) {
            var x = 0
            while (x < image.width) {
                histogram[Colors.luminance(image.get(x, y)).toInt().coerceIn(0, 255)]++
                sampled++
                x += SAMPLE_STRIDE
            }
            y += SAMPLE_STRIDE
        }
        if (sampled == 0) return Result(image, 1f)
        val low = percentile(histogram, sampled, LOW_PERCENTILE)
        val high = percentile(histogram, sampled, HIGH_PERCENTILE)
        val spread = (high - low).toFloat()
        if (spread <= FLAT_SPREAD || spread >= options.minContrast) return Result(image, 1f)
        val gain = (options.targetContrast / spread).coerceIn(1f, options.maxGain.coerceAtLeast(1f))
        if (gain <= 1.01f) return Result(image, 1f)
        val pivot = (low + high) / 2f
        val out = IntArray(image.pixels.size)
        for (index in image.pixels.indices) {
            val pixel = image.pixels[index]
            val alpha = pixel ushr 24 and 0xFF
            val red = pixel ushr 16 and 0xFF
            val green = pixel ushr 8 and 0xFF
            val blue = pixel and 0xFF
            val delta = ((Colors.luminance(pixel) - pivot) * (gain - 1f)).toInt()
            out[index] = (alpha shl 24) or
                ((red + delta).coerceIn(0, 255) shl 16) or
                ((green + delta).coerceIn(0, 255) shl 8) or
                (blue + delta).coerceIn(0, 255)
        }
        return Result(ArgbImage(image.width, image.height, out), gain)
    }

    /** Luminance the given share of the tile sits below. */
    private fun percentile(histogram: IntArray, count: Int, share: Float): Int {
        val target = (count * share).toInt().coerceIn(0, count - 1)
        var seen = 0
        for (level in histogram.indices) {
            seen += histogram[level]
            if (seen > target) return level
        }
        return histogram.indexOfLast { it > 0 }.coerceAtLeast(0)
    }
}
