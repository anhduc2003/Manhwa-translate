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

    fun undo(cleanedImage: ArgbImage?): Pair<List<TextRegion>, List<RegionTranslation>>? {
        if (undoStack.isEmpty()) return null
        val step = undoStack.removeLast()
        if (cleanedImage != null) step.imagePatch?.applyBefore(cleanedImage)
        redoStack.addLast(step)
        return step.regionsBefore to step.translationsBefore
    }

    fun redo(cleanedImage: ArgbImage?): Pair<List<TextRegion>, List<RegionTranslation>>? {
        if (redoStack.isEmpty()) return null
        val step = redoStack.removeLast()
        if (cleanedImage != null) step.imagePatch?.applyAfter(cleanedImage)
        undoStack.addLast(step)
        return step.regionsAfter to step.translationsAfter
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
