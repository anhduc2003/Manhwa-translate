package com.manhwatranslate.core.image

import kotlin.math.atan2
import kotlin.math.sqrt

/** Channel helpers, luminance math and color distance over packed ARGB ints. */
object Colors {
    const val ALPHA_SHIFT = 24
    const val RED_SHIFT = 16
    const val GREEN_SHIFT = 8
    const val BLUE_SHIFT = 0
    const val CHANNEL_MASK = 0xFF

    fun alpha(argb: Int): Int = (argb ushr ALPHA_SHIFT) and CHANNEL_MASK
    fun red(argb: Int): Int = (argb ushr RED_SHIFT) and CHANNEL_MASK
    fun green(argb: Int): Int = (argb ushr GREEN_SHIFT) and CHANNEL_MASK
    fun blue(argb: Int): Int = (argb ushr BLUE_SHIFT) and CHANNEL_MASK

    fun pack(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and CHANNEL_MASK) shl ALPHA_SHIFT) or
            ((r and CHANNEL_MASK) shl RED_SHIFT) or
            ((g and CHANNEL_MASK) shl GREEN_SHIFT) or
            ((b and CHANNEL_MASK) shl BLUE_SHIFT)

    fun opaque(r: Int, g: Int, b: Int): Int = pack(0xFF, r, g, b)

    fun blend(bg: Int, fg: Int, alpha: Float): Int {
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0f) return bg
        if (a >= 1f) return pack(0xFF, red(fg), green(fg), blue(fg))
        val inv = 1f - a
        val r = (red(bg) * inv + red(fg) * a).toInt().coerceIn(0, 255)
        val g = (green(bg) * inv + green(fg) * a).toInt().coerceIn(0, 255)
        val b = (blue(bg) * inv + blue(fg) * a).toInt().coerceIn(0, 255)
        return opaque(r, g, b)
    }

    fun luminance(argb: Int): Float {
        val r = red(argb)
        val g = green(argb)
        val b = blue(argb)
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    fun luminance(r: Int, g: Int, b: Int): Float = 0.2126f * r + 0.7152f * g + 0.0722f * b

    fun distance(a: Int, b: Int): Float {
        val dr = (red(a) - red(b)).toFloat()
        val dg = (green(a) - green(b)).toFloat()
        val db = (blue(a) - blue(b)).toFloat()
        return kotlin.math.sqrt(dr * dr + dg * dg + db * db)
    }

    fun distanceTo(r: Int, g: Int, b: Int, argb: Int): Float {
        val dr = r - red(argb)
        val dg = g - green(argb)
        val db = b - blue(argb)
        return kotlin.math.sqrt((dr * dr + dg * dg + db * db).toFloat())
    }

    /** Chroma spread (max - min channel), distinguishing vivid artwork from grey/black/white ink. */
    fun saturation(argb: Int): Int {
        val r = red(argb)
        val g = green(argb)
        val b = blue(argb)
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    /**
     * How colourful the ink is in CIELAB, where the eye is.
     *
     * The RGB spread a dark blue and a mid green share means nothing: [saturation] reads navy
     * `#2B488C` as 97, louder than a crimson, while its Lab chroma is 43 against crimson's 66 and
     * a gold's 63. Anything that has to tell "the artist coloured this" from "this is dark blue"
     * has to ask in Lab.
     */
    fun chroma(argb: Int): Float {
        val lab = labOf(argb)
        return sqrt(lab[1] * lab[1] + lab[2] * lab[2])
    }

    /** The hue of the ink in CIELAB degrees, 0 at the red axis and growing through yellow. */
    fun hueDegrees(argb: Int): Float {
        val lab = labOf(argb)
        val degrees = Math.toDegrees(atan2(lab[2].toDouble(), lab[1].toDouble())).toFloat()
        return if (degrees < 0f) degrees + 360f else degrees
    }

    /** L*, a*, b* of the pixel in D65, which is what the chroma and hue above are read from. */
    private fun labOf(argb: Int): FloatArray {
        val r = linear(red(argb) / 255f)
        val g = linear(green(argb) / 255f)
        val b = linear(blue(argb) / 255f)
        val x = r * 0.4124564f + g * 0.3575761f + b * 0.1804375f
        val y = r * 0.2126729f + g * 0.7151522f + b * 0.0721750f
        val z = r * 0.0193339f + g * 0.1191920f + b * 0.9503041f
        val fx = pivot(x / 0.95047f)
        val fy = pivot(y)
        val fz = pivot(z / 1.08883f)
        return floatArrayOf(116f * fy - 16f, 500f * (fx - fy), 200f * (fy - fz))
    }

    private fun linear(channel: Float): Float =
        if (channel <= 0.04045f) {
            channel / 12.92f
        } else {
            Math.pow((channel + 0.055f) / 1.055f.toDouble(), 2.4).toFloat()
        }

    private fun pivot(value: Float): Float =
        if (value > 0.008856f) Math.cbrt(value.toDouble()).toFloat() else 7.787f * value + 16f / 116f

    /**
     * Checks whether [pixel] lies along or near the RGB segment from [fromArgb] to [toArgb].
     * Anti-aliased edges and JPEG-compressed strokes blend along this line, whereas unrelated
     * artwork of another hue sits far off the axis.
     */
    fun isOnColorAxis(
        pixel: Int,
        fromArgb: Int,
        toArgb: Int,
        residualLimit: Float,
        minBlend: Float = 0.25f,
        maxBlend: Float = 1.45f,
    ): Boolean {
        val axisR = (red(toArgb) - red(fromArgb)).toFloat()
        val axisG = (green(toArgb) - green(fromArgb)).toFloat()
        val axisB = (blue(toArgb) - blue(fromArgb)).toFloat()
        val lenSq = axisR * axisR + axisG * axisG + axisB * axisB
        if (lenSq < 20f * 20f) return false
        val vecR = (red(pixel) - red(fromArgb)).toFloat()
        val vecG = (green(pixel) - green(fromArgb)).toFloat()
        val vecB = (blue(pixel) - blue(fromArgb)).toFloat()
        val blend = (vecR * axisR + vecG * axisG + vecB * axisB) / lenSq
        if (blend < minBlend || blend > maxBlend) return false
        val resR = vecR - blend * axisR
        val resG = vecG - blend * axisG
        val resB = vecB - blend * axisB
        return (resR * resR + resG * resG + resB * resB) <= residualLimit * residualLimit
    }

    /** Perceived brightness in 0..1, used to pick a readable text color for a background. */
    fun isDark(argb: Int): Boolean = luminance(argb) < 128f

    /**
     * WCAG relative luminance, 0 for black and 1 for white.
     *
     * This is not [luminance]: that one is a weighted channel sum, a cheap "is this dark" test.
     * This one is gamma-aware, so two colours that look equally dark to the eye come out equally
     * dark here, which is what makes the contrast ratio below agree with what a reader sees.
     */
    fun relativeLuminance(argb: Int): Float =
        0.2126f * linear(red(argb) / 255f) +
            0.7152f * linear(green(argb) / 255f) +
            0.0722f * linear(blue(argb) / 255f)

    /**
     * WCAG contrast ratio of two colours: 1 for the same colour, 21 for black against white.
     *
     * Lettering decisions are made with this rather than with [distance] because the eye does not
     * see channel differences. A black letter and a navy bubble are a long way apart in [distance]
     * and yet almost the same colour on the page; the ratio calls them what they are.
     */
    fun contrastRatio(a: Int, b: Int): Float {
        val first = relativeLuminance(a)
        val second = relativeLuminance(b)
        return (maxOf(first, second) + 0.05f) / (minOf(first, second) + 0.05f)
    }
}
