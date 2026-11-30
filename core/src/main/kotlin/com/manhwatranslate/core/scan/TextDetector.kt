package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage

/**
 * One place a detector believes lettering sits.
 *
 * [box] is what the reader crops, and [angleDegrees] is how far the lettering inside it is turned
 * clockwise on the page. A turned proposal is worth carrying separately from a plain box: a sound
 * effect drawn along a slant cannot be read from a level crop, and its axis-aligned box also
 * reaches far past the letters, so the reader both misses the text and crops in the artwork around
 * it. Detectors that can measure the slant fill the angle in, and the reader levels the crop
 * before reading it.
 */
data class TextProposal(
    /** Axis-aligned box around the lettering, in page pixels. */
    val box: RectI,
    /**
     * Clockwise turn of the lettering inside [box], in degrees. Zero means the proposal is level
     * and can be read as it stands.
     */
    val angleDegrees: Float = 0f,
    /**
     * The bubble this lettering sits in, when a detector named one. The reader crops the bubble
     * instead of the line, and the layout gets a box that can hold a translation — a line's own
     * box is a strip one line tall, and a sentence laid out in it overflows.
     */
    val bubble: RectI? = null,
) {
    /** True when the lettering is turned far enough that a level read would miss it. */
    val isTurned: Boolean get() = kotlin.math.abs(angleDegrees) >= TURNED_DEGREES

    companion object {
        /** Below this turn a line still reads level, and rotating the crop only blurs it. */
        const val TURNED_DEGREES = 8f
    }
}

/**
 * Finds lettering on a page without reading it. The pipeline uses it as a second pair of eyes:
 * whatever the OCR engine did not report is cropped out and offered to the engine again, which
 * picks up small print, slanted lines, and stylised text a page-wide pass drops.
 */
interface TextDetector {
    /** Lettering proposals in [image] coordinates, in any order. */
    fun detect(image: ArgbImage): List<TextProposal>
}
