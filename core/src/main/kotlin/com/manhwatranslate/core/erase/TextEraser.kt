package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs
import kotlin.math.roundToInt

enum class EraseMode {
    /** Pick SOLID for flat bubbles, MODEL/DIFFUSION for textured or gradient backgrounds. */
    AUTO,
    /** Paint the fitted background surface over the letters, then match the seam colours. */
    SOLID,
    /** Grow the surrounding colours into the letters (harmonic + texture-preserving diffusion). */
    DIFFUSION,
    /** Rebuild the hidden background with the trained on-device fill model (FillNet). */
    MODEL,
    /**
     * Copy the page's own patches into the hole. The only fill that continues structure — streaks,
     * highlights, thin lines — across the lettering, which is what textured paper needs.
     */
    PATCH,
}

data class EraseOptions(
    val mode: EraseMode = EraseMode.AUTO,
    val solidContrastThreshold: Float = 6f,
    val maxSurfaceError: Float = 12f,
    val diffusionPasses: Int = 3,
    /**
     * Fill the erased letters with the bubble's own colour.
     *
     * On, the patch takes the colour the bubble has right under each letter — its tint, the
     * gradient running across it and the grain of its paper — the seam with the surrounding pixels
     * is corrected, and on flat paper the compression halo around the letters is painted back to
     * the paper colour, so no silhouette of the old text survives. Off, the region keeps one flat
     * colour, the paper measured for it, and nothing else is touched: a deliberately plainer patch
     * for pages whose bubbles are already one colour, or for a reader who wants the fill kept
     * simple. DIFFUSION and MODEL rebuild the background from the picture around it and so always
     * match it; the switch is what the flat fill (SOLID, and AUTO on a flat bubble) obeys.
     */
    val matchBackground: Boolean = true,
    /** After the fill, keeps going over ink the mask missed right next to it. */
    val removeResidualInk: Boolean = true,
    /** Retained for option compatibility; harmonic diffusion already matches the seam directly. */
    val seamCorrectDiffusion: Boolean = true,
    val seamCorrectionLimit: Float = 36f,
    /**
     * How far the neural fill must beat the surface fill before AUTO takes it, as a share of the
     * paper's own pixel-to-pixel variation. That variation is the resolution of the comparison
     * itself, so a win smaller than it is not a measurement, it is noise; the floor keeps a
     * perfectly flat page from asking for a win of nothing.
     */
    val modelMarginShare: Float = 1f,

    /**
     * Wall-clock milliseconds of neural fill one page may spend, across all of its regions. The
     * budget is in time rather than in windows so a slow phone spends it on fewer regions instead
     * of the whole page overrunning; regions that arrive after it is spent take the geometric fill
     * and say so in [EraseStats.budgetExhausted].
     */
    val modelBudgetMillis: Long = 600,

    /**
     * Wall-clock milliseconds of patch fill one page may spend, across all of its regions. Patches
     * are the fill that keeps a streaky page looking like itself, and they cost real time on a
     * phone; a page spends the budget on its most structured regions and the rest take the surface
     * fill instead of the reader waiting.
     */
    val patchBudgetMillis: Long = 2000,
)

data class EraseStats(
    val mode: EraseMode,
    val pixelsErased: Int,
    val usedSurface: Boolean = false,
    /** Neural windows run for this region; 0 when the fill did not use the model. */
    val modelTiles: Int = 0,
    /** Why the neural fill was not used although [mode] or AUTO asked for it. */
    val modelFailure: String? = null,
    /**
     * How AUTO reached its decision, in the units it was measured in: the surface fill's tint and
     * grain error against the paper, and the neural fill's. Null for an explicitly requested mode.
     */
    val choice: String? = null,
    /** True when this region took the geometric fill because the page's model budget was spent. */
    val budgetExhausted: Boolean = false,
) {
    /** True when the fill that ran is not the one requested, because the model could not run. */
    val fellBack: Boolean get() = modelFailure != null
}

/**
 * Removes masked letter pixels by reconstructing the background underneath them.
 */
