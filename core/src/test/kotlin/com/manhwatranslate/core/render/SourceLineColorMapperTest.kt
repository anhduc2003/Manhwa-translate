package com.manhwatranslate.core.render

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SourceLineColorMapperTest {

    @Test
    fun `maps source emphasis from first through last translated line`() {
        val blue = 0xFF315A99.toInt()
        val black = 0xFF101010.toInt()

        assertEquals(
            listOf(blue, black, black),
            SourceLineColorMapper.map(listOf(blue, blue, black, black), targetLineCount = 3),
        )
    }

    @Test
    fun `near-identical source colors are drawn as one color`() {
        val red = 0xFFD02020.toInt()
        val nearRed = 0xFFC83030.toInt()

        assertEquals(
            List(3) { red },
            SourceLineColorMapper.map(listOf(red, nearRed, red, nearRed), targetLineCount = 3),
        )
    }

    @Test
    fun `repeats one source color across translated lines`() {
        val blue = 0xFF315A99.toInt()
        assertEquals(List(4) { blue }, SourceLineColorMapper.map(listOf(blue), targetLineCount = 4))
    }
}
