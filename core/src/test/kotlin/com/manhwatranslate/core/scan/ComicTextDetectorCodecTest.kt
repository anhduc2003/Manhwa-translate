package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ComicTextDetectorCodecTest {

    @Test
    fun `packInput keeps the page's aspect inside a square white frame`() {
        val image = ArgbImage(500, 1000, IntArray(500 * 1000) { Colors.opaque(200, 40, 40) })

        val packed = ComicTextDetectorCodec.packInput(image)

        assertEquals(1024, packed.contentHeight)
        assertEquals(512, packed.contentWidth)
        assertEquals(1.024f, packed.scale, 0.001f)
        val plane = ComicTextDetectorCodec.INPUT * ComicTextDetectorCodec.INPUT
        // Inside the placed page: the page's own colour.
        val inside = 100 * ComicTextDetectorCodec.INPUT + 100
        assertEquals(200f / 255f, packed.data[inside], 0.01f)
        assertEquals(40f / 255f, packed.data[plane + inside], 0.01f)
        // Beside it: the white frame, so the graph never sees artwork that is not on the page.
        val padding = 100 * ComicTextDetectorCodec.INPUT + 900
        assertEquals(1f, packed.data[padding], 0.001f)
    }

    @Test
    fun `extractBlocks decodes line boxes and suppresses the cluster around each one`() {
        // A page already the graph's own size, so the boxes are the decoded numbers themselves.
        val image = ArgbImage(1024, 1024, IntArray(1024 * 1024) { Colors.opaque(255, 255, 255) })
        val packed = ComicTextDetectorCodec.packInput(image)
        // Two answers for one line, one answer for another, and one below the score threshold.
        val blocks = floatArrayOf(
            512f, 300f, 200f, 40f, 0.9f, 0.0f, 0.9f,
            514f, 302f, 202f, 41f, 0.8f, 0.0f, 0.8f,
            512f, 700f, 300f, 50f, 0.7f, 0.0f, 0.7f,
            512f, 900f, 300f, 50f, 0.1f, 0.0f, 0.1f,
        )

        val found = ComicTextDetectorCodec.extractBlocks(
            blocks = blocks,
            count = 4,
            packed = packed,
            sourceWidth = 1024,
            sourceHeight = 1024,
        )

        assertEquals(2, found.size, "expected one proposal per line, got $found")
        assertEquals(RectI(412, 280, 612, 320), found[0].box)
        assertEquals(RectI(362, 675, 662, 725), found[1].box)
        assertTrue(found.all { it.angleDegrees == 0f }, "a box head cannot measure a slant")
    }

    @Test
    fun `segments keep a page whole and cut a strip into page-shaped pieces`() {
        assertEquals(listOf(RectI(0, 0, 1000, 1560)), ComicTextDetectorCodec.segments(1000, 1560))

        val strip = ComicTextDetectorCodec.segments(800, 6000)
        assertTrue(strip.size > 1, "a 6000 px strip is not one page")
        assertEquals(0, strip.first().top)
        assertEquals(6000, strip.last().bottom)
        assertTrue(
            strip.all { it.height <= 800 * ComicTextDetectorCodec.MAX_ASPECT + 1 },
            "every piece should be page-shaped, got $strip",
        )
        // Neighbouring pieces overlap, so lettering on a cut is still read whole by one of them.
        for (index in 1 until strip.size) {
            assertTrue(strip[index].top < strip[index - 1].bottom, "pieces should overlap: $strip")
        }
    }
}
