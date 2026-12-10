package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextProposalRefinerTest {
    @Test
    fun `clips boxes to image bounds and reports clipping`() {
        val result = TextProposalRefiner.refine(
            listOf(RectI(-10, 20, 80, 70)),
            imageWidth = 100,
            imageHeight = 100,
        )
        assertEquals(listOf(RectI(0, 20, 80, 70)), result.boxes)
        assertEquals(1, result.clipped)
    }

    @Test
    fun `drops empty and too small proposals`() {
        val result = TextProposalRefiner.refine(
            listOf(RectI(10, 10, 10, 30), RectI(1, 1, 7, 30)),
            imageWidth = 100,
            imageHeight = 100,
        )
        assertTrue(result.boxes.isEmpty())
        assertEquals(2, result.discardedInvalid)
    }

    @Test
    fun `suppresses duplicate and nested detector boxes`() {
        val large = RectI(20, 20, 180, 90)
        val result = TextProposalRefiner.refine(
            listOf(large, RectI(22, 22, 178, 88), RectI(40, 30, 100, 70)),
            imageWidth = 200,
            imageHeight = 120,
        )
        assertEquals(listOf(large), result.boxes)
        assertEquals(2, result.discardedDuplicates)
    }

    @Test
    fun `keeps neighbouring text regions separate`() {
        val first = RectI(10, 10, 90, 45)
        val second = RectI(94, 10, 170, 45)
        val result = TextProposalRefiner.refine(
            listOf(first, second),
            imageWidth = 200,
            imageHeight = 100,
        )
        assertEquals(2, result.boxes.size)
    }

    @Test
    fun `sorts output in top to bottom reading order`() {
        val lower = RectI(10, 80, 90, 120)
        val upper = RectI(100, 10, 180, 50)
        val result = TextProposalRefiner.refine(
            listOf(lower, upper),
            imageWidth = 200,
            imageHeight = 150,
        )
        assertEquals(listOf(upper, lower), result.boxes)
    }
}
