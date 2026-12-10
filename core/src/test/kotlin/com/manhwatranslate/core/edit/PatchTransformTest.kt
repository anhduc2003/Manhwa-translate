package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PatchTransformTest {

    private val red = Colors.opaque(220, 30, 30)
    private val blue = Colors.opaque(30, 80, 220)
    private val white = Colors.opaque(255, 255, 255)

    @Test
    fun `a patch is cut from the frame and refuses an empty or off-page frame`() {
        val page = ArgbImage.filled(100, 100, white)
        for (y in 20 until 40) for (x in 30 until 70) page.set(x, y, red)
        val patch = PatchTransform.crop(page, RectI(30, 20, 70, 40))
        assertNotNull(patch)
        assertEquals(40, patch!!.width)
        assertEquals(20, patch.height)
        assertEquals(red, patch.get(0, 0))
        assertNull(PatchTransform.crop(page, RectI(200, 200, 260, 260)))
        assertNull(PatchTransform.crop(page, RectI(5, 5, 5, 30)))
    }

    @Test
    fun `flipping mirrors the patch across either axis`() {
        val patch = ArgbImage(3, 2, intArrayOf(
            red, white, blue,
            blue, white, red,
        ))
        val horizontal = PatchTransform.flip(patch, horizontal = true, vertical = false)
        assertEquals(blue, horizontal.get(0, 0))
        assertEquals(red, horizontal.get(2, 0))
        assertEquals(red, horizontal.get(0, 1))

        val vertical = PatchTransform.flip(patch, horizontal = false, vertical = true)
        assertEquals(blue, vertical.get(0, 0))
        assertEquals(red, vertical.get(0, 1))

        val both = PatchTransform.flip(patch, horizontal = true, vertical = true)
        assertEquals(red, both.get(0, 0))
        assertEquals(blue, both.get(2, 0))
    }

    @Test
    fun `a quarter turn trades width for height and lands pixels where they belong`() {
        val patch = ArgbImage(4, 2, intArrayOf(
            red, red, blue, blue,
            red, red, blue, blue,
        ))
        val turned = PatchTransform.rotate(patch, 90f)
        assertEquals(2, turned.width)
        assertEquals(4, turned.height)
        // Clockwise: the source's bottom-left red corner becomes the turned patch's top-left.
        assertEquals(red, turned.get(0, 0))
        assertEquals(blue, turned.get(0, 3))
        assertEquals(blue, turned.get(1, 3))

        val half = PatchTransform.rotate(patch, 180f)
        assertEquals(4, half.width)
        assertEquals(2, half.height)
        assertEquals(blue, half.get(0, 0))
        assertEquals(red, half.get(3, 0))
    }

    @Test
    fun `a free angle grows the canvas and keeps the centre`() {
        val patch = ArgbImage.filled(40, 40, red)
        val turned = PatchTransform.rotate(patch, 45f)
        assertTrue(turned.width > 40 && turned.height > 40)
        assertEquals(red, turned.get(turned.width / 2, turned.height / 2))
        // The corners the artwork no longer covers are transparent, so the page shows through.
        assertEquals(0, Colors.alpha(turned.get(0, 0)))
    }

    @Test
    fun `stamping blends only where the patch has pixels and records an undoable patch`() {
        val page = ArgbImage.filled(60, 60, white)
        val patch = ArgbImage(10, 10, IntArray(100))
        for (y in 0 until 10) for (x in 0 until 10) patch.set(x, y, red)
        val dirty = PatchTransform.stamp(page, patch, centerX = 30, centerY = 30)
        assertNotNull(dirty)
        assertEquals(RectI(25, 25, 35, 35), dirty)
        assertEquals(red, page.get(30, 30))
        assertEquals(white, page.get(5, 5))

        // Transparent pixels leave the page untouched.
        val hole = ArgbImage(10, 10, IntArray(100))
        for (y in 2 until 8) for (x in 2 until 8) hole.set(x, y, blue)
        PatchTransform.stamp(page, hole, 30, 30)
        assertEquals(red, page.get(25, 25))
        assertEquals(blue, page.get(30, 30))
    }

    @Test
    fun `stampWithPatch undoes back to the untouched page`() {
        val page = ArgbImage.filled(60, 60, white)
        val patch = ArgbImage.filled(8, 8, red)
        val imagePatch = PatchTransform.stampWithPatch(page, patch, 30, 30)
        assertNotNull(imagePatch)
        assertEquals(red, page.get(30, 30))
        imagePatch!!.applyBefore(page)
        assertEquals(white, page.get(30, 30))
        imagePatch.applyAfter(page)
        assertEquals(red, page.get(30, 30))
    }

    @Test
    fun `coverage ignores the transparent corners a turned patch leaves behind`() {
        val patchSize = 100
        val centerX = 200
        val centerY = 200
        assertEquals(
            1f,
            PatchTransform.coverageOf(RectI(180, 180, 220, 220), patchSize, patchSize, centerX, centerY, 0f),
        )
        // A block sitting in the bounding box's corner is outside the turned square at 45°.
        assertEquals(
            0f,
            PatchTransform.coverageOf(RectI(120, 120, 140, 140), patchSize, patchSize, centerX, centerY, 45f),
        )
        assertEquals(
            1f,
            PatchTransform.coverageOf(RectI(190, 190, 210, 210), patchSize, patchSize, centerX, centerY, 45f),
        )
    }

    @Test
    fun `patch size limits keep a whole page from being turned in one go`() {
        assertTrue(PatchTransform.isPatchSizeSupported(300, 400))
        assertTrue(!PatchTransform.isPatchSizeSupported(3000, 100))
        assertTrue(!PatchTransform.isPatchSizeSupported(1600, 1600))
    }
}
