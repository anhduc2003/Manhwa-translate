package com.manhwatranslate.core.colorize

import com.manhwatranslate.core.image.Colors
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * CIELAB, D65, for the one job the colorize stage needs: keep a pixel's lightness and replace only
 * its chroma.
 *
 * Colouring a page by mixing a model's RGB with the page's own is what greys the line art out — the
 * line's lightness gets averaged away. Here [l] is carried over untouched and only [a] and [b] come
 * from the model, then [toArgbInGamut] finds the colour that keeps [l] and fits in sRGB.
 */
data class LabColor(val l: Float, val a: Float, val b: Float) {

    /** Chroma magnitude, the distance from grey. */
    val chroma: Float get() = kotlin.math.sqrt(a * a + b * b)

    /**
     * The colour this lightness and chroma make, with the chroma reduced just enough to stay inside
     * sRGB. Returns null when not even grey fits, which cannot happen for a lightness taken from a
     * real pixel.
     *
     * Reducing chroma rather than clipping channels is the whole point: clipping moves the
     * lightness, and a moved lightness is a washed-out line.
     */
    fun toArgbInGamut(): Int? {
        if (fits(l, a, b)) return encode(l, a, b)
        if (kotlin.math.abs(a) < 0.01f && kotlin.math.abs(b) < 0.01f) return null
        var low = 0f
        var high = 1f
        var best: Int? = null
        repeat(12) {
            val scale = (low + high) / 2f
            if (fits(l, a * scale, b * scale)) {
                best = encode(l, a * scale, b * scale)
                low = scale
            } else {
                high = scale
            }
        }
        return best ?: encode(l, 0f, 0f)
    }

    companion object {
        fun fromRgb(r: Float, g: Float, b: Float): LabColor {
            val rf = linear(r / 255f)
            val gf = linear(g / 255f)
            val bf = linear(b / 255f)
            val x = (0.4124f * rf + 0.3576f * gf + 0.1805f * bf) / 0.95047f
            val y = (0.2126f * rf + 0.7152f * gf + 0.0722f * bf)
            val z = (0.0193f * rf + 0.1192f * gf + 0.9505f * bf) / 1.08883f
            val fx = pivot(x)
            val fy = pivot(y)
            val fz = pivot(z)
            return LabColor(116f * fy - 16f, 500f * (fx - fy), 200f * (fy - fz))
        }

        private fun linear(value: Float): Float =
            if (value <= 0.04045f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)

        private fun pivot(value: Float): Float =
            if (value > 0.008856f) cbrt(value) else (7.787f * value + 16f / 116f)
    }

    private fun fits(l: Float, a: Float, b: Float): Boolean {
        val rgb = toRgb(l, a, b) ?: return false
        return rgb[0] >= -0.5f && rgb[0] <= 255.5f &&
            rgb[1] >= -0.5f && rgb[1] <= 255.5f &&
            rgb[2] >= -0.5f && rgb[2] <= 255.5f
    }

    private fun encode(l: Float, a: Float, b: Float): Int {
        val rgb = toRgb(l, a, b) ?: return Colors.opaque(0, 0, 0)
        return Colors.opaque(
            rgb[0].roundToInt().coerceIn(0, 255),
            rgb[1].roundToInt().coerceIn(0, 255),
            rgb[2].roundToInt().coerceIn(0, 255),
        )
    }

    /** Linear-space RGB in 0..255, or null when the transform leaves the cone. */
    private fun toRgb(l: Float, a: Float, b: Float): FloatArray? {
        val fy = (l + 16f) / 116f
        val fx = fy + a / 500f
        val fz = fy - b / 200f
        val x = inversePivot(fx) * 0.95047f
        val y = inversePivot(fy)
        val z = inversePivot(fz) * 1.08883f
        val r = 3.2406f * x - 1.5372f * y - 0.4986f * z
        val g = -0.9689f * x + 1.8758f * y + 0.0415f * z
        val bl = 0.0557f * x - 0.2040f * y + 1.0570f * z
        return floatArrayOf(delinear(r) * 255f, delinear(g) * 255f, delinear(bl) * 255f)
    }

    private fun inversePivot(value: Float): Float {
        val cube = value * value * value
        return if (cube > 0.008856f) cube else (value - 16f / 116f) / 7.787f
    }

    /**
     * Linear to sRGB, extended through zero so an out-of-gamut colour comes back negative instead of
     * being flattened to black. Clamping here would make every impossible colour look possible and
     * the gamut search would stop early, which is how a lightness ends up moving.
     */
    private fun delinear(value: Float): Float =
        if (value <= 0.0031308f) value * 12.92f else 1.055f * value.pow(1f / 2.4f) - 0.055f
}
