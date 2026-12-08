package com.manhwatranslate.core.translate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GlossarySheetTest {

    @Test
    fun `all three separators and comments are understood`() {
        val terms = GlossarySheet.parse(
            """
            # tên nhân vật
            Kang Min-ho = Kang Min-ho
            게이트 -> Cổng
            마수 => Ma thú
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                GlossaryTerm("Kang Min-ho", "Kang Min-ho"),
                GlossaryTerm("게이트", "Cổng"),
                GlossaryTerm("마수", "Ma thú"),
            ),
            terms,
        )
    }

    @Test
    fun `the longest source wins over a shorter rule it contains`() {
        val terms = GlossarySheet.parse("Luffy = Luffy\nLuffy Gear 5 = Luffy Bánh Răng 5")
        assertEquals(
            "Luffy Bánh Răng 5 đã thức tỉnh.",
            GlossarySheet.apply("Luffy Gear 5 đã thức tỉnh.", terms),
        )
    }

    @Test
    fun `a replacement is never fed into the next rule`() {
        val terms = GlossarySheet.parse("A = B\nB = C")
        assertEquals("B", GlossarySheet.apply("A", terms))
    }

    @Test
    fun `a term only matches whole words`() {
        val terms = GlossarySheet.parse("King = Vua")
        assertEquals("Kingdom of the Vua", GlossarySheet.apply("Kingdom of the King", terms))
        assertEquals("Vua of the Kingdom", GlossarySheet.apply("King of the Kingdom", terms))
    }

    @Test
    fun `blank and malformed lines are dropped`() {
        assertTrue(GlossarySheet.parse("không có dấu phân cách\n= thiếu nguồn\nnguồn =").isEmpty())
        assertTrue(GlossarySheet.parse("").isEmpty())
    }
}
