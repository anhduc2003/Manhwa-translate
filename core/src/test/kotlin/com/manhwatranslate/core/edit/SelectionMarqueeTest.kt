package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.RegionStyleOverride
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SelectionMarqueeTest {

    private fun region(id: Int, box: RectI, text: String = "line $id") = TextRegion(
        id = id,
        box = box,
        lines = listOf(TextLine(box, text)),
        text = text,
    )

    @Test
    fun `a dragged box catches every block it touches and leaves the rest alone`() {
        val regions = listOf(
            region(0, RectI(10, 10, 60, 40)),
            region(1, RectI(80, 10, 130, 40)),
            region(2, RectI(10, 200, 60, 240)),
        )
        assertEquals(setOf(0, 1), SelectionMarquee.regionsTouched(regions, RectI(0, 0, 140, 60)))
        assertEquals(setOf(1), SelectionMarquee.regionsTouched(regions, RectI(120, 0, 200, 60)))
        assertTrue(SelectionMarquee.regionsTouched(regions, RectI(0, 0, 5, 5)).isEmpty())
        assertTrue(SelectionMarquee.regionsTouched(regions, RectI(10, 10, 10, 40)).isEmpty())
    }

    @Test
    fun `selection bounds is the union of the caught boxes`() {
        val regions = listOf(
            region(0, RectI(10, 10, 60, 40)),
            region(1, RectI(80, 30, 130, 90)),
        )
        assertEquals(RectI(10, 10, 130, 90), SelectionMarquee.boundsOf(regions, setOf(0, 1)))
        assertNull(SelectionMarquee.boundsOf(regions, emptySet()))
    }

    @Test
    fun `a group drag clamps once so every member keeps its spacing`() {
        val regions = listOf(
            region(0, RectI(10, 10, 60, 40)),
            region(1, RectI(90, 10, 140, 40)),
        )
        // Dragging 500px right can only move 60px before the right-most box hits a 200px page.
        val moved = SelectionMarquee.moveGroup(regions, setOf(0, 1), 500, 0, pageWidth = 200, pageHeight = 200)
        assertEquals(RectI(70, 10, 120, 40), moved[0].box)
        assertEquals(RectI(150, 10, 200, 40), moved[1].box)
        assertEquals(80, moved[1].box.left - moved[0].box.left)

        // A locked member stays put and does not constrain the others.
        val locked = listOf(
            region(0, RectI(10, 10, 60, 40)),
            region(1, RectI(90, 10, 140, 40)).copy(styleOverride = RegionStyleOverride(locked = true)),
        )
        val movedLocked = SelectionMarquee.moveGroup(locked, setOf(0, 1), 0, -100, pageWidth = 200, pageHeight = 200)
        assertEquals(RectI(10, 0, 60, 30), movedLocked[0].box)
        assertEquals(RectI(90, 10, 140, 40), movedLocked[1].box)
    }

    @Test
    fun `duplicating a selection gives every copy a fresh id and keeps the translations`() {
        val regions = listOf(
            region(0, RectI(10, 10, 60, 40)),
            region(1, RectI(90, 10, 140, 40)),
        )
        val translations = listOf(
            RegionTranslation(0, "a", "A"),
            RegionTranslation(1, "b", "B"),
        )
        val duplicated = SelectionMarquee.duplicateGroup(
            regions = regions,
            translations = translations,
            ids = setOf(0, 1),
            pageWidth = 400,
            pageHeight = 400,
        )
        assertEquals(4, duplicated.regions.size)
        assertEquals(setOf(2, 3), duplicated.newIds)
        assertEquals(4, duplicated.translations.size)
        assertEquals("A", duplicated.translations.first { it.regionId == 2 }.translatedText)
        assertEquals(RectI(34, 34, 84, 64), duplicated.regions.first { it.id == 2 }.box)
    }

    @Test
    fun `a region frame can be cropped to any freely drawn box`() {
        val region = region(3, RectI(40, 40, 200, 140))
        val cropped = SelectionMarquee.cropFrame(region, RectI(60, 20, 150, 90), pageWidth = 300, pageHeight = 300)
        assertEquals(RectI(60, 20, 150, 90), cropped.box)
        assertEquals(3, cropped.id)
        assertEquals(region.text, cropped.text)

        // A frame drawn past the page edge is clamped, never inverted.
        val clamped = SelectionMarquee.cropFrame(region, RectI(280, 280, 500, 500), pageWidth = 300, pageHeight = 300)
        assertTrue(clamped.box.left < clamped.box.right)
        assertTrue(clamped.box.top < clamped.box.bottom)
        assertTrue(clamped.box.right <= 300 && clamped.box.bottom <= 300)
    }
}
