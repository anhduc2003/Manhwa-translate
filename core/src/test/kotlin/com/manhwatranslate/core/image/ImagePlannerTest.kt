package com.manhwatranslate.core.image

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ImagePlannerTest {

    private val budget = 8_000_000

    @Test
    fun `a page just over budget is scaled smoothly, not sampled`() {
        val plan = planImage(720, 13718, budget)
        assertFalse(plan.regionDecode)
        assertEquals(1, plan.sample)
        assertTrue(plan.pixels <= budget)
        assertTrue(plan.height < 13718, "the source is taller than the budget, so it scales")
        assertTrue(plan.width in 640..660, "the width should shrink by the same smooth scale, not halve")
        assertTrue(plan.pixels.toLong() > budget * 0.99, "the target should use the budget")
    }

    @Test
    fun `a tall strip within twice the budget decodes once and keeps the budget`() {
        val plan = planImage(1080, 14419, budget)
        assertFalse(plan.regionDecode)
        assertEquals(1, plan.sample)
        assertTrue(plan.pixels <= budget)
        assertTrue(plan.pixels.toLong() > budget * 0.99, "the target should use the budget")
        assertTrue(plan.width in 770..780, "the smooth scale should keep most of the width")
    }

    @Test
    fun `a page past twice the budget is read in row bands instead of halving its width`() {
        val plan = planImage(2000, 12000, budget)
        assertTrue(plan.regionDecode)
        assertEquals(2, plan.sample, "the whole-decode fallback still fits the budget")
        assertTrue(plan.width > 1000, "the old decoder sampled this page to 1000 px wide")
        assertTrue(plan.pixels <= budget)
        assertTrue(plan.height < 12000)
    }

    @Test
    fun `every page keeps its aspect ratio`() {
        listOf(
            2000 to 12000,
            800 to 30000,
            4000 to 1000,
            1080 to 14419,
        ).forEach { (width, height) ->
            val plan = planImage(width, height, budget)
            val sourceRatio = width.toDouble() / height
            val targetRatio = plan.width.toDouble() / plan.height
            assertTrue(
                kotlin.math.abs(sourceRatio - targetRatio) < 0.01,
                "aspect ratio changed from $sourceRatio to $targetRatio for ${width}x$height",
            )
        }
    }

    @Test
    fun `a page of exactly the budget is left alone`() {
        val plan = planImage(2000, 4000, budget)
        assertEquals(1, plan.sample)
        assertEquals(budget, plan.pixels)
        assertEquals(2000, plan.width)
        assertEquals(4000, plan.height)
        assertFalse(plan.regionDecode)
    }

    @Test
    fun `a page under budget keeps its size`() {
        val plan = planImage(800, 1200, budget)
        assertEquals(1, plan.sample)
        assertEquals(960_000, plan.pixels)
        assertEquals(800, plan.width)
        assertEquals(1200, plan.height)
        assertFalse(plan.regionDecode)
    }

    @Test
    fun `a one-pixel-thin source still stays inside the budget`() {
        listOf(100_000_000 to 1, 1 to 100_000_000).forEach { (width, height) ->
            val plan = planImage(width, height, budget)
            assertTrue(plan.pixels <= budget, "${width}x$height planned ${plan.pixels} px")
            assertTrue(plan.width > 0 && plan.height > 0)
        }
    }

    @Test
    fun `the product of a huge page does not overflow`() {
        val plan = planImage(Int.MAX_VALUE, Int.MAX_VALUE, budget)
        assertTrue(plan.regionDecode)
        assertTrue(plan.sample > 1)
        assertTrue(plan.pixels in 1..budget)
        assertTrue(plan.width > 0 && plan.height > 0)
    }
}
