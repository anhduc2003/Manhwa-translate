package com.manhwatranslate.core.layout

/** Deterministic monospace metrics so layout maths can be asserted exactly. */
class FakeMonospaceMeasurer(
    private val widthFactor: Float = 0.55f,
    private val heightFactor: Float = 1.2f,
    private val descentFactor: Float = TextMeasurer.DEFAULT_DESCENT_SHARE,
) : TextMeasurer {

    override fun measureWidth(text: String, sizePx: Float, font: FontSpec): Float =
        text.length * sizePx * (widthFactor * weightFactor(font) + font.tracking)

    override fun lineHeight(sizePx: Float, font: FontSpec): Float = sizePx * heightFactor

    override fun capHeight(sizePx: Float, font: FontSpec): Float = sizePx * CAP_HEIGHT_FACTOR

    override fun descent(sizePx: Float, font: FontSpec): Float = sizePx * descentFactor

    override fun breakIndex(text: String, sizePx: Float, font: FontSpec, maxWidth: Float): Int {
        if (maxWidth <= 0f) return 1
        val perChar = sizePx * (widthFactor * weightFactor(font) + font.tracking)
        return (maxWidth / perChar).toInt().coerceIn(1, text.length)
    }

    private companion object {
        const val CAP_HEIGHT_FACTOR = 0.7f
    }

    private fun weightFactor(font: FontSpec): Float = when (font.weight) {
        FontWeightLevel.THIN -> 0.92f
        FontWeightLevel.REGULAR -> 0.95f
        FontWeightLevel.MEDIUM -> 1f
        FontWeightLevel.BOLD -> 1.05f
        FontWeightLevel.BLACK -> 1.12f
    }
}
