package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class InkColorEstimatorTest {

    @Test
    fun `estimates separate source colors for lines in one region`() {
        val paper = Colors.opaque(255, 255, 255)
        val black = Colors.opaque(12, 16, 24)
        val blue = Colors.opaque(48, 83, 151)
        val image = ArgbImage.filled(40, 40, paper)
        val mask = ByteArray(40 * 40)
        for (y in 5 until 15) {
            for (x in 5 until 30) {
                image.set(x, y, blue)
                mask[y * 40 + x] = 1
            }
        }
        for (y in 20 until 30) {
            for (x in 5 until 30) {
                image.set(x, y, black)
                mask[y * 40 + x] = 1
            }
        }
        val textMask = TextMask(
            left = 0,
            top = 0,
            width = 40,
            height = 40,
            data = mask,
            backgroundArgb = paper,
            backgroundContrast = 0f,
            inkArgb = black,
            secondaryInkArgb = blue,
        )

        assertEquals(blue, InkColorEstimator.forLine(image, textMask, TextLine(RectI(5, 5, 30, 15), "blue")))
        assertEquals(black, InkColorEstimator.forLine(image, textMask, TextLine(RectI(5, 20, 30, 30), "black")))
    }
}
