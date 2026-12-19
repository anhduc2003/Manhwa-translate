package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.erase.GlyphSegmenter
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Where the eraser's mask is allowed to reach.
 *
 * A plate is a colour fit, and on a flat background it runs out to the edge of the page: a mask
 * clipped to it keeps a band of the bubble's wall and of the artwork beside it, and the fill paints
 * that band flat. The segmenter measures the outline and the area it encloses, so a closed
 * container is the truer bound — unless the container is open to the edge of the crop, where the
 * interior is only that crop's own bound and cannot be used.
 */
class MaskFrameClipTest {

    private val plate = RectI(0, 300, 918, 470)

    private fun mask(frame: GlyphSegmenter.Frame?, left: Int = 100, top: Int = 200): TextMask = TextMask(
        left = left,
        top = top,
        width = 200,
        height = 120,
        data = ByteArray(200 * 120),
        backgroundArgb = 0xFFFFFFFF.toInt(),
        backgroundContrast = 1f,
        frame = frame,
    )

    private fun frame(interior: RectI?, openToEdge: Boolean): GlyphSegmenter.Frame = GlyphSegmenter.Frame(
        ring = ByteArray(200 * 120),
        interior = ByteArray(200 * 120),
        ringBounds = interior?.expanded(6),
        interiorBounds = interior,
        openToEdge = openToEdge,
    )

    @Test
    fun `a closed bubble bounds the mask, in page coordinates`() {
        val interior = RectI(20, 10, 160, 90)
        val bounds = maskClipBounds(mask(frame(interior, openToEdge = false)), plate)

        assertEquals(
            RectI(120, 210, 260, 290),
            bounds,
            "the interior is measured in the crop's own coordinates",
        )
    }

    @Test
    fun `an interior open to the edge of the crop is not the container`() {
        val bounds = maskClipBounds(mask(frame(RectI(20, 10, 160, 90), openToEdge = true)), plate)

        assertEquals(plate, bounds, "an open container continues past the crop: keep the plate")
    }

    @Test
    fun `with no frame the plate is still the bound`() {
        assertEquals(plate, maskClipBounds(mask(frame = null), plate))
        assertNull(maskClipBounds(mask(frame = null), plateBounds = null))
    }
}
