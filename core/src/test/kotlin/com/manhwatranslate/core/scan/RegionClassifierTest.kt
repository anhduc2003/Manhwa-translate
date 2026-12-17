package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RegionClassifierTest {

    private fun region(text: String, box: RectI = RectI(100, 100, 300, 140)) = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box, text)),
        text = text,
    )

    @Test
    fun `the scan word in a banner is page furniture`() {
        val banner = region("RANGER SCAN", RectI(100, 10, 400, 50))
        assertTrue(CreditFilter.isPageCredit(banner, pageWidth = 800, pageHeight = 1600))
        assertFalse(CreditFilter.isPageCredit(region("scan the area"), 800, 1600))
        assertFalse(
            CreditFilter.isPageCredit(region("SCAN THE AREA", RectI(100, 700, 300, 740)), 800, 1600),
        )
    }

    @Test
    fun `a folio at the page edge is not dialogue`() {
        assertTrue(CreditFilter.isPageNumber(region("20", RectI(20, 1520, 60, 1550)), 800, 1600))
        assertFalse(CreditFilter.isPageNumber(region("20", RectI(20, 700, 60, 730)), 800, 1600))
    }

    @Test
    fun `japanese and korean onomatopoeia are recognised`() {
        assertNotNull(SfxLexicon.match("ワッ", ComicMode.MANGA))
        assertNotNull(SfxLexicon.match("ゴゴゴ", ComicMode.MANGA))
        assertNull(SfxLexicon.match("こんにちは", ComicMode.MANGA))
        assertNotNull(SfxLexicon.match("BAM", ComicMode.MANHWA))
        assertNotNull(SfxLexicon.match("휙", ComicMode.MANHWA))
    }
}
