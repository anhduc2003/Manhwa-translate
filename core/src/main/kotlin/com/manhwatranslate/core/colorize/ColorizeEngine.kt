package com.manhwatranslate.core.colorize

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Decides whether a page is one the colorize stage may touch.
 *
 * A manhwa page that already has colour is left alone: colorizing it would replace the artist's
 * palette with a model's guess. The measurement is the page's own chroma — how much of it carries
 * saturation at all, and how strong that saturation is — reported either way so a page that was
 * skipped can say why.
 */
object GrayscaleGate {

    data class Options(
        /** A pixel above this saturation counts as carrying colour. */
        val vividSaturation: Int = 24,
        /** Share of vivid pixels above which the page is already coloured. */
        val maxVividShare: Float = 0.02f,
        /** Mean saturation above which the page is already coloured. */
        val maxMeanSaturation: Float = 7f,
        /** Pixels are sampled on a grid this coarse to keep the measurement cheap on a full page. */
        val sampleStep: Int = 3,
    )

    data class Result(
        val grayscale: Boolean,
        val vividShare: Float,
        val meanSaturation: Float,
        val sampled: Int,
    ) {
        /** A short reason a page was skipped, for a page report. */
        val reason: String
            get() = if (grayscale) {
                "grayscale: ${(vividShare * 100f).toInt()}% vivid, mean saturation ${meanSaturation.toInt()}"
            } else {
                "already coloured: ${(vividShare * 100f).toInt()}% vivid, mean saturation ${meanSaturation.toInt()}"
            }
    }

    fun measure(page: ArgbImage, options: Options = Options()): Result {
        val step = max(1, options.sampleStep)
        var vivid = 0
        var saturationSum = 0L
        var sampled = 0
        var y = 0
        while (y < page.height) {
            var x = 0
            while (x < page.width) {
                val saturation = Colors.saturation(page.get(x, y))
                if (saturation > options.vividSaturation) vivid++
                saturationSum += saturation
                sampled++
                x += step
            }
            y += step
        }
        if (sampled == 0) return Result(false, 0f, 0f, 0)
        val vividShare = vivid.toFloat() / sampled
        val meanSaturation = saturationSum.toFloat() / sampled
        val grayscale = vividShare <= options.maxVividShare && meanSaturation <= options.maxMeanSaturation
        return Result(grayscale, vividShare, meanSaturation, sampled)
    }
}

/** A colorization graph, seen as a function from a greyscale page to colour. */
interface ColorFieldModel {
    /**
     * The long side the graph works at. The page is scaled to this before [colorize], and the
     * answer is scaled back up; a graph that works near the page's own size costs far more for a
     * colour field that is smooth anyway.
     */
    val longSide: Int
        get() = 768

    /**
     * Colour for a greyscale page: [luma] is width*height values in 0..1, row major, and the answer
     * is three planes of the same size in 0..1. Null when the graph cannot answer, which the stage
     * reports rather than hiding.
     */
    fun colorize(luma: FloatArray, width: Int, height: Int): FloatArray?
}

/**
 * Colorizes a greyscale page without letting the model touch its lightness.
 *
 * The graph only ever contributes chroma: every output pixel keeps its input luminance exactly, so
 * line art, screentone and lettering hold the contrast they were drawn with. When the model's
 * colour would not fit in sRGB at that luminance it is desaturated until it does, instead of being
 * clipped, because clipping is what turns a line into a washed-out grey.
 */
