package com.manhwatranslate.core.edit

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextRegion

data class EditorStep(
    val regionsBefore: List<TextRegion>,
    val translationsBefore: List<RegionTranslation>,
    val regionsAfter: List<TextRegion>,
    val translationsAfter: List<RegionTranslation>,
    val imagePatch: ImagePatch? = null,
    val label: String = "",
)

/**
 * Bounded Undo / Redo stack for both page metadata (regions, translations, styles) and pixel
 * retouching patches.
 */
class EditorHistory(private val maxSteps: Int = 40) {

    private val undoStack = ArrayDeque<EditorStep>()
    private val redoStack = ArrayDeque<EditorStep>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun record(step: EditorStep) {
        undoStack.addLast(step)
        while (undoStack.size > maxSteps) undoStack.removeFirst()
        redoStack.clear()
    }

    data class Restored(
        val regions: List<TextRegion>,
        val translations: List<RegionTranslation>,
        val imagePatch: ImagePatch? = null,
    )

    fun undo(cleanedImage: ArgbImage?): Pair<List<TextRegion>, List<RegionTranslation>>? =
        undoStep(cleanedImage)?.let { it.regions to it.translations }

    fun redo(cleanedImage: ArgbImage?): Pair<List<TextRegion>, List<RegionTranslation>>? =
        redoStep(cleanedImage)?.let { it.regions to it.translations }

    /** Undo and report the pixel patch too, so the editor can repaint only the changed rectangle. */
    fun undoStep(cleanedImage: ArgbImage?): Restored? {
        if (undoStack.isEmpty()) return null
        val step = undoStack.removeLast()
        if (cleanedImage != null) step.imagePatch?.applyBefore(cleanedImage)
        redoStack.addLast(step)
        return Restored(step.regionsBefore, step.translationsBefore, step.imagePatch)
    }

    /** Redo and report the pixel patch too, so the editor can repaint only the changed rectangle. */
    fun redoStep(cleanedImage: ArgbImage?): Restored? {
        if (redoStack.isEmpty()) return null
        val step = redoStack.removeLast()
        if (cleanedImage != null) step.imagePatch?.applyAfter(cleanedImage)
        undoStack.addLast(step)
        return Restored(step.regionsAfter, step.translationsAfter, step.imagePatch)
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
