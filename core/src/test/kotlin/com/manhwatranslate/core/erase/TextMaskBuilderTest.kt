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

    @Test
    fun `a vertical column mask leaves the bubble outline alone`() {
        val image = ArgbImage.filled(300, 300, Colors.opaque(252, 252, 252))
        val outline = RectI(40, 40, 260, 260)
        for (y in outline.top until outline.bottom) {
            for (x in outline.left until outline.right) {
                if (x < outline.left + 5 || x >= outline.right - 5 ||
                    y < outline.top + 5 || y >= outline.bottom - 5
                ) {
                    image.set(x, y, Colors.opaque(12, 12, 12))
                }
            }
        }
        val columns = listOf(70, 110, 150, 190).map { x ->
            for (y in 75 until 225) {
                for (dx in 0 until 6) image.set(x + dx, y, Colors.opaque(12, 12, 12))
            }
            TextLine(RectI(x, 75, x + 6, 225), "縦")
        }
        val region = TextRegion(
            id = 0,
            box = RectI(70, 75, 196, 225),
            lines = columns,
            text = "縦縦縦縦",
            orientation = com.manhwatranslate.core.model.LetteringOrientation.VERTICAL,
        )
        val mask = TextMaskBuilder().build(image, region) ?: error("no mask")
        TextEraser(EraseOptions(mode = EraseMode.SOLID)).erase(image, mask)

        assertTrue(
            Colors.luminance(image.get(42, 150)) < 50f,
            "the bubble outline was painted over by the vertical-column mask",
        )
        assertTrue(
            Colors.luminance(image.get(72, 150)) > 200f,
            "the vertical column glyph was not erased",
        )
    }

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
    fun `a two-pixel stroke is measured in its own ink, not in the colour of its rim`() {
        // A 2 px stroke carries no pure pixel: the rasteriser writes two dark columns and lighter
        // rims on each side, and the rims hold twice the pixels. The cluster that wins the count is
        // the rim, so the region reports a mid grey that is on the page nowhere — and the
        // translation is drawn, and the fill painted, in that grey.
        val paper = Colors.opaque(250, 250, 252)
        val ink = Colors.opaque(81, 86, 95)
        val image = ArgbImage.filled(220, 120, paper)
        val core = blend(paper, ink, 0.90f)
        val rim = blend(paper, ink, 0.45f)
        val edge = blend(paper, ink, 0.30f)
        for (left in 40 until 176 step 10) {
            for (y in 40 until 80) {
                image.set(left, y, edge)
                image.set(left + 1, y, rim)
                image.set(left + 2, y, rim)
                image.set(left + 3, y, core)
                image.set(left + 4, y, core)
                image.set(left + 5, y, core)
                image.set(left + 6, y, rim)
                image.set(left + 7, y, rim)
                image.set(left + 8, y, edge)
            }
        }
        val box = RectI(36, 36, 180, 84)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(RectI(40, 40, 176, 80), "hello")),
            text = "hello",
        )

        val mask = requireNotNull(builder.build(image, region))

        val toCore = Colors.distance(mask.inkArgb, core)
        val toRim = Colors.distance(mask.inkArgb, rim)
        assertTrue(
            toCore < toRim,
            "the ink was read off the rim: #%08X is %f from the core and %f from the rim"
                .format(mask.inkArgb, toCore, toRim),
        )
        assertTrue(Colors.luminance(mask.inkArgb) < 140f, "the ink is the rim's grey: #%08X".format(mask.inkArgb))
    }

    @Test
    fun `white lettering with a black outline keeps its own ink`() {
        // The rim rule must not walk a bright glyph down into its outline: the white is the ink and
        // the black is the outline, and the outline is not on the paper-white line.
        val paper = Colors.opaque(70, 75, 85)
        val image = ArgbImage.filled(240, 130, paper)
        for (stem in 0 until 5) {
            val left = 50 + stem * 30
            for (y in 44 until 84) {
                for (dx in 0 until 16) image.set(left + dx, y, Colors.opaque(12, 12, 14))
            }
            for (y in 47 until 81) {
                for (dx in 3 until 13) image.set(left + dx, y, Colors.opaque(250, 250, 252))
            }
        }
        val box = RectI(46, 40, 214, 88)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(RectI(50, 44, 210, 84), "hello")),
            text = "hello",
        )

        val mask = requireNotNull(builder.build(image, region))

        assertTrue(
            Colors.luminance(mask.inkArgb) > 200f,
            "the white of the letters was lost to its outline: #%08X".format(mask.inkArgb),
        )
    }

    @Test
    fun `dark lettering on dark art keeps its own ink`() {
        // The art around the letters is deeper than the letters and sits next to them; the rim rule
        // must not take it for the core of the strokes.
        val image = ArgbImage.filled(240, 130, Colors.opaque(120, 124, 132))
        for (y in 30 until 100) {
            for (x in 30 until 210) image.set(x, y, Colors.opaque(52, 56, 66))
        }
        for (stem in 0 until 5) {
            val left = 50 + stem * 30
            for (y in 52 until 76) {
                for (dx in 0 until 8) image.set(left + dx, y, Colors.opaque(88, 92, 100))
            }
        }
        val box = RectI(46, 48, 200, 80)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(RectI(50, 52, 196, 76), "hello")),
            text = "hello",
        )

        val mask = requireNotNull(builder.build(image, region))

        assertTrue(
            Colors.luminance(mask.inkArgb) > 60f,
            "the art was taken for the ink of the letters: #%08X".format(mask.inkArgb),
        )
    }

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

    @Test
    fun `white text with dark halo over dark-red radial glow is completely masked and erased`() {
        val page = ArgbImage.filled(360, 280, Colors.opaque(14, 18, 24))
        val cx = 180f
        val cy = 140f
        val radius = 100f
        for (y in 0 until page.height) {
            for (x in 0 until page.width) {
                val dist = kotlin.math.hypot(x - cx, y - cy)
                if (dist <= radius) {
                    val t = (1f - dist / radius).coerceIn(0f, 1f)
                    val red = (20 + 150 * t * t).toInt().coerceIn(0, 255)
                    val green = (10 + 8 * t).toInt().coerceIn(0, 255)
                    val blue = (14 + 8 * t).toInt().coerceIn(0, 255)
                    page.set(x, y, Colors.opaque(red, green, blue))
                }
            }
        }
        val line1 = RectI(125, 102, 235, 122)
        val line2 = RectI(105, 128, 255, 148)
        val line3 = RectI(120, 154, 240, 174)
        for (line in listOf(line1, line2, line3)) {
            paintBlock(page, RectI(line.left - 2, line.top - 2, line.right + 2, line.bottom + 2), Colors.opaque(12, 10, 14))
            // Simulate bold stroke gaps like real words rather than one flat block.
            var gx = line.left + 2
            while (gx + 10 <= line.right - 2) {
                paintBlock(page, RectI(gx, line.top + 2, gx + 9, line.bottom - 2), Colors.opaque(250, 250, 250))
                gx += 14
            }
        }
        val box = RectI(102, 100, 258, 176)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(
                TextLine(line1, "WHERE PEOPLE"),
                TextLine(line2, "ADMIRE TURNS INTO"),
                TextLine(line3, "A SLUT"),
            ),
            text = "WHERE PEOPLE\nADMIRE TURNS INTO\nA SLUT",
        )
        val mask = requireNotNull(builder.build(page, region)) { "glowing radial red bubble must produce a mask" }
        assertTrue(mask.at(180 - mask.left, 138 - mask.top), "center white text must be masked, ink=${mask.inkArgb}, se=${mask.surfaceError}, bc=${mask.backgroundContrast}")
        TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(page, mask)
        assertTrue(Colors.red(page.get(180, 138)) < 195 && Colors.blue(page.get(180, 138)) < 80, "white text must be erased back to dark red")

        // Also verify realistic 2px thin white lettering with soft dark halo on a small steep red radial peak.
        val sharpPage = ArgbImage.filled(320, 260, Colors.opaque(14, 18, 24))
        for (y in 0 until sharpPage.height) {
            for (x in 0 until sharpPage.width) {
                val dist = kotlin.math.hypot(x - 160f, y - 130f)
                if (dist <= 74f) {
                    val t = (1f - dist / 74f).coerceIn(0f, 1f)
                    val red = (18 + 180 * t * t).toInt().coerceIn(0, 255)
                    sharpPage.set(x, y, Colors.opaque(red, 10, 12))
                }
            }
        }
        val slimLines = listOf(
            RectI(118, 96, 202, 114),
            RectI(106, 120, 214, 138),
            RectI(116, 144, 204, 162),
        )
        for (line in slimLines) {
            var gx = line.left + 2
            while (gx + 6 <= line.right - 2) {
                paintBlock(sharpPage, RectI(gx - 2, line.top, gx + 4, line.bottom), Colors.opaque(12, 10, 14))
                paintBlock(sharpPage, RectI(gx, line.top + 2, gx + 2, line.bottom - 2), Colors.opaque(248, 248, 248))
                paintBlock(sharpPage, RectI(gx, line.top + 2, gx + 6, line.top + 4), Colors.opaque(248, 248, 248))
                gx += 9
            }
        }
        val sharpBox = RectI(104, 94, 216, 164)
        val sharpRegion = TextRegion(
            id = 1,
            box = sharpBox,
            lines = slimLines.map { TextLine(it, "WHERE PEOPLE ADMIRE") },
            text = "WHERE PEOPLE\nADMIRE TURNS INTO",
        )
        val sharpMask = requireNotNull(builder.build(sharpPage, sharpRegion)) {
            "slim white text over steep dark-red glow must produce a mask"
        }
        var maskedWhite = 0
        var totalWhite = 0
        for (y in sharpBox.top until sharpBox.bottom) {
            for (x in sharpBox.left until sharpBox.right) {
                if (Colors.luminance(sharpPage.get(x, y)) > 200f) {
                    totalWhite++
                    val mx = x - sharpMask.left
                    val my = y - sharpMask.top
                    if (mx in 0 until sharpMask.width && my in 0 until sharpMask.height && sharpMask.at(mx, my)) {
                        maskedWhite++
                    }
                }
            }
        }
        assertTrue(
            maskedWhite >= (totalWhite * 0.85f).toInt(),
            "slim white text over steep radial red glow lost masking ($maskedWhite/$totalWhite), ink=${sharpMask.inkArgb}, se=${sharpMask.surfaceError}, bc=${sharpMask.backgroundContrast}",
        )
    }

    @Test
    fun `edge punctuation and thin leading glyphs slightly outside tight line boxes are still erased`() {
        val page = ArgbImage.filled(360, 260, Colors.opaque(16, 18, 26))
        val cx = 180f
        val cy = 130f
        for (y in 0 until page.height) {
            for (x in 0 until page.width) {
                val dx = (x - cx) / 120f
                val dy = (y - cy) / 95f
                val d = dx * dx + dy * dy
                if (d <= 1f) page.set(x, y, Colors.opaque(252, 232, 206))
                if (kotlin.math.abs(d - 1f) < 0.05f) page.set(x, y, Colors.opaque(18, 16, 18))
            }
        }
        // Short line 1 & 2, wide line 3, short line 4; stray ", I" on line 2 left and "|" on line 4 left
        val line1 = RectI(140, 86, 224, 104)
        val line2 = RectI(132, 108, 238, 126)
        val line3 = RectI(100, 130, 260, 148)
        val line4 = RectI(132, 152, 234, 170)
        for (line in listOf(line1, line2, line3, line4)) {
            var gx = line.left + 2
            while (gx + 8 <= line.right - 2) {
                paintBlock(page, RectI(gx, line.top + 2, gx + 7, line.bottom - 2), Colors.opaque(20, 18, 20))
                gx += 12
            }
        }
        // Paint uncaptured leading strokes 6px left of line2 and line4, still inside box width.
        paintBlock(page, RectI(118, 110, 124, 124), Colors.opaque(20, 18, 20)) // leading 'I'
        paintBlock(page, RectI(110, 120, 114, 125), Colors.opaque(20, 18, 20)) // leading ','
        paintBlock(page, RectI(120, 154, 123, 168), Colors.opaque(20, 18, 20)) // leading '|'
        val region = TextRegion(
            id = 0,
            box = RectI(100, 86, 260, 170),
            lines = listOf(
                TextLine(line1, "NHUNG HIEN"),
                TextLine(line2, "TAI TAO KHONG"),
                TextLine(line3, "THE DE BI THAY O CHON"),
                TextLine(line4, "DONG NGUOI"),
            ),
            text = "NHUNG HIEN\nTAI TAO KHONG\nTHE DE BI THAY O CHON\nDONG NGUOI",
        )
        val mask = requireNotNull(builder.build(page, region))
        assertTrue(mask.at(121 - mask.left, 117 - mask.top), "leading 'I' 8px left of tight line2 box must be masked")
        assertTrue(mask.at(112 - mask.left, 122 - mask.top), "leading ',' 18px left of tight line2 box must be masked")
        assertTrue(mask.at(121 - mask.left, 160 - mask.top), "leading '|' 9px left of tight line4 box must be masked")
    }

    /**
     * White lettering drawn with a soft glow on a dark page. The glow is a gradient, so it never
     * forms a colour cluster of its own and only the stroke counts as ink, while the shape the
     * segmenter sees is the stroke plus its halo. Asking for half of that shape to be ink rejected
     * the whole letter and left the source row standing beside the translation.
     */
    @Test
    fun `white letters carrying a soft glow are erased rather than left standing`() {
        val paper = Colors.opaque(60, 10, 10)
        val page = ArgbImage.filled(400, 240, paper)
        val ink = Colors.opaque(252, 250, 246)
        val strokes = listOf(RectI(140, 100, 152, 130), RectI(168, 100, 180, 130), RectI(196, 100, 208, 130))
        val radius = 6
        for (stroke in strokes) {
            for (y in stroke.top - radius until stroke.bottom + radius) {
                for (x in stroke.left - radius until stroke.right + radius) {
                    if (stroke.contains(x, y)) continue
                    val dx = maxOf(stroke.left - x, 0, x - (stroke.right - 1))
                    val dy = maxOf(stroke.top - y, 0, y - (stroke.bottom - 1))
                    val distance = kotlin.math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                    if (distance > radius) continue
                    val blend = 0.6f * (1f - distance / radius)
                    page.set(x, y, blend(paper, ink, blend))
                }
            }
        }
        for (stroke in strokes) paintBlock(page, stroke, ink)
        val box = RectI(138, 98, 210, 132)
        val region = TextRegion(0, box, listOf(TextLine(box, "III")), "III")

        val mask = requireNotNull(builder.build(page, region)) {
            "lettering whose glow merged into the stroke must still produce a mask"
        }

        for (stroke in strokes) {
            assertTrue(
                mask.at(stroke.centerX - mask.left, stroke.centerY - mask.top),
                "the stroke at ${stroke.centerX},${stroke.centerY} must be erased",
            )
        }
    }

    private fun blend(from: Int, to: Int, t: Float): Int {
        fun channel(shift: Int): Int {
            val a = (from shr shift) and 0xFF
            val b = (to shr shift) and 0xFF
            return (a + (b - a) * t).toInt().coerceIn(0, 255)
        }
        return Colors.opaque(channel(16), channel(8), channel(0))
    }

    /**
     * A title can run from one ink colour into another along its own height. On the page this was
     * measured on the letters are dark brown at the top and gold at the bottom; only the brown
     * matched the region's ink, so the gold half of every letter stayed on the page and the
     * translation was drawn over it.
     */
    @Test
    fun `a letter that changes colour down its own height is masked whole`() {
        val image = ArgbImage.filled(300, 200, Colors.opaque(246, 232, 214))
        for (y in 90 until 104) {
            for (x in 130 until 170) image.set(x, y, Colors.opaque(70, 50, 3))
        }
        // The same strokes continue in gold below the brown half, attached to it.
        for (y in 104 until 116) {
            for (x in 130 until 170) image.set(x, y, Colors.opaque(196, 138, 2))
        }

        val mask = requireNotNull(builder.build(image, region()))

        assertTrue(mask.at(150 - mask.left, 96 - mask.top), "the brown half is lettering")
        assertTrue(mask.at(150 - mask.left, 110 - mask.top), "the gold half is the same letter")
    }

    @Test
    fun `artwork out of reach of the letters is not absorbed`() {
        val image = page()
        // A coloured band inside the crop but well past a letter's own body: that is the drawing.
        for (y in 124 until 134) {
            for (x in 130 until 200) image.set(x, y, Colors.opaque(210, 120, 40))
        }

        val mask = requireNotNull(builder.build(image, region()))

        assertFalse(mask.at(150 - mask.left, 129 - mask.top), "artwork below the text must stay")
    }

