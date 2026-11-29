package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What the mask must find and what it must leave alone. These are the cases the box-driven mask
 * got wrong: lettering that runs past its box, a container wall inside the box, coloured lettering,
 * lettering with a shadow, and art that happens to match the ink colour.
 */
class GlyphMaskTest {

    private val builder = TextMaskBuilder()
    private val page = 320

    private fun paper(): ArgbImage = ArgbImage.filled(page, page, Colors.opaque(252, 252, 252))

    private fun region(box: RectI, text: String = "hello") = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box.expanded(-1), text)),
        text = text,
    )

    /** Masked, read in page coordinates: a point outside the mask rectangle was never touched. */
    private fun TextMask.masks(pageX: Int, pageY: Int): Boolean =
        pageX >= left && pageY >= top && pageX < right && pageY < bottom && at(pageX - left, pageY - top)

    private fun paint(image: ArgbImage, rect: RectI, color: Int) {
        for (y in rect.top until rect.bottom) {
            for (x in rect.left until rect.right) {
                if (x < 0 || y < 0 || x >= image.width || y >= image.height) continue
                image.set(x, y, color)
            }
        }
    }

    @Test
    fun `a word drawn well past the reported box is still masked`() {
        val image = paper()
        val box = RectI(120, 100, 200, 130)
        // The lettering OCR saw, and the tail of the same stroke drawn 18px below the box.
        paint(image, RectI(120, 100, 200, 130), Colors.opaque(20, 20, 20))
        paint(image, RectI(150, 130, 176, 152), Colors.opaque(20, 20, 20))

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(mask.masks(160, 110), "lettering inside the box must be masked")
        assertTrue(mask.masks(160, 146), "a stroke 16px past the box must go too")
    }

    @Test
    fun `a bubble outline crossing the text box is never erased`() {
        val image = paper()
        val box = RectI(110, 120, 210, 150)
        // A thin wall of another bubble crossing the text box well above and below the letters,
        // the way a box that spans two bubbles puts a container edge behind a line of dialogue.
        for (y in 60 until 220) {
            paint(image, RectI(158, y, 162, y + 1), Colors.opaque(18, 18, 18))
        }
        paint(image, RectI(116, 126, 152, 144), Colors.opaque(20, 20, 20))
        paint(image, RectI(168, 126, 206, 144), Colors.opaque(20, 20, 20))

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(mask.masks(130, 133), "lettering must still be masked")
        assertTrue(!mask.masks(160, 100), "the wall must survive the erase")
        assertTrue(!mask.masks(160, 180), "the wall must survive the erase")
        assertTrue(mask.masks(190, 133), "lettering beside the wall must be masked")
    }

    @Test
    fun `the container outline and the area it encloses are exposed for the lettering stage`() {
        val image = paper()
        val box = RectI(110, 120, 210, 150)
        for (y in 60 until 220) {
            paint(image, RectI(158, y, 162, y + 1), Colors.opaque(18, 18, 18))
        }
        paint(image, RectI(116, 126, 152, 144), Colors.opaque(20, 20, 20))
        paint(image, RectI(168, 126, 206, 144), Colors.opaque(20, 20, 20))

        val mask = requireNotNull(builder.build(image, region(box)))
        val frame = requireNotNull(mask.frame) { "a wall crossing the box is a container outline" }
        val ringAt = { x: Int, y: Int ->
            x >= mask.left && y >= mask.top && x < mask.right && y < mask.bottom &&
                frame.ring[(y - mask.top) * mask.width + (x - mask.left)].toInt() != 0
        }
        val interiorAt = { x: Int, y: Int ->
            x >= mask.left && y >= mask.top && x < mask.right && y < mask.bottom &&
                frame.interior[(y - mask.top) * mask.width + (x - mask.left)].toInt() != 0
        }

        val row = maxOf(mask.top + 2, 62)
        assertTrue(ringAt(160, row), "the wall inside the crop must be the ring")
        assertTrue(!interiorAt(160, row), "the outline itself is not interior")
        assertTrue(frame.ringBounds != null, "the ring must report where it is")
        assertTrue(
            interiorAt(180, row) || interiorAt(140, row),
            "the area the outline encloses must be filled beside the wall",
        )
    }

    @Test
    fun `a region with no container outline exposes no ring rather than a guess`() {
        val image = paper()
        val box = RectI(120, 100, 200, 130)
        paint(image, RectI(124, 106, 196, 124), Colors.opaque(20, 20, 20))

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(mask.frame == null || mask.frame!!.ringBounds == null, "no outline means no ring")
    }

    @Test
    fun `a uniform page takes the measured fast path and masks exactly the same pixels`() {
        val image = ArgbImage.filled(page, page, Colors.opaque(250, 250, 250))
        paint(image, RectI(124, 106, 196, 124), Colors.opaque(20, 20, 20))
        val box = RectI(120, 100, 200, 130)

        val fast = requireNotNull(builder.build(image, region(box)))
        val fitted = requireNotNull(
            TextMaskBuilder(TextMaskBuilder.Options(contextPadding = 16)).build(image, region(box)),
        )

        assertTrue(fast.surface == null, "the flat colour already explains a uniform collar")
        assertTrue(fitted.markedCount() == fast.markedCount(), "the fast path must mark the same pixels")
        assertTrue(fitted.data.contentEquals(fast.data), "the masks must be identical pixel for pixel")
    }

    @Test
    fun `coloured caption lettering is masked`() {
        val image = ArgbImage.filled(page, page, Colors.opaque(238, 226, 206))
        val box = RectI(60, 100, 260, 140)
        // Orange and blue lettering on the same line: a two-ink model only finds one of them.
        paint(image, RectI(64, 108, 130, 132), Colors.opaque(226, 122, 22))
        paint(image, RectI(140, 108, 200, 132), Colors.opaque(26, 76, 196))
        paint(image, RectI(210, 108, 254, 132), Colors.opaque(226, 122, 22))

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(mask.masks(96, 120), "orange lettering must be masked")
        assertTrue(mask.masks(170, 120), "blue lettering must be masked")
        assertTrue(mask.masks(230, 120), "the second orange word must be masked")
    }

    @Test
    fun `shadowed lettering takes its shadow with it`() {
        val image = ArgbImage.filled(page, page, Colors.opaque(250, 246, 238))
        val box = RectI(80, 100, 240, 136)
        // Dark letters with a grey drop shadow four pixels to the right and below.
        paint(image, RectI(84, 104, 236, 132), Colors.opaque(120, 116, 110))
        paint(image, RectI(84, 104, 232, 128), Colors.opaque(16, 16, 18))

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(mask.masks(150, 116), "the letter itself must be masked")
        assertTrue(mask.masks(234, 130), "the shadow must go with the letter")
    }

    @Test
    fun `a dark drawing beside the letters is left alone`() {
        val image = ArgbImage.filled(page, page, Colors.opaque(246, 244, 240))
        val box = RectI(100, 100, 220, 140)
        paint(image, RectI(104, 108, 216, 132), Colors.opaque(24, 24, 26))
        // A black hair stroke, same colour as the ink, running down beside the text and out of the
        // box: the case a two-colour model cannot separate by colour and has to separate by shape.
        for (y in 40 until 210) {
            paint(image, RectI(228, y, 232, y + 1), Colors.opaque(22, 22, 24))
        }

        val mask = requireNotNull(builder.build(image, region(box, "hi")))

        assertTrue(mask.masks(180, 120), "the letters must be masked")
        assertTrue(!mask.masks(230, 190), "the drawing must be left alone")
    }

    @Test
    fun `light lettering on a coloured plate is masked and the plate kept`() {
        val image = ArgbImage.filled(page, page, Colors.opaque(250, 250, 250))
        val plate = RectI(70, 90, 250, 150)
        paint(image, plate, Colors.opaque(38, 44, 60))
        val box = RectI(88, 106, 232, 134)
        paint(image, RectI(92, 112, 228, 128), Colors.opaque(244, 246, 250))

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(mask.masks(160, 120), "light lettering must be masked")
        assertTrue(!mask.masks(74, 120), "the plate must not be erased")
        assertTrue(!mask.masks(246, 120), "the plate must not be erased")
    }

    /** A row of H-shaped letters: several strokes to a row, the way hand lettering reads. */
    private fun letters(
        image: ArgbImage,
        left: Int,
        top: Int,
        count: Int,
        height: Int,
        stroke: Int,
        advance: Int,
    ) {
        val ink = Colors.opaque(20, 20, 20)
        for (glyph in 0 until count) {
            val x = left + glyph * advance
            paint(image, RectI(x, top, x + stroke, top + height), ink)
            paint(image, RectI(x + advance - stroke - 2, top, x + advance - 2, top + height), ink)
            paint(
                image,
                RectI(x, top + height / 2 - stroke / 2, x + advance - 2, top + height / 2 + (stroke + 1) / 2),
                ink,
            )
        }
    }

    /**
     * A hand-lettered bubble is drawn in a box far taller than its letters, so the container's
     * outline runs inside the box without ever reaching past the box-relative wall length. It used
     * to be accepted as a glyph and painted with the paper, leaving the bubble open where its edge
     * was. The lettering's own measured height and stroke are what tell the edge apart.
     */
    @Test
    fun `a bubble outline inside a box far taller than its letters is never erased`() {
        val image = paper()
        val box = RectI(40, 60, 280, 174)
        letters(image, left = 50, top = 100, count = 10, height = 32, stroke = 5, advance = 20)
        paint(image, RectI(255, 70, 258, 140), Colors.opaque(20, 20, 20))

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(mask.masks(52, 110), "lettering must still be masked")
        assertTrue(mask.masks(245, 110), "lettering beside the outline must still be masked")
        assertTrue(!mask.masks(256, 75), "the outline above the letters must survive the erase")
        assertTrue(!mask.masks(256, 105), "the outline beside the letters must survive the erase")
        assertTrue(!mask.masks(256, 135), "the outline below the letters must survive the erase")
    }

    @Test
    fun `a thin stem of a letter is still masked`() {
        val image = paper()
        val box = RectI(60, 100, 300, 160)
        letters(image, left = 70, top = 120, count = 8, height = 20, stroke = 4, advance = 22)
        // An ascender: taller than the row, one stroke per row, as thick as the letters' stroke.
        paint(image, RectI(250, 110, 254, 146), Colors.opaque(20, 20, 20))

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(mask.masks(72, 128), "the row must be masked")
        assertTrue(mask.masks(251, 116), "the top of the ascender must be masked")
        assertTrue(mask.masks(251, 143), "the bottom of the ascender must be masked")
    }

    /**
     * A wide glyph is longer than the letters are tall, and its strokes can be thinner than the
     * row's median. Length and stroke alone would read it as a container edge; the ink it carries
     * along that length is what says it is a letter.
     */
    @Test
    fun `a wide letter is not mistaken for an outline`() {
        val image = paper()
        val box = RectI(40, 60, 300, 140)
        letters(image, left = 60, top = 100, count = 8, height = 20, stroke = 5, advance = 22)
        val wide = Colors.opaque(20, 20, 20)
        paint(image, RectI(240, 100, 243, 120), wide)
        paint(image, RectI(267, 100, 270, 120), wide)
        paint(image, RectI(240, 108, 270, 111), wide)

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(mask.masks(62, 108), "the row must be masked")
        assertTrue(mask.masks(241, 116), "the wide letter's left stroke must be masked")
        assertTrue(mask.masks(268, 116), "the wide letter's right stroke must be masked")
    }
}
