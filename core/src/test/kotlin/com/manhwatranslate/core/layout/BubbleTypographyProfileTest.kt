package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BubbleTypographyProfileTest {
    @Test
    fun `tall rectangular bubble gets compact line spacing`() {
        val box = RectI(0, 0, 100, 220)
        val profile = BubbleTypographyProfile.infer(
            TextRegion(id = 1, box = box), TextContainer.rectangle(box), box,
        )
        assertEquals(BubbleShape.TALL, profile.shape)
        assertEquals(1.06f, profile.lineSpacing)
    }

    @Test
    fun `wide rectangular caption gets wider spacing profile`() {
        val box = RectI(0, 0, 360, 150)
        val profile = BubbleTypographyProfile.infer(
            TextRegion(id = 2, box = box), TextContainer.rectangle(box), box,
        )
        assertEquals(BubbleShape.WIDE, profile.shape)
        assertEquals(1.12f, profile.lineSpacing)
    }

    @Test
    fun `measured rounded container stays centered`() {
        val box = RectI(0, 0, 200, 160)
        val measured = TextContainer.ofSpans(
            bounds = box,
            paddingPx = 0f,
            outlinePx = 3f,
            foundOutline = true,
            lefts = IntArray(box.height) { if (it < 20 || it > 139) 45 else 8 },
            rights = IntArray(box.height) { if (it < 20 || it > 139) 155 else 192 },
        )
        val lines = listOf(
            com.manhwatranslate.core.model.TextLine(RectI(35, 60, 120, 80), "first"),
            com.manhwatranslate.core.model.TextLine(RectI(55, 85, 165, 105), "second"),
        )
        val profile = BubbleTypographyProfile.infer(
            TextRegion(id = 3, box = box, lines = lines), measured, box,
        )
        assertTrue(profile.usedMeasuredOutline)
        assertEquals(BubbleShape.ROUNDED, profile.shape)
        assertEquals(TextAlignment.CENTER, profile.alignment)
    }

    @Test
    fun `tiny region uses neutral profile`() {
        val box = RectI(0, 0, 8, 9)
        val profile = BubbleTypographyProfile.infer(
            TextRegion(id = 4, box = box), TextContainer.rectangle(box), box,
        )
        assertEquals(BubbleShape.UNKNOWN, profile.shape)
        assertEquals(1.12f, profile.lineSpacing)
    }

    @Test
    fun `measured caption plate keeps the alignment its lines show`() {
        val box = RectI(0, 0, 200, 160)
        val plate = TextContainer.ofSpans(
            bounds = box,
            paddingPx = 0f,
            outlinePx = 2f,
            foundOutline = true,
            lefts = IntArray(box.height) { 4 },
            rights = IntArray(box.height) { 196 },
        )
        val lines = listOf(
            com.manhwatranslate.core.model.TextLine(RectI(10, 20, 150, 40), "first line is long"),
            com.manhwatranslate.core.model.TextLine(RectI(10, 50, 110, 70), "short"),
        )

        val profile = BubbleTypographyProfile.infer(
            TextRegion(id = 6, box = box, lines = lines), plate, box,
        )

        // A container that fills its own bounds is a caption plate, not a bubble: its lines still
        // decide the alignment instead of the bubble-centred default.
        assertEquals(BubbleShape.RECTANGULAR, profile.shape)
        assertEquals(TextAlignment.LEFT, profile.alignment)
    }
}
