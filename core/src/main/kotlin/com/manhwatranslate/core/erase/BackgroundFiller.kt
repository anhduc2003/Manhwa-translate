package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.ArgbImage

/**
 * Rebuilds the background hidden behind masked letters. The pipeline hands it a crop of the page
 * with real surroundings around [mask], and keeps only the pixels [mask] marks.
 */
interface BackgroundFiller {
    /** Rebuilds the hidden pixels in [crop]; returns null when the fill cannot run. */
    fun fill(crop: ArgbImage, mask: TextMask): ArgbImage?
}
