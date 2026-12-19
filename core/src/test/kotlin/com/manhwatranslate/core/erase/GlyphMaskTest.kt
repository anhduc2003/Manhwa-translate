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

    @Test
    fun `white lettering over dark hair beside a bright bubble still erases the white letters`() {
        val image = ArgbImage.filled(page, page, Colors.opaque(38, 26, 26))
        // Bright white speech bubble right below the line inside contextPadding reach.
        paint(image, RectI(40, 154, 280, 310), Colors.opaque(255, 255, 255))
        val box = RectI(80, 104, 240, 134)
        // Thin white strokes scattered over the dark hair (hair remains >60% of box + collar).
        for (x in 90 until 230 step 14) {
            paint(image, RectI(x, 110, x + 5, 128), Colors.opaque(250, 250, 250))
        }
        val mask = requireNotNull(builder.build(image, region(box)))
        assertTrue(mask.masks(92, 118), "white lettering over dark hair near white bubble must be masked")
    }

    /** Glyph stems the size a line of lettering is drawn with, standing on whatever grounds them. */
    private fun stems(image: ArgbImage, ink: Int, top: Int = 126, height: Int = 22) {
        for (stem in 0 until 5) {
            val left = 70 + stem * 36
            paint(image, RectI(left, top, left + 7, top + height), ink)
        }
    }

    @Test
    fun `a screentone behind the lettering is not taken for the ink`() {
        val image = paper()
        val dot = Colors.opaque(138, 142, 149)
        // A caption set over tone: 2px dots on a 4px grid, right through the letters.
        for (y in 40 until 280 step 4) {
            for (x in 30 until 290 step 4) paint(image, RectI(x, y, x + 2, y + 2), dot)
        }
        val ink = Colors.opaque(16, 16, 18)
        stems(image, ink)
        val box = RectI(60, 120, 268, 156)

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(
            Colors.luminance(mask.inkArgb) < 80f,
            "the tone dots were taken for the ink: #%08X".format(mask.inkArgb),
        )
        assertTrue(mask.masks(73, 136), "the lettering itself must be masked")
        var dotTotal = 0
        var dotMarked = 0
        for (y in 40 until 280 step 4) {
            for (x in 30 until 290 step 4) {
                dotTotal++
                if (mask.masks(x, y)) dotMarked++
            }
        }
        assertTrue(
            dotMarked * 100 <= dotTotal * 25,
            "the tone was erased with the letters: $dotMarked of $dotTotal dots masked",
        )
        assertTrue(
            mask.coverage() < 0.30f,
            "the mask covers the box instead of the strokes: coverage ${mask.coverage()}",
        )
    }

    @Test
    fun `a hatch the lettering is drawn over stays out of the mask`() {
        val image = paper()
        val grey = Colors.opaque(176, 180, 188)
        // Two crossing families of thin lines, the way narration is set over book hatching.
        for (y in 20 until 300) {
            for (x in 20 until 300) {
                if ((x + y) % 9 < 2 || (x - y + 900) % 9 < 2) image.set(x, y, grey)
            }
        }
        val ink = Colors.opaque(20, 20, 22)
        stems(image, ink)
        val box = RectI(60, 120, 268, 156)

        val mask = requireNotNull(builder.build(image, region(box)))

        assertTrue(mask.masks(73, 136), "the lettering must be masked")
        var far = 0
        for (y in 20 until 300) {
            for (x in 20 until 300) {
                if (!mask.masks(x, y)) continue
                val nearStem = (0 until 5).any { stem ->
                    val left = 70 + stem * 36
                    x >= left - 20 && x < left + 27 && y >= 106 && y < 168
                }
                if (!nearStem) far++
            }
        }
        assertTrue(far <= 40, "$far mask pixels lie out in the hatching rather than on a stroke")
    }

    @Test
    fun `a thin bubble wall around bold lettering is kept`() {
        val image = paper()
        val ink = Colors.opaque(16, 16, 16)
        // A wall drawn with a fine pen around the lettering, close enough that the mask's growth
        // reaches it, and the OCR box of the letters themselves.
        for (x in 80..285) {
            for (d in 0..1) {
                image.set(x, 84 + d, ink)
                image.set(x, 226 + d, ink)
            }
        }
        for (y in 84..227) {
            for (d in 0..1) {
                image.set(80 + d, y, ink)
                image.set(283 + d, y, ink)
            }
        }
        paint(image, RectI(100, 105, 135, 200), ink)
        paint(image, RectI(170, 105, 205, 200), ink)
        paint(image, RectI(240, 105, 275, 200), ink)
        val box = RectI(98, 103, 277, 202)

        val mask = requireNotNull(builder.build(image, region(box, "III")))

        assertTrue(mask.masks(117, 150), "the letters must be erased")
        assertTrue(!mask.masks(180, 85), "the top of the bubble must be kept")
        assertTrue(!mask.masks(81, 150), "the left of the bubble must be kept")
    }

    @Test
    fun `tight bubble outline enclosing single-line shout is preserved as wall`() {
        val image = ArgbImage.filled(360, 320, Colors.opaque(255, 255, 255))
        val ink = Colors.opaque(10, 10, 10)
        // Draw a closed rectangular bubble outline around the shout; OCR box covers it.
        for (x in 40..300) {
            for (dy in 0..3) {
                image.set(x, 40 + dy, ink)
                image.set(x, 260 + dy, ink)
            }
        }
        for (y in 40..263) {
            for (dx in 0..3) {
                image.set(40 + dx, y, ink)
                image.set(297 + dx, y, ink)
            }
        }
        // Two tall glyphs inside the bubble.
        paint(image, RectI(90, 90, 125, 210), ink)
        paint(image, RectI(190, 90, 225, 210), ink)

        val box = RectI(48, 48, 292, 255)
        val mask = requireNotNull(builder.build(image, region(box, "AA")))

        assertTrue(mask.masks(105, 150), "glyphs inside bubble must be masked")
        assertTrue(!mask.masks(170, 41), "top bubble outline must not be masked")
        assertTrue(!mask.masks(170, 261), "bottom bubble outline must not be masked")
        assertTrue(!mask.masks(41, 150), "left bubble outline must not be masked")
    }
}
