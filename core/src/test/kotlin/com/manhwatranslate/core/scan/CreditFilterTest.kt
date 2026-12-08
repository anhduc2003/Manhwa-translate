package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CreditFilterTest {

    private fun region(text: String) = TextRegion(
        id = 0,
        box = RectI(10, 10, 300, 60),
        lines = listOf(TextLine(RectI(10, 10, 300, 60), text)),
        text = text,
    )

    @Test
    fun `a site address is page furniture`() {
        assertTrue(CreditFilter.isPageCredit(region("discord.gg/omegascans")))
        assertTrue(CreditFilter.isPageCredit(region("READ EARLY ON OMEGASCANS.ORG")))
        assertTrue(CreditFilter.isPageCredit(region("www.example.com")))
    }

    @Test
    fun `scanlation credits are page furniture`() {
        assertTrue(CreditFilter.isPageCredit(region("translated by midnight scans")))
        assertTrue(CreditFilter.isPageCredit(region("proofreader and typesetter credits")))
    }

    private fun band(text: String, top: Int, bottom: Int) = TextRegion(
        id = 0,
        box = RectI(60, top, 520, bottom),
        lines = listOf(TextLine(RectI(60, top, 520, bottom), text)),
        text = text,
    )

    @Test
    fun `a one-word team signature at the top of a strip is page furniture`() {
        assertTrue(CreditFilter.isPageCredit(band("OMEGASCANS", 120, 150), 720, 12_000))
        assertTrue(CreditFilter.isPageCredit(band("AMEGA SCANS", 140, 170), 720, 12_000))
        assertTrue(CreditFilter.isPageCredit(band("Staff", 900, 930), 720, 12_000))
    }

    @Test
    fun `dialogue in the strip's edge band stays dialogue`() {
        assertFalse(CreditFilter.isPageCredit(band("WHAT IS THIS?!", 120, 170), 720, 12_000))
        assertFalse(CreditFilter.isPageCredit(band("STAFF MEETING TODAY", 6_000, 6_060), 720, 12_000))
    }

    @Test
    fun `dialogue is not page furniture`() {
        assertFalse(CreditFilter.isPageCredit(region("What is this...!")))
        assertFalse(CreditFilter.isPageCredit(region("I kept waiting for you to call.")))
        assertFalse(CreditFilter.isPageCredit(region("read")))
    }
}
