package com.manhwatranslate.core.render

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.layout.TextLayoutEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RenderPaletteTest {

    private val layout = TextLayoutEngine(FakeMonospaceMeasurer()).layout("Xin chào", RectI(10, 10, 90, 50))

    private fun page(color: Int) = ArgbImage(100, 60, IntArray(100 * 60) { color })

    @Test
    fun `dark bubbles get light text`() {
        val palette = RenderPalette.forBlock(page(0xFF15151B.toInt()), layout, RenderStyle(), originalTextColorArgb = 0)

        assertEquals(0xFFF6F6F6.toInt(), palette.text)
    }

    @Test
    fun `white bubbles keep the configured dark text`() {
        val style = RenderStyle()
        val palette = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, style, originalTextColorArgb = 0)

        assertEquals(style.textColor, palette.text)
    }

    @Test
    fun `vivid lettering keeps its own color on a plain bubble`() {
        val red = 0xFFC82020.toInt()
        val palette = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), originalTextColorArgb = red)

        assertEquals(red, palette.text)
    }

    @Test
    fun `a line keeps the block color unless its own ink is vivid`() {
        val block = RenderPalette.forBlock(page(0xFFFFFFFF.toInt()), layout, RenderStyle(), originalTextColorArgb = 0)
        val blue = 0xFF1F3FD0.toInt()

        assertEquals(block, RenderPalette.forLine(block, RenderStyle(), 0xFF202020.toInt()))
        assertEquals(blue, RenderPalette.forLine(block, RenderStyle(), blue).text)
    }
}
