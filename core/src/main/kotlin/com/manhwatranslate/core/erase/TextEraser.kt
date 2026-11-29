package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors

enum class EraseMode {
    /** Pick SOLID for flat bubbles, MODEL/DIFFUSION for textured or gradient backgrounds. */
    AUTO,
    /** Paint the fitted background surface over the letters, then match the seam colours. */
    SOLID,
    /** Grow the surrounding colours into the letters (harmonic + texture-preserving diffusion). */
    DIFFUSION,
    /** Rebuild the hidden background with the trained on-device fill model (FillNet). */
    MODEL,
}

data class EraseOptions(
    val mode: EraseMode = EraseMode.AUTO,
    val solidContrastThreshold: Float = 6f,
    val maxSurfaceError: Float = 12f,
    val diffusionPasses: Int = 3,
    val matchBackground: Boolean = true,
    /** After the fill, keeps going over ink the mask missed right next to it. */
    val removeResidualInk: Boolean = true,
    /** Retained for option compatibility; harmonic diffusion already matches the seam directly. */
    val seamCorrectDiffusion: Boolean = true,
    val seamCorrectionLimit: Float = 36f,
)

data class EraseStats(
    val mode: EraseMode,
    val pixelsErased: Int,
    val usedSurface: Boolean = false,
)

/**
 * Removes masked letter pixels by reconstructing the background underneath them.
 */
