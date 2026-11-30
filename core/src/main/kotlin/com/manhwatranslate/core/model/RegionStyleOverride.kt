package com.manhwatranslate.core.model

import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.TextAlignment
import kotlinx.serialization.Serializable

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
    val opacity: Float? = null,
    val backgroundColorArgb: Int? = null,
    val autoContrast: Boolean? = null,
    val autoWrap: Boolean = true,
    val hidden: Boolean = false,
    val locked: Boolean = false,
) {
    /** Copies visual typography/color styling to paste onto another region, excluding lock/visibility. */
    fun visualCopy(): RegionStyleOverride = copy(
        hidden = false,
        locked = false,
    )

    val isDefault: Boolean
        get() = this == Empty

    companion object {
        val Empty = RegionStyleOverride()
    }
}
