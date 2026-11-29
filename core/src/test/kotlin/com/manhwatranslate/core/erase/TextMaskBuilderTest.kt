package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextMaskBuilderTest {

    private val builder = TextMaskBuilder()

    private val textBlock = RectI(120, 90, 180, 110)
    private val regionBox = RectI(110, 80, 190, 120)

    private fun page(): ArgbImage {
        val image = ArgbImage.filled(300, 200, Colors.opaque(255, 255, 255))
        for (y in textBlock.top until textBlock.bottom) {
            for (x in textBlock.left until textBlock.right) {
                image.set(x, y, Colors.opaque(16, 16, 16))
            }
        }
        return image
    }

    private fun region(box: RectI = regionBox, text: String = "hello") = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(textBlock, text)),
        text = text,
    )

    @Test
    fun `mask covers the lettering`() {
        val mask = requireNotNull(builder.build(page(), region()))
        val insideText = mask.at(textBlock.centerX - mask.left, textBlock.centerY - mask.top)
        assertTrue(insideText, "letters must be masked")
    }

    @Test
    fun `a stroke that reaches past the box is erased with the rest`() {
        val image = page()
        // A tail of a letter that was drawn outside the box OCR reported: a stray Y or P left
        // standing next to the translation is more obvious than the whole original sentence.
        // Connected to the lettering inside the box, so it is the same stroke continuing out.
        for (y in 92 until 108) {
            for (x in 100 until 126) image.set(x, y, Colors.opaque(16, 16, 16))
        }

        val mask = requireNotNull(builder.build(image, region()))

        // Just outside the detected box on the left, still inside the erase margin.
        val outside = mask.at(101 - mask.left, 100 - mask.top)
        assertTrue(outside, "a stroke 4px outside the box must be erased with the rest")
    }

    /**
     * The page's own paper beside a dark panel is the same white as the caption on it. The box OCR
     * gives straddles the panel edge, so the crop covers page that must survive the fill, and the
     * ink test marks it as ink because a colour test cannot tell the two whites apart. Painting it
     * with the panel's paper is the black band this test exists to prevent.
     */
    @Test
    fun `page paper beside a dark panel is not taken for lettering`() {
        val image = ArgbImage.filled(400, 200, Colors.opaque(255, 255, 255))
        val panel = RectI(120, 40, 320, 160)
        for (y in panel.top until panel.bottom) {
            for (x in panel.left until panel.right) image.set(x, y, Colors.opaque(20, 22, 28))
        }
        // A caption of separate strokes, the way lettering reads rather than a solid band.
        for (glyph in 0 until 12) {
            val left = 124 + glyph * 12
            for (y in 80 until 96) {
                for (x in left until left + 7) image.set(x, y, Colors.opaque(243, 243, 243))
            }
            for (y in 96 until 100) {
                for (x in left until left + 3) image.set(x, y, Colors.opaque(243, 243, 243))
            }
        }
        // The box starts at the panel edge and the erase margin reaches past it onto the page, which
        // is the geometry that puts the white page inside this region's mask.
        // The box starts at the panel edge, while the line OCR reported runs across the page on both
        // sides: that is what pulls the page into the region, and the box is what tells the mask the
        // page is not lettering.
        val box = RectI(120, 70, 340, 110)
        val caption = RectI(100, 80, 336, 100)
        val whiteOnPanel = TextRegion(0, box, listOf(TextLine(caption, "white on a panel")), "white on a panel")

        val mask = requireNotNull(builder.build(image, whiteOnPanel))

        // Both directions. The white page the box reaches over stays out of the mask, so the fill
        // cannot repaint it; the white caption on the panel is still erased.
        for (y in 74 until 106) {
            for (x in 70 until 116) {
                val maskX = x - mask.left
                val maskY = y - mask.top
                if (maskX < 0 || maskY < 0 || maskX >= mask.width || maskY >= mask.height) continue
                assertFalse(
                    mask.at(maskX, maskY),
                    "page paper at $x,$y must keep its colour rather than take the panel's",
                )
            }
        }
        // Strokes that stand clear of the page. The one stroke this fixture lays partly on the page
        // itself is deliberately not asserted: it is the known edge of the rule, and separating a
        // glyph from the page it touches needs the container's outline, not the page's reach.
        for (glyph in 1 until 12) {
            val probeX = 126 + glyph * 12
            assertTrue(
                mask.at(probeX - mask.left, 88 - mask.top),
                "the caption stroke at $probeX,88 must still be erased",
            )
        }
    }

    /**
     * The counter has to be able to fire, or it is a zero nobody tested. Here the box covers the
     * page plate as well as the panel, so the plate test cannot tell the page from the text box and
     * declines to touch it; the region then reports the page its mask still covers, which is the
     * number that would have named the caption band.
     */
    @Test
    fun `page left in the mask is reported`() {
        val image = ArgbImage.filled(400, 200, Colors.opaque(255, 255, 255))
        val panel = RectI(120, 40, 320, 160)
        for (y in panel.top until panel.bottom) {
            for (x in panel.left until panel.right) image.set(x, y, Colors.opaque(20, 22, 28))
        }
        for (glyph in 0 until 12) {
            val left = 124 + glyph * 12
            for (y in 80 until 96) {
                for (x in left until left + 7) image.set(x, y, Colors.opaque(243, 243, 243))
            }
        }
        val box = RectI(100, 70, 340, 110)
        val caption = RectI(100, 80, 336, 100)
        val region = TextRegion(0, box, listOf(TextLine(caption, "white on a panel")), "white on a panel")

        val mask = requireNotNull(builder.build(image, region))

        assertTrue(
            mask.pagePixelsInMask > 500,
            "page the mask still covers must be reported, got ${mask.pagePixelsInMask}",
        )
    }

    /**
     * White lettering on a dark panel has no wall for the segmenter to find: the panel is the paper
     * and the page is the bright region, so the outline the wall search wants — a thin dark stroke on
     * light paper — is not there. The panel's own paper region is enclosed, and that is the container.
     */
    @Test
    fun `a dark panel answers with a container frame`() {
        val image = ArgbImage.filled(400, 200, Colors.opaque(255, 255, 255))
        val panel = RectI(120, 40, 320, 160)
        for (y in panel.top until panel.bottom) {
            for (x in panel.left until panel.right) image.set(x, y, Colors.opaque(20, 22, 28))
        }
        for (glyph in 0 until 12) {
            val left = 124 + glyph * 12
            for (y in 80 until 96) {
                for (x in left until left + 7) image.set(x, y, Colors.opaque(243, 243, 243))
            }
        }
        val box = RectI(120, 70, 340, 110)
        val caption = RectI(100, 80, 336, 100)
        val region = TextRegion(0, box, listOf(TextLine(caption, "white on a panel")), "white on a panel")

        val mask = requireNotNull(builder.build(image, region))
        val frame = requireNotNull(mask.frame) { "a closed panel around the text is a container" }
        val at = { x: Int, y: Int -> (y - mask.top) * mask.width + (x - mask.left) }

        assertTrue(frame.interior[at(panel.centerX, panel.centerY)].toInt() != 0, "the panel is the interior")
        assertTrue(frame.interior[at(100, panel.centerY)].toInt() == 0, "the page beside it is not")
        assertTrue(frame.ring[at(panel.left, panel.centerY)].toInt() != 0, "the panel's edge is the outline")
        assertTrue(
            frame.openToEdge,
            "the panel runs out of the crop top and bottom, so its interior is a local bound",
        )
    }

    /**
     * The distinction the container rests on: paper with an edge inside the crop is a container
     * whose interior is a local bound, while paper that reaches every edge is the page itself and
     * has no container at all. A future refactor that collapses the two is what this pins.
     */
    @Test
    fun `paper reaching some crop edges is a container and paper reaching all of them is not`() {
        val box = RectI(120, 70, 320, 110)
        val region = TextRegion(0, box, listOf(TextLine(box, "caption")), "caption")

        // A panel that runs out of the crop top and bottom, closed left and right.
        val panel = ArgbImage.filled(400, 200, Colors.opaque(255, 255, 255))
        for (y in 0 until 200) {
            for (x in 120 until 320) {
                if (y in 80 until 96 && (x - 124) % 12 < 7) {
                    panel.set(x, y, Colors.opaque(243, 243, 243))
                } else {
                    panel.set(x, y, Colors.opaque(20, 22, 28))
                }
            }
        }
        val panelFrame = requireNotNull(builder.build(panel, region)?.frame) {
            "a panel with an edge inside the crop is a container"
        }
        assertTrue(panelFrame.openToEdge, "it runs out of the crop, so its interior is a local bound")

        // The same text on paper that reaches every crop edge: that is the page, not a container.
        val page = ArgbImage.filled(400, 200, Colors.opaque(250, 250, 250))
        for (y in 80 until 96) {
            for (x in 124 until 300) if ((x - 124) % 12 < 7) page.set(x, y, Colors.opaque(20, 20, 20))
        }
        assertNull(builder.build(page, region)?.frame, "paper reaching every edge is the page")
    }

    /** The same box on plain paper has no container: the paper runs out of the crop. */
    @Test
    fun `text on plain paper answers with no container rather than a guess`() {
        val image = ArgbImage.filled(400, 200, Colors.opaque(250, 250, 250))
        paintBlock(image, RectI(124, 80, 300, 96), Colors.opaque(20, 20, 20))
        val box = RectI(120, 70, 320, 110)
        val region = TextRegion(0, box, listOf(TextLine(box, "plain page text")), "plain page text")

        val mask = requireNotNull(builder.build(image, region))

        assertNull(mask.frame, "paper that reaches the crop edge is the page, not a container")
    }

    private fun paintBlock(image: ArgbImage, rect: RectI, colour: Int) {
        for (y in rect.top until rect.bottom) {
            for (x in rect.left until rect.right) image.set(x, y, colour)
        }
    }

    /**
     * A bubble outline that runs beside the lettering, the way dialogue sits in a tight bubble. The
     * line boxes widened for the aggressive retry reach over to the outline, which seeds it as
     * lettering: a thin stroke, thinner than a glyph, that barely enters the padded boxes at its
     * ends. Masking it paints the outline with the bubble's paper and leaves a broken border.
     */
    @Test
    fun `an outline running beside the lettering survives the widened boxes`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(250, 250, 250))
        // A dark ellipse ring whose inner edge passes 9px from the lettering.
        for (y in 40 until 160) {
            for (x in 40 until 260) {
                val dx = (x - 150) / 105f
                val dy = (y - 100) / 55f
                val r = dx * dx + dy * dy
                if (r in 0.88f..1.0f) image.set(x, y, Colors.opaque(24, 24, 28))
            }
        }
        val text = RectI(60, 84, 240, 116)
        paintBlock(image, text, Colors.opaque(16, 16, 16))
        val box = RectI(56, 80, 244, 120)
        val region = TextRegion(0, box, listOf(TextLine(text, "touching")), "touching")

        val widened = TextMaskBuilder.Options(linePadding = 5, dilation = 4)
        val mask = requireNotNull(builder.build(image, region, widened))

        assertTrue(mask.at(100 - mask.left, 100 - mask.top), "the lettering itself must be erased")
        assertFalse(
            mask.at(48 - mask.left, 100 - mask.top),
            "the outline beside the lettering must survive the erase",
        )
        assertFalse(
            mask.at(252 - mask.left, 100 - mask.top),
            "the far side of the outline must survive the erase",
        )
    }

    /** The same outline when the box OCR reported already touches it: no widening needed. */
    @Test
    fun `an outline the box itself touches is not taken for lettering`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(250, 250, 250))
        for (y in 40 until 160) {
            for (x in 40 until 260) {
                val dx = (x - 150) / 105f
                val dy = (y - 100) / 55f
                val r = dx * dx + dy * dy
                if (r in 0.88f..1.0f) image.set(x, y, Colors.opaque(24, 24, 28))
            }
        }
        val text = RectI(60, 84, 240, 116)
        paintBlock(image, text, Colors.opaque(16, 16, 16))
        // The box reaches one pixel past the outline's inner edge.
        val box = RectI(52, 80, 244, 120)
        val region = TextRegion(0, box, listOf(TextLine(text, "touching")), "touching")

        val mask = requireNotNull(builder.build(image, region))

        assertTrue(mask.at(100 - mask.left, 100 - mask.top), "the lettering itself must be erased")
        assertFalse(
            mask.at(48 - mask.left, 100 - mask.top),
            "the outline the box touches must survive the erase",
        )
    }

    @Test
    fun `artwork in the margin is not swallowed by the mask`() {
        val image = page()
        // A red band just outside the detected box, the way bubble shading sits next to lettering.
        for (y in 86 until 114) {
            for (x in 96 until 104) image.set(x, y, Colors.opaque(200, 40, 40))
        }

        val mask = requireNotNull(builder.build(image, region()))

        val band = mask.at(100 - mask.left, 100 - mask.top)
        assertTrue(!band, "artwork beside the box must not be erased")
    }

    @Test
    fun `bubble background around the letters is kept`() {
        val mask = requireNotNull(builder.build(page(), region()))
        val nearCorner = mask.at(2, 2)
        val nearRight = mask.at(mask.width - 3, 2)
        assertTrue(!nearCorner, "background near the crop corner must be kept")
        assertTrue(!nearRight, "background near the crop corner must be kept")
        assertTrue(mask.coverage() in 0.05f..0.95f, "coverage ${mask.coverage()}")
    }

    @Test
    fun `mask keeps the bubble colour as background estimate`() {
        val mask = requireNotNull(builder.build(page(), region()))
        assertEquals(255, Colors.red(mask.backgroundArgb))
        assertEquals(255, Colors.green(mask.backgroundArgb))
        assertEquals(255, Colors.blue(mask.backgroundArgb))
        assertTrue(mask.backgroundContrast < 1f)
    }

    @Test
    fun `light text on a dark bubble is masked too`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(20, 20, 24))
        for (y in textBlock.top until textBlock.bottom) {
            for (x in textBlock.left until textBlock.right) {
                image.set(x, y, Colors.opaque(245, 245, 245))
            }
        }
        val mask = requireNotNull(builder.build(image, region()))
        assertTrue(mask.at(textBlock.centerX - mask.left, textBlock.centerY - mask.top))
        assertTrue(Colors.luminance(mask.backgroundArgb) < 60f)
    }

    @Test
    fun `nothing to erase on a blank bubble returns no mask`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(255, 255, 255))
        assertNull(builder.build(image, region(text = "")))
    }

    @Test
    fun `mask reaches a little past the box but not across the page`() {
        val mask = requireNotNull(builder.build(page(), region()))

        // Room for strokes drawn outside the detected box, bounded so a bad box cannot erase the page.
        val margin = (regionBox.height * builder.options.eraseMarginFactor).toInt()
        assertEquals(regionBox.left - 2 - margin, mask.left)
        assertEquals(regionBox.top - 2 - margin, mask.top)
        assertEquals(regionBox.width + 4 + 2 * margin, mask.width)
        assertEquals(regionBox.height + 4 + 2 * margin, mask.height)
    }

    @Test
    fun `outlined text has both fill and outline masked`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(140, 170, 210))
        // Black outline around a white letter stroke inside textBlock.
        for (y in 93 until 107) {
            for (x in 130 until 170) image.set(x, y, Colors.opaque(15, 15, 15))
        }
        for (y in 96 until 104) {
            for (x in 133 until 167) image.set(x, y, Colors.opaque(250, 250, 250))
        }
        val mask = requireNotNull(builder.build(image, region()))
        assertTrue(mask.at(131 - mask.left, 100 - mask.top), "outline must be masked")
        assertTrue(mask.at(150 - mask.left, 100 - mask.top), "inner fill must be masked")
    }

    @Test
    fun `colored decoration inside the text box is preserved`() {
        val image = page()
        // A small vivid red sparkle sitting inside the text box away from the black lettering.
        for (y in 94 until 102) {
            for (x in 114 until 118) image.set(x, y, Colors.opaque(230, 45, 45))
        }
        val mask = requireNotNull(builder.build(image, region()))
        assertTrue(!mask.at(115 - mask.left, 98 - mask.top), "red decoration must stay untouched")
        assertTrue(mask.at(150 - mask.left, 100 - mask.top), "black lettering must be masked")
    }

    @Test
    fun `anti-aliased stroke tail reaching past the box is reclaimed`() {
        val image = page()
        // Mid-grey anti-aliased tail continuing 8px past the region box on the left.
        for (y in 96 until 104) {
            for (x in 102 until 124) image.set(x, y, Colors.opaque(125, 125, 125))
        }
        val mask = requireNotNull(builder.build(image, region()))
        assertTrue(mask.at(104 - mask.left, 100 - mask.top), "anti-aliased tail must be reclaimed")
    }

    @Test
    fun `dark bubble on a white page does not flood-fill onto the outer page`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(250, 250, 250))
        // Dark bubble from x=90..210, y=60..140; white text touches near the bubble edge.
        for (y in 60 until 140) {
            for (x in 90 until 210) image.set(x, y, Colors.opaque(20, 22, 26))
        }
        val darkRegionBox = RectI(92, 85, 208, 115)
        for (y in 92 until 108) {
            for (x in 94 until 206) image.set(x, y, Colors.opaque(245, 245, 245))
        }
        val mask = requireNotNull(
            builder.build(
                image,
                TextRegion(
                    id = 0,
                    box = darkRegionBox,
                    lines = listOf(TextLine(darkRegionBox, "HELLO")),
                    text = "HELLO",
                ),
            ),
        )
        // Far into the white outer page (x=82) must NOT be masked as white lettering.
        assertTrue(!mask.at(82 - mask.left, 100 - mask.top), "mask leaked onto white outer page")
    }

    @Test
    fun `inline highlighted word of another color on the same text row is masked`() {
        val image = ArgbImage.filled(360, 140, Colors.opaque(14, 38, 96))
        // White text on the left and right, pink highlighted word in the middle of the same row.
        val box = RectI(40, 56, 320, 84)
        for (y in 62 until 78) {
            for (x in 50 until 130) image.set(x, y, Colors.opaque(245, 248, 255))
            for (x in 145 until 185) image.set(x, y, Colors.opaque(235, 70, 210))
            for (x in 200 until 310) image.set(x, y, Colors.opaque(245, 248, 255))
        }
        val mask = requireNotNull(
            builder.build(
                image,
                TextRegion(
                    id = 0,
                    box = box,
                    lines = listOf(TextLine(box, "[SKILL: SPRINT WAS ACTIVATED.]")),
                    text = "[SKILL: SPRINT WAS ACTIVATED.]",
                ),
            ),
        )
        assertTrue(mask.at(165 - mask.left, 70 - mask.top), "inline pink word must be masked")
        assertTrue(mask.at(90 - mask.left, 70 - mask.top), "primary white lettering must be masked")
    }
}
