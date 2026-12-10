package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextRegion

/** Geometric class used to choose conservative typography defaults for a speech container. */
enum class BubbleShape {
    OVAL,
    ROUNDED,
    TALL,
    WIDE,
    RECTANGULAR,
    UNKNOWN,
}

/**
 * A small, explainable typography profile inferred from the actual usable bubble interior.
 * It does not change the detected polygon or rotate text: it only supplies safer defaults to
 * the existing span-aware layout engine. Explicit reader overrides always take precedence.
 */
data class BubbleTypographyProfile(
    val shape: BubbleShape,
    val alignment: TextAlignment,
    val lineSpacing: Float,
    val aspectRatio: Float,
    val interiorShare: Float,
    val usedMeasuredOutline: Boolean,
) {
    companion object {
        fun infer(region: TextRegion, container: TextContainer, sourceBox: RectI): BubbleTypographyProfile {
            val width = sourceBox.width.coerceAtLeast(1).toFloat()
            val height = sourceBox.height.coerceAtLeast(1).toFloat()
            val ratio = width / height
            val share = container.interiorShare.coerceIn(0f, 1f)
            val measured = container.foundOutline

            val shape = when {
                sourceBox.width < 12 || sourceBox.height < 12 -> BubbleShape.UNKNOWN
                measured && share < 0.78f && ratio in 0.72f..1.38f -> BubbleShape.OVAL
                measured && share < 0.78f -> BubbleShape.ROUNDED
                ratio <= 0.68f -> BubbleShape.TALL
                ratio >= 1.65f -> BubbleShape.WIDE
                measured -> BubbleShape.ROUNDED
                else -> BubbleShape.RECTANGULAR
            }

            val inferred = BubbleLayoutAnalyzer.inferAlignment(region, container)
            val alignment = when (shape) {
                BubbleShape.OVAL, BubbleShape.ROUNDED -> TextAlignment.CENTER
                else -> inferred
            }
            val spacing = when (shape) {
                BubbleShape.OVAL -> 1.08f
                BubbleShape.ROUNDED -> 1.09f
                BubbleShape.TALL -> 1.06f
                BubbleShape.WIDE -> 1.12f
                BubbleShape.RECTANGULAR -> 1.10f
                BubbleShape.UNKNOWN -> 1.12f
            }
            return BubbleTypographyProfile(shape, alignment, spacing, ratio, share, measured)
        }
    }
}
