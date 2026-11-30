package com.manhwatranslate.core.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The one line a page reports its faces in. These are the three pages a field report can be:
 * one the app lettered itself, one a reader pinned a face on, and one that mixed them.
 */
class FaceTallyTest {

    private fun sans(weight: FontWeightLevel = FontWeightLevel.BOLD) =
        ManhwaFonts.assetFor(FontFamilyKind.SANS, weight, italic = false)

    private val display = ManhwaFonts.assetFor(FontFamilyKind.CONDENSED, heavy = true, italic = false)

    @Test
    fun `a page the app lettered itself names the role, not the file`() {
        val faces = List(18) { sans() }

        assertEquals("thoại ×18", ManhwaFonts.faceTally(faces))
    }

    @Test
    fun `a page with a pinned face names that face`() {
        val pinned = FontLibrary.faces.first { it.italic }

        assertEquals("${pinned.displayName} ×18", ManhwaFonts.faceTally(List(18) { pinned.assetPath }))
    }

    @Test
    fun `a mixed page is grouped and counted, most common first`() {
        val pinned = FontLibrary.faces.first { it.italic }.assetPath
        val faces = List(14) { sans() } + List(3) { display } + listOf(pinned)

        assertEquals("thoại ×14, tiêu đề ×3, ${ManhwaFonts.faceName(pinned)} ×1", ManhwaFonts.faceTally(faces))
    }

    @Test
    fun `a page with nothing drawn reports nothing`() {
        assertEquals("", ManhwaFonts.faceTally(emptyList()))
    }
}
