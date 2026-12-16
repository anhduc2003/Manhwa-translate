package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A translucent bubble can have two tones between its lines: the upper line sits over the white
 * page and the lower one over dark art. One fitted surface follows the brighter tone, and the fill
 * then paints a white block through the darker half. Each line keeps its own background instead.
 */
class ColoredBubbleTintTest {

    private val width = 260
    private val height = 140
    private val light = Colors.opaque(252, 252, 252)
    private val dark = Colors.opaque(150, 140, 145)
    private val boundary = 70
    private val topLine = RectI(60, 30, 200, 52)
    private val bottomLine = RectI(50, 76, 210, 98)

    private fun page(): ArgbImage {
        val image = ArgbImage(width, height, IntArray(width * height) { index ->
            if (index / width < boundary) light else dark
        })
        for (y in topLine.top until topLine.bottom) {
            for (x in topLine.left until topLine.right) if (x % 25 < 8) image.set(x, y, Colors.opaque(8, 8, 8))
        }
        for (y in bottomLine.top until bottomLine.bottom) {
            for (x in bottomLine.left until bottomLine.right) if (x % 29 < 9) image.set(x, y, Colors.opaque(8, 8, 8))
        }
        return image
    }

    private fun mask(source: ArgbImage): TextMask {
        val data = ByteArray(width * height)
        for (line in listOf(topLine, bottomLine)) {
            for (y in line.top until line.bottom) {
                for (x in line.left until line.right) {
                    if (Colors.luminance(source.get(x, y)) < 60f) data[y * width + x] = 1
                }
            }
        }
        return TextMask(
            left = 0,
            top = 0,
            width = width,
            height = height,
            data = data,
            backgroundArgb = light,
            backgroundContrast = 0f,
            inkArgb = Colors.opaque(8, 8, 8),
            lineTints = listOf(LineTint(topLine, light), LineTint(bottomLine, dark)),
        )
    }

    @Test
    fun `the two tones of a translucent bubble are both kept`() {
        val source = page()
        val mask = mask(source)
        val erased = source.copy()
        TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(erased, mask)

        var topError = 0f
        var topCount = 0
        var bottomError = 0f
        var bottomCount = 0
        for (y in topLine.top until topLine.bottom) {
            for (x in topLine.left until topLine.right) {
                if (mask.data[y * width + x].toInt() == 0) continue
                topError += Colors.distance(erased.get(x, y), light)
                topCount++
            }
        }
        for (y in bottomLine.top until bottomLine.bottom) {
            for (x in bottomLine.left until bottomLine.right) {
                if (mask.data[y * width + x].toInt() == 0) continue
                bottomError += Colors.distance(erased.get(x, y), dark)
                bottomCount++
            }
        }
        assertTrue(topCount > 0 && bottomCount > 0, "no masked pixels in the lines")
        val top = topError / topCount
        val bottom = bottomError / bottomCount
        assertTrue(top < 2f, "the upper line was filled $top levels off its background")
        assertTrue(bottom < 2f, "the lower line was filled $bottom levels off its background")
    }

    @Test
    fun `the builder reads each line's own background`() {
        val source = page()
        val region = TextRegion(
            id = 0,
            box = RectI(50, 30, 210, 98),
            lines = listOf(
                TextLine(topLine, "TRÊN"),
                TextLine(bottomLine, "DƯỚI"),
            ),
            text = "TRÊN DƯỚI",
        )
        val built = requireNotNull(TextMaskBuilder().build(source, region))
        assertTrue(built.lineTints.size == 2, "expected one tint per line, got ${built.lineTints}")
        val top = built.lineTints[0]
        val bottom = built.lineTints[1]
        assertTrue(Colors.distance(top.argb, light) < 24f, "upper tint ${top.argb} is not the page")
        assertTrue(Colors.distance(bottom.argb, dark) < 24f, "lower tint ${bottom.argb} is not the bubble")
    }
}
