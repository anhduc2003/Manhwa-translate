package com.manhwatranslate.core.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The names a page is reported in. A reader's header has one line, so the bundled set is named by
 * the role it plays on the page and anything else is named as it is called — that is what makes a
 * page set in a pinned face recognisable at a glance.
 */
class FaceNameTest {

    @Test
    fun `the bundled faces are named by the role they play`() {
        assertEquals("thoại", ManhwaFonts.faceName("fonts/manhwa_sans_regular.ttf"))
        assertEquals("thoại", ManhwaFonts.faceName("fonts/manhwa_sans_bold_italic.ttf"))
        assertEquals("thoại", ManhwaFonts.faceName("fonts/manhwa_sans_black.ttf"))
        assertEquals("kể chuyện", ManhwaFonts.faceName("fonts/manhwa_serif_italic.ttf"))
        assertEquals("tiêu đề", ManhwaFonts.faceName("fonts/manhwa_display.ttf"))
    }

    @Test
    fun `a library face is named as it is called`() {
        val face = FontLibrary.faces.first { it.italic }

        assertEquals(face.displayName, ManhwaFonts.faceName(face.assetPath))
    }

    @Test
    fun `an imported file is named by its file name`() {
        assertEquals("BeVietnamPro-Bold", ManhwaFonts.faceName("/data/user/0/app/files/BeVietnamPro-Bold.ttf"))
    }

    @Test
    fun `a block with no resolved face says so`() {
        assertEquals("không rõ", ManhwaFonts.faceName(null))
    }
}
