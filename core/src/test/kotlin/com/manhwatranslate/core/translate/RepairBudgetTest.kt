package com.manhwatranslate.core.translate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RepairBudgetTest {

    @Test
    fun `a budget follows the page across its batches`() {
        val budget = RepairBudget()
        val page = TranslationContext(pageIndex = 1, sourceLines = listOf("a", "b", "c"))
        assertEquals(3, budget.remaining(page, limit = 3))

        budget.record(page, used = 2)
        assertEquals(1, budget.remaining(page, limit = 3))

        budget.record(page, used = 2)
        assertEquals(0, budget.remaining(page, limit = 3))
    }

    @Test
    fun `another page starts with the full budget`() {
        val budget = RepairBudget()
        val first = TranslationContext(pageIndex = 1)
        val second = TranslationContext(pageIndex = 2)
        budget.record(first, used = 3)

        assertEquals(0, budget.remaining(first, limit = 3))
        assertEquals(3, budget.remaining(second, limit = 3))
    }
}
