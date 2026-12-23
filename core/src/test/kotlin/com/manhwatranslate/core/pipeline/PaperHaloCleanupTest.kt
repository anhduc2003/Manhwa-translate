package com.manhwatranslate.core.pipeline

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
}
