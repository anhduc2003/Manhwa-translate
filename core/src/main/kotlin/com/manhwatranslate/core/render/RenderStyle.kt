package com.manhwatranslate.core.render

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.FontMode
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.LetteringStyle
import com.manhwatranslate.core.layout.TextLayout

/** How translated text is drawn. */
data class RenderStyle(
    val fontMode: FontMode = FontMode.AUTO,
    val fontWeightOverride: FontWeightLevel? = null,
    val autoSizeFromOriginal: Boolean = true,
    val autoContrast: Boolean = true,
    val textColor: Int = 0xFF101010.toInt(),
    val strokeColor: Int = 0xFFFFFFFF.toInt(),
    val strokeWidthFactor: Float = 0.09f,
    val shadowEnabled: Boolean = true,
    val shadowColor: Int = 0x55000000,
    val opacity: Float = 1f,
    val textSizeScale: Float = 1f,
    val minTextSizePx: Float = 11f,
    val maxTextSizePx: Float = 96f,
    val lineSpacing: Float = 1.12f,
    val maxLines: Int = 8,
    /**
     * Asset path of the face a reader picked, when [fontMode] is [FontMode.CUSTOM] and the face is
     * one of the bundled library's. The pipeline needs it to know which characters that face can
     * draw, since [FontMode.CUSTOM] names no face of its own.
     */
    val facePath: String? = null,
    /** True when the canvas editor explicitly set stroke color or stroke width > 0. */
    val explicitStroke: Boolean = false,
    /** True when the canvas editor explicitly configured drop shadow state/geometry. */
    val explicitShadow: Boolean = false,
    /** Backdrop plate ARGB drawn behind this text block (0 = none), factored into contrast checks. */
    val plateColorArgb: Int = 0,
)

/** One laid-out block waiting to be drawn. */
data class RenderItem(
    val layout: TextLayout,
    val style: RenderStyle,
    /** Turning of the original lettering, so the translation is drawn along the same line. */
    val rotationDegrees: Float = 0f,
    /** Measured ink colour of the original lettering (0 when unknown). */
    val originalTextColorArgb: Int = 0,
    /** Source colors projected onto the translated lines, in draw order. */
    val lineTextColors: List<Int> = emptyList(),
    /**
     * Outline weight measured from the source ink, as a share of the text size. Zero keeps the
     * style's own value, which is what a caller that has not measured anything gets.
     */
    val strokeWidthFactor: Float = 0f,
    /** How the source lettering was drawn; null keeps the style's own defaults. */
    val lettering: LetteringStyle? = null,
    /**
     * How tall the source lettering was, in page pixels. The measured style is in those pixels, so
     * anything derived from it — the shadow's offset and reach — is scaled by how much the
     * translation's own size differs. Zero means the source size is unknown and nothing is scaled.
     */
    val sourceTextSizePx: Float = 0f,
    /** Rotation each line adds on top of [rotationDegrees], measured from its own source line. */
    val lineRotationsDegrees: List<Float> = emptyList(),
    /** Optional backdrop plate ARGB behind the text block (0 = none). */
    val plateColorArgb: Int = 0,
    val plateShape: com.manhwatranslate.core.model.PlateShape = com.manhwatranslate.core.model.PlateShape.ROUNDED,
    val platePaddingPx: Float = 0f,
    /** True when [strokeWidthFactor] was explicitly chosen (so 0f disables stroke instead of using style default). */
    val explicitStrokeWidth: Boolean = false,
    val shadowOffsetX: Float? = null,
    val shadowOffsetY: Float? = null,
    val shadowSpreadPx: Float? = null,
    /** Region this block was planned for, so the editor can redraw one block in place. */
    val regionId: Int? = null,
)

/**
 * Draws every translated block onto a page. Implemented per platform so the page bitmap is
 * only converted once: Android draws on a `Canvas`, the demo harness with Java2D.
 */
interface PageCompositor {
    fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage
}