@Test
    fun `a line contrast fallback finds white chat text on a tinted row`() {
        val image = ArgbImage.filled(320, 110, Colors.opaque(62, 78, 76))
        // A broad lighter row behind the words, the way a translucent phone row renders.
        for (y in 30 until 90) {
            for (x in 20 until 300) image.set(x, y, Colors.opaque(112, 122, 112))
        }
        val glyphs = ArrayList<RectI>()
        for (index in 0 until 7) {
            val left = 42 + index * 20
            val glyph = RectI(left, 45, left + 9, 63)
            glyphs += glyph
            for (y in glyph.top until glyph.bottom) {
                for (x in glyph.left until glyph.right) image.set(x, y, Colors.opaque(246, 246, 242))
            }
        }
        val line = RectI(32, 36, 200, 74)
        val region = TextRegion(
            id = 0,
            box = line,
            lines = listOf(TextLine(line, "You stayed out again?")),
            text = "You stayed out again?",
        )

        val mask = requireNotNull(builder.buildLineContrastFallback(image, region))

        assertTrue(
            glyphs.all { mask.at(it.centerX - mask.left, it.centerY - mask.top) },
            "every white glyph on the panel has to be in the fallback mask",
        )
        assertTrue(Colors.luminance(mask.inkArgb) > 200f, "the fallback reads the words' white, not the row")
        assertFalse(mask.at(24 - mask.left, 38 - mask.top), "the panel outside the line is not lettering")
    }
    @Test
    fun `a line contrast fallback keeps both the dark fill and white outline of a sign`() {
        val image = ArgbImage.filled(320, 110, Colors.opaque(69, 69, 82))
        val glyphs = ArrayList<RectI>()
        for (index in 0 until 7) {
            val left = 42 + index * 20
            val glyph = RectI(left, 45, left + 9, 63)
            glyphs += glyph
            for (y in glyph.top - 3 until glyph.bottom + 3) {
                for (x in glyph.left - 3 until glyph.right + 3) image.set(x, y, Colors.opaque(249, 249, 249))
            }
            for (y in glyph.top until glyph.bottom) {
                for (x in glyph.left until glyph.right) image.set(x, y, Colors.opaque(9, 9, 9))
            }
        }
        val line = RectI(32, 36, 200, 74)
        val region = TextRegion(
            id = 0,
            box = line,
            lines = listOf(TextLine(line, "She stands out.")),
            text = "She stands out.",
        )

        val mask = requireNotNull(builder.buildLineContrastFallback(image, region))

        assertTrue(
            glyphs.all { mask.at(it.centerX - mask.left, it.centerY - mask.top) },
            "the dark fill of every glyph has to be in the fallback mask",
        )
        assertTrue(
            glyphs.all { mask.at(it.left - 2 - mask.left, it.centerY - mask.top) },
            "the white outline around every glyph has to be in the fallback mask",
        )
        assertTrue(Colors.luminance(mask.inkArgb) < 60f, "the fill is the dark ink, not the white outline")
        assertTrue(Colors.luminance(mask.secondaryInkArgb) > 200f, "the outline is the white ring")
    }

    @Test
    fun `plate coverage erases a glyph outside the detected line box`() {
        val image = ArgbImage.filled(300, 300, Colors.opaque(252, 252, 252))
        // A caption plate with a border, one detected glyph, and a second glyph that OCR left
        // outside the line box. The plate is the only reliable bound for the second glyph.
        for (y in 40 until 260) {
            for (x in 40 until 260) {
                if (x < 44 || x >= 256 || y < 44 || y >= 256) {
                    image.set(x, y, Colors.opaque(12, 12, 12))
                }
            }
        }
        fun glyph(left: Int, top: Int) {
            for (y in top until top + 40) {
                for (x in left until left + 7) image.set(x, y, Colors.opaque(12, 12, 12))
            }
            for (y in top until top + 7) {
                for (x in left until left + 40) image.set(x, y, Colors.opaque(12, 12, 12))
            }
        }
        glyph(100, 100)
        glyph(100, 180)
        val line = TextLine(RectI(100, 100, 140, 140), "百")
        val region = TextRegion(
            id = 0,
            box = RectI(100, 100, 140, 140),
            lines = listOf(line),
            text = "百",
        )

        val without = requireNotNull(builder.build(image, region))
        assertFalse(
            without.left <= 103 && 103 < without.right && without.top <= 200 && 200 < without.bottom,
            "the tight line box must not invent the second glyph",
        )

        val withPlate = requireNotNull(builder.build(image, region, coverage = RectI(46, 46, 254, 254)))
        assertTrue(
            withPlate.at(103 - withPlate.left, 200 - withPlate.top),
            "the plate interior must include the missed glyph",
        )
    }


    @Test
    fun `a region with no usable area is refused instead of throwing`() {
        // A tool or a split can leave a rect whose right edge is left of its left edge. Building a
        // mask over it used to ask Kotlin for an empty range and crash the whole page.
        val image = ArgbImage.filled(64, 40, Colors.opaque(250, 250, 250))
        val inverted = TextRegion(
            id = 0,
            box = RectI(30, 20, 29, 19),
            lines = listOf(TextLine(RectI(30, 20, 29, 19), "AB")),
            text = "AB",
        )
        assertNull(builder.build(image, inverted))
    }

    @Test
    fun `a colour the page also wears is still taken for the ink of a line on a dark panel`() {
        // A caption in white on a dark panel whose top edge is right above the line: the white page
        // is part of the collar, and the caption's own ink is white too. A rule that only asks
        // whether a colour appears outside the line throws the whole caption away with the page.
        val image = ArgbImage.filled(420, 220, Colors.opaque(250, 250, 250))
        for (y in 100 until 220) for (x in 0 until 420) image.set(x, y, Colors.opaque(36, 42, 56))
        val white = Colors.opaque(246, 248, 250)
        for (stem in 0 until 12) {
            val left = 70 + stem * 24
            for (y in 104 until 126) for (dx in 0 until 8) image.set(left + dx, y, white)
        }
        val region = TextRegion(
            id = 0,
            box = RectI(66, 100, 354, 128),
            lines = listOf(TextLine(RectI(70, 104, 350, 126), "hello")),
            text = "hello",
        )

        val mask = requireNotNull(builder.build(image, region))

        assertTrue(mask.at(74 - mask.left, 112 - mask.top), "the white caption on the dark panel must be masked")
    }

    /**
     * A round bubble with its lettering drawn right up to the wall: the letters' own dark ring
     * merges with the bubble's outline, and a mask that takes the merged ink paints a bite out of
     * the border. The ground truth is the outline's outer half, the line the reader actually sees;
     * its inner edge is drawn over by the lettering itself and is not the mask's to keep.
     */
    private class RoundBubble(val image: ArgbImage, val outline: ByteArray)

    private fun roundBubble(letteringNearWall: Int): RoundBubble {
        val image = ArgbImage.filled(340, 240, Colors.opaque(120, 124, 132))
        val cx = 170.0
        val cy = 120.0
        val rx = 114.0
        val ry = 104.0
        val paper = Colors.opaque(200, 200, 205)
        val ink = Colors.opaque(20, 20, 22)
        val white = Colors.opaque(250, 250, 252)
        val outline = ByteArray(340 * 240)
        for (y in 0 until 240) {
            for (x in 0 until 340) {
                val dx = (x - cx) / rx
                val dy = (y - cy) / ry
                val metric = dx * dx + dy * dy
                if (metric > 1.04) continue
                if (metric > 0.97) {
                    image.set(x, y, ink)
                    if (metric > 1.0) outline[y * 340 + x] = 1
                } else {
                    image.set(x, y, paper)
                }
            }
        }
        // Glyph-sized bars with an outline of their own, the way a caption is drawn.
        for (bar in 0 until 5) {
            val left = 70 + letteringNearWall + bar * 32
            val top = 108
            for (y in top - 4 until top + 26) {
                for (x in left - 4 until left + 11) image.set(x, y, ink)
            }
            for (y in top until top + 22) {
                for (x in left until left + 7) image.set(x, y, white)
            }
        }
        return RoundBubble(image, outline)
    }

    private class WallReport(val wall: Int, val eaten: Int, val letters: Int, val erased: Int)

    private fun measureWall(scene: RoundBubble, mask: TextMask): WallReport {
        var wall = 0
        var eaten = 0
        var letters = 0
        var erased = 0
        for (y in 0 until 240) {
            for (x in 0 until 340) {
                val masked = x >= mask.left && y >= mask.top && x < mask.right && y < mask.bottom &&
                    mask.at(x - mask.left, y - mask.top)
                if (scene.outline[y * 340 + x].toInt() != 0) {
                    wall++
                    if (masked) eaten++
                }
                if (scene.image.get(x, y) == Colors.opaque(250, 250, 252)) {
                    letters++
                    if (masked) erased++
                }
            }
        }
        return WallReport(wall, eaten, letters, erased)
    }

    private fun wallRegion() = TextRegion(
        id = 0,
        box = RectI(52, 100, 288, 136),
        lines = listOf(TextLine(RectI(52, 100, 288, 136), "the gate opens")),
        text = "the gate opens",
    )

    @Test
    fun `lettering against a round bubble's wall leaves the visible wall whole`() {
        // The first bar's ring is drawn over the wall itself; the rest of the line runs inside. That
        // bar is one blob with the border, and taking the blob would cut the border, so the bar is
        // left: the wall is what the reader sees, and the four bars inside it are erased whole.
        val scene = roundBubble(letteringNearWall = -8)
        val mask = requireNotNull(builder.build(scene.image, wallRegion()))

        val report = measureWall(scene, mask)

        assertTrue(
            report.eaten * 100 <= report.wall * 3,
            "the bubble outline was erased with the lettering: ${report.eaten} of ${report.wall} wall pixels",
        )
        assertTrue(
            report.erased * 100 >= report.letters * 78,
            "the lettering was left on the page to save the wall: ${report.erased} of ${report.letters} glyph pixels",
        )
    }

    @Test
    fun `lettering a few pixels inside a round bubble is erased whole`() {
        val scene = roundBubble(letteringNearWall = 8)
        val mask = requireNotNull(builder.build(scene.image, wallRegion()))

        val report = measureWall(scene, mask)

        assertTrue(
            report.eaten * 100 <= report.wall * 2,
            "the outline must survive: ${report.eaten} of ${report.wall}",
        )
        assertTrue(
            report.erased * 100 >= report.letters * 97,
            "lettering inside the wall must be erased whole: ${report.erased} of ${report.letters}",
        )
    }

    @Test
    fun `a thin outline beside the text keeps its stroke when the ROI reaches it`() {
        // The ROI reaches half a line height past the OCR box so punctuation outside the box is
        // still seeded. A vertical bubble border a few pixels past the text then sits partly in
        // the ROI; the segmenter must still read it as the artist's wall, not as a tall letter.
        val image = ArgbImage.filled(360, 200, Colors.opaque(252, 252, 252))
        val ink = Colors.opaque(12, 12, 12)
        val box = RectI(60, 80, 240, 124)
        for (stem in 0 until 6) {
            val left = 70 + stem * 28
            for (y in 88 until 116) {
                for (x in left until left + 8) image.set(x, y, ink)
            }
        }
        // The border straddles the ROI's right edge (box.right + half a line height = 262).
        for (y in 55 until 135) {
            for (x in 259 until 267) image.set(x, y, ink)
        }
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HELLO")),
            text = "HELLO",
        )

        val mask = requireNotNull(builder.build(image, region))

        assertTrue(mask.at(72 - mask.left, 100 - mask.top), "the lettering must still be masked")
        assertFalse(
            mask.at(262 - mask.left, 70 - mask.top),
            "the bubble outline above the text was erased with the lettering",
        )
        assertFalse(
            mask.at(262 - mask.left, 120 - mask.top),
            "the bubble outline beside the text was erased with the lettering",
        )
    }

    @Test
    fun `a thick outline merged with artwork beside the text is not masked`() {
        // A bubble border can be one connected component with the grey artwork behind it. It is
        // too thick for the thin-wall test, but almost all of it lies outside the ROI and it is
        // larger than a glyph, so it is artwork rather than a line OCR boxed short.
        val image = ArgbImage.filled(360, 220, Colors.opaque(252, 252, 252))
        val ink = Colors.opaque(12, 12, 12)
        val grey = Colors.opaque(150, 150, 150)
        val box = RectI(60, 80, 240, 124)
        for (stem in 0 until 6) {
            val left = 70 + stem * 28
            for (y in 88 until 116) {
                for (x in left until left + 8) image.set(x, y, ink)
            }
        }
        for (y in 50 until 180) {
            for (x in 250 until 360) image.set(x, y, grey)
            for (x in 250 until 256) image.set(x, y, ink)
        }
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HELLO")),
            text = "HELLO",
        )

        val mask = requireNotNull(builder.build(image, region))

        assertTrue(mask.at(72 - mask.left, 100 - mask.top), "the lettering must still be masked")
        assertFalse(
            mask.at(252 - mask.left, 70 - mask.top),
            "the bubble outline merged with the artwork was erased",
        )
        assertFalse(
            mask.at(262 - mask.left, 70 - mask.top),
            "the artwork beside the bubble was erased",
        )
    }

    @Test
    fun `tightly spaced black lines keep black ink and build a mask`() {
        // A real bubble sets its lines a couple of pixels apart. The collar around one line then
        // contains the next line's black strokes; treating those strokes as the ground or as a
        // pattern rejected the real ink, the segmenter found no seed, and the whole bubble was
        // left unerased.
        val image = ArgbImage.filled(320, 220, Colors.opaque(252, 252, 252))
        val ink = Colors.opaque(12, 12, 12)
        val lines = ArrayList<TextLine>()
        for (row in 0 until 3) {
            val top = 40 + row * 30
            val bottom = top + 28
            val box = RectI(50, top, 270, bottom)
            lines += TextLine(box, "HELLO")
            for (stem in 0 until 8) {
                val left = 58 + stem * 26
                for (y in top + 2 until bottom - 2) {
                    for (x in left until left + 7) image.set(x, y, ink)
                }
            }
        }
        val region = TextRegion(
            id = 0,
            box = RectI(50, 40, 270, 40 + 2 * 30 + 28),
            lines = lines,
            text = "HELLO HELLO HELLO",
        )

        val mask = requireNotNull(builder.build(image, region))

        assertTrue(
            Colors.luminance(mask.inkArgb) < 40f,
            "black lettering was read as grey ground: #%08X".format(mask.inkArgb),
        )
        assertTrue(mask.at(60 - mask.left, 50 - mask.top), "the first line's glyph was not masked")
        assertTrue(mask.at(60 - mask.left, 80 - mask.top), "the second line's glyph was not masked")
    }

    @Test
    fun `punctuation outside the OCR box is masked with the line`() {
        // OCR stopped at the last letter of "B-BOSS" and left the trailing dots outside its box.
        // The mask search has to reach half a line height past the box or those dots survive under
        // the translation.
        val image = ArgbImage.filled(320, 160, Colors.opaque(252, 252, 252))
        val ink = Colors.opaque(12, 12, 12)
        for (stem in 0 until 5) {
            val left = 64 + stem * 22
            for (y in 64 until 96) {
                for (x in left until left + 8) image.set(x, y, ink)
            }
        }
        for (y in 90 until 98) {
            for (x in 184 until 194) image.set(x, y, ink)
        }
        val box = RectI(60, 60, 180, 100)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "B-BOSS")),
            text = "B-BOSS...",
        )

        val mask = requireNotNull(builder.build(image, region))

        assertTrue(
            mask.at(188 - mask.left, 94 - mask.top),
            "the dots outside the OCR box were not masked",
        )
    }

    @Test
    fun `white outline on a shaded bubble is masked with the letters`() {
        val image = ArgbImage.filled(320, 160, Colors.opaque(228, 228, 228))
        val white = Colors.opaque(255, 255, 255)
        val ink = Colors.opaque(12, 12, 12)
        for (stem in 0 until 5) {
            val left = 60 + stem * 30
            for (y in 56 until 104) {
                for (x in left - 4 until left + 12) image.set(x, y, white)
            }
            for (y in 60 until 100) {
                for (x in left until left + 8) image.set(x, y, ink)
            }
        }
        val box = RectI(56, 56, 212, 104)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "hello")),
            text = "hello",
        )

        val mask = requireNotNull(builder.build(image, region))

        assertTrue(mask.at(58 - mask.left, 80 - mask.top), "the white outline was left outside the mask")
        assertTrue(mask.at(64 - mask.left, 80 - mask.top), "the black stroke was not masked")
        assertFalse(mask.at(40 - mask.left, 80 - mask.top), "the bubble paper beside the outline was masked")
    }

    @Test
    fun `mask stays inside the bubble when the OCR box spills onto the page`() {
        val scene = roundBubble(letteringNearWall = 8)
        val region = TextRegion(
            id = 0,
            box = RectI(52, 100, 330, 136),
            lines = listOf(TextLine(RectI(52, 100, 288, 136), "the gate opens")),
            text = "the gate opens",
        )
        val mask = requireNotNull(builder.build(scene.image, region))
        val at = { x: Int, y: Int -> mask.at(x - mask.left, y - mask.top) }

        assertFalse(at(310, 120), "the page beside the bubble must not be masked")
        assertFalse(at(320, 110), "the page beside the bubble must not be masked")
        assertTrue(at(82, 116), "lettering inside the bubble must still be masked")
    }

    @Test
    fun `a line contrast fallback reads dark caption text on a translucent box over art`() {
        val image = ArgbImage.filled(360, 120, Colors.opaque(120, 95, 90))
        // Tinted artwork behind a translucent light caption box.
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val t = x / image.width.toFloat()
                image.set(x, y, Colors.opaque((120 + 90 * t).toInt(), (95 + 70 * t).toInt(), (90 + 65 * t).toInt()))
            }
        }
        for (y in 28 until 92) {
            for (x in 20 until 340) {
                val p = image.get(x, y)
                image.set(
                    x, y,
                    Colors.opaque(
                        (Colors.red(p) * 0.45f + 205 * 0.55f).toInt(),
                        (Colors.green(p) * 0.45f + 200 * 0.55f).toInt(),
                        (Colors.blue(p) * 0.45f + 195 * 0.55f).toInt(),
                    ),
                )
            }
        }
        val glyphs = ArrayList<RectI>()
        for (index in 0 until 12) {
            val left = 40 + index * 22
            val glyph = RectI(left, 48, left + 11, 68)
            glyphs += glyph
            for (y in glyph.top until glyph.bottom) {
                for (x in glyph.left until glyph.right) image.set(x, y, Colors.opaque(38, 34, 34))
            }
        }
        val line = RectI(32, 40, 320, 76)
        val region = TextRegion(
            id = 0,
            box = line,
            lines = listOf(TextLine(line, "FAMOUS STREAMER MS. A DEBT CONTROVERSY")),
            text = "FAMOUS STREAMER MS. A DEBT CONTROVERSY",
        )

        val mask = requireNotNull(builder.buildLineContrastFallback(image, region))

        assertTrue(
            glyphs.all { mask.at(it.centerX - mask.left, it.centerY - mask.top) },
            "every dark glyph on the caption box has to be in the fallback mask",
        )
        assertTrue(Colors.luminance(mask.inkArgb) < 100f, "the caption text is the dark ink, not the box")
    }
}
