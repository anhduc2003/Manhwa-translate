package com.manhwatranslate.demo

import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs

/**
 * The pixel measurements the demo tasks report, so "before" and "after" are the same numbers
 * computed the same way. Every erase mode is scored on all of them.
 */
object PageMetrics {

    /**
     * Pixels inside [rect] that differ from the box's median luminance by more than 60 levels.
     * This is the number the project has always reported for leftover lettering.
     */
    fun inkPixels(image: ArgbImage, rect: RectI): Int {
        val clamped = rect.clamped(image.width, image.height) ?: return 0
        val values = ArrayList<Float>()
        for (y in clamped.top until clamped.bottom) {
            for (x in clamped.left until clamped.right) values.add(Colors.luminance(image.get(x, y)))
        }
        if (values.isEmpty()) return 0
        values.sort()
        val background = values[values.size / 2]
        return values.count { abs(it - background) > 60f }
    }

    /**
     * Share of the erase region still sitting on the ink colour axis: lettering the fill left
     * behind, as opposed to artwork that was never masked.
     */
    fun inkAxisResidue(image: ArgbImage, mask: TextMask): Float {
        val surface = mask.surface
        val roi = mask.roiMask
        var total = 0
        var leftover = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val index = y * mask.width + x
                if (roi != null && roi[index].toInt() == 0) continue
                val pageX = mask.left + x
                val pageY = mask.top + y
                if (pageX < 0 || pageY < 0 || pageX >= image.width || pageY >= image.height) continue
                val pixel = image.get(pageX, pageY)
                val paper = surface?.argbAt(x, y) ?: mask.backgroundArgb
                total++
                val paperDistance = Colors.distance(pixel, paper)
                if (paperDistance <= 64f) continue
                val primary = mask.inkArgb != 0 &&
                    (Colors.distance(pixel, mask.inkArgb) < paperDistance ||
                        Colors.isOnColorAxis(pixel, paper, mask.inkArgb, residualLimit = 56f, minBlend = 0.35f))
                val secondary = mask.secondaryInkArgb != 0 &&
                    (Colors.distance(pixel, mask.secondaryInkArgb) < paperDistance ||
                        Colors.isOnColorAxis(pixel, paper, mask.secondaryInkArgb, residualLimit = 56f, minBlend = 0.35f))
                if (primary || secondary) leftover++
            }
        }
        return if (total == 0) 0f else leftover.toFloat() / total.toFloat()
    }

    /**
     * Mean RGB distance between what the fill painted and the page that was never lettered, over
     * the masked pixels only. This is the colour fidelity of the fill against ground truth.
     */
    fun colourDrift(filled: ArgbImage, truth: ArgbImage, mask: TextMask): Float {
        var sum = 0.0
        var count = 0
        forEachMasked(mask) { pageX, pageY ->
            sum += Colors.distance(filled.get(pageX, pageY), truth.get(pageX, pageY))
            count++
        }
        return if (count == 0) 0f else (sum / count).toFloat()
    }

    /**
     * Colour fidelity of the structure rather than of the grain: the same mean distance, measured
     * on both images blurred by one pixel. Paper grain is random, so a fill can only match its
     * amplitude, never its phase; this separates "the patch is the wrong colour" from "the grain
     * does not line up".
     */
    fun smoothColourDrift(filled: ArgbImage, truth: ArgbImage, mask: TextMask): Float {
        val filledSmooth = blur3(filled)
        val truthSmooth = blur3(truth)
        var sum = 0.0
        var count = 0
        forEachMasked(mask) { pageX, pageY ->
            sum += Colors.distance(filledSmooth.get(pageX, pageY), truthSmooth.get(pageX, pageY))
            count++
        }
        return if (count == 0) 0f else (sum / count).toFloat()
    }

    /** Root-mean-square grain amplitude of the fill over the truth's own, for grain match. */
    fun grainRatio(filled: ArgbImage, truth: ArgbImage, mask: TextMask): Float {
        val filledSmooth = blur3(filled)
        val truthSmooth = blur3(truth)
        var filledEnergy = 0.0
        var truthEnergy = 0.0
        var count = 0
        forEachMasked(mask) { pageX, pageY ->
            filledEnergy += squaredResidual(filled.get(pageX, pageY), filledSmooth.get(pageX, pageY))
            truthEnergy += squaredResidual(truth.get(pageX, pageY), truthSmooth.get(pageX, pageY))
            count++
        }
        if (count == 0 || truthEnergy <= 1e-3) return if (filledEnergy <= 1e-3) 1f else Float.MAX_VALUE
        return kotlin.math.sqrt(filledEnergy / truthEnergy).toFloat()
    }

    private fun squaredResidual(pixel: Int, smooth: Int): Double {
        val dr = (Colors.red(pixel) - Colors.red(smooth)).toDouble()
        val dg = (Colors.green(pixel) - Colors.green(smooth)).toDouble()
        val db = (Colors.blue(pixel) - Colors.blue(smooth)).toDouble()
        return (dr * dr + dg * dg + db * db) / 3.0
    }

    private fun blur3(image: ArgbImage): ArgbImage {
        val out = image.copy()
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                for (ny in maxOf(0, y - 1)..minOf(image.height - 1, y + 1)) {
                    for (nx in maxOf(0, x - 1)..minOf(image.width - 1, x + 1)) {
                        val pixel = image.get(nx, ny)
                        r += Colors.red(pixel)
                        g += Colors.green(pixel)
                        b += Colors.blue(pixel)
                        count++
                    }
                }
                out.set(x, y, Colors.opaque(r / count, g / count, b / count))
            }
        }
        return out
    }

    /**
     * Share of the page's real lettering the mask covers. "Real lettering" is what the page lost
     * when it was drawn without text, so this measures the mask against the truth instead of
     * against the box OCR reported.
     */
    fun glyphRecall(source: ArgbImage, truth: ArgbImage, mask: TextMask, limit: Float = 34f): Float {
        var total = 0
        var covered = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val pageX = mask.left + x
                val pageY = mask.top + y
                if (pageX < 0 || pageY < 0 || pageX >= source.width || pageY >= source.height) continue
                if (Colors.distance(source.get(pageX, pageY), truth.get(pageX, pageY)) <= limit) continue
                total++
                if (mask.data[y * mask.width + x].toInt() != 0) covered++
            }
        }
        return if (total == 0) 1f else covered.toFloat() / total.toFloat()
    }

    /**
     * Masked pixels that were not lettering: artwork the mask swallowed. Artwork is drawn in both
     * the lettered and the unlettered page, so it is the unchanged pixels that are not paper;
     * painting a mask pixel that was already paper is harmless and is not counted.
     */
    fun maskedArtwork(source: ArgbImage, truth: ArgbImage, mask: TextMask, limit: Float = 34f): Int {
        var count = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (mask.data[y * mask.width + x].toInt() == 0) continue
                val pageX = mask.left + x
                val pageY = mask.top + y
                if (pageX < 0 || pageY < 0 || pageX >= source.width || pageY >= source.height) continue
                val pixel = source.get(pageX, pageY)
                if (Colors.distance(pixel, truth.get(pageX, pageY)) > limit) continue
                val paper = mask.surface?.argbAt(x, y) ?: mask.backgroundArgb
                if (Colors.distance(pixel, paper) > limit) count++
            }
        }
        return count
    }

    /** Lettering pixels the mask never claimed, which is what a residual pass then has to rescue. */
    fun missedLettering(source: ArgbImage, truth: ArgbImage, mask: TextMask, limit: Float = 34f): Int {
        var count = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val pageX = mask.left + x
                val pageY = mask.top + y
                if (pageX < 0 || pageY < 0 || pageX >= source.width || pageY >= source.height) continue
                if (Colors.distance(source.get(pageX, pageY), truth.get(pageX, pageY)) <= limit) continue
                if (mask.data[y * mask.width + x].toInt() == 0) count++
            }
        }
        return count
    }

    /** Bounding box of the page's real lettering inside [rect], for comparing with the reported box. */
    fun letteringBounds(source: ArgbImage, truth: ArgbImage, rect: RectI, limit: Float = 34f): RectI? {
        val clamped = rect.clamped(source.width, source.height) ?: return null
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = -1
        var bottom = -1
        for (y in clamped.top until clamped.bottom) {
            for (x in clamped.left until clamped.right) {
                if (Colors.distance(source.get(x, y), truth.get(x, y)) <= limit) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right < 0) return null
        return RectI(left, top, right + 1, bottom + 1)
    }

    /** Where the lettering the mask missed is: inside the reported box or outside it. */
    fun missedLetteringSplit(source: ArgbImage, truth: ArgbImage, mask: TextMask, box: RectI, limit: Float = 34f): Pair<Int, Int> {
        var inside = 0
        var outside = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val pageX = mask.left + x
                val pageY = mask.top + y
                if (pageX < 0 || pageY < 0 || pageX >= source.width || pageY >= source.height) continue
                if (Colors.distance(source.get(pageX, pageY), truth.get(pageX, pageY)) <= limit) continue
                if (mask.data[y * mask.width + x].toInt() != 0) continue
                if (box.contains(pageX, pageY)) inside++ else outside++
            }
        }
        return inside to outside
    }

    /** The artwork the mask swallowed, painted for looking at. */
    fun artworkMap(source: ArgbImage, truth: ArgbImage, mask: TextMask, limit: Float = 34f): ArgbImage {
        val out = source.crop(RectI(mask.left, mask.top, mask.right, mask.bottom))
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (mask.data[y * mask.width + x].toInt() == 0) continue
                val pixel = out.get(x, y)
                if (Colors.distance(pixel, truth.get(mask.left + x, mask.top + y)) > limit) continue
                val paper = mask.surface?.argbAt(x, y) ?: mask.backgroundArgb
                if (Colors.distance(pixel, paper) <= limit) continue
                out.set(x, y, Colors.opaque(255, 0, 255))
            }
        }
        return out
    }

    /** Worst masked pixel, for the tail a mean hides. */
    fun peakColourDrift(filled: ArgbImage, truth: ArgbImage, mask: TextMask): Float {
        var peak = 0f
        forEachMasked(mask) { pageX, pageY ->
            val distance = Colors.distance(filled.get(pageX, pageY), truth.get(pageX, pageY))
            if (distance > peak) peak = distance
        }
        return peak
    }

    /** Pixels of the mask painted a colour the true background does not have, by more than [limit]. */
    fun paintedOutside(filled: ArgbImage, truth: ArgbImage, mask: TextMask, limit: Float = 24f): Int {
        var count = 0
        forEachMasked(mask) { pageX, pageY ->
            if (Colors.distance(filled.get(pageX, pageY), truth.get(pageX, pageY)) > limit) count++
        }
        return count
    }

    /**
     * Edge energy the fill added where the background was smooth: a hallucinated stroke shows up
     * here even when its average colour is right.
     */
    fun addedStructure(filled: ArgbImage, truth: ArgbImage, mask: TextMask): Float {
        var sum = 0.0
        var count = 0
        forEachMasked(mask) { pageX, pageY ->
            val filledGradient = gradient(filled, pageX, pageY)
            val truthGradient = gradient(truth, pageX, pageY)
            val excess = filledGradient - truthGradient
            if (excess > 0f) {
                sum += excess.toDouble()
                count++
            }
        }
        return if (count == 0) 0f else (sum / count).toFloat()
    }

    private fun gradient(image: ArgbImage, x: Int, y: Int): Float {
        val here = Colors.luminance(image.get(x, y))
        var sum = 0f
        var count = 0
        if (x > 0) {
            sum += abs(here - Colors.luminance(image.get(x - 1, y)))
            count++
        }
        if (x + 1 < image.width) {
            sum += abs(here - Colors.luminance(image.get(x + 1, y)))
            count++
        }
        if (y > 0) {
            sum += abs(here - Colors.luminance(image.get(x, y - 1)))
            count++
        }
        if (y + 1 < image.height) {
            sum += abs(here - Colors.luminance(image.get(x, y + 1)))
            count++
        }
        return if (count == 0) 0f else sum / count
    }

    private inline fun forEachMasked(mask: TextMask, action: (Int, Int) -> Unit) {
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (mask.data[y * mask.width + x].toInt() == 0) continue
                action(mask.left + x, mask.top + y)
            }
        }
    }
}
