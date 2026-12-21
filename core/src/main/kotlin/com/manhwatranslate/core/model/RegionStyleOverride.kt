package com.manhwatranslate.core.model

import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.TextAlignment
import kotlinx.serialization.Serializable

@Serializable
enum class PlateShape {
    ROUNDED,
    RECTANGLE,
    OVAL,
}

/**
 * Per-region manual editing overrides applied by the canvas editor without mutating the original
 * OCR measurements. Every field defaults to null/standard so existing saved pages deserialize cleanly.
 */
@Serializable
data class RegionStyleOverride(
    val fontFamily: FontFamilyKind? = null,
    val fontWeight: FontWeightLevel? = null,
    val italic: Boolean? = null,
    val letterSpacingEm: Float? = null,
    val customAssetPath: String? = null,
    val fontSizePx: Float? = null,
    val lineSpacing: Float? = null,
    val alignment: TextAlignment? = null,
    val textColorArgb: Int? = null,
    val strokeColorArgb: Int? = null,
    val strokeWidthFactor: Float? = null,
    val shadowEnabled: Boolean? = null,
    val shadowColorArgb: Int? = null,
    val shadowOffsetX: Float? = null,
    val shadowOffsetY: Float? = null,
    val shadowSpreadPx: Float? = null,
    val opacity: Float? = null,
    val backgroundColorArgb: Int? = null,
    val plateShape: PlateShape = PlateShape.ROUNDED,
    val platePaddingPx: Float? = null,
    val autoContrast: Boolean? = null,
    val autoWrap: Boolean = true,
    /**
     * The reader drew this block's frame by hand, so the frame is the space the text is set in.
     *
     * A translated block is laid out inside the bubble the page shows, which is what keeps a
     * translation off the artwork beside it. Once the reader drags the frame, that bubble is no
     * longer the answer: the frame is. Without this the text kept the bubble's width, so narrowing
     * the frame did not re-wrap it and the block spilled over the frame the reader had just drawn.
     */
    val frameIsContainer: Boolean = false,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val zOrder: Int = 0,
) {
    /** Copies visual typography/color styling to paste onto another region, excluding lock/visibility/zOrder. */
    fun visualCopy(): RegionStyleOverride = copy(
        hidden = false,
        locked = false,
        zOrder = 0,
    )

    val isDefault: Boolean
        get() = this == Empty

    companion object {
        val Empty = RegionStyleOverride()
    }
}
