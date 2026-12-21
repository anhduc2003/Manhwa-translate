package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.RegionKind
import com.manhwatranslate.core.model.TextRegion

/**
 * Decides what a detected block is before it is erased or translated.
 *
 * The filters are ordered from the least ambiguous to the most: a folio and a scanlation banner are
 * page furniture, a sound effect is artwork, and only what is left is dialogue. Keeping the order
 * in one place stops the SFX test from claiming a credit that happens to be set in a large font.
 */
object RegionClassifier {

    fun classify(
        image: ArgbImage,
        region: TextRegion,
        mode: ComicMode,
        sensitivity: SfxSensitivity = SfxSensitivity.MEDIUM,
        /**
         * Height of the whole page the region sits on. A long strip is read band by band, and a
         * banner in the middle of a band is still at the top of the page; measuring the edge
         * against the band made every credit below the first band's top read as dialogue.
         */
        pageHeight: Int = 0,
    ): RegionKind {
        val height = if (pageHeight > 0) pageHeight else image.height
        if (CreditFilter.isPageNumber(region, image.width, height)) return RegionKind.PAGE_NUMBER
        if (CreditFilter.isPageCredit(region, image.width, height)) return RegionKind.CREDIT
        val sfx = SfxFilter.analyze(image, region, image.width, sensitivity, mode)
        if (sfx.isSoundEffect) return RegionKind.SOUND_EFFECT
        return RegionKind.DIALOGUE
    }

    fun isSkipped(kind: RegionKind): Boolean = when (kind) {
        RegionKind.CREDIT, RegionKind.PAGE_NUMBER, RegionKind.WATERMARK -> true
        else -> false
    }
}
