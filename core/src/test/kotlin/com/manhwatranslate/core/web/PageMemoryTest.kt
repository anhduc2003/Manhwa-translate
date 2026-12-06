package com.manhwatranslate.core.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The web reader is killed mid-chapter when it starts more strips than the buffers they hold fit
 * in the heap. These are the numbers that keep it from doing that: what one page costs, what the
 * budget may spend, and how large a page is allowed to be on the heap it runs on.
 */
class PageMemoryTest {

    private val mb = 1024L * 1024L
    private val heap512 = 512 * mb
    private val heap256 = 256 * mb

    @Test
    fun `one page costs its buffers, not its megapixels`() {
        // Measured on the pipeline: one 8.5 MP strip peaks around 260 MB of used heap, of which
        // ~195 MB is the buffers this counts.
        val reading = PageMemory.readingMb(8_500_000)
        assertEquals(195, reading)
        assertTrue(reading in 180..230, "one 8.5 MP strip counted $reading MB of buffers")

        val waiting = PageMemory.waitingMb(8_500_000)
        assertEquals(98, waiting)
        assertTrue(
            waiting < reading / 1.6f,
            "a page waiting on the network holds half the buffers it needs to read ($waiting of $reading MB)",
        )
    }

    @Test
    fun `the budget is what the heap can give, not what the policy wishes`() {
        assertEquals(153, PageMemory.budgetMb(policyMb = 192, heapBytes = heap512))
        assertEquals(76, PageMemory.budgetMb(policyMb = 192, heapBytes = heap256))
        assertEquals(96, PageMemory.budgetMb(policyMb = 96, heapBytes = heap512))
        assertEquals(48, PageMemory.budgetMb(policyMb = 32, heapBytes = heap512), "a lower policy still wins")
        assertTrue(PageMemory.budgetMb(policyMb = 192, heapBytes = 0) > 0, "a device that reports no heap still runs")
    }

    @Test
    fun `a heap that is already busy shrinks the next page instead of overcommitting`() {
        val policy = PageMemory.budgetMb(WebAutoTools.buildPolicy().pixelBudgetUnits, heap512)
        assertEquals(policy, PageMemory.liveBudgetMb(policy, heap512, usedBytes = 100 * mb))
        assertEquals(50, PageMemory.liveBudgetMb(policy, heap512, usedBytes = 360 * mb))
        assertEquals(
            PageMemory.MIN_BUDGET_MB,
            PageMemory.liveBudgetMb(policy, heap512, usedBytes = 500 * mb),
        )
        assertEquals(
            PageMemory.MIN_BUDGET_MB,
            PageMemory.liveBudgetMb(policy, heap512, usedBytes = 900 * mb),
        )
        assertTrue(PageMemory.liveBudgetMb(policy, heap512, usedBytes = 0) <= policy)
    }

    @Test
    fun `the largest page the reader decodes fits the budget alone and never two at once`() {
        val policy = WebAutoTools.buildPolicy()
        listOf(heap512, heap256).forEach { heap ->
            val budget = PageMemory.budgetMb(policy.pixelBudgetUnits, heap)
            val pixels = PageMemory.pagePixels(policy.maxPagePixels, budget)
            val onePage = PageMemory.readingMb(pixels)
            assertTrue(onePage <= budget, "one $pixels px strip took $onePage MB of a $budget MB budget")
            assertTrue(
                onePage * 2 > budget,
                "two $pixels px strips (${onePage * 2} MB) must not fit a $budget MB budget on a " +
                    "${heap / mb} MB heap",
            )
        }
    }

    @Test
    fun `the memory pressure budget shrinks the pages it decodes`() {
        val normal = PageMemory.budgetMb(WebAutoTools.buildPolicy().pixelBudgetUnits, heap512)
        val stressed = PageMemory.budgetMb(
            WebAutoTools.buildPolicy(memoryPressureMode = true).pixelBudgetUnits,
            heap512,
        )
        val normalPixels = PageMemory.pagePixels(8_500_000, normal)
        val stressedPixels = PageMemory.pagePixels(6_000_000, stressed)

        assertTrue(stressed < normal, "the stressed budget must be smaller: $stressed vs $normal")
        assertTrue(
            PageMemory.readingMb(stressedPixels) <= stressed,
            "a page decoded under pressure must still fit the stressed budget",
        )
        assertTrue(stressedPixels < normalPixels)
    }

    @Test
    fun `a page is never decoded larger than the caps the caller already applies`() {
        assertEquals(4_000_000, PageMemory.pagePixels(caps = 4_000_000, budgetMb = 179))
        assertEquals(5_000_000, PageMemory.pagePixels(caps = 5_000_000, budgetMb = 179))
        assertEquals(7_820_629, PageMemory.pagePixels(caps = 8_500_000, budgetMb = 179))
        assertEquals(
            PageMemory.MIN_PAGE_PIXELS,
            PageMemory.pagePixels(caps = 8_500_000, budgetMb = 8),
            "a page still decodes something when the budget is far too small for it",
        )
    }

    @Test
    fun `the translated pages kept for the WebView are a slice of the heap too`() {
        assertEquals(61, PageMemory.cacheMb(heap512))
        assertEquals(30, PageMemory.cacheMb(heap256))
        assertEquals(PageMemory.MAX_CACHE_MB, PageMemory.cacheMb(4L * 1024 * mb))
        assertTrue(PageMemory.cacheMb(0) >= 8, "even a tiny heap keeps a page or two")
    }
}
