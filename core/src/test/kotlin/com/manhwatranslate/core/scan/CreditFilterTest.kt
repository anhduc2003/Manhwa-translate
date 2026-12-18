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
    fun `the last strip's outro is page furniture`() {
        // The lines a real chapter ends on, taken from chapter 113 of Moby Dick: they sit on the
        // artwork and translating them painted a Vietnamese block over the artist's last panel.
        assertTrue(CreditFilter.isPageCredit(region("JOIN OUR DISCORD SERVER")))
        assertTrue(CreditFilter.isPageCredit(region("TO READ CHAPTERS EARLY HERE:")))
        assertTrue(CreditFilter.isPageCredit(region("WE'RE RECRUITING!")))
        assertTrue(CreditFilter.isPageCredit(region("KOREAN TRANSLATOR (NO MTL) - [PAID]")))
        assertTrue(CreditFilter.isPageCredit(region("MANGA SFX LETTERER (DO NOT USE FONTS) - [PAID]")))
        assertTrue(CreditFilter.isPageCredit(region("JOIN OUR DISCORD FOR MORE INFO: DISCORD,GG/OSCOM")))
    }

    @Test
    fun `dialogue that sounds like an advert is still dialogue`() {
        assertFalse(CreditFilter.isPageCredit(region("I PAID MONEY?")))
        assertFalse(CreditFilter.isPageCredit(region("JOIN ME IN THE CAR.")))
        assertFalse(CreditFilter.isPageCredit(region("READ THE ROOM.")))
        assertFalse(CreditFilter.isPageCredit(region("BULLSHIT.")))
    }

    @Test
    fun `dialogue is not page furniture`() {
        assertFalse(CreditFilter.isPageCredit(region("What is this...!")))
        assertFalse(CreditFilter.isPageCredit(region("I kept waiting for you to call.")))
        assertFalse(CreditFilter.isPageCredit(region("read")))
    }

    @Test
    fun `a sentence ending before a domain-looking word is dialogue`() {
        // "ME." and "TV." are the end of a sentence, not a domain: the full stop was read as a dot
        // and the next word as a top-level domain, so the line was skipped as page furniture
        // instead of translated.
        assertFalse(CreditFilter.isPageCredit(region("STAY WITH ME. ME AND YOU")))
        assertFalse(CreditFilter.isPageCredit(region("I SAW IT ON TV. APP ART")))
    }
}
