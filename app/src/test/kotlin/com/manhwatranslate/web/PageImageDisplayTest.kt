package com.manhwatranslate.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PageImageDisplayTest {

    @Test
    fun `a strip is measured in the device pixels the WebView paints it at`() {
        // A 368 CSS-pixel column on a 2.75x phone is 1012 real pixels wide.
        val image = PageImage(index = 0, src = "https://site.test/page.jpg", width = 368, height = 900, dpr = 2.75f)
        assertEquals(1012, image.displayWidthPx())
    }

    @Test
    fun `a scan that did not report a dpr is treated as one CSS pixel per pixel`() {
        val image = PageImage(index = 0, src = "https://site.test/page.jpg", width = 400, height = 900)
        assertEquals(400, image.displayWidthPx())
    }

    @Test
    fun `an unknown layout width asks for nothing`() {
        val image = PageImage(index = 0, src = "https://site.test/page.jpg", width = 0, height = 0, dpr = 3f)
        assertEquals(0, image.displayWidthPx())
    }

    @Test
    fun `an absurd dpr from the page cannot blow up the pixel budget`() {
        val image = PageImage(index = 0, src = "https://site.test/page.jpg", width = 400, height = 900, dpr = 12f)
        assertEquals(400 * 4, image.displayWidthPx())
    }
}
