package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.ArgbImage

/**
 * Rebuilds the background hidden behind masked letters. The pipeline hands it a crop of the page
 * with real surroundings around [mask], and keeps only the pixels [mask] marks.
 */
interface BackgroundFiller {
    /** Rebuilds the hidden pixels in [crop]; returns null when the fill cannot run. */
    fun fill(crop: ArgbImage, mask: TextMask): ArgbImage?

    /**
     * Why the last [fill] could not use the model, or null when it did. The eraser copies this into
     * [EraseStats] so a broken model is visible in a page report instead of being swallowed by a
     * silent fallback to the geometric fill.
     */
    val lastFailure: String?
        get() = null

    /**
     * Edge of the square a probe should be limited to, so one region can be judged for the price of
     * one window instead of the whole page's worth.
     */
    val probeSize: Int
        get() = 128

    /** Model windows the last [fill] ran; 0 when the model was not used. */
    val lastTiles: Int
        get() = 0
}
