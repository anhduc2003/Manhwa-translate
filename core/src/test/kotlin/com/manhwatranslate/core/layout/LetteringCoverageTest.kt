package com.manhwatranslate.core.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Which faces may be offered to a reader at all.
 *
 * The library is a pack of English display faces, and some of them cannot draw a Vietnamese page:
 * no digits, no quotes. The pipeline's coverage guard turns those characters into the closest one
 * the face can draw, which is right as a last resort and wrong as a surprise — so a face that
 * cannot draw the letters is never offered, and one that only lacks digits or punctuation is
 * offered with the gap named.
 */
class LetteringCoverageTest {

    private val fontDir = File("../app/src/main/assets/fonts")

    private fun loader(): (String) -> ByteArray? = { path ->
        File(fontDir, "library/${path.substringAfterLast('/')}").takeIf { it.isFile }?.readBytes()
    }

    private fun coverage(): FaceCoverage = FaceCoverage.of(loader())

    @Test
    fun `a face that draws everything has no gap and no warning`() {
        val gap = LetteringCoverage.check { true }

        assertTrue(gap.usable)
        assertFalse(gap.needsWarning)
    }

    @Test
    fun `a face without digits is usable but says so`() {
        val gap = LetteringCoverage.check { it !in LetteringCoverage.digits }

        assertTrue(gap.usable, "a page without digits is still a readable page")
        assertTrue(gap.needsWarning, "the reader has to know their numbers will be replaced")
        assertEquals(LetteringCoverage.digits, gap.missingDigits)
        assertEquals("", gap.missingPunctuation)
    }

    @Test
    fun `a face without the quotes is usable but says so`() {
        val gap = LetteringCoverage.check { it != '"' && it != '\'' }

        assertTrue(gap.usable)
        assertTrue(gap.needsWarning)
        assertEquals("'\"", gap.missingPunctuation)
    }

    @Test
    fun `a face that cannot draw Vietnamese letters is not offered`() {
        val gap = LetteringCoverage.check { it in "abcdefghijklmnopqrstuvwxyz?" }

        assertFalse(gap.usable, "a face with no accented letters cannot letter this app's pages")
        assertTrue(gap.missingLetters.contains('ă'))
        assertTrue(gap.missingLetters.contains('ự'))
    }

    @Test
    fun `every face the picker offers can draw a Vietnamese page`() {
        val coverage = coverage()
        val offered = FontLibrary.faces.map { face -> face to LetteringCoverage.check(coverage, face.assetPath) }

        for ((face, gap) in offered.filter { it.second.usable }) {
            assertEquals("", gap.missingLetters, "${face.file} was offered but cannot draw: ${gap.missingLetters}")
        }
    }

    @Test
    fun `the library faces with holes in them are named, not hidden`() {
        val coverage = coverage()
        val warned = FontLibrary.faces
            .map { face -> face.file to LetteringCoverage.check(coverage, face.assetPath) }
            .filter { it.second.needsWarning }

        assertTrue(warned.isNotEmpty(), "the library is known to hold faces without digits or quotes")
        for ((file, gap) in warned) {
            assertEquals("", gap.missingLetters, "$file should still be offered with a warning")
            assertTrue(
                gap.missingDigits.isNotEmpty() || gap.missingPunctuation.isNotEmpty(),
                "$file reports a warning but names nothing missing",
            )
        }
    }
}
