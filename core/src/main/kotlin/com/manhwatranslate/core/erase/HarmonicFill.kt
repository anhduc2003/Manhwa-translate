package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors

/**
 * Rebuilds the background hidden under a mask from the clean rim around it.
 *
 * Distance-ordered harmonic + texture-preserving inpainting:
 * 1. Identifies reliable non-ink boundary pixels so residual glyph edges never seed streaks.
 * 2. Initializes masked pixels shell-by-shell via inverse-distance weighted averaging (no Voronoi spikes).
 * 3. Runs isotropic 9-point Laplace SOR relaxation over masked pixels so gradients & shading flow cleanly.
 * 4. If the surrounding background is genuinely grainy/textured, transfers reflected high-frequency
 *    detail from clean background pixels so the patch matches paper grain instead of blurring.
 *
 * This is the fill DIFFUSION mode paints, and it is the base the neural fill is blended against:
 * where the model is not trusted, this is what remains.
 */
internal object HarmonicFill {

    /**
     * Returns packed ARGB for every pixel of the mask rectangle. Pixels outside the mask keep the
     * value they already had in [target]; pixels inside it are reconstructed.
     */
    fun reconstruct(target: ArgbImage, mask: TextMask, passes: Int = 3): IntArray {
        val width = mask.width
        val height = mask.height
        val pageWidth = target.width
        val pixels = target.pixels
        val size = width * height
        val surface = mask.surface

        val out = IntArray(size)
        for (y in 0 until height) {
            val sourceOffset = (mask.top + y) * pageWidth + mask.left
            val outOffset = y * width
            java.lang.System.arraycopy(pixels, sourceOffset, out, outOffset, width)
        }

        val reliable = BooleanArray(size)
        var reliableCount = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (mask.data[index].toInt() != 0) continue
                val pixel = out[index]
                val paper = surface?.argbAt(x, y) ?: mask.backgroundArgb
                val looksLikeInk = Colors.distance(pixel, paper) > 24f &&
                    isInkLikePixel(pixel, paper, mask, residualLimit = 44f)
                if (!looksLikeInk) {
                    reliable[index] = true
                    reliableCount++
                }
            }
        }
        if (reliableCount == 0) {
            for (index in 0 until size) {
                if (mask.data[index].toInt() == 0) reliable[index] = true
            }
        }

        val dist = IntArray(size) { -1 }
        val nearestClean = IntArray(size) { -1 }
        val queue = IntArray(size)
        var head = 0
        var tail = 0

        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (!reliable[index]) continue
                dist[index] = 0
                nearestClean[index] = index
                if (hasMaskedNeighbour(mask, x, y, width, height)) {
                    queue[tail++] = index
                }
            }
        }

        val order = IntArray(size)
        var filled = 0
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            val nextDist = dist[index] + 1
            for (dy in -1..1) {
                val ny = y + dy
                if (ny < 0 || ny >= height) continue
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    if (nx < 0 || nx >= width) continue
                    val nIndex = ny * width + nx
                    if (mask.data[nIndex].toInt() == 0 || dist[nIndex] >= 0) continue
                    dist[nIndex] = nextDist
                    nearestClean[nIndex] = nearestClean[index]
                    order[filled++] = nIndex
                    queue[tail++] = nIndex
                }
            }
        }

        // Fall back if any masked pixels were unreachable from reliable boundaries.
        if (filled == 0) {
            for (index in 0 until size) {
                if (mask.data[index].toInt() == 0) continue
                out[index] = surface?.argbAt(index % width, index / width) ?: mask.backgroundArgb
            }
            return out
        }

        val workR = FloatArray(size)
        val workG = FloatArray(size)
        val workB = FloatArray(size)
        val initialized = BooleanArray(size)
        for (index in 0 until size) {
            val pixel = out[index]
            workR[index] = Colors.red(pixel).toFloat()
            workG[index] = Colors.green(pixel).toFloat()
            workB[index] = Colors.blue(pixel).toFloat()
            if (reliable[index]) initialized[index] = true
        }

        // Handle any masked island disconnected from reliable pixels before shell fill.
        for (index in 0 until size) {
            if (mask.data[index].toInt() != 0 && dist[index] < 0) {
                val fallback = surface?.argbAt(index % width, index / width) ?: mask.backgroundArgb
                workR[index] = Colors.red(fallback).toFloat()
                workG[index] = Colors.green(fallback).toFloat()
                workB[index] = Colors.blue(fallback).toFloat()
                initialized[index] = true
            }
        }

        // Shell-by-shell inverse-distance initialization.
        for (k in 0 until filled) {
            val index = order[k]
            val x = index % width
            val y = index / width
            val radius = if (dist[index] <= 1) 1 else 2
            var sumR = 0f
            var sumG = 0f
            var sumB = 0f
            var weightSum = 0f
            for (dy in -radius..radius) {
                val ny = y + dy
                if (ny < 0 || ny >= height) continue
                for (dx in -radius..radius) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    if (nx < 0 || nx >= width) continue
                    val nIndex = ny * width + nx
                    if (!initialized[nIndex]) continue
                    val w = 1f / (dx * dx + dy * dy).toFloat()
                    sumR += workR[nIndex] * w
                    sumG += workG[nIndex] * w
                    sumB += workB[nIndex] * w
                    weightSum += w
                }
            }
            if (weightSum > 0f) {
                workR[index] = sumR / weightSum
                workG[index] = sumG / weightSum
                workB[index] = sumB / weightSum
                initialized[index] = true
            }
        }

        // Isotropic 9-point Laplace SOR relaxation over masked pixels.
        val iterations = maxOf(18, passes * 6)
        val omega = 1.5f
        repeat(iterations) {
            for (k in 0 until filled) {
                val index = order[k]
                val x = index % width
                val y = index / width
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                var weightSum = 0f
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val nIndex = ny * width + nx
                        if (!initialized[nIndex]) continue
                        val w = if (dx == 0 || dy == 0) 4f else 1f
                        sumR += workR[nIndex] * w
                        sumG += workG[nIndex] * w
                        sumB += workB[nIndex] * w
                        weightSum += w
                    }
                }
                if (weightSum > 0f) {
                    val targetR = sumR / weightSum
                    val targetG = sumG / weightSum
                    val targetB = sumB / weightSum
                    workR[index] += omega * (targetR - workR[index])
                    workG[index] += omega * (targetG - workG[index])
                    workB[index] += omega * (targetB - workB[index])
                }
            }
        }

        // Measure high-frequency background texture on reliable pixels and transfer it if non-trivial.
        transferTexture(
            pixels = out,
            mask = mask,
            reliable = reliable,
            nearestClean = nearestClean,
            order = order,
            filled = filled,
            workR = workR,
            workG = workG,
            workB = workB,
        )

        for (index in 0 until size) {
            if (mask.data[index].toInt() == 0) continue
            out[index] = Colors.pack(
                Colors.alpha(out[index]),
                workR[index].toInt().coerceIn(0, 255),
                workG[index].toInt().coerceIn(0, 255),
                workB[index].toInt().coerceIn(0, 255),
            )
        }
        return out
    }

    /** True when [pixel] is closer to one of the measured ink colours than to the paper under it. */
    internal fun isInkLikePixel(
        pixel: Int,
        paper: Int,
        mask: TextMask,
        residualLimit: Float = 56f,
    ): Boolean {
        val paperDist = Colors.distance(pixel, paper)
        if (mask.inkArgb != 0) {
            if (Colors.distance(pixel, mask.inkArgb) < paperDist * 0.85f) return true
            if (Colors.isOnColorAxis(pixel, paper, mask.inkArgb, residualLimit, minBlend = 0.25f)) return true
        }
        if (mask.secondaryInkArgb != 0) {
            if (Colors.distance(pixel, mask.secondaryInkArgb) < paperDist * 0.85f) return true
            if (Colors.isOnColorAxis(pixel, paper, mask.secondaryInkArgb, residualLimit, minBlend = 0.25f)) return true
        }
        return false
    }

    private fun transferTexture(
        pixels: IntArray,
        mask: TextMask,
        reliable: BooleanArray,
        nearestClean: IntArray,
        order: IntArray,
        filled: Int,
        workR: FloatArray,
        workG: FloatArray,
        workB: FloatArray,
    ) {
        val width = mask.width
        val height = mask.height
        val size = width * height
        val smoothR = FloatArray(size)
        val smoothG = FloatArray(size)
        val smoothB = FloatArray(size)
        var texEnergy = 0.0
        var texSamples = 0

        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (!reliable[index]) continue
                var sR = 0f
                var sG = 0f
                var sB = 0f
                var count = 0
                for (dy in -2..2) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -2..2) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val nIndex = ny * width + nx
                        if (!reliable[nIndex]) continue
                        val p = pixels[nIndex]
                        sR += Colors.red(p)
                        sG += Colors.green(p)
                        sB += Colors.blue(p)
                        count++
                    }
                }
                if (count > 0) {
                    val mR = sR / count
                    val mG = sG / count
                    val mB = sB / count
                    smoothR[index] = mR
                    smoothG[index] = mG
                    smoothB[index] = mB
                    val here = pixels[index]
                    val dr = Colors.red(here) - mR
                    val dg = Colors.green(here) - mG
                    val db = Colors.blue(here) - mB
                    texEnergy += (dr * dr + dg * dg + db * db) / 3.0
                    texSamples++
                }
            }
        }

        if (texSamples < 16) return
        val texRms = kotlin.math.sqrt(texEnergy / texSamples).toFloat()
        if (texRms < MIN_TRANSFER_RMS) return

        for (k in 0 until filled) {
            val index = order[k]
            val bIndex = nearestClean[index]
            if (bIndex < 0) continue
            val x = index % width
            val y = index / width
            val bx = bIndex % width
            val by = bIndex / width
            val sx = (2 * bx - x).coerceIn(0, width - 1)
            val sy = (2 * by - y).coerceIn(0, height - 1)
            val reflected = sy * width + sx
            val sourceIdx = if (reliable[reflected]) reflected else bIndex
            val sourcePixel = pixels[sourceIdx]
            workR[index] += (Colors.red(sourcePixel) - smoothR[sourceIdx]).coerceIn(-TEXTURE_CAP, TEXTURE_CAP)
            workG[index] += (Colors.green(sourcePixel) - smoothG[sourceIdx]).coerceIn(-TEXTURE_CAP, TEXTURE_CAP)
            workB[index] += (Colors.blue(sourcePixel) - smoothB[sourceIdx]).coerceIn(-TEXTURE_CAP, TEXTURE_CAP)
        }
    }

    private fun hasMaskedNeighbour(mask: TextMask, x: Int, y: Int, width: Int, height: Int): Boolean {
        for (dy in -1..1) {
            val ny = y + dy
            if (ny < 0 || ny >= height) continue
            for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = x + dx
                if (nx < 0 || nx >= width) continue
                if (mask.data[ny * width + nx].toInt() != 0) return true
            }
        }
        return false
    }

    private const val MIN_TRANSFER_RMS = 3.5f
    private const val TEXTURE_CAP = 55f
}
