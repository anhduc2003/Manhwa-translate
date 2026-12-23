package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.erase.GlyphSegmenter
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PaperHaloCleanupTest {

    @Test
    fun `near-paper halo pixels inside and beside the mask are painted with the paper`() {
        val paper = Colors.opaque(254, 254, 254)
        val image = ArgbImage.filled(100, 100, paper)
        val mask = TextMask(
            left = 20,
            top = 20,
            width = 60,
            height = 60,
            data = ByteArray(60 * 60).also { it[30 * 60 + 30] = 1 },
            backgroundArgb = paper,
            backgroundContrast = 0f,
            surfaceError = 0f,
        )
        val ghostInside = Colors.opaque(231, 231, 231)
        val ghostBeside = Colors.opaque(240, 240, 240)
        val dark = Colors.opaque(20, 20, 20)
        image.set(50, 50, ghostInside)
        image.set(51, 50, ghostBeside)
        image.set(52, 50, dark)
        image.set(5, 5, ghostBeside)

        cleanPaperHalo(image, mask, RectI(20, 20, 80, 80))

        assertEquals(paper, image.get(50, 50), "the ghost inside the mask was not cleaned")
        assertEquals(paper, image.get(51, 50), "the ghost beside the mask was not cleaned")
        assertEquals(dark, image.get(52, 50), "dark artwork beside the mask must survive")
        assertEquals(ghostBeside, image.get(5, 5), "pixels outside the text box must survive")
    }

    @Test
    fun `small ink specks inside a closed bubble are cleared while larger art survives`() {
        val paper = Colors.opaque(255, 255, 255)
        val ink = Colors.opaque(0, 0, 0)
        val image = ArgbImage.filled(100, 100, paper)
        for (y in 30 until 35) {
            for (x in 30 until 35) image.set(x, y, ink)
        }
        for (y in 55 until 75) {
            for (x in 55 until 75) image.set(x, y, ink)
        }
        val width = 60
        val height = 60
        val frame = GlyphSegmenter.Frame(
            ring = ByteArray(width * height),
            interior = ByteArray(width * height) { 1 },
            ringBounds = null,
            interiorBounds = RectI(0, 0, width, height),
            openToEdge = false,
        )
        val mask = TextMask(
            left = 20,
            top = 20,
            width = width,
            height = height,
            data = ByteArray(width * height),
            backgroundArgb = paper,
            backgroundContrast = 0f,
            inkArgb = ink,
            surfaceError = 0f,
            frame = frame,
        )

        cleanBubbleSpecks(image, mask, mask)

        assertEquals(paper, image.get(32, 32), "a small leftover speck inside the bubble was not cleared")
        assertEquals(ink, image.get(60, 60), "a larger drawing inside the bubble must survive")
    }
}
