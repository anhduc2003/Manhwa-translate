package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.erase.StylizedLetteringMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StylizedTitleFillTest {

    private val pageWidth = 720
    private val pageHeight = 600
    private val lineBoxes = listOf(
        RectI(120, 210, 610, 260),
        RectI(80, 262, 640, 312),
        RectI(200, 314, 520, 364),
    )
    private val titleBox = RectI(80, 210, 640, 364)

    /** A pink gradient banner with a white-outlined red title, like the chapter title cards. */
    private fun bannerWithTitle(): ArgbImage {
        val glyph = Array(pageWidth) { BooleanArray(pageHeight) }
        for (line in lineBoxes) {
            for (y in line.top until line.bottom) {
                for (x in line.left until line.right) {
                    val column = x - line.left
                    val row = y - line.top
                    if (column / 12 % 2 == 0 && row >= 4 && row < line.height - 4) {
                        glyph[x][y] = true
                    }
                }
            }
        }
        val glyphEdge = Array(pageWidth) { x ->
            BooleanArray(pageHeight) { y ->
                if (glyph[x][y]) return@BooleanArray false
                var near = false
                for (dy in -3..3) {
                    for (dx in -3..3) {
                        val nx = x + dx
                        val ny = y + dy
                        if (nx in 0 until pageWidth && ny in 0 until pageHeight && glyph[nx][ny]) near = true
                    }
                }
                near
            }
        }
        val pixels = IntArray(pageWidth * pageHeight) { index ->
            val x = index % pageWidth
            val y = index / pageWidth
            when {
                glyph[x][y] -> Colors.opaque(238, 24, 68)
                glyphEdge[x][y] -> Colors.opaque(255, 255, 255)
                else -> {
                    val t = y.toFloat() / (pageHeight - 1)
                    Colors.opaque(
                        255,
                        (170 + 68 * t).toInt().coerceIn(0, 255),
                        (187 + 45 * t).toInt().coerceIn(0, 255),
                    )
                }
            }
        }
        return ArgbImage(pageWidth, pageHeight, pixels)
    }

    private fun region(): TextRegion = TextRegion(
        id = 0,
        box = titleBox,
        lines = listOf(
            TextLine(lineBoxes[0], "MIGHT BE THE FIRST"),
            TextLine(lineBoxes[1], "GUY TO EVER SLEEP WITH"),
            TextLine(lineBoxes[2], "NAYOUNG...?"),
        ),
        text = "MIGHT BE THE FIRST GUY TO EVER SLEEP WITH NAYOUNG...?",
    )

    @Test
    fun `stylized lettering mask covers red core and white outline inside a clean margin`() {
        val image = bannerWithTitle()
        val built = StylizedLetteringMask.build(image, region())
        assertNotNull(built)
        val mask = built!!
        val bounds = titleBox.expanded(42)
        assertEquals(bounds.left, mask.left)
        assertEquals(bounds.top, mask.top)
        assertEquals(bounds.width, mask.width)
        assertEquals(bounds.height, mask.height)
        assertTrue(mask.at(124 - mask.left, 220 - mask.top))
        assertTrue(mask.at(130 - mask.left, 220 - mask.top))
        assertTrue(mask.markedCount() > 20_000)
        val ink = mask.inkArgb
        assertTrue(Colors.red(ink) > Colors.green(ink) + 100)
        assertTrue(Colors.green(mask.backgroundArgb) > Colors.green(ink))
    }

    @Test
    fun `plain painted gradient without lettering is not treated as stylized title`() {
        val image = ArgbImage(
            pageWidth,
            pageHeight,
            IntArray(pageWidth * pageHeight) { index ->
                val y = index / pageWidth
                val t = y.toFloat() / (pageHeight - 1)
                Colors.opaque(255, (170 + 60 * t).toInt(), (185 + 45 * t).toInt())
            },
        )
        assertNull(StylizedLetteringMask.build(image, region()))
    }

    @Test
    fun `stylized title is erased cleanly and the painted background is rebuilt`() {
        val source = bannerWithTitle()
        val built = StylizedLetteringMask.build(source, region())
        assertNotNull(built)
        val mask = built!!
        val output = source.copy()
        fillStylizedBackground(output, mask, titleBox)

        var redInk = 0
        var whiteOutline = 0
        for (y in titleBox.top until titleBox.bottom) {
            for (x in titleBox.left until titleBox.right) {
                val pixel = output.get(x, y)
                val r = Colors.red(pixel)
                val g = Colors.green(pixel)
                val b = Colors.blue(pixel)
                val lum = Colors.luminance(pixel)
                if (r - maxOf(g, b) > 100 && lum < 170f) redInk++
                if (lum >= 250f && maxOf(r, g, b) - minOf(r, g, b) <= 10) whiteOutline++
            }
        }
        assertEquals(0, redInk, "title ink must be gone")
        assertEquals(0, whiteOutline, "white lettering outline must be gone")

        val filled = output.get(124, 220)
        assertTrue(Colors.red(filled) > 230 && Colors.green(filled) > 160 && Colors.blue(filled) > 160)
        assertEquals(source.get(10, 300), output.get(10, 300))
        assertEquals(source.get(700, 300), output.get(700, 300))
        assertEquals(source.get(360, 100), output.get(360, 100))
        assertFalse(mask.markedCount() == 0)
    }
}
