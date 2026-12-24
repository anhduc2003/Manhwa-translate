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
    fun `a group that names itself in one word is page furniture`() {
        // Real banners write the group as a single word, so the scan word is a suffix of it. These
        // three were read as dialogue on a real chapter and redrawn in the translation's face.
        assertTrue(CreditFilter.isPageCredit(region("MEGASCANS"), pageWidth = 720, pageHeight = 14833))
        assertTrue(CreditFilter.isPageCredit(region("OMEGASCANS"), pageWidth = 720, pageHeight = 14833))
        assertTrue(CreditFilter.isPageCredit(region("REAPERSCANS"), pageWidth = 720, pageHeight = 14833))
        assertTrue(CreditFilter.isPageCredit(region("discordgg/omegascans")))
        // The bottom banner runs the domain together with the group name; OCR read it as one word.
        assertTrue(CreditFilter.isPageCredit(region("ON OMEGASCANSORG"), pageWidth = 720, pageHeight = 14833))
        // A mid-strip watermark loses its dot and reads as two lowercase words.
        assertTrue(CreditFilter.isPageCredit(region("omegascans org"), pageWidth = 720, pageHeight = 14833))
        // OCR drops the O of ORG and reads it as D on a mid-strip watermark.
        assertTrue(CreditFilter.isPageCredit(region("DMEGASCANS DRG"), pageWidth = 720, pageHeight = 14833))
        assertTrue(CreditFilter.isPageCredit(region("@ WWW.DMEGASCANS DRG"), pageWidth = 720, pageHeight = 14833))
    }

    @Test
    fun `a card slot word is page furniture`() {
        // The title card of a real chapter prints "Staff" beside TL, PR, ED and QC; the decorative
        // face made OCR read two of the four as "Stafr" and "StafF". All four were translated and
        // drawn over the card.
        assertTrue(CreditFilter.isPageCredit(region("Staff")))
        assertTrue(CreditFilter.isPageCredit(region("Stafr")))
        assertTrue(CreditFilter.isPageCredit(region("StafF")))
        assertTrue(CreditFilter.isPageCredit(region("CREDITS")))
        assertFalse(CreditFilter.isPageCredit(region("STUFF")))
        assertFalse(CreditFilter.isPageCredit(region("I STAFF THE COUNTER")))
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
        assertTrue(CreditFilter.isPageCredit(region("WE'RE RECRUITIN ING!")))
        assertTrue(CreditFilter.isPageCredit(region("KOREAN TRANSLATOR (NO MTL) - [PAID]")))
        assertTrue(CreditFilter.isPageCredit(region("MANGA SFX LETTERER (DO NOT USE FONTS) - [PAID]")))
        assertTrue(CreditFilter.isPageCredit(region("(DONOT USE FONTS) - [PAID]")))
        assertTrue(CreditFilter.isPageCredit(region("(NO MTL) - [PAID]")))
        assertTrue(CreditFilter.isPageCredit(region("JOIN OUR DISCORD FOR MORE INFO: DISCORD,GG/OSCOM")))
        // Mixed-case promo banners and the "other series" strip on a real chapter's last page.
        assertTrue(CreditFilter.isPageCredit(region("DO YOU WANT TO READ CHAPTERS EARLY?")))
        assertTrue(CreditFilter.isPageCredit(region("YOU CAN READ CHAPTERS EARLY BY SUPPORTING US ON OUR WEBSITE!")))
        assertTrue(CreditFilter.isPageCredit(region("R SERIES WE D0")))
        assertTrue(CreditFilter.isPageCredit(region("DTHER SERIE ERIES WE D0! / - x")))
        // The credit card prints roles beside the artist's name, separated by pipes.
        assertTrue(CreditFilter.isPageCredit(region("AUTHOR | SEXYBEAM")))
        assertTrue(
            CreditFilter.isPageCredit(
                region(
                    "AUTHOR | SEXYBEAM ILLUSTRATION | PERVERTING BACKGROUND | IROK " +
                        "COLOR / SODA TYPESETTING | SIKJA",
                ),
            ),
        )
        assertTrue(
            CreditFilter.isPageCredit(
                region("KOREAN TRANSLATOR (NO MANGA SFX LETTERER (DONOT USEFONIS) - [PAID]"),
            ),
        )
    }

    @Test
    fun `dialogue that sounds like an advert is still dialogue`() {
        assertFalse(CreditFilter.isPageCredit(region("I PAID MONEY?")))
        assertFalse(CreditFilter.isPageCredit(region("JOIN ME IN THE CAR.")))
        assertFalse(CreditFilter.isPageCredit(region("READ THE ROOM.")))
        assertFalse(CreditFilter.isPageCredit(region("BULLSHIT.")))
        assertFalse(CreditFilter.isPageCredit(region("COLOR AND STORY")))
        assertFalse(CreditFilter.isPageCredit(region("ORIGINAL STORY")))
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
