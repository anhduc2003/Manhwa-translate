package com.manhwatranslate.core.translate

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DuplicateTranslationNotesTest {

    private fun region(id: Int, top: Int) = TextRegion(
        id = id,
        box = RectI(100, top, 400, top + 100),
        lines = listOf(TextLine(RectI(100, top, 400, top + 100), "SAMBO KEEPS INCREASING ITS ORDERS")),
        text = "SAMBO KEEPS INCREASING ITS ORDERS",
    )

    @Test
    fun `one sentence drawn in two places is named with both boxes`() {
        val regions = listOf(region(0, 9000), region(1, 12000))
        val translations = listOf(
            RegionTranslation(0, regions[0].text, "Xam-bô cứ tăng đơn hàng trong khi đấy đưa chuyển trả tiền."),
            RegionTranslation(1, regions[1].text, "Xam-bô cứ tăng đơn hàng trong khi đấy đưa chuyển trả tiền."),
        )
        val notes = DuplicateTranslationNotes.find(regions, translations)
        assertEquals(1, notes.size)
        assertTrue(notes.single().contains("[100,9000,400,9100]"), notes.single())
        assertTrue(notes.single().contains("[100,12000,400,12100]"), notes.single())
    }

    @Test
    fun `different sentences and short lines make no note`() {
        val regions = listOf(region(0, 100), region(1, 900))
        val translations = listOf(
            RegionTranslation(0, regions[0].text, "Xam-bô cứ tăng đơn hàng trong khi đấy đưa chuyển trả tiền."),
            RegionTranslation(1, regions[1].text, "Còn bọn mình thì như mấy kẻ để bắt nạt, cứ giao lô tiếp theo."),
        )
        assertTrue(DuplicateTranslationNotes.find(regions, translations).isEmpty())
        val short = listOf(
            RegionTranslation(0, "YEAH", "Ừ."),
            RegionTranslation(1, "YEAH", "Ừ."),
        )
        assertTrue(DuplicateTranslationNotes.find(regions, short).isEmpty())
    }
}
