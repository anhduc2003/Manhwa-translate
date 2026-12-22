package com.manhwatranslate.core.layout

/**
 * Platform text metrics. Android implements this with [android.graphics.Paint], the JVM demo
 * harness with `java.awt.FontMetrics`, and unit tests with a deterministic fake.
 */
interface TextMeasurer {
    fun measureWidth(text: String, sizePx: Float, font: FontSpec): Float

    fun lineHeight(sizePx: Float, font: FontSpec): Float

    /** Height of a capital letter, so a block of capitals can be centred on the glyphs, not on the line box. */
    fun capHeight(sizePx: Float, font: FontSpec): Float

    /**
     * How far the deepest glyph of the face reaches below the baseline. The layout reserves it
     * under the last line so a descender stays inside the box the block was set in.
     */
    fun descent(sizePx: Float, font: FontSpec): Float = sizePx * DEFAULT_DESCENT_SHARE

    /** How many leading characters of [text] fit into [maxWidth] at the given size (at least 1). */
    fun breakIndex(text: String, sizePx: Float, font: FontSpec, maxWidth: Float): Int

    companion object {
        /** Fallback descender depth for measurers that do not report one, as a share of the size. */
        const val DEFAULT_DESCENT_SHARE = 0.16f
    }
}
