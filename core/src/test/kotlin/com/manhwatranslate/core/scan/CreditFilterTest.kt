package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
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

    private fun placed(id: Int, text: String, box: RectI) = TextRegion(
        id = id,
        box = box,
        lines = listOf(TextLine(box, text)),
        text = text,
    )

    @Test
    fun `a short mark stamped over the artwork again and again is not dialogue`() {
        val regions = listOf(
            placed(0, "Staff", RectI(195, 1009, 274, 1037)),
            placed(1, "Staff", RectI(489, 1009, 573, 1040)),
            placed(2, "Staff", RectI(198, 1126, 270, 1151)),
            placed(3, "MASTER.", RectI(135, 6805, 334, 6844)),
        )

        val furniture = CreditFilter.pageFurniture(regions)

        assertEquals(setOf(0, 1, 2), furniture, "a thrice-stamped word is a watermark, one-off dialogue is not")
    }

    @Test
    fun `a mark stamped twice is still lettering`() {
        val regions = listOf(
            placed(0, "No...", RectI(100, 100, 200, 140)),
            placed(1, "No...", RectI(100, 400, 200, 440)),
        )

        assertTrue(CreditFilter.pageFurniture(regions).isEmpty(), "two copies are a page's own repetition")
    }

    @Test
    fun `credits and dialogue on one page keep the dialogue`() {
        val regions = listOf(
            placed(0, "read early on omegascans.org", RectI(104, 1553, 601, 1640)),
            placed(1, "Is this real...?", RectI(140, 3000, 343, 3200)),
        )

        assertEquals(setOf(0), CreditFilter.pageFurniture(regions))
    }
}