class TextEraser(
    private val options: EraseOptions = EraseOptions(),
    /** Optional neural background filler; when absent or rejected, falls back to surface/harmonic fill. */
    private val filler: BackgroundFiller? = null,
) {
    /** Neural milliseconds spent on the page this eraser was built for. */
    var modelMillis: Long = 0L
        private set

    /** Patch-fill milliseconds spent on the page this eraser was built for. */
    var patchMillis: Long = 0L
        private set

    /** Regions that took the geometric fill because the page budget was gone. */
    var budgetSkips: Int = 0
        private set


    fun erase(target: ArgbImage, mask: TextMask): EraseStats {
        if (options.mode == EraseMode.AUTO) return eraseAuto(target, mask)
        val requested = options.mode
        var mode = requested
        var erased = 0
        var tiles = 0
        var failure: String? = null

        if (requested == EraseMode.MODEL) {
            erased = fillWithModel(target, mask)
            tiles = filler?.lastTiles ?: 0
            if (erased > 0) {
                erased += finishRegion(target, mask)
            } else {
                failure = filler?.lastFailure ?: "neural fill produced nothing"
                mode = if (solidCovers(mask)) EraseMode.SOLID else EraseMode.DIFFUSION
                erased = if (mode == EraseMode.SOLID) {
                    eraseSolid(target, mask, mask.surface)
                } else {
                    diffuse(target, mask) + finishRegion(target, mask)
                }
            }
        } else if (requested == EraseMode.SOLID) {
            erased = eraseSolid(target, mask, mask.surface)
        } else if (requested == EraseMode.PATCH) {
            erased = fillWithPatches(target, mask) + finishRegion(target, mask)
        } else {
            erased = diffuse(target, mask)
            if (options.removeResidualInk) erased += eraseResidualInk(target, mask)
        }
        return EraseStats(
            mode = mode,
            pixelsErased = erased,
            usedSurface = usedSurface(mode, mask),
            modelTiles = tiles,
            modelFailure = failure,
        )
    }

    /**
     * AUTO runs both fills over the same region and keeps the one that matches the paper around it
     * better, so the neural fill can win anywhere it actually helps and loses only where the
     * surface is measurably exact. Both scores are reported in [EraseStats.choice], which makes the
     * decision checkable in a page report instead of hidden behind a threshold.
     *
     * The two errors are in colour-distance units against the clean paper: [tint] is how far the
     * fill's mean strays from the fitted paper, [grain] is how far the fill's own pixel-to-pixel
     * variation is from the paper's. A flat bubble scores the surface near zero on both; grain,
     * gradient or painted detail under the letters scores it badly on grain, which is where the
     * neural fill earns its windows.
     */
    private fun eraseAuto(target: ArgbImage, mask: TextMask): EraseStats {
        // Structure first. Paper that varies from pixel to pixel is not a flat bubble, and filling
        // it with one colour is the smooth patch a reader sees inside a streaky page; copying the
        // page's own patches continues those streaks. Flat paper keeps the cheaper surface fill.
        val structure = ringGrain(target, mask)
        val geometric = when {
            structure > PATCH_GRAIN_FLOOR &&
                mask.markedCount() <= PATCH_MAX_PIXELS &&
                patchMillis < options.patchBudgetMillis -> EraseMode.PATCH
            solidCovers(mask) -> EraseMode.SOLID
            else -> EraseMode.DIFFUSION
        }
        if (geometric == EraseMode.PATCH) {
            val began = System.nanoTime()
            fillWithPatches(target, mask)
            patchMillis += (System.nanoTime() - began) / 1_000_000
            if (System.getProperty("erase.debug") != null) {
                println("PATCH region=${mask.left},${mask.top} millis=${(System.nanoTime() - began) / 1_000_000} structure=$structure marked=${mask.markedCount()}")
            }
        } else if (geometric == EraseMode.SOLID) {
            eraseSolid(target, mask, mask.surface)
        } else {
            diffuse(target, mask)
        }
        val coords = maskedPageIndices(target, mask)
        if (coords.isEmpty()) {
            return EraseStats(geometric, 0)
        }
        val surfaceValues = snapshot(target, coords)
        val grain = ringGrain(target, mask)
        val paperMean = surfaceMean(mask)
        val margin = maxOf(MODEL_MARGIN_FLOOR, grain * options.modelMarginShare)
        val surfaceScore = scoreFill(surfaceValues, mask, grain, paperMean)

        val model = filler
        if (model == null) {
            val erased = coords.size + finishRegion(target, mask)
            return EraseStats(
                mode = geometric,
                pixelsErased = erased,
                usedSurface = usedSurface(geometric, mask),
                choice = "no filler, surface %.2f".format(surfaceScore.total),
            )
        }

        // The surface fill is compared with the paper it just replaced. When it already carries the
        // paper's own colour and grain, there is nothing for a network to improve and the windows are
        // not paid for; when it does not, the model runs and has to beat it on the same two numbers.
        if (surfaceScore.total <= SURFACE_EXACT) {
            val erased = coords.size + finishRegion(target, mask)
            return EraseStats(
                mode = geometric,
                pixelsErased = erased,
                usedSurface = usedSurface(geometric, mask),
                choice = "surface exact %.2f (tint %.2f grain %.2f), model skipped".format(
                    surfaceScore.total, surfaceScore.tint, surfaceScore.grain,
                ),
            )
        }

        // Every window costs real time on a phone, so the page has a budget and the regions that
        // arrive after it is spent take the fill that was already measured for them.
        if (modelMillis >= options.modelBudgetMillis) {
            budgetSkips++
            val erased = coords.size + finishRegion(target, mask)
            return EraseStats(
                mode = geometric,
                pixelsErased = erased,
                usedSurface = usedSurface(geometric, mask),
                budgetExhausted = true,
                choice = "budget spent after ${modelMillis}ms, surface %.2f".format(surfaceScore.total),
            )
        }

        // One window, centred on the deepest part of the hole, decides whether the rest is worth
        // paying for. A region that needs nine windows costs one to find out it does not need any.
        val probe = probeRegion(mask)
        var probeWon = false
        if (probe != null) {
            val probeCoords = maskedPageIndices(target, probe)
            val probeSurface = snapshot(target, probeCoords)
            val began = System.nanoTime()
            val written = fillWithModel(target, probe)
            modelMillis += (System.nanoTime() - began) / 1_000_000
            if (written > 0) {
                val probeModel = snapshot(target, probeCoords)
                val probeModelScore = scoreFill(probeModel, probe, grain, paperMean)
                val probeSurfaceScore = scoreFill(probeSurface, probe, grain, paperMean)
                probeWon = probeModelScore.total + margin < probeSurfaceScore.total
                restore(target, probeCoords, probeSurface)
                if (System.getProperty("erase.debug") != null) {
                    println("PROBE region=${mask.left},${mask.top} surface=${probeSurfaceScore.total} model=${probeModelScore.total} margin=$margin won=$probeWon")
                }
            } else {
                val erased = coords.size + finishRegion(target, mask)
                return EraseStats(
                    mode = geometric,
                    pixelsErased = erased,
                    usedSurface = usedSurface(geometric, mask),
                    modelFailure = model.lastFailure ?: "neural fill produced nothing",
                    choice = "model failed, surface %.2f".format(surfaceScore.total),
                )
            }
        }

        if (probe != null && !probeWon) {
            val erased = coords.size + finishRegion(target, mask)
            return EraseStats(
                mode = geometric,
                pixelsErased = erased,
                usedSurface = usedSurface(geometric, mask),
                modelTiles = model.lastTiles,
                choice = "surface %.2f beat the probe (margin %.2f)".format(surfaceScore.total, margin),
            )
        }

        val began = System.nanoTime()
        val written = fillWithModel(target, mask)
        modelMillis += (System.nanoTime() - began) / 1_000_000
        if (written <= 0) {
            restore(target, coords, surfaceValues)
            val erased = coords.size + finishRegion(target, mask)
            return EraseStats(
                mode = geometric,
                pixelsErased = erased,
                usedSurface = usedSurface(geometric, mask),
                modelFailure = model.lastFailure ?: "neural fill produced nothing",
                choice = "model failed, surface %.2f".format(surfaceScore.total),
            )
        }
        val neural = snapshot(target, coords)
        val modelScore = scoreFill(neural, mask, grain, paperMean)
        val modelWins = modelScore.total + margin < surfaceScore.total
        if (!modelWins) {
            restore(target, coords, surfaceValues)
        }
        val erased = coords.size + finishRegion(target, mask)
        return EraseStats(
            mode = if (modelWins) EraseMode.MODEL else geometric,
            pixelsErased = erased,
            usedSurface = !modelWins && usedSurface(geometric, mask),
            modelTiles = model.lastTiles,
            choice = "surface %.2f (tint %.2f grain %.2f) vs model %.2f (tint %.2f grain %.2f), margin %.2f".format(
                surfaceScore.total, surfaceScore.tint, surfaceScore.grain,
                modelScore.total, modelScore.tint, modelScore.grain, margin,
            ),
        )
    }

    /**
     * The part of the hole one window can answer for: a centred rectangle at most one model window
     * wide and tall, trimmed to the mask's own bounds. Null when the hole is smaller than a few
     * pixels, where a probe would cost more than it explains.
     */
    private fun probeRegion(mask: TextMask): TextMask? {
        val filler = filler ?: return null
        val edge = filler.probeSize
        val width = minOf(mask.width, edge)
        val height = minOf(mask.height, edge)
        if (width < 16 || height < 16) return null
        val left = mask.left + (mask.width - width) / 2
        val top = mask.top + (mask.height - height) / 2
        return mask.subRegion(RectI(left, top, left + width, top + height))
    }

    /** Pixels of the page covered by the mask, in row order. */
    private fun maskedPageIndices(target: ArgbImage, mask: TextMask): IntArray {
        var count = 0
        for (value in mask.data) if (value.toInt() != 0) count++
        val indices = IntArray(count)
        var at = 0
        for (y in 0 until mask.height) {
            val row = (mask.top + y) * target.width + mask.left
            for (x in 0 until mask.width) {
                if (mask.data[y * mask.width + x].toInt() != 0) indices[at++] = row + x
            }
        }
        return indices
    }

    private fun snapshot(target: ArgbImage, coords: IntArray): IntArray {
        val out = IntArray(coords.size)
        for (i in coords.indices) out[i] = target.pixels[coords[i]]
        return out
    }

    private fun restore(target: ArgbImage, coords: IntArray, values: IntArray) {
        for (i in coords.indices) target.pixels[coords[i]] = values[i]
    }

    private data class FillScore(val tint: Float, val grain: Float) {
        val total: Float get() = tint + grain
    }

    private fun scoreFill(
        values: IntArray,
        mask: TextMask,
        paperGrain: Float,
        paperMean: Int,
    ): FillScore {
        var r = 0L
        var g = 0L
        var b = 0L
        for (value in values) {
            r += Colors.red(value)
            g += Colors.green(value)
            b += Colors.blue(value)
        }
        val count = values.size.coerceAtLeast(1)
        val mean = Colors.opaque((r / count).toInt(), (g / count).toInt(), (b / count).toInt())

        val position = IntArray(mask.width * mask.height) { -1 }
        var at = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (mask.data[y * mask.width + x].toInt() != 0) position[y * mask.width + x] = at++
            }
        }
        var sum = 0f
        var pairs = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val here = position[y * mask.width + x]
                if (here < 0) continue
                if (x + 1 < mask.width) {
                    val next = position[y * mask.width + x + 1]
                    if (next >= 0) {
                        sum += Colors.distance(values[here], values[next])
                        pairs++
                    }
                }
                if (y + 1 < mask.height) {
                    val next = position[(y + 1) * mask.width + x]
                    if (next >= 0) {
                        sum += Colors.distance(values[here], values[next])
                        pairs++
                    }
                }
            }
        }
        val grain = if (pairs > 0) sum / pairs else 0f
        return FillScore(Colors.distance(mean, paperMean), abs(grain - paperGrain))
    }

    private fun surfaceMean(mask: TextMask): Int {
        val surface = mask.surface ?: return mask.backgroundArgb
        var r = 0f
        var g = 0f
        var b = 0f
        var count = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (mask.data[y * mask.width + x].toInt() == 0) continue
                r += surface.redAt(x, y)
                g += surface.greenAt(x, y)
                b += surface.blueAt(x, y)
                count++
            }
        }
        if (count == 0) return mask.backgroundArgb
        return Colors.opaque((r / count).roundToInt(), (g / count).roundToInt(), (b / count).roundToInt())
    }

    /** Pixel-to-pixel variation of the clean paper in the ring just outside the mask. */
    private fun ringGrain(target: ArgbImage, mask: TextMask): Float {
        val distance = ringDistance(mask, RING_FAR + 1)
        var sum = 0f
        var count = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val d = distance[y * mask.width + x]
                if (d < RING_NEAR + 1 || d > RING_FAR) continue
                val here = target.get(mask.left + x, mask.top + y)
                if (x + 1 < mask.width) {
                    val next = distance[y * mask.width + x + 1]
                    if (next >= RING_NEAR + 1 && next <= RING_FAR) {
                        sum += Colors.distance(here, target.get(mask.left + x + 1, mask.top + y))
                        count++
                    }
                }
                if (y + 1 < mask.height) {
                    val next = distance[(y + 1) * mask.width + x]
                    if (next >= RING_NEAR + 1 && next <= RING_FAR) {
                        sum += Colors.distance(here, target.get(mask.left + x, mask.top + y + 1))
                        count++
                    }
                }
            }
        }
        return if (count > 0) sum / count else 0f
    }

    /**
     * Puts the page's own grain back into the fill.
     *
     * A solid fill is mathematically smooth, and on a page the eye reads as grainy — printed paper,
     * JPEG, a soft glow — a perfectly smooth block inside it looks painted on. Measured on the
     * page this came from: pixel-to-pixel detail inside the fill 0.16 against 2.26 in the paper
     * beside it, a fill fourteen times smoother than its own surroundings. The grain is copied from
     * the ring rather than invented, so the patch carries the same texture the page has.
     */
    private fun carryPaperGrain(target: ArgbImage, mask: TextMask) {
        val distance = ringDistance(mask, RING_FAR + 1)
        val red = ArrayList<Int>(256)
        val green = ArrayList<Int>(256)
        val blue = ArrayList<Int>(256)
        for (y in 1 until mask.height - 1) {
            for (x in 1 until mask.width - 1) {
                val d = distance[y * mask.width + x]
                if (d <= RING_NEAR || d > RING_FAR) continue
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val pixel = target.get(mask.left + x + dx, mask.top + y + dy)
                        sumR += Colors.red(pixel)
                        sumG += Colors.green(pixel)
                        sumB += Colors.blue(pixel)
                    }
                }
                val pixel = target.get(mask.left + x, mask.top + y)
                red += (Colors.red(pixel) - sumR / 9).coerceIn(-GRAIN_LIMIT, GRAIN_LIMIT)
                green += (Colors.green(pixel) - sumG / 9).coerceIn(-GRAIN_LIMIT, GRAIN_LIMIT)
                blue += (Colors.blue(pixel) - sumB / 9).coerceIn(-GRAIN_LIMIT, GRAIN_LIMIT)
            }
        }
        if (red.size < 8) return
        var cursor = 0
        val step = 7919
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (mask.data[y * mask.width + x].toInt() == 0) continue
                val px = mask.left + x
                val py = mask.top + y
                val pixel = target.get(px, py)
                target.set(
                    px,
                    py,
                    Colors.opaque(
                        (Colors.red(pixel) + red[cursor]).coerceIn(0, 255),
                        (Colors.green(pixel) + green[cursor]).coerceIn(0, 255),
                        (Colors.blue(pixel) + blue[cursor]).coerceIn(0, 255),
                    ),
                )
                cursor = (cursor + step) % red.size
            }
        }
    }

    private fun median(values: MutableList<Int>): Int {
        values.sort()
        return values[values.size / 2]
    }

    /**
     * City-block distance from every pixel of the mask's box to the nearest masked pixel, saturated
     * at [limit]. One separable pass each way, so measuring a ring costs the box rather than the box
     * times a window.
     */
    private fun ringDistance(mask: TextMask, limit: Int): IntArray {
        val width = mask.width
        val height = mask.height
        val distance = IntArray(width * height) { limit }
        for (index in mask.data.indices) {
            if (mask.data[index].toInt() != 0) distance[index] = 0
        }
        for (y in 0 until height) {
            val row = y * width
            for (x in 1 until width) {
                val previous = distance[row + x - 1] + 1
                if (previous < distance[row + x]) distance[row + x] = previous
            }
            for (x in width - 2 downTo 0) {
                val next = distance[row + x + 1] + 1
                if (next < distance[row + x]) distance[row + x] = next
            }
        }
        for (x in 0 until width) {
            for (y in 1 until height) {
                val previous = distance[(y - 1) * width + x] + 1
                if (previous < distance[y * width + x]) distance[y * width + x] = previous
            }
            for (y in height - 2 downTo 0) {
                val next = distance[(y + 1) * width + x] + 1
                if (next < distance[y * width + x]) distance[y * width + x] = next
            }
        }
        return distance
    }

    /**
     * Paints the mask over with the bubble's own colour.
     *
     * [surface] is the colour the bubble has under each letter — its tint, its gradient and its
     * grain, fitted from the ring around the letters — and it is used only while
     * [EraseOptions.matchBackground] is on. With matching off the region keeps one flat colour, the
     * paper that was measured for it, so the patch is deliberately plainer than the bubble. The seam
     * work below follows the same switch: with nothing to match, there is no seam to correct and no
     * halo to flatten.
     */
    private fun eraseSolid(target: ArgbImage, mask: TextMask, surface: BackgroundSurface?): Int {
        val fitted = surface.takeIf { options.matchBackground }
        val pixels = target.pixels
        val width = mask.width
        var erased = 0
        for (index in mask.data.indices) {
            if (mask.data[index].toInt() == 0) continue
            val x = index % width
            val y = index / width
            val color = fitted?.argbAt(x, y) ?: mask.backgroundArgb
            pixels[(mask.top + y) * target.width + mask.left + x] = color
            erased++
        }
        if (fitted != null) applyHarmonicSeamCorrection(target, mask, fitted)
        if (options.removeResidualInk) {
            erased += eraseResidualInk(target, mask)
        }
        if (options.matchBackground && isFlatPaper(mask)) flattenPaperHalo(target, mask)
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

    /** Paper flat and noise-free enough that the fitted surface reproduces it exactly. */
    private fun isFlatPaper(mask: TextMask): Boolean =
        mask.backgroundContrast <= FLAT_PAPER_CONTRAST && mask.surfaceError <= FLAT_PAPER_ERROR

    /** True when this run painted the bubble's fitted colour rather than one flat paper colour. */
    private fun usedSurface(mode: EraseMode, mask: TextMask): Boolean =
        options.matchBackground && mode == EraseMode.SOLID && mask.surface != null

    /** Loose form of [isFlatPaper]: the surface still explains the paper, grain included. */
    private fun solidCovers(mask: TextMask): Boolean =
        mask.backgroundContrast <= options.solidContrastThreshold &&
            mask.surfaceError <= options.maxSurfaceError

    /**
     * Runs the neural fill over the mask plus a ring of real context. Returns the number of pixels
     * written, and leaves [BackgroundFiller.lastFailure] set when nothing was written, so the
     * caller can report why instead of falling back unnoticed.
     */
    private fun fillWithModel(target: ArgbImage, mask: TextMask): Int {
        val model = filler ?: return 0
        val rect = RectI(
            mask.left - MODEL_CONTEXT,
            mask.top - MODEL_CONTEXT,
            mask.right + MODEL_CONTEXT,
            mask.bottom + MODEL_CONTEXT,
        ).clamped(target.width, target.height) ?: return 0
        val crop = target.crop(rect)
        val local = mask.translated(-rect.left, -rect.top)
        val rebuilt = try {
            model.fill(crop, local)
        } catch (_: Throwable) {
            null
        } ?: return 0
        if (rebuilt.width != crop.width || rebuilt.height != crop.height) return 0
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

    /** Cleanup that is the same whichever fill won: leftover ink and the compression halo. */
    /** Copies real page patches into the mask; see [PatchFill]. */
    private fun fillWithPatches(target: ArgbImage, mask: TextMask): Int =
        PatchFill(
            pixels = target.pixels,
            pageWidth = target.width,
            pageHeight = target.height,
            cropLeft = mask.left,
            cropTop = mask.top,
            cropWidth = mask.width,
            cropHeight = mask.height,
            mask = mask.data,
        ).fill()

    private fun finishRegion(target: ArgbImage, mask: TextMask): Int {
        var erased = 0
        if (options.removeResidualInk) erased += eraseResidualInk(target, mask)
        if (options.matchBackground && isFlatPaper(mask)) flattenPaperHalo(target, mask)
        if (options.matchBackground) matchSurroundTint(target, mask)
        if (options.matchBackground) carryPaperGrain(target, mask)
        softenFillEdge(target, mask)
        return erased
    }

    /**
     * Takes the hard edge off the patch and the specks out of it.
     *
     * A fill that matches its ring to within a couple of levels still announces itself, because the
     * step happens in one pixel along a line shaped like the letters that were removed: on the page
     * this was measured on the reader saw a slightly enlarged copy of the lettering even though the
     * tone was right. Nothing about the colour can fix that — only the edge can, so the last three
     * pixels inside the mask are blended with what is around them.
     *
     * The same pass drops specks: a single pixel far from every neighbour inside the fill is a patch
     * that was copied from the wrong place, and it reads as dirt on a page that had none.
     */
    private fun softenFillEdge(target: ArgbImage, mask: TextMask): Int {
        val width = mask.width
        val height = mask.height
        if (width < 3 || height < 3) return 0
        val depth = IntArray(width * height) { -1 }
        val queue = ArrayDeque<Int>()
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (mask.data[y * width + x].toInt() != 0) continue
                depth[y * width + x] = 0
                queue.addLast(y * width + x)
            }
        }
        var touched = 0
        while (queue.isNotEmpty()) {
            val index = queue.removeFirst()
            val d = depth[index]
            if (d >= EDGE_FEATHER) continue
            val x = index % width
            val y = index / width
            for (step in 0 until 4) {
                val nx = x + if (step == 0) -1 else if (step == 1) 1 else 0
                val ny = y + if (step == 2) -1 else if (step == 3) 1 else 0
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue
                val next = ny * width + nx
                if (depth[next] >= 0) continue
                depth[next] = d + 1
                queue.addLast(next)
            }
        }

        val source = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                source[y * width + x] = target.get(mask.left + x, mask.top + y)
            }
        }
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (depth[index] <= 0) continue
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val p = source[ny * width + nx]
                        r += Colors.red(p)
                        g += Colors.green(p)
                        b += Colors.blue(p)
                        count++
                    }
                }
                if (count == 0) continue
                val mean = Colors.opaque(r / count, g / count, b / count)
                val pixel = source[index]
                val speck = Colors.distance(pixel, mean) > SPECK_DISTANCE
                val feathered = depth[index] <= EDGE_FEATHER
                if (!speck && !feathered) continue
                val blended = if (speck) mean else Colors.blend(pixel, mean, EDGE_BLEND)
                target.set(mask.left + x, mask.top + y, blended)
                touched++
            }
        }
        return touched
    }

    /**
     * Shifts what the fill laid down so its average colour matches the paper ring around the mask.
     *
     * A solid fill reproduces the paper colour measured for the region, and that measurement can
     * sit a few levels off the pixels right beside the patch: on a warm cream page the patch comes
     * out cooler than its surroundings, and a slightly colder rectangle the size of the text block
     * is what a reader notices before any detail. The shift is bounded — a difference wider than
     * [TINT_LIMIT] is not a tint, it is a paper that was read wrong, and the region's own guards
     * decide what happens to it.
     */
    private fun matchSurroundTint(target: ArgbImage, mask: TextMask) {
        val distance = ringDistance(mask, RING_FAR + 1)
        val ringRed = ArrayList<Int>(256)
        val ringGreen = ArrayList<Int>(256)
        val ringBlue = ArrayList<Int>(256)
        var fillR = 0L
        var fillG = 0L
        var fillB = 0L
        var fillCount = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val index = y * mask.width + x
                val d = distance[index]
                val pixel = target.get(mask.left + x, mask.top + y)
                when {
                    d == 0 -> {
                        fillR += Colors.red(pixel)
                        fillG += Colors.green(pixel)
                        fillB += Colors.blue(pixel)
                        fillCount++
                    }
                    d > RING_NEAR && d <= RING_FAR -> {
                        ringRed += Colors.red(pixel)
                        ringGreen += Colors.green(pixel)
                        ringBlue += Colors.blue(pixel)
                    }
                }
            }
        }
        if (fillCount == 0 || ringRed.isEmpty()) return
        // The median, not the mean: the ring can still hold a stroke the mask missed or a bubble
        // outline, and one dark stripe in a mean drags the whole patch with it.
        val dr = (median(ringRed) - (fillR / fillCount)).toInt().coerceIn(-TINT_LIMIT, TINT_LIMIT)
        val dg = (median(ringGreen) - (fillG / fillCount)).toInt().coerceIn(-TINT_LIMIT, TINT_LIMIT)
        val db = (median(ringBlue) - (fillB / fillCount)).toInt().coerceIn(-TINT_LIMIT, TINT_LIMIT)

        // One shift for the whole region is right on paper of one colour and wrong on a glow: the
        // fill then sits at the region's average tone, and a letter in the brighter part of the
        // gradient comes back as a silhouette of itself, twenty levels off the page beside it. The
        // region's own background surface is the local answer, so its deviation from its own mean
        // rides along with the global shift and the fill follows the glow instead of flattening it.
        val surface = mask.surface
        val fillMeanR = (fillR / fillCount).toFloat()
        val fillMeanG = (fillG / fillCount).toFloat()
        val fillMeanB = (fillB / fillCount).toFloat()
        if (dr == 0 && dg == 0 && db == 0 && surface == null) return
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (mask.data[y * mask.width + x].toInt() == 0) continue
                val px = mask.left + x
                val py = mask.top + y
                val pixel = target.get(px, py)
                var shiftR = dr
                var shiftG = dg
                var shiftB = db
                if (surface != null) {
                    // The fitted surface is the page's own answer for what is under the letters, so
                    // the fill is taken to it pixel by pixel instead of to a single ring median: the
                    // median is one number for a region that has a gradient across it, and matching
                    // that number leaves the fill a few levels bright exactly where the glow is
                    // dimmest — which is a copy of the letters, visible with no ink left at all.
                    shiftR = (surface.redAt(x, y) - fillMeanR).toInt().coerceIn(-TINT_LIMIT, TINT_LIMIT)
                    shiftG = (surface.greenAt(x, y) - fillMeanG).toInt().coerceIn(-TINT_LIMIT, TINT_LIMIT)
                    shiftB = (surface.blueAt(x, y) - fillMeanB).toInt().coerceIn(-TINT_LIMIT, TINT_LIMIT)
                }
                target.set(
                    px,
                    py,
                    Colors.opaque(
                        (Colors.red(pixel) + shiftR).coerceIn(0, 255),
                        (Colors.green(pixel) + shiftG).coerceIn(0, 255),
                        (Colors.blue(pixel) + shiftB).coerceIn(0, 255),
                    ),
                )
            }
        }
    }

    private companion object {
        const val MODEL_CONTEXT = 64
        const val RING_NEAR = 2
        const val RING_FAR = 7
        /** A tint or grain difference below this is invisible, so the surface fill is already exact. */
        const val SURFACE_EXACT = 1.5f
        const val MODEL_MARGIN_FLOOR = 2f
        const val FLAT_PAPER_CONTRAST = 3.5f
        const val FLAT_PAPER_ERROR = 6f
        const val HALO_RADIUS = 4
        /** Pixels inside the mask whose colour is blended with their neighbours, to hide the edge. */
        const val EDGE_FEATHER = 3
        const val EDGE_BLEND = 0.45f
        /** A pixel this far from its own neighbourhood inside the fill is a speck, not texture. */
        const val SPECK_DISTANCE = 46f
        const val HALO_TOLERANCE = 10f
        const val MIN_PAPER_SHARE = 0.4f

        /** Largest tint shift the fill may take to sit on the paper around it, per channel. */
        const val TINT_LIMIT = 24

        /** Largest grain deviation copied from the paper, so a hard edge cannot become noise. */
        const val GRAIN_LIMIT = 16

        /** Ring grain above which the paper counts as structured and gets the patch fill. */
        const val PATCH_GRAIN_FLOOR = 1.5f

        /** Largest mask the patch search runs on, so a whole panel cannot stall a phone. */
        const val PATCH_MAX_PIXELS = 260_000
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
                if (HarmonicFill.isInkLikePixel(pixel, bg, mask, residualLimit = 44f)) continue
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
                    if (!HarmonicFill.isInkLikePixel(pixel, paper, mask, residualLimit = 56f)) continue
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

    /** Paints the harmonic reconstruction of the background, one masked pixel at a time. */
    private fun diffuse(target: ArgbImage, mask: TextMask): Int {
        val filled = HarmonicFill.reconstruct(target, mask, options.diffusionPasses)
        var erased = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val index = y * mask.width + x
                if (mask.data[index].toInt() == 0) continue
                target.set(mask.left + x, mask.top + y, filled[index])
                erased++
            }
        }
        return erased
    }

}
