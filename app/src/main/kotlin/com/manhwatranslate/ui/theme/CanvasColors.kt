package com.manhwatranslate.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Colours the editor canvas draws on top of the page itself: region outlines, the pixel grid,
 * brush feedback and the clone anchor. They stay separate from [AccentColors] because they are
 * painted over artwork of any colour and are tuned for visibility there, not for the app chrome.
 * Keeping them in one place means the canvas can be re-tuned without hunting through drawing code.
 */
object CanvasColors {
    /** Faint grid over the zoomed page. */
    val Grid = Color(0x55B66CFF)

    /** Filled preview of a brush or rectangle while it is being dragged. */
    val Preview = Color(0x88F04CB8)

    /** The region a merge will pull into the selected one. */
    val MergeSource = Color(0xFFF04CB8)

    /** A region the reader hid from the rendered page. */
    val RegionHidden = Color(0x8894A3B8)

    /** A region whose style was locked. */
    val RegionLocked = Color(0xFFE5B04B)

    /** A normal region outline. */
    val RegionOutline = Color(0xFFB66CFF)

    /** Brush feedback, one hue per kind so the tool in hand is obvious. */
    val InpaintBrush = Color(0x88F04CB8)
    val RestoreBrush = Color(0x8822C55E)
    val PixelateBrush = Color(0x88D9A441)
    val DefaultBrush = Color(0x88B66CFF)

    /** Crosshair that marks where a clone stroke starts copying from. */
    val CloneAnchor = Color(0xFFF04CB8)

    /** Outline of a region that is neither selected nor waiting to be merged. */
    fun regionOutline(hidden: Boolean, locked: Boolean): Color = when {
        hidden -> RegionHidden
        locked -> RegionLocked
        else -> RegionOutline
    }
}
