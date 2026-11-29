package com.manhwatranslate.core.colorize

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.render.RenderPalette
import com.manhwatranslate.core.render.RenderStyle
import com.manhwatranslate.core.render.TextPalette

/**
 * Checks that colorizing a page did not change what the lettering stage will draw on it.
 *
 * The lettering palette is chosen from the cleaned background under each box, so recolouring the
 * page can move that measurement — a bubble that was white and is now a soft blue can flip the ink
 * from dark to light, or drop the contrast the auto-contrast rule was protecting. Colorization runs
 * before lettering, so this is measurable directly: ask [RenderPalette] the same question about the
 * same box before and after, and report every box where the answer moved. A box that changes is a
 * colorize bug, not a palette bug.
 */
object PaletteStability {

    data class Change(val box: RectI, val before: String, val after: String)

    data class Result(
        val boxes: Int,
        val changes: List<Change>,
        /** Smallest luminance contrast between the chosen ink and the paper, over all boxes. */
        val minContrast: Float,
    ) {
        val stable: Boolean get() = changes.isEmpty()

        fun summary(): String = when {
            boxes == 0 -> "no text boxes to check"
            changes.isEmpty() -> "$boxes boxes kept their palette, min contrast ${minContrast.toInt()}"
            else -> "${changes.size} of $boxes boxes changed palette: " +
                changes.joinToString(", ") { "(${it.box}) ${it.before} -> ${it.after}" }
        }
    }

    /** One text box to check: where it sits and how large its lettering is. */
    data class Box(val rect: RectI, val textSizePx: Float, val originalInk: Int = 0)

    fun measure(
        original: ArgbImage,
        colorized: ArgbImage,
        boxes: List<Box>,
        style: RenderStyle,
    ): Result {
        if (boxes.isEmpty()) return Result(0, emptyList(), 0f)
        val changes = ArrayList<Change>()
        var minContrast = Float.MAX_VALUE
        for (box in boxes) {
            val before = RenderPalette.forBox(original, box.rect, box.textSizePx, style, box.originalInk)
            val after = RenderPalette.forBox(colorized, box.rect, box.textSizePx, style, box.originalInk)
            if (before.text != after.text || before.stroke != after.stroke || before.shadow != after.shadow) {
                changes += Change(box.rect, describe(before), describe(after))
            }
            val contrast = com.manhwatranslate.core.image.Colors.distance(after.text, after.backgroundArgb)
            if (contrast < minContrast) minContrast = contrast
        }
        return Result(boxes.size, changes, if (minContrast == Float.MAX_VALUE) 0f else minContrast)
    }

    private fun describe(palette: TextPalette): String =
        "#%08X".format(palette.text) + " on #%08X".format(palette.backgroundArgb)
}
