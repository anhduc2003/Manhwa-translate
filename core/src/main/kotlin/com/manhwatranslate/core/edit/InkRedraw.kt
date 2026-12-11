package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs
import kotlin.math.max

/**
 * Redraws the linework an erase cut away. Erasing a bubble's lettering can also clip the outline,
 * a hair line or a screentone edge that crossed the text; this pass finds those erased pixels and
 * reconnects the surviving ink across them, so the artwork looks drawn rather than patched.
 *
 * Only pixels the source page had ink on are touched — a bubble's empty interior is never turned
 * into a line — and a stroke is only drawn when ink survives on both sides of the gap.
 */
object InkRedraw {

    data class Options(
        /** How far across a gap the search reaches, in pixels. */
        val reachPx: Int = 28,
        /** Source pixels darker than this counted as ink that was erased. */
        val sourceInkLuminance: Float = 150f,
        /** Page pixels darker than this count as surviving ink. */
        val pageInkLuminance: Float = 130f,
        /** The page must have become at least this much lighter than the source to count as erased. */
        val eraseDelta: Float = 22f,
    )

    private val axes = arrayOf(1 to 0, 0 to 1, 1 to 1, 1 to -1)

    /**
     * @param target the cleaned page to draw back into
     * @param source the untranslated page, whose ink says what was erased
     * @param area the region or marquee to work inside; null means the whole page
     */
    fun redrawErasedStrokes(
        target: ArgbImage,
        source: ArgbImage,
        area: RectI? = null,
        options: Options = Options(),
    ): ImagePatch? {
        if (source.width != target.width || source.height != target.height) return null
        val page = RectI(0, 0, target.width, target.height)
        val bounds = (area ?: page).clamped(target.width, target.height) ?: return null
        if (bounds.width < 3 || bounds.height < 3) return null

        val width = bounds.width
        val height = bounds.height
        val erased = BooleanArray(width * height)
        var erasedCount = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val sourceLuminance = Colors.luminance(source.get(bounds.left + x, bounds.top + y))
                val pageLuminance = Colors.luminance(target.get(bounds.left + x, bounds.top + y))
                if (sourceLuminance < options.sourceInkLuminance && pageLuminance > sourceLuminance + options.eraseDelta) {
                    erased[y * width + x] = true
                    erasedCount++
                }
            }
        }
        if (erasedCount == 0) return null

        val reach = options.reachPx.coerceIn(2, max(width, height))
        val before = snapshot(target, bounds)
        var drawn = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (!erased[y * width + x]) continue
                var bestAlpha = 0f
                var bestColour = 0
                for ((stepX, stepY) in axes) {
                    val back = findInk(target, bounds, x, y, -stepX, -stepY, reach, options.pageInkLuminance) ?: continue
                    val forward = findInk(target, bounds, x, y, stepX, stepY, reach, options.pageInkLuminance) ?: continue
                    val span = back.distance + forward.distance
                    if (span > reach) continue
                    // A short gap keeps a solid stroke; a long one fades so the patch stays honest.
                    val fade = 1f - (span - 1f) / (reach.toFloat() + 1f)
                    val alpha = (0.32f + 0.68f * fade).coerceIn(0f, 1f)
                    if (alpha <= bestAlpha) continue
                    val mix = back.distance / span.coerceAtLeast(1f)
                    bestAlpha = alpha
                    bestColour = Colors.blend(back.argb, forward.argb, mix)
                }
                if (bestAlpha <= 0f) continue
                val px = bounds.left + x
                val py = bounds.top + y
                target.set(px, py, Colors.blend(target.get(px, py), bestColour, bestAlpha))
                drawn++
            }
        }
        if (drawn == 0) {
            before.forEachIndexed { index, argb ->
                target.set(bounds.left + index % width, bounds.top + index / width, argb)
            }
            return null
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    private data class InkSample(val argb: Int, val distance: Float)

    private fun findInk(
        image: ArgbImage,
        bounds: RectI,
        originX: Int,
        originY: Int,
        stepX: Int,
        stepY: Int,
        limit: Int,
        inkLuminance: Float,
    ): InkSample? {
        for (step in 1..limit) {
            val x = originX + stepX * step
            val y = originY + stepY * step
            if (x < 0 || y < 0 || x >= bounds.width || y >= bounds.height) return null
            val argb = image.get(bounds.left + x, bounds.top + y)
            if (Colors.luminance(argb) <= inkLuminance) {
                return InkSample(argb, distance = step.toFloat())
            }
        }
        return null
    }

    private fun snapshot(image: ArgbImage, rect: RectI): IntArray {
        val pixels = IntArray(rect.width * rect.height)
        for (y in 0 until rect.height) {
            for (x in 0 until rect.width) {
                pixels[y * rect.width + x] = image.get(rect.left + x, rect.top + y)
            }
        }
        return pixels
    }
}
