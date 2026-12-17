package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextPart
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RubyFilterTest {

    private fun region(vararg lines: TextLine): TextRegion {
        val box = lines.map { it.box }.reduce { left, right -> left.union(right) }
        return TextRegion(0, box, lines.toList(), lines.joinToString("") { it.text })
    }

    @Test
    fun `a small kana part beside kanji is removed from the translated text`() {
        val kanji = TextPart(RectI(100, 100, 140, 220), "残った")
        val ruby = TextPart(RectI(142, 110, 154, 150), "のこ")
        val line = TextLine(
            box = RectI(100, 100, 154, 220),
            text = "残ったのこ",
            parts = listOf(kanji, ruby),
        )

        val refined = RubyFilter.refine(region(line))

        assertEquals("残った", refined.text)
        assertEquals(1, refined.ruby.size)
        assertEquals(RectI(142, 110, 154, 150), refined.ruby.first().box)
    }

    @Test
    fun `a ruby line returned on its own is removed and kept for erasing`() {
        val main = TextLine(RectI(100, 100, 140, 220), "残った")
        val ruby = TextLine(RectI(142, 110, 154, 150), "のこ")

        val refined = RubyFilter.refine(region(main, ruby))

        assertEquals("残った", refined.text)
        assertEquals(1, refined.lines.size)
        assertEquals(1, refined.ruby.size)
    }

    @Test
    fun `several ruby lines still compare against the main line height`() {
        val main = TextLine(RectI(100, 100, 140, 220), "残った")
        val first = TextLine(RectI(142, 110, 154, 150), "のこ")
        val second = TextLine(RectI(142, 170, 154, 210), "のこ")

        val refined = RubyFilter.refine(region(main, first, second))

        assertEquals("残った", refined.text)
        assertEquals(1, refined.lines.size)
        assertEquals(2, refined.ruby.size)
    }

    @Test
    fun `a short shout on its own is dialogue, not ruby`() {
        val main = TextLine(RectI(100, 100, 140, 220), "残った")
        val shout = TextLine(RectI(160, 120, 180, 200), "えっ")

        val refined = RubyFilter.refine(region(main, shout))

        assertEquals(2, refined.lines.size)
        assertTrue(refined.ruby.isEmpty())
        assertTrue(refined.text.contains("えっ"))
    }

    @Test
    fun `a separated furigana block inside the bubble is absorbed, not translated`() {
        val main = region(
            TextLine(RectI(100, 100, 160, 220), "残った"),
            TextLine(RectI(70, 100, 100, 220), "二流"),
        )
        val ruby = region(TextLine(RectI(130, 110, 142, 150), "のこ"))

        val absorbed = RubyFilter.absorbFragments(listOf(main, ruby))

        assertEquals(1, absorbed.size)
        assertEquals(1, absorbed.first().ruby.size)
        assertEquals("のこ", absorbed.first().ruby.first().text)
    }

    @Test
    fun `a separate short bubble is not mistaken for furigana`() {
        val main = region(TextLine(RectI(100, 100, 160, 220), "残った"))
        val shout = region(TextLine(RectI(300, 120, 340, 200), "えっ"))

        val absorbed = RubyFilter.absorbFragments(listOf(main, shout))

        assertEquals(2, absorbed.size)
    }

    @Test
    fun `a non-Japanese page is left untouched`() {
        val line = TextLine(RectI(100, 100, 300, 140), "Hello there")
        val original = region(line)
        assertEquals(original, RubyFilter.refine(original))
    }
}
