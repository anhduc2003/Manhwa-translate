package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CaptionPlateDetectorTest {

    private val dark = Colors.opaque(28, 34, 46)
    private val plate = Colors.opaque(250, 250, 248)

    @Test
    fun `a white plate on dark art is found around the lettering`() {
        val image = ArgbImage.filled(300, 200, dark)
        for (y in 50 until 150) for (x in 60 until 240) image.set(x, y, plate)
        val text = RectI(100, 80, 200, 120)

        val found = CaptionPlateDetector.detect(image, text)

        assertNotNull(found)
        assertTrue(found!!.box.contains(text))
        assertTrue(found.box.width > text.width)
        assertTrue(found.box.right in 236..244, "plate right ${found.box.right}")
    }

    @Test
    fun `a busy background does not become a plate`() {
        val image = ArgbImage(300, 200, IntArray(300 * 200) { index ->
            val x = index % 300
            val y = index / 300
            Colors.opaque((x * 3) % 256, (y * 5) % 256, (x + y) % 256)
        })
        assertNull(CaptionPlateDetector.detect(image, RectI(100, 80, 200, 120)))
    }

    @Test
    fun `a black plate border stops the growth`() {
        val image = ArgbImage.filled(300, 200, dark)
        for (y in 50 until 150) for (x in 60 until 240) image.set(x, y, plate)
        for (y in 50 until 54) for (x in 60 until 240) image.set(x, y, Colors.opaque(0, 0, 0))
        for (x in 60 until 64) for (y in 50 until 150) image.set(x, y, Colors.opaque(0, 0, 0))

        val found = CaptionPlateDetector.detect(image, RectI(100, 80, 200, 120))

        assertNotNull(found)
        assertTrue(found!!.box.left >= 64)
        assertTrue(found.box.top >= 54)
    }

    @Test
    fun `lettering on a flat page does not become a plate across the page`() {
        // A dark page with white lettering drawn straight on it, the way an inverted manhwa panel
        // or a webtoon caption reads. Every row is the same colour, so the growth has nothing to
        // stop at and runs to the page edge: the "plate" is the page, and the erase that follows it
        // covers artwork the lettering never touched.
        val image = ArgbImage.filled(400, 300, Colors.opaque(24, 30, 42))
        val text = RectI(120, 100, 320, 200)
        for (y in text.top until text.bottom) {
            for (x in text.left until text.right step 3) image.set(x, y, plate)
        }

        assertNull(CaptionPlateDetector.detect(image, text))
    }

    @Test
    fun `a plate that stops well inside the page is still found`() {
        val image = ArgbImage.filled(400, 300, Colors.opaque(24, 30, 42))
        for (y in 60 until 240) for (x in 40 until 360) image.set(x, y, plate)
        val text = RectI(120, 140, 280, 168)

        val found = CaptionPlateDetector.detect(image, text)

        assertNotNull(found)
        assertTrue(found!!.box.contains(text))
    }
}
