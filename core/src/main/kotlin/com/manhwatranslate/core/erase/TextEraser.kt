package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors

enum class EraseMode {
    /** Pick SOLID for flat bubbles, DIFFUSION for textured or gradient backgrounds. */
    AUTO,
    /** Paint the fitted background surface over the letters, then match the seam colours. */
    SOLID,
    /** Grow the surrounding colours into the letters (nearest-neighbour diffusion). */
    DIFFUSION,
}

data class EraseOptions(
    val mode: EraseMode = EraseMode.AUTO,
    val solidContrastThreshold: Float = 6f,
    val diffusionPasses: Int = 3,
    val matchBackground: Boolean = true,
    /** After the fill, keeps going over ink the mask missed right next to it. */
    val removeResidualInk: Boolean = true,
    /** Applies the seam colour correction on textured fills too, not just flat ones. */
    val seamCorrectDiffusion: Boolean = true,
    /**
     * How far off the paper-to-ink colour line a leftover pixel may sit and still be painted over
     * as stray lettering. Colour marks of another hue stay on the page.
     */
    val inkResidualLimit: Float = InkAxis.DEFAULT_RESIDUAL_LIMIT,
)

data class EraseStats(
    val mode: EraseMode,
    val pixelsErased: Int,
    val usedSurface: Boolean = false,
)

/** How many pixels of the fill edge are blended back into the page, so the patch has no step. */
private const val FEATHER_DEPTH = 3

/** How far from the fitted paper a pixel may sit and still be taken as paper on the rim. */
private const val SEED_PAPER_TOLERANCE = 40f

/** How far around a swept pixel the clean paper it is painted with is read from. */
private const val LOCAL_PAPER_RADIUS = 4

/** Smoothing passes over the rim correction, so two rims meeting mid-patch do not show a step. */
private const val CORRECTION_PASSES = 16

/** Largest level shift the rim may push into the patch before it is no longer paper grain. */
private const val CORRECTION_LIMIT = 32f

private val STEP_X = intArrayOf(-1, 1, 0, 0)
private val STEP_Y = intArrayOf(0, 0, -1, 1)

/**
 * Removes masked letter pixels by reconstructing the background underneath them.
 */
