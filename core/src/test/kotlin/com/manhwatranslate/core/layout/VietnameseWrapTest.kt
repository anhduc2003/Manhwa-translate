package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Vietnamese line breaking: a syllable with a diacritic is one unbreakable thing, closing
 * punctuation stays with the word before it, and a hyphen only appears when a word has nowhere
 * left to go.
 */
class VietnameseWrapTest {

    private val measurer = FakeMonospaceMeasurer()
    private val engine = TextLayoutEngine(measurer)

    private fun syllables(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

    @Test
    fun `a syllable carrying diacritics is never cut in half`() {
        val text = "Nguyễn nghiêng người nhìn chuyện đã qua"
        for (width in listOf(70f, 90f, 110f, 140f, 180f)) {
            val lines = engine.wrap(text, 10f, width)
            val joined = lines.joinToString(" ") { it.trim() }
            assertEquals(syllables(text), syllables(joined), "words changed at width $width")
            for (line in lines) {
                assertFalse(line.endsWith("-"), "a Vietnamese word was hyphenated at width $width: $line")
            }
        }
    }

    @Test
    fun `closing punctuation never starts a line`() {
        val text = "Tôi không biết, nhưng mà có lẽ, chuyện đó không quan trọng!"
        for (width in listOf(60f, 80f, 100f, 130f)) {
            val lines = engine.wrap(text, 10f, width)
            for (line in lines) {
                assertFalse(line.trimStart().startsWith(","), "comma started a line at width $width: $lines")
                assertFalse(line.trimStart().startsWith("!"), "bang started a line at width $width: $lines")
            }
            assertEquals(syllables(text).joinToString(" "), syllables(lines.joinToString(" ")).joinToString(" "))
        }
    }

    @Test
    fun `an opening quote never ends a line and a closing one never starts it`() {
        val text = "Anh ấy nói “đi thôi” rồi bỏ đi"
        for (width in listOf(60f, 70f, 90f, 120f)) {
            val lines = engine.wrap(text, 10f, width)
            val joined = lines.joinToString(" ")
            assertTrue(joined.contains("“") && joined.contains("”"), "quotes vanished at width $width: $lines")
            assertEquals(syllables(text), syllables(joined), "words changed at width $width")
            for (line in lines) {
                assertFalse(line.trimEnd().endsWith("“"), "line ended on an opening quote at width $width: $lines")
                assertFalse(line.trimStart().startsWith("”"), "line started on a closing quote at width $width: $lines")
            }
        }
    }

    @Test
    fun `only a word no line can hold is broken with a hyphen`() {
        val box = RectI(0, 0, 90, 220)
        val vietnamese = engine.layout("Nguyễn nghiêng người nhìn về phía chân trời", box, LayoutStyle(maxTextSizePx = 30f))
        assertTrue(vietnamese.lines.none { it.endsWith("-") }, "no hyphen should be needed: ${vietnamese.lines}")

        val longWord = engine.layout(
            "Hãy đọc Supercalifragilisticexpialidocious ngay",
            box,
            LayoutStyle(maxTextSizePx = 30f, minTextSizePx = 12f),
        )
        assertTrue(longWord.lines.any { it.contains("Supercalifragilisticexpialidocious") || it.endsWith("-") })
        for (line in longWord.lines) {
            assertTrue(measurer.measureWidth(line, longWord.textSizePx, longWord.font) <= longWord.availableWidth + 0.5f)
        }
    }

    @Test
    fun `the same text and box always lay out the same way`() {
        val box = RectI(0, 0, 220, 160)
        val text = "Chuyện này thật sự rất quan trọng, đừng bỏ qua nó."
        val first = engine.layout(text, box, LayoutStyle(maxTextSizePx = 26f))
        val second = engine.layout(text, box, LayoutStyle(maxTextSizePx = 26f))
        assertEquals(first.lines, second.lines)
        assertEquals(first.textSizePx, second.textSizePx, 0f)
    }

    @Test
    fun `CJK text still breaks between characters`() {
        val lines = engine.wrap("この門は百年も閉ざされている", 10f, 30f)
        assertTrue(lines.size >= 3, "expected several lines, got $lines")
        assertEquals("この門は百年も閉ざされている", lines.joinToString(""))
    }
}
