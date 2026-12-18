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

}
