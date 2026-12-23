package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.sqrt

class ContainerRingTest {

    private val paper = Colors.opaque(253, 253, 253)
    private val ink = Colors.opaque(20, 20, 20)

    /**
     * Draws a white balloon (ellipse wall, 3px thick) with a horizontal bar of "lettering" across
     * its middle that runs past the wall on both sides — the case where lettering and wall merge
     * into one component and the wall ends up in the erase mask.
     */
    private fun bubbleWithCrossingText(
        width: Int = 240,
        height: Int = 160,
        cx: Float = 120f,
        cy: Float = 80f,
        rx: Float = 90f,
        ry: Float = 55f,
        barLeft: Int = 20,
        barRight: Int = 220,
        barTop: Int = 70,
        barBottom: Int = 90,
    ): Triple<ArgbImage, ByteArray, ByteArray> {
        val pixels = IntArray(width * height) { paper }
        val mask = ByteArray(width * height)
        val wall = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val dx = (x + 0.5f - cx) / rx
                val dy = (y + 0.5f - cy) / ry
                val q = sqrt(dx * dx + dy * dy)
                // Wall sits on the ellipse q = 1, three pixels thick.
                val distance = kotlin.math.abs(q - 1f) * minOf(rx, ry)
                if (distance <= 1.6f) {
                    pixels[y * width + x] = ink
                    wall[y * width + x] = 1
                }
            }
        }
        for (y in barTop until barBottom) {
            for (x in barLeft until barRight) {
                val index = y * width + x
                pixels[index] = ink
                mask[index] = 1
            }
        }
        // The wall the bar touches is part of the same ink component, so the segmenter's mask
        // takes it too.
        for (index in mask.indices) if (mask[index].toInt() != 0 && wall[index].toInt() != 0) mask[index] = 1
        return Triple(ArgbImage(width, height, pixels), mask, wall)
    }

    @Test
    fun `text crossing the wall still yields an outline ring over the wall`() {
        val (image, mask, wall) = bubbleWithCrossingText()
        val width = image.width
        val height = image.height
        val ring = ContainerRing.detect(
            image = image,
            left = 0,
            top = 0,
            width = width,
            height = height,
            mask = mask,
            roi = ByteArray(width * height),
            corridor = BooleanArray(width * height),
            box = RectI(20, 70, 220, 90),
            paper = paper,
            bandPx = 4,
        )
        assertNotNull(ring)
        val outline = ring!!
        // The wall pixels at the left and right extremes, where the bar crosses, are protected.
        for (y in 76..84) {
            val left = (120 - 90) + y * width
            val right = (120 + 90) + y * width
            assertTrue(outline[left].toInt() != 0, "left wall at y=$y not on the ring")
            assertTrue(outline[right].toInt() != 0, "right wall at y=$y not on the ring")
        }
        // Lettering well inside the balloon is left to the mask.
        assertEquals(0, outline[80 * width + 120].toInt())
        // And the ring only takes a small share of the mask, so the clip is not refused.
        var marked = 0
        var onRing = 0
        for (i in mask.indices) {
            if (mask[i].toInt() == 0) continue
            marked++
            if (outline[i].toInt() != 0) onRing++
        }
        assertTrue(onRing > 0 && onRing * 3 < marked, "ring share $onRing/$marked")
    }

    @Test
    fun `lettering on open paper has no container`() {
        val width = 200
        val height = 120
        val pixels = IntArray(width * height) { paper }
        val mask = ByteArray(width * height)
        for (y in 50 until 70) {
            for (x in 30 until 170) {
                pixels[y * width + x] = ink
                mask[y * width + x] = 1
            }
        }
        val image = ArgbImage(width, height, pixels)
        val ring = ContainerRing.detect(
            image = image,
            left = 0,
            top = 0,
            width = width,
            height = height,
            mask = mask,
            roi = ByteArray(width * height),
            corridor = BooleanArray(width * height),
            box = RectI(30, 50, 170, 70),
            paper = paper,
            bandPx = 4,
        )
        assertNull(ring)
    }

    @Test
    fun `an ellipse that cuts through the text box is rejected in favour of the hull band`() {
        // A wide bubble whose wall is far outside the text crop: the fitted ellipse must still
        // enclose the whole text box. An ellipse that cuts through a corner of the box would clip
        // the lettering instead of protecting the wall.
        val width = 320
        val height = 180
        val pixels = IntArray(width * height) { paper }
        val mask = ByteArray(width * height)
        val cx = 160f
        val cy = 90f
        val rx = 150f
        val ry = 80f
        for (y in 0 until height) {
            for (x in 0 until width) {
                val dx = (x + 0.5f - cx) / rx
                val dy = (y + 0.5f - cy) / ry
                val q = sqrt(dx * dx + dy * dy)
                val distance = kotlin.math.abs(q - 1f) * minOf(rx, ry)
                if (distance <= 1.6f) pixels[y * width + x] = ink
            }
        }
        for (y in 60 until 72) {
            for (x in 60 until 260) {
                pixels[y * width + x] = ink
                mask[y * width + x] = 1
            }
        }
        val image = ArgbImage(width, height, pixels)
        val ring = ContainerRing.detect(
            image = image,
            left = 0,
            top = 0,
            width = width,
            height = height,
            mask = mask,
            roi = ByteArray(width * height),
            corridor = BooleanArray(width * height),
            box = RectI(60, 60, 260, 72),
            paper = paper,
            bandPx = 4,
        )
        assertNotNull(ring)
        val outline = ring!!
        for (y in 60 until 72) {
            for (x in 60 until 260) {
                if (mask[y * width + x].toInt() == 0) continue
                assertEquals(0, outline[y * width + x].toInt(), "interior lettering at ($x,$y) was clipped")
            }
        }
    }

}