class TextEraser(
    private val options: EraseOptions = EraseOptions(),
    /** Optional neural background filler; when absent or rejected, falls back to surface/harmonic fill. */
    private val filler: BackgroundFiller? = null,
) {

    fun erase(target: ArgbImage, mask: TextMask): EraseStats {
        val mode = resolveMode(mask)
        var erased = 0
        val surface = mask.surface
        var usedModel = false

        when (mode) {
            EraseMode.SOLID -> {
                erased = eraseSolid(target, mask, surface)
            }
            EraseMode.DIFFUSION -> {
                erased = diffuse(target, mask)
                if (options.removeResidualInk) {
                    erased += eraseResidualInk(target, mask)
                }
            }
            EraseMode.MODEL -> {
                erased = fillWithModel(target, mask)
                if (erased > 0) {
                    usedModel = true
                    if (options.removeResidualInk) {
                        erased += eraseResidualInk(target, mask)
                    }
                } else {
                    erased = if (mask.backgroundContrast <= options.solidContrastThreshold &&
                        mask.surfaceError <= options.maxSurfaceError
                    ) {
                        eraseSolid(target, mask, surface)
                    } else {
                        val d = diffuse(target, mask)
                        if (options.removeResidualInk) d + eraseResidualInk(target, mask) else d
                    }
                }
            }
            EraseMode.AUTO -> Unit
        }

        val finalMode = if (mode == EraseMode.MODEL && !usedModel) {
            if (mask.backgroundContrast <= options.solidContrastThreshold &&
                mask.surfaceError <= options.maxSurfaceError
            ) {
                EraseMode.SOLID
            } else {
                EraseMode.DIFFUSION
            }
        } else {
            mode
        }
        return EraseStats(finalMode, erased, usedSurface = surface != null && (finalMode == EraseMode.SOLID || finalMode == EraseMode.MODEL))
    }

    private fun eraseSolid(target: ArgbImage, mask: TextMask, surface: BackgroundSurface?): Int {
        val pixels = target.pixels
        val width = mask.width
        var erased = 0
        for (index in mask.data.indices) {
            if (mask.data[index].toInt() == 0) continue
            val x = index % width
            val y = index / width
            val color = surface?.argbAt(x, y) ?: mask.backgroundArgb
            pixels[(mask.top + y) * target.width + mask.left + x] = color
            erased++
        }
        if (options.matchBackground && surface != null) {
            applyHarmonicSeamCorrection(target, mask, surface)
        }
        if (options.removeResidualInk) {
            erased += eraseResidualInk(target, mask)
        }
        if (mask.backgroundContrast <= FLAT_PAPER_CONTRAST && mask.surfaceError <= FLAT_PAPER_ERROR) {
            flattenPaperHalo(target, mask)
        }
        return erased
    }

    /**
     * On flat paper the fitted fill and the compression halo around the letters are a shade off
     * the real paper, which leaves a faint silhouette of the old text. Painting both with the
     * paper colour the rest of the box already has removes it. Only pixels already within
     * [HALO_TOLERANCE] of that colour move, so artwork and outlines are never repainted.
     */
    private fun flattenPaperHalo(target: ArgbImage, mask: TextMask) {
        val counts = HashMap<Int, Int>()
        var sampled = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (nearMask(mask, x, y, mask.width, mask.height, HALO_RADIUS)) continue
                val color = target.get(mask.left + x, mask.top + y)
                counts[color] = (counts[color] ?: 0) + 1
                sampled++
            }
        }
        if (sampled == 0) return
        val paper = counts.maxByOrNull { it.value }?.takeIf { it.value >= sampled * MIN_PAPER_SHARE }?.key ?: return
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!nearMask(mask, x, y, mask.width, mask.height, HALO_RADIUS)) continue
                val pageX = mask.left + x
                val pageY = mask.top + y
                if (Colors.distance(target.get(pageX, pageY), paper) <= HALO_TOLERANCE) {
                    target.set(pageX, pageY, paper)
                }
            }
        }
    }

    private fun resolveMode(mask: TextMask): EraseMode = when (options.mode) {
        EraseMode.AUTO -> when {
            mask.backgroundContrast <= 3.5f && mask.surfaceError <= 6f -> EraseMode.SOLID
            filler != null -> EraseMode.MODEL
            mask.backgroundContrast <= options.solidContrastThreshold &&
                mask.surfaceError <= options.maxSurfaceError -> EraseMode.SOLID
            else -> EraseMode.DIFFUSION
        }
        else -> options.mode
    }

    private fun fillWithModel(target: ArgbImage, mask: TextMask): Int {
        val model = filler ?: return 0
        val context = MODEL_CONTEXT
        val rect = RectI(
            mask.left - context,
            mask.top - context,
            mask.right + context,
            mask.bottom + context,
        ).clamped(target.width, target.height) ?: return 0
        val crop = target.crop(rect)
        val local = TextMask(
            left = mask.left - rect.left,
            top = mask.top - rect.top,
            width = mask.width,
            height = mask.height,
            data = mask.data,
            backgroundArgb = mask.backgroundArgb,
            backgroundContrast = mask.backgroundContrast,
            inkArgb = mask.inkArgb,
            surface = mask.surface,
            metrics = mask.metrics,
            secondaryInkArgb = mask.secondaryInkArgb,
            surfaceError = mask.surfaceError,
            roiMask = mask.roiMask,
        )
        val rebuilt = try {
            model.fill(crop, local)
        } catch (_: Throwable) {
            null
        } ?: return 0
        if (rebuilt.width != crop.width || rebuilt.height != crop.height) return 0
        anchorColour(rebuilt, crop, local, mask)
        if (driftedFromBackground(rebuilt, crop, local, mask)) return 0
        var erased = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                target.set(mask.left + x, mask.top + y, rebuilt.get(local.left + x, local.top + y))
                erased++
            }
        }
        return erased
    }

    /**
     * Slides the model fill so its median colour matches the clean background around the mask,
     * preserving gradients and textures while preventing dark/light bias patches.
     */
    private fun anchorColour(rebuilt: ArgbImage, crop: ArgbImage, local: TextMask, mask: TextMask) {
        val around = ArrayList<Int>(crop.pixels.size / 2)
        for (y in 0 until crop.height) {
            for (x in 0 until crop.width) {
                val insideRegion = x >= local.left && y >= local.top && x < local.right && y < local.bottom
                if (insideRegion && mask.at(x - local.left, y - local.top)) continue
                around += crop.get(x, y)
            }
        }
        val filled = ArrayList<Int>(mask.markedCount())
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (mask.at(x, y)) filled += rebuilt.get(local.left + x, local.top + y)
            }
        }
        if (around.isEmpty() || filled.isEmpty()) return
        val paper = medianColour(around)
        val paint = medianColour(filled)
        val shiftRed = Colors.red(paper) - Colors.red(paint)
        val shiftGreen = Colors.green(paper) - Colors.green(paint)
        val shiftBlue = Colors.blue(paper) - Colors.blue(paint)
        if (shiftRed == 0 && shiftGreen == 0 && shiftBlue == 0) return
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val targetX = local.left + x
                val targetY = local.top + y
                val pixel = rebuilt.get(targetX, targetY)
                rebuilt.set(
                    targetX,
                    targetY,
                    Colors.opaque(
                        (Colors.red(pixel) + shiftRed).coerceIn(0, 255),
                        (Colors.green(pixel) + shiftGreen).coerceIn(0, 255),
                        (Colors.blue(pixel) + shiftBlue).coerceIn(0, 255),
                    ),
                )
            }
        }
    }

    private fun driftedFromBackground(
        rebuilt: ArgbImage,
        crop: ArgbImage,
        local: TextMask,
        mask: TextMask,
    ): Boolean {
        if (mask.backgroundContrast > 6f) return false
        val around = ArrayList<Int>(crop.pixels.size / 2)
        for (y in 0 until crop.height) {
            for (x in 0 until crop.width) {
                val insideRegion = x >= local.left && y >= local.top && x < local.right && y < local.bottom
                if (insideRegion && mask.at(x - local.left, y - local.top)) continue
                around += crop.get(x, y)
            }
        }
        if (around.isEmpty()) return false
        val paper = medianColour(around)
        var sum = 0.0
        var count = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                sum += Colors.distance(rebuilt.get(local.left + x, local.top + y), paper)
                count++
            }
        }
        return count > 0 && (sum / count) > MAX_FLAT_MODEL_DRIFT
    }

    private fun medianColour(pixels: List<Int>): Int {
        val reds = IntArray(pixels.size) { Colors.red(pixels[it]) }.apply { sort() }
        val greens = IntArray(pixels.size) { Colors.green(pixels[it]) }.apply { sort() }
        val blues = IntArray(pixels.size) { Colors.blue(pixels[it]) }.apply { sort() }
        val middle = pixels.size / 2
        return Colors.opaque(reds[middle], greens[middle], blues[middle])
    }

    private companion object {
        const val MODEL_CONTEXT = 24
        const val FLAT_PAPER_CONTRAST = 3.5f
        const val FLAT_PAPER_ERROR = 6f
        const val HALO_RADIUS = 4
        const val HALO_TOLERANCE = 10f
        const val MIN_PAPER_SHARE = 0.4f
        const val MAX_FLAT_MODEL_DRIFT = 28.0
    }

    /**
     * Solves Laplace's equation inside the mask from clean rim colour offsets (real_rim - surface),
     * excluding anti-aliased ink fringes and outlier borders. Because harmonic interpolation has
     * no premature decay, even wide letter strokes match the surrounding paper seamlessly with no
     * ghost silhouette left behind.
     */
    private fun applyHarmonicSeamCorrection(
        target: ArgbImage,
        mask: TextMask,
        surface: BackgroundSurface,
    ) {
        val width = mask.width
        val height = mask.height
        val pageWidth = target.width
        val pixels = target.pixels
        val size = width * height

        val candidateErr = FloatArray(size)
        val candidateFlag = BooleanArray(size)
        val errors = FloatArray(size)
        var errCount = 0

        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (mask.data[index].toInt() != 0) continue
                if (!nearMask(mask, x, y, width, height, radius = 2)) continue
                val pixel = pixels[(mask.top + y) * pageWidth + mask.left + x]
                val bg = surface.argbAt(x, y)
                if (isInkLikePixel(pixel, bg, mask, residualLimit = 44f)) continue
                val dist = Colors.distance(pixel, bg)
                candidateErr[index] = dist
                candidateFlag[index] = true
                errors[errCount++] = dist
            }
        }
        if (errCount == 0) return

        val sortedErrors = errors.copyOf(errCount).apply { sort() }
        val medianErr = sortedErrors[errCount / 2]
        val outlierCutoff = maxOf(28f, medianErr * 2.5f)

        val deltaR = FloatArray(size)
        val deltaG = FloatArray(size)
        val deltaB = FloatArray(size)
        val seeded = BooleanArray(size)
        var anySeed = false

        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (!candidateFlag[index] || candidateErr[index] > outlierCutoff) continue
                val pixel = pixels[(mask.top + y) * pageWidth + mask.left + x]
                deltaR[index] = Colors.red(pixel) - surface.redAt(x, y)
                deltaG[index] = Colors.green(pixel) - surface.greenAt(x, y)
                deltaB[index] = Colors.blue(pixel) - surface.blueAt(x, y)
                seeded[index] = true
                anySeed = true
            }
        }
        if (!anySeed) return

        // Collect masked indices for fast relaxation without scanning unmasked pixels each pass.
        val masked = IntArray(size)
        var maskedCount = 0
        for (index in 0 until size) {
            if (mask.data[index].toInt() != 0) masked[maskedCount++] = index
        }
        if (maskedCount == 0) return

        // Seed initial delta inside the mask with the median rim offset for fast SOR convergence.
        var meanR = 0.0
        var meanG = 0.0
        var meanB = 0.0
        var seedCount = 0
        for (index in 0 until size) {
            if (seeded[index]) {
                meanR += deltaR[index]
                meanG += deltaG[index]
                meanB += deltaB[index]
                seedCount++
            }
        }
        val initR = (meanR / seedCount).toFloat()
        val initG = (meanG / seedCount).toFloat()
        val initB = (meanB / seedCount).toFloat()
        for (k in 0 until maskedCount) {
            val idx = masked[k]
            deltaR[idx] = initR
            deltaG[idx] = initG
            deltaB[idx] = initB
        }

        val omega = 1.55f
        repeat(24) {
            for (k in 0 until maskedCount) {
                val index = masked[k]
                val x = index % width
                val y = index / width
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                var count = 0
                if (x > 0 && (mask.data[index - 1].toInt() != 0 || seeded[index - 1])) {
                    sumR += deltaR[index - 1]; sumG += deltaG[index - 1]; sumB += deltaB[index - 1]; count++
                }
                if (x + 1 < width && (mask.data[index + 1].toInt() != 0 || seeded[index + 1])) {
                    sumR += deltaR[index + 1]; sumG += deltaG[index + 1]; sumB += deltaB[index + 1]; count++
                }
                if (y > 0 && (mask.data[index - width].toInt() != 0 || seeded[index - width])) {
                    sumR += deltaR[index - width]; sumG += deltaG[index - width]; sumB += deltaB[index - width]; count++
                }
                if (y + 1 < height && (mask.data[index + width].toInt() != 0 || seeded[index + width])) {
                    sumR += deltaR[index + width]; sumG += deltaG[index + width]; sumB += deltaB[index + width]; count++
                }
                if (count > 0) {
                    val avgR = sumR / count
                    val avgG = sumG / count
                    val avgB = sumB / count
                    deltaR[index] = deltaR[index] + omega * (avgR - deltaR[index])
                    deltaG[index] = deltaG[index] + omega * (avgG - deltaG[index])
                    deltaB[index] = deltaB[index] + omega * (avgB - deltaB[index])
                }
            }
        }

        val limit = options.seamCorrectionLimit
        for (k in 0 until maskedCount) {
            val index = masked[k]
            val x = index % width
            val y = index / width
            val pageIndex = (mask.top + y) * pageWidth + mask.left + x
            val pixel = pixels[pageIndex]
            val red = (Colors.red(pixel) + deltaR[index].coerceIn(-limit, limit)).toInt().coerceIn(0, 255)
            val green = (Colors.green(pixel) + deltaG[index].coerceIn(-limit, limit)).toInt().coerceIn(0, 255)
            val blue = (Colors.blue(pixel) + deltaB[index].coerceIn(-limit, limit)).toInt().coerceIn(0, 255)
            pixels[pageIndex] = Colors.pack(Colors.alpha(pixel), red, green, blue)
        }
    }

    /**
     * Cleans anti-aliased rims and thin leftover ink strokes immediately adjacent to the mask.
     * Restricted to [nearMask] so distant speech bubble borders or unrelated artwork in the margin
     * are never erased.
     */
    private fun eraseResidualInk(target: ArgbImage, mask: TextMask): Int {
        val surface = mask.surface
        val width = mask.width
        val height = mask.height
        val pageWidth = target.width
        val pixels = target.pixels
        var painted = 0

        val roi = mask.roiMask
        repeat(2) { pass ->
            val replacements = ArrayList<Pair<Int, Int>>()
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val idx = y * width + x
                    if (mask.data[idx].toInt() != 0) continue
                    if (roi != null && !nearRoi(roi, x, y, width, height)) continue
                    if (!nearMask(mask, x, y, width, height, radius = 2)) continue
                    val pageIndex = (mask.top + y) * pageWidth + mask.left + x
                    val pixel = pixels[pageIndex]
                    val paper = surface?.argbAt(x, y) ?: mask.backgroundArgb
                    val paperDistance = Colors.distance(pixel, paper)
                    if (paperDistance <= 22f) continue
                    if (!isInkLikePixel(pixel, paper, mask, residualLimit = 56f)) continue
                    val replacement = cleanNeighborOrPaper(pixels, mask, x, y, pageWidth, paper)
                    replacements += pageIndex to replacement
                }
            }
            for ((pageIndex, color) in replacements) {
                pixels[pageIndex] = color
            }
            painted += replacements.size
            if (replacements.isEmpty() || pass == 1) return painted
        }
        return painted
    }

    private fun nearRoi(roi: ByteArray, x: Int, y: Int, width: Int, height: Int): Boolean {
        if (roi[y * width + x].toInt() != 0) return true
        for (dy in -1..1) {
            val ny = y + dy
            if (ny < 0 || ny >= height) continue
            for (dx in -1..1) {
                val nx = x + dx
                if (nx < 0 || nx >= width) continue
                if (roi[ny * width + nx].toInt() != 0) return true
            }
        }
        return false
    }

    private fun cleanNeighborOrPaper(
        pixels: IntArray,
        mask: TextMask,
        cx: Int,
        cy: Int,
        pageWidth: Int,
        fallback: Int,
    ): Int {
        var r = 0
        var g = 0
        var b = 0
        var count = 0
        for (dy in -1..1) {
            val ny = cy + dy
            if (ny < 0 || ny >= mask.height) continue
            for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = cx + dx
                if (nx < 0 || nx >= mask.width) continue
                val nIdx = ny * mask.width + nx
                if (mask.data[nIdx].toInt() == 0) continue
                val pixel = pixels[(mask.top + ny) * pageWidth + mask.left + nx]
                r += Colors.red(pixel)
                g += Colors.green(pixel)
                b += Colors.blue(pixel)
                count++
            }
        }
        return if (count > 0) Colors.opaque(r / count, g / count, b / count) else fallback
    }

    private fun isInkLikePixel(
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

    private fun nearMask(mask: TextMask, x: Int, y: Int, width: Int, height: Int, radius: Int = 2): Boolean {
        val yFrom = maxOf(0, y - radius)
        val yTo = minOf(height - 1, y + radius)
        val xFrom = maxOf(0, x - radius)
        val xTo = minOf(width - 1, x + radius)
        for (ny in yFrom..yTo) {
            val rowOffset = ny * width
            for (nx in xFrom..xTo) {
                if (mask.data[rowOffset + nx].toInt() != 0) return true
            }
        }
        return false
    }

    /**
     * Distance-ordered harmonic + texture-preserving inpainting:
     * 1. Identifies reliable non-ink boundary pixels so residual glyph edges never seed streaks.
     * 2. Initializes masked pixels shell-by-shell via inverse-distance weighted averaging (no Voronoi spikes).
     * 3. Runs isotropic 9-point Laplace SOR relaxation over masked pixels so gradients & shading flow cleanly.
     * 4. If the surrounding background is genuinely grainy/textured, transfers reflected high-frequency
     *    detail from clean background pixels so the patch matches paper grain instead of blurring.
     */
    private fun diffuse(target: ArgbImage, mask: TextMask): Int {
        val width = mask.width
        val height = mask.height
        val pageWidth = target.width
        val pixels = target.pixels
        val size = width * height
        val surface = mask.surface

        val reliable = BooleanArray(size)
        var reliableCount = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (mask.data[index].toInt() != 0) continue
                val pixel = pixels[(mask.top + y) * pageWidth + mask.left + x]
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
            var count = 0
            for (index in 0 until size) {
                if (mask.data[index].toInt() == 0) continue
                val x = index % width
                val y = index / width
                pixels[(mask.top + y) * pageWidth + mask.left + x] =
                    surface?.argbAt(x, y) ?: mask.backgroundArgb
                count++
            }
            return count
        }

        val workR = FloatArray(size)
        val workG = FloatArray(size)
        val workB = FloatArray(size)
        val initialized = BooleanArray(size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                val pixel = pixels[(mask.top + y) * pageWidth + mask.left + x]
                workR[index] = Colors.red(pixel).toFloat()
                workG[index] = Colors.green(pixel).toFloat()
                workB[index] = Colors.blue(pixel).toFloat()
                if (reliable[index]) initialized[index] = true
            }
        }

        // Handle any masked island disconnected from reliable pixels before shell fill.
        for (index in 0 until size) {
            if (mask.data[index].toInt() != 0 && dist[index] < 0) {
                val x = index % width
                val y = index / width
                val fallback = surface?.argbAt(x, y) ?: mask.backgroundArgb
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
        val passes = maxOf(18, options.diffusionPasses * 6)
        val omega = 1.5f
        repeat(passes) {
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
        applyTextureTransfer(
            pixels = pixels,
            mask = mask,
            reliable = reliable,
            nearestClean = nearestClean,
            order = order,
            filled = filled,
            workR = workR,
            workG = workG,
            workB = workB,
            pageWidth = pageWidth,
        )

        var totalErased = 0
        for (index in 0 until size) {
            if (mask.data[index].toInt() == 0) continue
            val x = index % width
            val y = index / width
            val pageIndex = (mask.top + y) * pageWidth + mask.left + x
            val oldPixel = pixels[pageIndex]
            val red = workR[index].toInt().coerceIn(0, 255)
            val green = workG[index].toInt().coerceIn(0, 255)
            val blue = workB[index].toInt().coerceIn(0, 255)
            pixels[pageIndex] = Colors.pack(Colors.alpha(oldPixel), red, green, blue)
            totalErased++
        }
        return totalErased
    }

    private fun applyTextureTransfer(
        pixels: IntArray,
        mask: TextMask,
        reliable: BooleanArray,
        nearestClean: IntArray,
        order: IntArray,
        filled: Int,
        workR: FloatArray,
        workG: FloatArray,
        workB: FloatArray,
        pageWidth: Int,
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
                        val p = pixels[(mask.top + ny) * pageWidth + mask.left + nx]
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
                    val here = pixels[(mask.top + y) * pageWidth + mask.left + x]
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
        if (texRms < 3.5f) return

        val texCap = 55f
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
            val sourcePixel = pixels[(mask.top + sourceIdx / width) * pageWidth + mask.left + sourceIdx % width]
            val dR = (Colors.red(sourcePixel) - smoothR[sourceIdx]).coerceIn(-texCap, texCap)
            val dG = (Colors.green(sourcePixel) - smoothG[sourceIdx]).coerceIn(-texCap, texCap)
            val dB = (Colors.blue(sourcePixel) - smoothB[sourceIdx]).coerceIn(-texCap, texCap)
            workR[index] += dR
            workG[index] += dG
            workB[index] += dB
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
}
