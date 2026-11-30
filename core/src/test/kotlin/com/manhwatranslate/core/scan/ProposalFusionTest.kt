package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProposalFusionTest {

    private val bubble = RectI(100, 100, 400, 300)

    @Test
    fun `a line inside a bubble carries the bubble the reader should crop`() {
        val firstLine = RectI(140, 140, 360, 175)
        val secondLine = RectI(150, 200, 350, 235)

        val fused = ProposalFusion.fuse(
            proposals = listOf(TextProposal(firstLine), TextProposal(secondLine)),
            bubbles = listOf(bubble),
        )

        // The line's own box is what decides whether the page already read it; the bubble is what
        // the reader crops and what the layout can put a sentence in.
        assertEquals(listOf(firstLine, secondLine), fused.map { it.box })
        assertEquals(listOf(bubble, bubble), fused.map { it.bubble })
    }

    @Test
    fun `lettering on the artwork keeps its own box`() {
        val shout = RectI(500, 400, 700, 470)

        val fused = ProposalFusion.fuse(listOf(TextProposal(shout)), listOf(bubble))

        assertEquals(listOf(shout), fused.map { it.box })
        assertEquals(listOf<RectI?>(null), fused.map { it.bubble })
    }

    @Test
    fun `a turned proposal outranks the level box around it`() {
        val shout = RectI(500, 400, 700, 470)
        val turned = TextProposal(shout, angleDegrees = -18f)

        val fused = ProposalFusion.fuse(listOf(TextProposal(shout), turned), emptyList())

        assertEquals(1, fused.size)
        assertEquals(-18f, fused.first().angleDegrees)
    }

    @Test
    fun `two bubbles side by side stay two proposals`() {
        val left = RectI(60, 100, 260, 300)
        val right = RectI(300, 100, 500, 300)

        val fused = ProposalFusion.fuse(
            proposals = listOf(
                TextProposal(RectI(80, 140, 240, 175)),
                TextProposal(RectI(320, 140, 480, 175)),
            ),
            bubbles = listOf(left, right),
        )

        assertEquals(listOf<RectI?>(left, right), fused.map { it.bubble })
    }

    @Test
    fun `a line only half inside a bubble is not swallowed by it`() {
        val straddling = RectI(380, 140, 520, 175)

        val fused = ProposalFusion.fuse(listOf(TextProposal(straddling)), listOf(bubble))

        assertTrue(fused.any { it.box == straddling }, "got $fused")
        assertTrue(fused.all { it.bubble == null }, "a half-covered line is not inside the bubble: $fused")
    }
}
