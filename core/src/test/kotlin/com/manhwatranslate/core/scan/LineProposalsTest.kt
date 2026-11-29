package com.manhwatranslate.core.scan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class LineProposalsTest {

    private val width = 200
    private val height = 120

    private fun mask() = FloatArray(width * height)

    private fun FloatArray.paint(left: Int, top: Int, right: Int, bottom: Int, value: Float = 0.9f) {
        for (y in top until bottom) {
            for (x in left until right) this[y * width + x] = value
        }
    }

    private fun FloatArray.paintBar(
        centerX: Double,
        centerY: Double,
        length: Int,
        thickness: Int,
        degrees: Double,
        value: Float = 0.9f,
    ) {
        val radians = Math.toRadians(degrees)
        val dx = kotlin.math.cos(radians)
        val dy = kotlin.math.sin(radians)
        for (step in -length / 2..length / 2) {
            for (offset in -thickness / 2..thickness / 2) {
                val x = (centerX + step * dx - offset * dy).toInt()
                val y = (centerY + step * dy + offset * dx).toInt()
                if (x in 0 until width && y in 0 until height) this[y * width + x] = value
            }
        }
    }

    private fun FloatArray.proposals() = LineProposals.fromMask(
        probability = this,
        width = width,
        height = height,
        scaleX = 1f,
        scaleY = 1f,
        sourceWidth = width,
        sourceHeight = height,
    )

    @Test
    fun `glyphs of one word join into a single line proposal`() {
        val prob = mask()
        // Four letters with word-sized gaps, as a segmentation model returns them.
        prob.paint(20, 40, 30, 60)
        prob.paint(34, 40, 44, 60)
        prob.paint(48, 40, 58, 60)
        prob.paint(62, 40, 72, 60)

        val found = prob.proposals()

        assertEquals(1, found.size, "expected one line, got $found")
        val box = found.first().box
        assertTrue(box.left <= 20 && box.right >= 72, "box should span every glyph, got $box")
        assertTrue(box.top <= 40 && box.bottom >= 60, "box should cover the glyph height, got $box")
        assertEquals(0f, found.first().angleDegrees)
    }

    @Test
    fun `stacked lines stay separate proposals`() {
        val prob = mask()
        prob.paint(20, 30, 120, 46)
        prob.paint(20, 70, 120, 86)

        val found = prob.proposals()

        assertEquals(2, found.size, "expected two lines, got $found")
        assertTrue(found.all { it.box.height < 30 }, "a line box should not swallow the pair: $found")
    }

    @Test
    fun `a slanted line reports the angle it is drawn at`() {
        val prob = mask()
        prob.paintBar(centerX = 100.0, centerY = 60.0, length = 130, thickness = 10, degrees = 20.0)

        val found = prob.proposals()

        assertEquals(1, found.size, "expected one line, got $found")
        val proposal = found.first()
        assertTrue(
            abs(proposal.angleDegrees - 20f) <= 3f,
            "expected about 20 degrees, got ${proposal.angleDegrees}",
        )
        assertTrue(proposal.isTurned, "a 20 degree line must be read turned")
        // The frame around the turned rectangle, not a square padded out around it: a 20 degree
        // bar is 125 x 54, so anything near that is tight and a padded box would be far larger.
        val expectedWidth = 130 * kotlin.math.cos(Math.toRadians(20.0)) + 10
        val expectedHeight = 130 * kotlin.math.sin(Math.toRadians(20.0)) + 10
        assertTrue(
            abs(proposal.box.width - expectedWidth) <= 8 && abs(proposal.box.height - expectedHeight) <= 8,
            "expected about ${expectedWidth.toInt()}x${expectedHeight.toInt()}, got ${proposal.box}",
        )
    }

    @Test
    fun `a level line is not reported as turned`() {
        val prob = mask()
        prob.paintBar(centerX = 100.0, centerY = 60.0, length = 140, thickness = 10, degrees = 0.0)

        val found = prob.proposals()

        assertEquals(1, found.size, "expected one line, got $found")
        assertEquals(0f, found.first().angleDegrees)
    }

    @Test
    fun `faint strokes stay with the line that seeds them`() {
        val strong = mask()
        strong.paint(20, 40, 60, 70, value = 0.9f)
        val faint = mask()
        faint.paint(20, 40, 60, 70, value = 0.9f)
        // A washed-out tail below the seed threshold, touching the seeded stroke the way light
        // lettering fades out along a brush stroke.
        faint.paint(58, 44, 96, 66, value = 0.3f)

        val without = strong.proposals()
        val with = faint.proposals()

        assertEquals(1, with.size, "expected the faint stroke to join its line, got $with")
        assertEquals(1, without.size)
        assertTrue(
            with.first().box.right > without.first().box.right + 20,
            "the faint stroke should widen the line box: ${with.first().box} vs ${without.first().box}",
        )
    }

    @Test
    fun `panel rules and speed lines are not lettering`() {
        val prob = mask()
        prob.paint(10, 60, 190, 61)
        prob.paint(100, 10, 101, 110)

        val found = prob.proposals()

        assertTrue(found.isEmpty(), "a one-pixel rule is not a line of text, got $found")
    }

    @Test
    fun `a small sound effect on artwork is still found`() {
        val prob = mask()
        // A stylised shout: three thick strokes, gaps between them, only 26 px tall.
        prob.paint(40, 40, 52, 66)
        prob.paint(56, 40, 68, 66)
        prob.paint(72, 44, 84, 62)

        val found = prob.proposals()

        assertEquals(1, found.size, "expected one sound effect, got $found")
        assertTrue(found.first().box.width >= 44, "box should span the shout, got ${found.first().box}")
    }
}
