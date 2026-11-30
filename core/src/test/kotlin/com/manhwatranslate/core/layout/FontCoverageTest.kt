package com.manhwatranslate.core.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.text.Normalizer

/**
 * The lettering faces the app ships against the characters the pipeline can actually put on a page.
 *
 * A translation is written by a translator, so the characters it comes back with are not chosen by
 * this app: Vietnamese, digits, ASCII punctuation, and the typographic punctuation a model likes to
 * use (an ellipsis, an em dash, curly quotes). A face without one of those draws a blank box inside
 * a bubble, which is what a real page with an ellipsis in a shout line showed. These tests walk the
 * whole set through the guard that settles the text on what the face can draw, and fail on any
 * character that would still reach the renderer undrawable.
 */
class FontCoverageTest {

    private val fontDir = File("../app/src/main/assets/fonts")

    private fun faceFiles(): List<File> {
        val bundled = fontDir.listFiles().orEmpty()
            .filter { it.isFile && it.extension in setOf("ttf", "otf") }
        val library = File(fontDir, FontLibrary.ASSET_DIR).listFiles().orEmpty().filter { it.isFile }
        return (bundled + library).sorted()
    }

    private fun loader(): (String) -> ByteArray? = { path ->
        File(fontDir, path.substringAfterLast('/')).takeIf { it.isFile }?.readBytes()
    }

    @Test
    fun `the compiled table matches the shipped files`() {
        for (face in ManhwaFonts.families.mapNotNull { family ->
            ManhwaFonts.assetFor(family, heavy = false, italic = false)
        }) {
            val file = File(fontDir, face.substringAfterLast('/'))
            assertTrue(file.isFile, "missing bundled face $face")
            val parsed = GlyphTable.parse(file.readBytes())
            val compiled = BundledFaceGlyphs.rangesFor(file.name)
            assertEquals(parsed, compiled, "BundledFaceGlyphs is stale for ${file.name}: regenerate it")
        }
    }

    @Test
    fun `every bundled face can draw everything the pipeline can emit`() {
        val coverage = FaceCoverage.of(loader())
        val gaps = ArrayList<String>()
        for (file in faceFiles()) {
            val path = "fonts/${file.name}"
            val fitted = coverage.fit(path, PIPELINE_TEXT)
            val ranges = coverage.rangesOf(path) ?: continue
            val missing = fitted.filter { character ->
                !character.isWhitespace() && !inRanges(ranges, character.code)
            }
            if (missing.isNotEmpty()) {
                gaps += "${file.name}: ${missing.toList().distinct().joinToString(" ") { "U+%04X".format(it.code) }}"
            }
        }
        assertTrue(gaps.isEmpty(), "faces would draw a blank box:\n" + gaps.joinToString("\n"))
    }

    @Test
    fun `the display face has no ellipsis and the pipeline sets one it can draw`() {
        val coverage = FaceCoverage.Bundled
        val display = "fonts/manhwa_display.ttf"
        assertFalse(coverage.covers(display, 0x2026), "the display face gained an ellipsis: update the guard")
        assertEquals("thì...", coverage.fit(display, "thì…"))
        assertEquals("Đừng-khoan!", coverage.fit(display, "Đừng—khoan!"))

        val sans = "fonts/manhwa_sans_regular.ttf"
        assertTrue(coverage.covers(sans, 0x2026), "the dialogue face should draw a real ellipsis")
        assertEquals("thì…", coverage.fit(sans, "thì…"))
    }

    @Test
    fun `a character no face can draw never reaches the renderer`() {
        val coverage = FaceCoverage.of(loader())
        val sample = (0x20..0x2FFF).map { it.toChar() }.joinToString("") +
            "\u4E00\u4E01\uAC00\uD55C\u1F600"
        val failures = ArrayList<String>()
        for (file in faceFiles()) {
            val path = "fonts/${file.name}"
            val ranges = coverage.rangesOf(path) ?: continue
            val fitted = coverage.fit(path, sample)
            val missing = fitted.filter { !it.isWhitespace() && !inRanges(ranges, it.code) }
            if (missing.isNotEmpty()) {
                failures += "${file.name}: ${missing.toList().distinct().take(8).joinToString(" ") { "U+%04X".format(it.code) }}"
            }
        }
        assertTrue(failures.isEmpty(), "undrawable characters survived the guard:\n" + failures.joinToString("\n"))
    }

    @Test
    fun `text a face can draw is left exactly as it was written`() {
        val coverage = FaceCoverage.Bundled
        val text = "Cậu định giả vờ không hứng thú nữa à, Jiyoung-ssi? (45%)"
        assertEquals(text, coverage.fit("fonts/manhwa_sans_bold.ttf", text))
    }

    @Test
    fun `a face nothing is known about is left alone`() {
        val coverage = FaceCoverage.Bundled
        assertEquals("thì…", coverage.fit("fonts/unknown_face.ttf", "thì…"))
        assertEquals("thì…", coverage.fit(null, "thì…"))
    }

    private fun inRanges(ranges: List<IntRange>, codepoint: Int): Boolean =
        ranges.any { codepoint in it }

    private companion object {

        /**
         * What the pipeline can be asked to draw: every Vietnamese syllable letter, both cases,
         * ASCII, and the typographic punctuation a translator emits.
         */
        val PIPELINE_TEXT: String = buildString {
            val bases = "aăâeêioôơuưy"
            val tones = arrayOf("", "\u0300", "\u0301", "\u0309", "\u0303", "\u0323")
            for (base in bases) {
                for (tone in tones) {
                    val letter = Normalizer.normalize("$base$tone", Normalizer.Form.NFC)
                    append(letter).append(letter.uppercase())
                }
            }
            append("bcdđghklmnpqrstvx")
            append("BCDĐGHKLMNPQRSTVX")
            append((0x20..0x7E).map { it.toChar() }.joinToString(""))
            append("…—–‒―‘’‚“”„«»‹›•·°′″©®™×÷±\u00A0\u00AD")
        }
    }
}
