package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class EditorHistoryStepTest {

    @Test
    fun `undo and redo steps report the pixel patch for incremental repaint`() {
        val white = Colors.opaque(255, 255, 255)
        val red = Colors.opaque(220, 30, 30)
        val cleaned = ArgbImage.filled(80, 80, white)
        val regions = listOf(TextRegion(0, RectI(10, 10, 40, 40), text = "hi"))
        val translations = listOf(RegionTranslation(0, "hi", "chào"))
        val patch = CanvasRetouch.paintBrushStroke(cleaned, listOf(PointF2(20f, 20f)), 5f, red)
        assertNotNull(patch)
        val history = EditorHistory()
        history.record(EditorStep(regions, translations, regions, translations, patch, "brush"))

        val undone = history.undoStep(cleaned)
        assertNotNull(undone)
        assertEquals(patch!!.rect, undone!!.imagePatch?.rect)
        assertEquals(white, cleaned.get(20, 20))

        val redone = history.redoStep(cleaned)
        assertNotNull(redone)
        assertEquals(patch.rect, redone!!.imagePatch?.rect)
        assertEquals(red, cleaned.get(20, 20))

        val metadata = EditorHistory()
        metadata.record(EditorStep(regions, translations, regions, translations, label = "style"))
        val metadataUndo = metadata.undoStep(cleaned)
        assertNotNull(metadataUndo)
        assertNull(metadataUndo!!.imagePatch)
    }
}