class ColorizeEngine(
    private val model: ColorFieldModel? = null,
    val options: Options = Options(),
) {
    data class Options(
        /** How much of the model's chroma to apply. 1 keeps it as measured. */
        val chromaGain: Float = 1f,
        /** Hard ceiling on chroma, in Lab units, so one blob cannot repaint a page. */
        val maxChroma: Float = 42f,
        /** Chroma is faded out below this luminance, where a colour would only grey the ink. */
        val darkFadeLuma: Float = 0.08f,
        /** And above this one, where the paper is nearly white. */
        val lightFadeLuma: Float = 0.96f,
        val gate: GrayscaleGate.Options = GrayscaleGate.Options(),
    )

    data class Stats(
        val applied: Boolean,
        val gate: GrayscaleGate.Result,
        val modelMillis: Long = 0,
        val pixels: Int = 0,
        /** Mean chroma the page gained, in Lab units. */
        val meanChroma: Float = 0f,
        /**
         * How far any pixel's CIELAB lightness moved, in L* units. Always zero by construction: the
         * merge rebuilds every pixel from its own lightness and only its chroma changes, so a
         * non-zero value here is a bug and a test holds it.
         */
        val lightnessShiftPeak: Float = 0f,
        /** Mean lightness change over the darkest and the lightest pixels, in Lab units. */
        val darkBandShift: Float = 0f,
        val lightBandShift: Float = 0f,
        /** Why the stage did nothing, when it did nothing. */
        val failure: String? = null,
    )

    /** The colour gate alone, so a caller can skip its own page copy when the page is already coloured. */
    fun gate(page: ArgbImage): GrayscaleGate.Result = GrayscaleGate.measure(page, options.gate)

    fun colorize(page: ArgbImage, knownGate: GrayscaleGate.Result? = null): Stats {
        val gate = knownGate ?: gate(page)
        if (!gate.grayscale) {
            return Stats(applied = false, gate = gate, failure = gate.reason)
        }
        val graph = model ?: return Stats(applied = false, gate = gate, failure = "no colorization model")

        val scale = min(1f, graph.longSide.toFloat() / max(page.width, page.height))
        val width = roundToMultiple(page.width * scale, WORKING_MULTIPLE)
        val height = roundToMultiple(page.height * scale, WORKING_MULTIPLE)
        if (width < WORKING_MULTIPLE || height < WORKING_MULTIPLE) {
            return Stats(applied = false, gate = gate, failure = "page too small to colorize")
        }
        val luma = FloatArray(width * height)
        for (y in 0 until height) {
            val sourceY = min(page.height - 1, ((y + 0.5f) * page.height / height).toInt())
            for (x in 0 until width) {
                val sourceX = min(page.width - 1, ((x + 0.5f) * page.width / width).toInt())
                luma[y * width + x] = Colors.luminance(page.get(sourceX, sourceY)) / 255f
            }
        }

        val started = System.nanoTime()
        val field = graph.colorize(luma, width, height)
        val modelMillis = (System.nanoTime() - started) / 1_000_000
        if (field == null || field.size < 3 * width * height) {
            return Stats(applied = false, gate = gate, modelMillis = modelMillis, failure = "model produced no colour")
        }

        val plane = width * height
        var chromaSum = 0f
        var darkShift = 0f
        var darkCount = 0
        var lightShift = 0f
        var lightCount = 0
        var peakShift = 0f
        var coloured = 0
        for (y in 0 until page.height) {
            for (x in 0 until page.width) {
                val source = page.get(x, y)
                val sourceLuma = Colors.luminance(source)
                val fx = ((x + 0.5f) * width / page.width - 0.5f).coerceIn(0f, (width - 1).toFloat())
                val fy = ((y + 0.5f) * height / page.height - 0.5f).coerceIn(0f, (height - 1).toFloat())
                val sample = bilinear(field, plane, width, height, fx, fy)
                val sourceLightness = LabColor.fromRgb(
                    Colors.red(source).toFloat(),
                    Colors.green(source).toFloat(),
                    Colors.blue(source).toFloat(),
                ).l
                val fade = fade(sourceLightness / 100f)
                if (fade <= 0f) continue
                var a = sample.a * options.chromaGain * fade
                var b = sample.b * options.chromaGain * fade
                val chroma = kotlin.math.sqrt(a * a + b * b)
                if (chroma > options.maxChroma) {
                    val shrink = options.maxChroma / chroma
                    a *= shrink
                    b *= shrink
                }
                val colour = LabColor(sourceLightness, a, b).toArgbInGamut()
                if (colour == null) continue
                val shifted = abs(
                    LabColor.fromRgb(
                        Colors.red(colour).toFloat(),
                        Colors.green(colour).toFloat(),
                        Colors.blue(colour).toFloat(),
                    ).l - sourceLightness,
                )
                if (shifted > peakShift) peakShift = shifted
                if (sourceLuma < 60) {
                    darkShift += shifted
                    darkCount++
                } else if (sourceLuma > 200) {
                    lightShift += shifted
                    lightCount++
                }
                chromaSum += kotlin.math.sqrt(a * a + b * b)
                coloured++
                page.set(x, y, colour)
            }
        }
        return Stats(
            applied = coloured > 0,
            gate = gate,
            modelMillis = modelMillis,
            pixels = coloured,
            meanChroma = if (coloured == 0) 0f else chromaSum / coloured,
            lightnessShiftPeak = peakShift,
            darkBandShift = if (darkCount == 0) 0f else darkShift / darkCount,
            lightBandShift = if (lightCount == 0) 0f else lightShift / lightCount,
            failure = if (coloured == 0) "nothing survived the gamut" else null,
        )
    }

    private fun fade(luma: Float): Float {
        if (luma <= 0f || luma >= 1f) return 0f
        val dark = if (options.darkFadeLuma <= 0f) 1f else min(1f, luma / options.darkFadeLuma)
        val light = if (options.lightFadeLuma >= 1f) 1f else min(1f, (1f - luma) / (1f - options.lightFadeLuma))
        return min(dark, light)
    }

    private data class Sample(val a: Float, val b: Float)

    private fun bilinear(field: FloatArray, plane: Int, width: Int, height: Int, fx: Float, fy: Float): Sample {
        val x0 = floor(fx).toInt().coerceIn(0, width - 1)
        val y0 = floor(fy).toInt().coerceIn(0, height - 1)
        val x1 = min(width - 1, x0 + 1)
        val y1 = min(height - 1, y0 + 1)
        val wx = fx - x0
        val wy = fy - y0
        val i00 = y0 * width + x0
        val i10 = y0 * width + x1
        val i01 = y1 * width + x0
        val i11 = y1 * width + x1
        val red = lerp(field[i00], field[i10], field[i01], field[i11], wx, wy)
        val green = lerp(field[plane + i00], field[plane + i10], field[plane + i01], field[plane + i11], wx, wy)
        val blue = lerp(field[2 * plane + i00], field[2 * plane + i10], field[2 * plane + i01], field[2 * plane + i11], wx, wy)
        val lab = LabColor.fromRgb(red * 255f, green * 255f, blue * 255f)
        return Sample(lab.a, lab.b)
    }

    private fun lerp(v00: Float, v10: Float, v01: Float, v11: Float, wx: Float, wy: Float): Float {
        val top = v00 * (1f - wx) + v10 * wx
        val bottom = v01 * (1f - wx) + v11 * wx
        return top * (1f - wy) + bottom * wy
    }

    private companion object {
        /** Working sizes are multiples of this; the graph is a UNet and needs it. */
        const val WORKING_MULTIPLE = 32

        fun roundToMultiple(value: Float, multiple: Int): Int =
            (ceil(value / multiple) * multiple).toInt()
    }
}
