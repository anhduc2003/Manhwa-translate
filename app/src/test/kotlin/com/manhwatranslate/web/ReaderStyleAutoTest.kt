package com.manhwatranslate.web

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderStyleAutoTest {

    @Test
    fun `only artwork without an explicit size gets height auto`() {
        val css = ReaderStyle.css(dark = false)

        assertTrue(css.contains("img:not([width]):not([height]){height:auto!important;}"))
        assertFalse(css.contains("img,canvas,video,svg{max-width:100%!important;height:auto!important;"))
    }

    @Test
    fun `the reader still caps every image to the reading column`() {
        val css = ReaderStyle.css(dark = true)

        assertTrue(css.contains("img,canvas,video,svg{max-width:100%!important;border-radius:14px!important;}"))
    }
}