class TextEraser(
    private val options: EraseOptions = EraseOptions(),
) {

    fun erase(target: ArgbImage, mask: TextMask): EraseStats {
        val mode = resolveMode(mask)
        val pixels = target.pixels
        val width = mask.width
        var erased = 0
        val surface = mask.surface

        when (mode) {
            EraseMode.SOLID -> {
                for (index in mask.data.indices) {
                    if (mask.data[index].toInt() == 0) continue
                    val x = index % width
                    val y = index / width
                    val color = surface?.argbAt(x, y) ?: mask.backgroundArgb
                    pixels[(mask.top + y) * target.width + mask.left + x] = color
                    erased++
                }
                if (options.matchBackground && surface != null) applySeamCorrection(target, mask, surface)
                if (options.removeResidualInk) erased += eraseResidualInk(target, mask)
            }
            EraseMode.DIFFUSION -> {
                erased = diffuse(target, mask)
                smoothInsideMask(target, mask, passes = maxOf(1, options.diffusionPasses))
                if (options.matchBackground && options.seamCorrectDiffusion && mask.surface != null) {
                    applySeamCorrection(target, mask, mask.surface)
                }
                if (options.removeResidualInk) erased += eraseResidualInk(target, mask)
            }
            EraseMode.AUTO -> Unit
        }

        featherRim(target, mask, surface)
        return EraseStats(mode, erased, usedSurface = surface != null && mode == EraseMode.SOLID)
    }

    /**
     * The fill's rim is a step away from the page wherever the colour is not exact, and a step
     * along a straight run of pixels reads as a patch. The outermost pixels of the mask are
     * brought closer to the paper that lies just outside, so the patch has no visible edge
     * however far off the fill is.
     */
    private fun featherRim(target: ArgbImage, mask: TextMask, surface: BackgroundSurface?) {
        val width = mask.width
        val height = mask.height
        val depth = IntArray(width * height)
        val queue = IntArray(width * height)
        var head = 0
        var tail = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (mask.data[index].toInt() == 0) continue
                var edge = false
                for (dir in 0 until 4) {
                    val nx = x + STEP_X[dir]
                    val ny = y + STEP_Y[dir]
                    if (nx < 0 || ny < 0 || nx >= width || ny >= height || mask.data[ny * width + nx].toInt() == 0) {
                        edge = true
                        break
                    }
                }
                if (!edge) continue
                depth[index] = 1
                queue[tail++] = index
            }
        }
        while (head < tail) {
            val index = queue[head++]
            val next = depth[index] + 1
            if (next > FEATHER_DEPTH) continue
            val x = index % width
            val y = index / width
            for (dir in 0 until 4) {
                val nx = x + STEP_X[dir]
                val ny = y + STEP_Y[dir]
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue
                val neighbour = ny * width + nx
                if (mask.data[neighbour].toInt() == 0 || depth[neighbour] > 0) continue
                depth[neighbour] = next
                queue[tail++] = neighbour
            }
        }
        val pageWidth = target.width
        for (index in queue.copyOf(tail).indices) {
            val position = queue[index]
            val depthHere = depth[position]
            if (depthHere <= 0 || depthHere > FEATHER_DEPTH) continue
            val x = position % width
            val y = position / width
            val fallback = surface?.argbAt(x, y) ?: mask.backgroundArgb
            val paper = localPaper(target, mask, surface, x, y, fallback)
            val pageIndex = (mask.top + y) * pageWidth + mask.left + x
            val filled = target.pixels[pageIndex]
            val alpha = depthHere.toFloat() / (FEATHER_DEPTH + 1)
            target.pixels[pageIndex] = Colors.pack(
                Colors.alpha(filled),
                blend(Colors.red(paper), Colors.red(filled), alpha),
                blend(Colors.green(paper), Colors.green(filled), alpha),
                blend(Colors.blue(paper), Colors.blue(filled), alpha),
            )
        }
    }

    private fun blend(paper: Int, filled: Int, alpha: Float): Int {
        val value = (paper * (1f - alpha) + filled * alpha).toInt()
        return value.coerceIn(0, 255)
    }

    private fun resolveMode(mask: TextMask): EraseMode = when (options.mode) {
        // Lettering that sits on artwork has no bubble colour to paint back: one flat fill would
        // leave a block of paper on the drawing, so it is grown back from the artwork around it.
        EraseMode.AUTO -> if (mask.backgroundContrast > options.solidContrastThreshold || mask.onArtwork) {
            EraseMode.DIFFUSION
        } else {
            EraseMode.SOLID
        }
        else -> options.mode
    }

    /**
     * The fitted surface is smooth, real paper is not. The difference between the two along the
     * rim of the letters is carried into the patch unchanged, so a fill that came out a few levels
     * off the local paper lands back on it instead of showing as a stained rectangle.
     */
    private fun applySeamCorrection(target: ArgbImage, mask: TextMask, surface: BackgroundSurface) {
        val width = mask.width
        val height = mask.height
        val pageWidth = target.width
        val pixels = target.pixels
        val size = width * height
        val deltaR = FloatArray(size)
        val deltaG = FloatArray(size)
        val deltaB = FloatArray(size)
        val scratchR = FloatArray(size)
        val scratchG = FloatArray(size)
        val scratchB = FloatArray(size)
        val fixed = BooleanArray(size)

        var seeded = false
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (mask.data[index].toInt() != 0) continue
                val pageIndex = (mask.top + y) * pageWidth + mask.left + x
                val pixel = pixels[pageIndex]
                val paper = surface.argbAt(x, y)
                // The rim carries paper, not the outline of the bubble or the art behind it.
                if (Colors.distance(pixel, paper) > SEED_PAPER_TOLERANCE) continue
                // A ghost of the lettering sits on the rim as a dark or coloured fringe. Seeding
                // from it would push that colour into the patch and leave dots where letters were.
                if (InkAxis.isInkLike(pixel, paper, mask.inkArgb, residualLimit = 40f)) continue
                deltaR[index] = Colors.red(pixel) - surface.redAt(x, y)
                deltaG[index] = Colors.green(pixel) - surface.greenAt(x, y)
                deltaB[index] = Colors.blue(pixel) - surface.blueAt(x, y)
                fixed[index] = true
                seeded = true
            }
        }
        if (!seeded) return
        // Nearest rim value first: the rim is what the bubble actually looks like there, and a
        // patch several letters wide has to carry that value all the way to its middle.
        val queue = IntArray(size)
        var head = 0
        var tail = 0
        val assigned = BooleanArray(size)
        for (index in 0 until size) {
            if (!fixed[index]) continue
            assigned[index] = true
            queue[tail++] = index
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            for (dir in 0 until 4) {
                val nx = x + STEP_X[dir]
                val ny = y + STEP_Y[dir]
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue
                val neighbour = ny * width + nx
                if (assigned[neighbour]) continue
                assigned[neighbour] = true
                deltaR[neighbour] = deltaR[index]
                deltaG[neighbour] = deltaG[index]
                deltaB[neighbour] = deltaB[index]
                if (mask.data[neighbour].toInt() != 0) queue[tail++] = neighbour
            }
        }

        // The patch takes the level of the rim but not its grain: averaging over the whole patch
        // leaves a smooth fill that still sits on the paper colour instead of a few levels off.
        repeat(CORRECTION_PASSES) {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val index = y * width + x
                    if (mask.data[index].toInt() == 0 || fixed[index]) continue
                    var sumR = deltaR[index]
                    var sumG = deltaG[index]
                    var sumB = deltaB[index]
                    var count = 1
                    for (dy in -1..1) {
                        val ny = y + dy
                        if (ny < 0 || ny >= height) continue
                        for (dx in -1..1) {
                            val nx = x + dx
                            if (nx < 0 || nx >= width) continue
                            val neighbour = ny * width + nx
                            sumR += deltaR[neighbour]
                            sumG += deltaG[neighbour]
                            sumB += deltaB[neighbour]
                            count++
                        }
                    }
                    val divisor = count.toFloat()
                    scratchR[index] = sumR / divisor
                    scratchG[index] = sumG / divisor
                    scratchB[index] = sumB / divisor
                }
            }
            for (index in 0 until size) {
                if (mask.data[index].toInt() == 0 || fixed[index]) continue
                deltaR[index] = scratchR[index]
                deltaG[index] = scratchG[index]
                deltaB[index] = scratchB[index]
            }
        }

        // The correction follows the paper around the patch; past this much it stops being paper
        // and starts being a stain, so the pushed channel is held within a few levels of the fit.
        val limit = CORRECTION_LIMIT
        for (index in 0 until size) {
            if (mask.data[index].toInt() == 0) continue
            val x = index % width
            val y = index / width
            val pageIndex = (mask.top + y) * pageWidth + mask.left + x
            val pixel = pixels[pageIndex]
            val red = (Colors.red(pixel) + deltaR[index].coerceIn(-limit, limit)).toInt()
            val green = (Colors.green(pixel) + deltaG[index].coerceIn(-limit, limit)).toInt()
            val blue = (Colors.blue(pixel) + deltaB[index].coerceIn(-limit, limit)).toInt()
            pixels[pageIndex] = Colors.pack(
                Colors.alpha(pixel),
                red.coerceIn(0, 255),
                green.coerceIn(0, 255),
                blue.coerceIn(0, 255),
            )
        }
    }

    /**
     * Anti-aliased rims and letters whose box was drawn a little short leave a grey ghost behind.
     * Anything still much closer to the letter colour than to the reconstructed paper, and close
     * to what was just erased, gets the paper colour too; artwork of another colour is untouched.
     */
    private fun eraseResidualInk(target: ArgbImage, mask: TextMask): Int {
        val surface = mask.surface ?: return 0
        val width = mask.width
        val height = mask.height
        val pageWidth = target.width
        val pixels = target.pixels
        var painted = 0
        repeat(2) { pass ->
            var changed = 0
            for (y in 0 until height) {
                for (x in 0 until width) {
                    if (mask.data[y * width + x].toInt() != 0) continue
                    // Only the rim just outside the letters is swept. Anything further out is
                    // artwork the mask deliberately left standing, and painting it with the
                    // paper colour is the patch that covered the panel behind the bubble.
                    if (!nearMask(mask, x, y, width, height)) continue
                    val pageIndex = (mask.top + y) * pageWidth + mask.left + x
                    val pixel = pixels[pageIndex]
                    val paper = surface.argbAt(x, y)
                    val paperDistance = Colors.distance(pixel, paper)
                    if (paperDistance <= 20f) continue
                    // Only a pixel on the paper-to-ink line is lettering that survived the mask;
                    // a coloured mark of another hue is part of the artwork and stays.
                    if (!InkAxis.isInkLike(pixel, paper, mask.inkArgb, options.inkResidualLimit)) continue
                    pixels[pageIndex] = localPaper(target, mask, surface, x, y, paper)
                    changed++
                }
            }
            painted += changed
            if (changed == 0 || pass == 1) return painted
        }
        return painted
    }

    /**
     * Colour of the paper right around a pixel the mask missed. The smooth fit can sit a few
     * levels off where the bubble is shaded, and painting the fit there leaves a dot of another
     * tone in a patch that otherwise matches, so the clean paper next door is read instead.
     */
    private fun localPaper(
        target: ArgbImage,
        mask: TextMask,
        surface: BackgroundSurface?,
        x: Int,
        y: Int,
        fallback: Int,
    ): Int {
        val width = mask.width
        val height = mask.height
        val pageWidth = target.width
        var radius = 1
        while (radius <= LOCAL_PAPER_RADIUS) {
            var sumR = 0f
            var sumG = 0f
            var sumB = 0f
            var count = 0
            val band = radius - 1
            for (ny in (y - radius)..(y + radius)) {
                if (ny < 0 || ny >= height) continue
                for (nx in (x - radius)..(x + radius)) {
                    if (nx < 0 || nx >= width) continue
                    val chebyshev = maxOf(kotlin.math.abs(nx - x), kotlin.math.abs(ny - y))
                    if (chebyshev != radius && chebyshev != band) continue
                    if (mask.data[ny * width + nx].toInt() != 0) continue
                    val pixel = target.pixels[(mask.top + ny) * pageWidth + mask.left + nx]
                    val reference = surface?.argbAt(nx, ny) ?: fallback
                    if (Colors.distance(pixel, reference) > SEED_PAPER_TOLERANCE) continue
                    if (InkAxis.isInkLike(pixel, reference, mask.inkArgb, residualLimit = 40f)) continue
                    sumR += Colors.red(pixel)
                    sumG += Colors.green(pixel)
                    sumB += Colors.blue(pixel)
                    count++
                }
            }
            if (count > 0) {
                return Colors.opaque(
                    (sumR / count).toInt().coerceIn(0, 255),
                    (sumG / count).toInt().coerceIn(0, 255),
                    (sumB / count).toInt().coerceIn(0, 255),
                )
            }
            radius++
        }
        return fallback
    }

    private fun nearMask(mask: TextMask, x: Int, y: Int, width: Int, height: Int): Boolean {
        for (dy in -2..2) {
            val ny = y + dy
            if (ny < 0 || ny >= height) continue
            for (dx in -2..2) {
                val nx = x + dx
                if (nx < 0 || nx >= width) continue
                if (mask.data[ny * width + nx].toInt() != 0) return true
            }
        }
        return false
    }

    /** Multi-source BFS that grows the nearest unmasked colour into every masked pixel. */
    private fun diffuse(target: ArgbImage, mask: TextMask): Int {
        val width = mask.width
        val height = mask.height
        val pageWidth = target.width
        val pixels = target.pixels
        val visited = BooleanArray(width * height)
        val queue = IntArray(width * height)
        var head = 0
        var tail = 0

        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (mask.data[index].toInt() != 0) continue
                visited[index] = true
                if (hasMaskedNeighbour(mask, x, y, width, height)) {
                    queue[tail++] = index
                }
            }
        }

        var filled = 0
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            val sourceColor = pixels[(mask.top + y) * pageWidth + mask.left + x]
            for (dy in -1..1) {
                val ny = y + dy
                if (ny < 0 || ny >= height) continue
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    if (nx < 0 || nx >= width) continue
                    val nIndex = ny * width + nx
                    if (visited[nIndex]) continue
                    if (mask.data[nIndex].toInt() == 0) {
                        visited[nIndex] = true
                        continue
                    }
                    visited[nIndex] = true
                    pixels[(mask.top + ny) * pageWidth + mask.left + nx] = sourceColor
                    queue[tail++] = nIndex
                    filled++
                }
            }
        }

        if (filled == 0) {
            for (index in mask.data.indices) {
                if (mask.data[index].toInt() == 0) continue
                val x = index % width
                val y = index / width
                pixels[(mask.top + y) * pageWidth + mask.left + x] =
                    mask.surface?.argbAt(x, y) ?: mask.backgroundArgb
                filled++
            }
        }
        return filled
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

    /**
     * Averages only the ring of masked pixels next to real background, so the fill fuses with
     * the bubble edge while interior colours keep the surrounding gradients intact.
     */
    private fun smoothInsideMask(target: ArgbImage, mask: TextMask, passes: Int) {
        val width = mask.width
        val height = mask.height
        val pageWidth = target.width
        val pixels = target.pixels
        val interior = mask.data.copyOf()
        Morphology.erode(interior, width, height, 2)
        val band = BooleanArray(width * height) { index ->
            mask.data[index].toInt() != 0 && interior[index].toInt() == 0
        }
        if (band.none { it }) return
        val scratch = IntArray(width * height)
        // Also smooth the deep interior on textured fills so a patch does not carry a flat
        // colour in the middle of a shaded or grainy bubble; the extra passes blend it with the
        // surrounding texture instead of leaving a visible stain.
        val core = BooleanArray(width * height) { index ->
            mask.data[index].toInt() != 0 && interior[index].toInt() != 0
        }
        repeat(passes) {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val index = y * width + x
                    if (!band[index] && !core[index]) continue
                    var a = 0
                    var r = 0
                    var g = 0
                    var b = 0
                    var count = 0
                    for (dy in -1..1) {
                        val ny = (y + dy).coerceIn(0, height - 1)
                        for (dx in -1..1) {
                            val nx = (x + dx).coerceIn(0, width - 1)
                            val pixel = pixels[(mask.top + ny) * pageWidth + mask.left + nx]
                            a += Colors.alpha(pixel)
                            r += Colors.red(pixel)
                            g += Colors.green(pixel)
                            b += Colors.blue(pixel)
                            count++
                        }
                    }
                    scratch[index] = Colors.pack(a / count, r / count, g / count, b / count)
                }
            }
            for (index in band.indices) {
                if (!band[index] && !core[index]) continue
                pixels[(mask.top + index / width) * pageWidth + mask.left + index % width] = scratch[index]
            }
        }
    }
}
