package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RegionBoxExtenderTest {

    private fun page(): ArgbImage = ArgbImage.filled(300, 400, Colors.opaque(252, 252, 252))

    private fun glyph(image: ArgbImage, left: Int, top: Int) {
        for (y in top until top + 40) {
            for (x in left until left + 7) image.set(x, y, Colors.opaque(12, 12, 12))
        }
        for (y in top until top + 7) {
            for (x in left until left + 40) image.set(x, y, Colors.opaque(12, 12, 12))
        }
    }

    private fun region(box: RectI = RectI(100, 100, 180, 180)) = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box, "百")),
        text = "百",
    )

    @Test
    fun `a glyph below the box is included and a bubble wall stops the growth`() {
        val image = page()
        glyph(image, 100, 100)
        glyph(image, 100, 200)
        for (x in 80 until 260) {
            for (y in 260 until 264) image.set(x, y, Colors.opaque(12, 12, 12))
        }

        val extended = RegionBoxExtender.extend(image, region())

        assertTrue(extended.box.bottom >= 240, "the lower glyph was left outside ${extended.box}")
        assertTrue(extended.box.bottom < 260, "the bubble wall was taken into the box: ${extended.box}")
    }

    @Test
    fun `a box with no ink below it is unchanged`() {
        val image = page()
        glyph(image, 100, 100)

        val extended = RegionBoxExtender.extend(image, region())

        assertEquals(RectI(100, 100, 180, 180), extended.box)
    }

    @Test
    fun `a full-width border just below the box is not text`() {
        val image = page()
        glyph(image, 100, 100)
        for (x in 80 until 260) {
            for (y in 182 until 186) image.set(x, y, Colors.opaque(12, 12, 12))
        }

        val extended = RegionBoxExtender.extend(image, region())

        assertEquals(RectI(100, 100, 180, 180), extended.box)
    }
    @Test
    fun `a short kana shout is not grown over nearby art`() {
        val image = page()
        glyph(image, 100, 100)
        glyph(image, 100, 200)
        val shout = TextRegion(
            id = 0,
            box = RectI(100, 100, 180, 180),
            lines = listOf(TextLine(RectI(100, 100, 180, 180), "えっ")),
            text = "えっ",
        )

        val extended = RegionBoxExtender.extend(image, shout)

        assertEquals(RectI(100, 100, 180, 180), extended.box)
    }

    @Test
    fun `a horizontal line does not grow over the line under it`() {
        val image = page()
        // A tight box on two lines of lettering: the descenders reach a few rows below the box and
        // the next line starts one line height further down. The grown box must cover the tail and
        // stop before the next line; growing over it erased both lines and laid the first one out
        // as tall as the two of them together.
        for (y in 102 until 122) {
            for (x in 100 until 180 step 4) image.set(x, y, Colors.opaque(12, 12, 12))
        }
        for (y in 122..125) {
            for (x in 110 until 120) image.set(x, y, Colors.opaque(12, 12, 12))
            for (x in 150 until 160) image.set(x, y, Colors.opaque(12, 12, 12))
        }
        for (y in 144..166) {
            for (x in 100 until 180 step 3) image.set(x, y, Colors.opaque(12, 12, 12))
        }
        val narrow = TextRegion(
            id = 0,
            box = RectI(100, 100, 180, 122),
            lines = listOf(TextLine(RectI(100, 100, 180, 122), "NOW")),
            text = "NOW",
        )

        val extended = RegionBoxExtender.extend(image, narrow)

        assertTrue(extended.box.bottom > 122, "the tail below the box was left out: ${extended.box}")
        assertTrue(extended.box.bottom < 144, "the next line was taken into the box: ${extended.box}")
    }

    @Test
    fun `a horizontal line does not grow into a tightly set next line`() {
        val image = page()
        for (y in 102 until 122) {
            for (x in 100 until 180 step 4) image.set(x, y, Colors.opaque(12, 12, 12))
        }
        // The next line starts two pixels below the tight OCR box, as on a real bubble.
        for (y in 124 until 142) {
            for (x in 100 until 180 step 3) image.set(x, y, Colors.opaque(12, 12, 12))
        }
        val region = TextRegion(
            id = 0,
            box = RectI(100, 100, 180, 122),
            lines = listOf(TextLine(RectI(100, 100, 180, 122), "NOW")),
            text = "NOW",
        )

        val extended = RegionBoxExtender.extend(image, region)

        assertTrue(extended.box.bottom <= 123, "the next line was taken into the box: ${extended.box}")
    }

    @Test
    fun `a horizontal line does not grow into sparse speed lines beside it`() {
        val image = page()
        for (y in 104 until 126) {
            for (x in 100 until 180 step 4) image.set(x, y, Colors.opaque(12, 12, 12))
        }
        // Two thin diagonal speed lines cross each column to the right of the box; a column holds
        // only a couple of ink pixels, unlike a clipped glyph.
        for (y in 100 until 200) {
            image.set(310 + (y - 100) / 2, y, Colors.opaque(12, 12, 12))
            image.set(330 + (y - 100) / 2, y, Colors.opaque(12, 12, 12))
        }
        val region = TextRegion(
            id = 0,
            box = RectI(100, 100, 300, 200),
            lines = listOf(TextLine(RectI(100, 100, 300, 200), "HELLO")),
            text = "HELLO",
        )

        val extended = RegionBoxExtender.extend(image, region)

        assertTrue(extended.box.right <= 300, "the speed lines were taken into the box: ${extended.box}")
    }

    @Test
    fun `a glyph clipped off the right edge of a horizontal line is included`() {
        val image = page()
        for (y in 104 until 126) {
            for (x in 100 until 180 step 4) image.set(x, y, Colors.opaque(12, 12, 12))
        }
        for (y in 104 until 126) {
            for (x in 190 until 198) image.set(x, y, Colors.opaque(12, 12, 12))
        }
        val region = TextRegion(
            id = 0,
            box = RectI(100, 100, 182, 130),
            lines = listOf(TextLine(RectI(100, 100, 182, 130), "COND")),
            text = "COND",
        )

        val extended = RegionBoxExtender.extend(image, region)

        assertTrue(extended.box.right > 182, "the clipped tail was left outside ${extended.box}")
        assertTrue(extended.box.right < 220, "the wall past the tail was taken into the box: ${extended.box}")
    }
}
