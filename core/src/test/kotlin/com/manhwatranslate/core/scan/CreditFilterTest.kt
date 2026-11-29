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

    @Test
    fun `dialogue is not page furniture`() {
        assertFalse(CreditFilter.isPageCredit(region("What is this...!")))
        assertFalse(CreditFilter.isPageCredit(region("I kept waiting for you to call.")))
        assertFalse(CreditFilter.isPageCredit(region("read")))
    }
}
