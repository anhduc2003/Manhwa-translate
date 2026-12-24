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
    /**
     * Rebuild the hidden background with the trained on-device fill model (LaMa when the optional
     * graph is present, the smaller MI-GAN or FillNet while it is still being fetched).
     */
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

    /**
     * Longest side of the image the patch fill searches on. The patch is the fill that keeps a
     * streaky page looking like itself, and its resolution is what decides whether a thin highlight
     * or a fine hatch survives the hole or is averaged into a smear; raising it costs time per
     * region and buys detail a reader can see on a large bubble.
     */
    val patchWorkSide: Int = 420,

    /**
     * Mask pixels a region may cover and still be patched. A hole past this is filled by the
     * surface or the diffusion instead of the patch search, which is the cheap answer for a panel
     * of text that the geometric fill already matches.
     */
    val patchMaxPixels: Int = 260_000,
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
            if (usesLineGradients(target, mask)) erased = fillWithLineGradients(target, mask)
            if (erased == 0) erased = fillWithLineTints(target, mask)
            if (erased == 0) erased = eraseSolid(target, mask, mask.surface)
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
        // A bubble whose tone changes between its lines cannot be described by one surface: the
        // fit follows the brighter half and paints it over the darker half. Each line's own
        // ground is the local answer, so follow it before asking the surface or the model.
        // The downloadable generative fill rebuilds a whole lettering box, so it takes the hard
        // regions before the geometric fills: that is the path that reconstructs art under the
        // text. Flat paper does not need a 512x512 inference per line, and the page budget still
        // caps how many regions may pay for one.
        val modelBudget = if (filler?.prefersFullLetteringMask == true) {
            maxOf(options.modelBudgetMillis, filler.budgetMillis)
        } else {
            options.modelBudgetMillis
        }
        // A fitted surface that follows the bubble's own gradient is a better ground than a
        // per-line strip: the strips sit beside tight OCR boxes, where a white outline or the
        // neighbouring line can be read as the paper and paint a banded ghost. Line fills are for
        // the cases the surface cannot explain (a panel border, a translucent bubble over art).
        val surfaceReliable = mask.surface?.let { it.fitError <= SURFACE_FIT_LIMIT } == true
        if (!surfaceReliable &&
            filler?.prefersFullLetteringMask == true &&
            mask.lineBoxes.isNotEmpty() &&
            usesLineGradients(target, mask) &&
            modelMillis < modelBudget
        ) {
            val began = System.nanoTime()
            val erased = fillWithModel(target, mask)
            modelMillis += (System.nanoTime() - began) / 1_000_000
            if (erased > 0) {
                if (options.removeResidualInk) eraseResidualInk(target, mask)
                return EraseStats(
                    mode = EraseMode.MODEL,
                    pixelsErased = erased,
                    usedSurface = false,
                    modelTiles = filler.lastTiles,
                    choice = "generative fill",
                )
            }
        }
        // A bubble whose ground changes from one line to the next — or a single line cut by a panel
        // border — is the case a line-by-line fill answers. An ordinary bubble on uniform paper
        // keeps the fitted surface or patch path below, where it is already exact.
        if (!surfaceReliable && usesLineGradients(target, mask)) {
            val gradient = fillWithLineGradients(target, mask)
            if (gradient > 0) {
                val residual = if (options.removeResidualInk) eraseResidualInk(target, mask) else 0
                return EraseStats(
                    mode = EraseMode.SOLID,
                    pixelsErased = gradient + residual,
                    usedSurface = true,
                    choice = "line gradients across ${mask.lineBoxes.size} lines",
                )
            }
        }
        val tinted = if (surfaceReliable) 0 else fillWithLineTints(target, mask, allowFlat = true)
        if (tinted > 0) {
            return EraseStats(
                mode = EraseMode.SOLID,
                pixelsErased = tinted,
                usedSurface = true,
                choice = "line backgrounds ${mask.lineTints.joinToString { "#%08X".format(it.argb) }}",
            )
        }
        // Structure first. Paper that varies from pixel to pixel is not a flat bubble, and filling
        // it with one colour is the smooth patch a reader sees inside a streaky page; copying the
        // page's own patches continues those streaks. Flat paper keeps the cheaper surface fill.
        val structure = ringGrain(target, mask)
        // A solid fill carries one tone. That is right on paper of one colour and wrong on a glow:
        // the fitted surface is a quadratic read from the collar, and a bubble whose glow peaks
        // inside the hole is not what that fit describes, so the patch comes out nineteen levels
        // off where the letters were and they read as flat silhouettes of themselves. The harmonic
        // fill meets the rim exactly and flows the shading through the hole, which is what a
        // background that travels needs.
        val tone = surfaceSpread(mask)
        val geometric = when {
            structure > PATCH_GRAIN_FLOOR &&
                mask.markedCount() <= options.patchMaxPixels &&
                patchMillis < options.patchBudgetMillis -> EraseMode.PATCH
            solidCovers(mask) && tone <= SOLID_TONE_LIMIT -> EraseMode.SOLID
            else -> EraseMode.DIFFUSION
        }
        if (System.getProperty("erase.debug") != null) {
            println("AUTO region=${mask.left},${mask.top} structure=$structure tone=$tone surface=${mask.surface != null} marked=${mask.markedCount()} -> $geometric")
        }
        if (geometric == EraseMode.DIFFUSION) {
            // A background that travels is finished the moment it is filled: the harmonic fill meets
            // the rim exactly, so the matching and grain steps below would only pull it off the page
            // again. Measured on the glow bubble, the same fill reads 1.3 levels off the page here
            // and 19.1 when those steps are allowed to run over it.
            //
            // Tone is all it has, though. A page whose paper carries a stipple or a grain comes back
            // smooth from the harmonic fill, which on a bubble that is textured reads as a patch of
            // airbrush. The patch fill has exactly that detail and the wrong tone, so the hole takes
            // the harmonic fill's colour and the patch fill's texture, and the tone stays inside a
            // level of the page.
            val toneValues = HarmonicFill.reconstruct(target, mask, options.diffusionPasses)
            val began = System.nanoTime()
            val patched = if (mask.markedCount() <= options.patchMaxPixels && patchMillis < options.patchBudgetMillis) {
                fillWithPatches(target, mask)
            } else {
                0
            }
            patchMillis += (System.nanoTime() - began) / 1_000_000
            val erased = if (patched > 0) {
                applyToneWithTexture(target, mask, toneValues)
            } else {
                writeValues(target, mask, toneValues)
            }
            if (options.removeResidualInk) eraseResidualInk(target, mask)
            return EraseStats(
                mode = EraseMode.DIFFUSION,
                pixelsErased = erased,
                usedSurface = true,
                choice = "diffusion, the background travels %d levels".format(tone),
            )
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
            val erased = coords.size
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
        if (modelMillis >= modelBudget) {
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

    /**
     * How far the region's background tone travels across the mask, in levels.
     *
     * Zero on paper of one colour; a hundred on a bubble with a glow in it. It is read off the
     * fitted surface rather than the pixels, because the pixels under the letters are the ones that
     * were erased. Travel is measured per channel and then taken as the widest channel's range:
     * comparing one channel with another, as this used to, calls a flat navy bubble twenty levels
     * apart from itself and sends every tinted bubble to the diffusion fill.
     */
    private fun surfaceSpread(mask: TextMask): Int {
        val surface = mask.surface ?: return 0
        var minRed = Float.MAX_VALUE
        var maxRed = -Float.MAX_VALUE
        var minGreen = Float.MAX_VALUE
        var maxGreen = -Float.MAX_VALUE
        var minBlue = Float.MAX_VALUE
        var maxBlue = -Float.MAX_VALUE
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (mask.data[y * mask.width + x].toInt() == 0) continue
                val red = surface.redAt(x, y)
                val green = surface.greenAt(x, y)
                val blue = surface.blueAt(x, y)
                if (red < minRed) minRed = red
                if (red > maxRed) maxRed = red
                if (green < minGreen) minGreen = green
                if (green > maxGreen) maxGreen = green
                if (blue < minBlue) minBlue = blue
                if (blue > maxBlue) maxBlue = blue
            }
        }
        if (maxRed < minRed) return 0
        return maxOf(maxRed - minRed, maxGreen - minGreen, maxBlue - minBlue).toInt()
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
        val inks = (mask.inkColours + listOf(mask.inkArgb, mask.secondaryInkArgb)).filter { it != 0 }.distinct()
        fun groundAt(x: Int, y: Int): Int = mask.surface?.argbAt(x, y) ?: mask.backgroundArgb
        fun letteringAt(pixel: Int, ground: Int): Boolean = inks.any { ink ->
            Colors.distance(pixel, ink) < 72f ||
                Colors.isOnColorAxis(pixel, ground, ink, residualLimit = 64f, minBlend = 0.10f)
        }
        var sum = 0f
        var count = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val d = distance[y * mask.width + x]
                if (d < RING_NEAR + 1 || d > RING_FAR) continue
                val here = target.get(mask.left + x, mask.top + y)
                val hereGround = groundAt(x, y)
                if (letteringAt(here, hereGround)) continue
                if (x + 1 < mask.width) {
                    val next = distance[y * mask.width + x + 1]
                    if (next >= RING_NEAR + 1 && next <= RING_FAR) {
                        val other = target.get(mask.left + x + 1, mask.top + y)
                        if (!letteringAt(other, groundAt(x + 1, y))) {
                            sum += Colors.distance(here, other)
                            count++
                        }
                    }
                }
                if (y + 1 < mask.height) {
                    val next = distance[(y + 1) * mask.width + x]
                    if (next >= RING_NEAR + 1 && next <= RING_FAR) {
                        val other = target.get(mask.left + x, mask.top + y + 1)
                        if (!letteringAt(other, groundAt(x, y + 1))) {
                            sum += Colors.distance(here, other)
                            count++
                        }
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
        val inks = (mask.inkColours + listOf(mask.inkArgb, mask.secondaryInkArgb)).filter { it != 0 }.distinct()
        fun groundAt(x: Int, y: Int): Int = mask.surface?.argbAt(x, y) ?: mask.backgroundArgb
        fun letteringAt(pixel: Int, ground: Int): Boolean = inks.any { ink ->
            Colors.distance(pixel, ink) < 72f ||
                Colors.isOnColorAxis(pixel, ground, ink, residualLimit = 64f, minBlend = 0.10f)
        }
        val red = ArrayList<Int>(256)
        val green = ArrayList<Int>(256)
        val blue = ArrayList<Int>(256)
        for (y in 1 until mask.height - 1) {
            for (x in 1 until mask.width - 1) {
                val d = distance[y * mask.width + x]
                if (d <= RING_NEAR || d > RING_FAR) continue
                val pixel = target.get(mask.left + x, mask.top + y)
                if (letteringAt(pixel, groundAt(x, y))) continue
                var sumR = 0
                var sumG = 0
                var sumB = 0
                var count = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val other = target.get(mask.left + x + dx, mask.top + y + dy)
                        if (letteringAt(other, groundAt(x + dx, y + dy))) continue
                        sumR += Colors.red(other)
                        sumG += Colors.green(other)
                        sumB += Colors.blue(other)
                        count++
                    }
                }
                if (count < 4) continue
                red += (Colors.red(pixel) - sumR / count).coerceIn(-GRAIN_LIMIT, GRAIN_LIMIT)
                green += (Colors.green(pixel) - sumG / count).coerceIn(-GRAIN_LIMIT, GRAIN_LIMIT)
                blue += (Colors.blue(pixel) - sumB / count).coerceIn(-GRAIN_LIMIT, GRAIN_LIMIT)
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
        if (options.matchBackground) SpatialTintRepair.repair(target, mask)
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

    /**
     * Paper flat and noise-free enough that the fitted surface reproduces it exactly.
     *
     * Flat also means one tone: flattening the halo around the letters paints a ring in the box's
     * dominant colour, which is only invisible where the paper does not travel. A bubble whose
     * glow moves a few levels across the letters keeps its own shading instead.
     */
    private fun isFlatPaper(mask: TextMask): Boolean =
        mask.backgroundContrast <= FLAT_PAPER_CONTRAST &&
            mask.surfaceError <= FLAT_PAPER_ERROR &&
            surfaceSpread(mask) <= FLAT_PAPER_TONE_LIMIT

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
        val modelData = if (filler.prefersFullLetteringMask && mask.roiMask != null &&
            mask.roiMask.size == mask.data.size
        ) {
            val grown = mask.data.copyOf()
            for (index in grown.indices) if (mask.roiMask[index].toInt() != 0) grown[index] = 1
            Morphology.dilateOctagonal(grown, mask.width, mask.height, 3)
            grown
        } else {
            mask.data
        }
        val local = TextMask(
            left = mask.left,
            top = mask.top,
            width = mask.width,
            height = mask.height,
            data = modelData,
            backgroundArgb = mask.backgroundArgb,
            backgroundContrast = mask.backgroundContrast,
        ).translated(-rect.left, -rect.top)
        val rebuilt = try {
            model.fill(crop, local)
        } catch (_: Throwable) {
            null
        } ?: return 0
        if (rebuilt.width != crop.width || rebuilt.height != crop.height) return 0
        // A generative fill can hallucinate a coloured caption box when the hole is large or the
        // surrounding context is ambiguous. If the rebuilt pixels drift far from the paper the
        // region was measured on, reject the model answer and let the geometric fill handle it.
        val reference = mask.surface?.argbAt(mask.width / 2, mask.height / 2) ?: mask.backgroundArgb
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var sampled = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (modelData[y * mask.width + x].toInt() == 0) continue
                val pixel = rebuilt.get(local.left + x, local.top + y)
                sumR += Colors.red(pixel)
                sumG += Colors.green(pixel)
                sumB += Colors.blue(pixel)
                sampled++
            }
        }
        if (sampled > 0) {
            val mean = Colors.opaque(
                (sumR / sampled).toInt(),
                (sumG / sampled).toInt(),
                (sumB / sampled).toInt(),
            )
            if (Colors.distance(mean, reference) > MODEL_COLOR_DRIFT_LIMIT) return 0
        }
        var erased = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (modelData[y * mask.width + x].toInt() == 0) continue
                target.set(mask.left + x, mask.top + y, rebuilt.get(local.left + x, local.top + y))
                erased++
            }
        }
        return erased
    }

    /**
     * True when the lines sit on more than one ground: a bubble crossing from page to panel, or a
     * translucent bubble whose tone changes between its lines. Uniform paper and a single fitted
     * surface stay on the cheaper path.
     */
    private fun usesLineGradients(target: ArgbImage, mask: TextMask): Boolean {
        val boxes = mask.lineBoxes
        if (boxes.isEmpty() || boxes.toSet().size != boxes.size) return false
        if (boxes.size == 1) {
            // A single line on one ground keeps the fitted surface. The exception is the line that
            // sits exactly on a panel border: white above, shaded below. The jump is large and
            // unmistakable, unlike the gentle gradient of a shaded bubble.
            val line = boxes.first()
            val above = stripColour(target, line.left, line.right, line.top - SIDE_SAMPLE + 1, line.top)
            val below = stripColour(target, line.left, line.right, line.bottom, line.bottom + SIDE_SAMPLE - 1)
            return above != null && below != null &&
                !isInkStrip(above) && !isInkStrip(below) &&
                Colors.distance(above, below) >= PANEL_SHIFT
        }
        var spread = 0f
        val tints = mask.lineTints.map { it.argb }
        for (i in tints.indices) {
            for (j in i + 1 until tints.size) {
                spread = maxOf(spread, Colors.distance(tints[i], tints[j]))
            }
        }
        return spread >= SPLIT_TINT_MIN
    }

    private fun isInkStrip(colour: Int): Boolean = Colors.luminance(colour) < 50f

    /**
     * Rebuilds each line from the background beside it, in both directions.
     *
     * A bubble that crosses the page and a panel has one tone at the top and another at the bottom;
     * a single fitted surface follows the brighter half and a flat median leaves a coloured band.
     * The ground beside each line moves with the same gradient the line crosses, so every row takes
     * the colours just outside its box on the left and right, every column takes the clean strips
     * above and below, and the two are mixed. The fill covers the line's own outline too, which is
     * what removes the white ghost a tight glyph mask leaves behind, and it never reaches past the
     * frame or across a panel border.
     */
    private fun fillWithLineGradients(target: ArgbImage, mask: TextMask): Int {
        if (!options.matchBackground) return 0
        val lines = mask.lineBoxes
        if (lines.isEmpty()) return 0
        val source = ArgbImage(target.width, target.height, target.pixels.copyOf())
        var written = 0
        val ring = mask.frame?.ring
        // The glyph mask stops at the black body of the lettering. The outline around it is the
        // same white as a page or a bright bubble, so measuring it as a second ink fails exactly
        // where it matters; growing the mask by the outline's width covers it geometrically.
        val grown = mask.data.copyOf()
        Morphology.dilateOctagonal(grown, mask.width, mask.height, OUTLINE_GROW)
        val filled = ByteArray(mask.width * mask.height)
        for (line in lines) {
            val tint = mask.lineTints.firstOrNull { it.box == line }?.argb ?: 0
            // Sample the ground beyond the outline's own width: a white outline around the letters
            // sits just outside the tight OCR box, and reading it as the paper painted the whole
            // line white — a ghost of the source lettering on a shaded bubble.
            val otherLines = lines.filter { it != line }.map { it.expanded(OUTLINE_GROW + 1) }
            val below = stripColourExcluding(
                source, line.left, line.right,
                line.bottom + OUTLINE_GROW, line.bottom + OUTLINE_GROW + SIDE_SAMPLE - 1,
                otherLines,
            )
            val above = stripColourExcluding(
                source, line.left, line.right,
                line.top - OUTLINE_GROW - SIDE_SAMPLE + 1, line.top - OUTLINE_GROW,
                otherLines,
            )
            val reference = when {
                tint != 0 -> tint
                below != null -> below
                above != null -> above
                else -> 0
            }
            if (reference == 0) continue
            val reach = OUTLINE_GROW + 1
            val fill = RectI(
                line.left - reach,
                line.top - reach,
                line.right + reach,
                line.bottom + reach,
            ).clamped(target.width, target.height) ?: continue
            if (fill.width <= 1 || fill.height <= 1) continue
            // The same ground may run above or below the line; a panel border is the case where it
            // does not. Only strips that match the measured ground take part, so a line sitting at
            // the page's edge does not pull the white margin down into the bubble.
            val topGround = above?.takeIf { sameGround(it, reference) }
            val bottomGround = below?.takeIf { sameGround(it, reference) }
            for (y in fill.top until fill.bottom) {
                val leftColour = stripColourExcluding(
                    source, fill.left - SIDE_SAMPLE, fill.left - 1, y, y + 1, otherLines,
                )?.takeIf { sameGround(it, reference) }
                val rightColour = stripColourExcluding(
                    source, fill.right, fill.right + SIDE_SAMPLE - 1, y, y + 1, otherLines,
                )?.takeIf { sameGround(it, reference) }
                val horizontal = when {
                    leftColour != null && rightColour != null -> leftColour to rightColour
                    leftColour != null -> leftColour to leftColour
                    rightColour != null -> rightColour to rightColour
                    else -> null
                }
                val verticalShare = (y - line.top).toFloat() / line.height.coerceAtLeast(1)
                val vertical = when {
                    topGround != null && bottomGround != null ->
                        Colors.blend(topGround, bottomGround, verticalShare.coerceIn(0f, 1f))
                    topGround != null -> topGround
                    bottomGround != null -> bottomGround
                    else -> reference
                }
                for (x in fill.left until fill.right) {
                    val localX = x - mask.left
                    val localY = y - mask.top
                    if (localX !in 0 until mask.width || localY !in 0 until mask.height) continue
                    val local = localY * mask.width + localX
                    if (grown[local].toInt() == 0) continue
                    if (ring != null && ring[local].toInt() != 0 && mask.data[local].toInt() == 0) continue
                    val colour = if (horizontal != null) {
                        val share = (x - line.left).toFloat() / line.width.coerceAtLeast(1)
                        val side = Colors.blend(horizontal.first, horizontal.second, share.coerceIn(0f, 1f))
                        // The row says which way the ground moves across the line; the clean strips
                        // above and below say how it moves down the bubble. Mixing both keeps a
                        // translucent bubble's gradient instead of a band of one side's colour.
                        Colors.blend(side, vertical, VERTICAL_MIX)
                    } else {
                        vertical
                    }
                    target.set(x, y, colour)
                    filled[local] = 1
                    written++
                }
            }
        }
        // A glyph OCR left outside every line box (a leading "I" beside the line it belongs to)
        // is in the mask but not in any line's fill rectangle. Give it the ground of the nearest
        // line so the whole mask is painted, not just the part the line boxes cover.
        for (index in mask.data.indices) {
            if (mask.data[index].toInt() == 0 || filled[index].toInt() != 0) continue
            if (ring != null && ring[index].toInt() != 0) continue
            val x = index % mask.width
            val y = index / mask.width
            val pageX = mask.left + x
            val pageY = mask.top + y
            val nearest = lines.minByOrNull { line ->
                val dx = when {
                    pageX < line.left -> line.left - pageX
                    pageX >= line.right -> pageX - line.right + 1
                    else -> 0
                }
                val dy = when {
                    pageY < line.top -> line.top - pageY
                    pageY >= line.bottom -> pageY - line.bottom + 1
                    else -> 0
                }
                dx * dx + dy * dy
            }
            val tint = nearest?.let { line -> mask.lineTints.firstOrNull { it.box == line }?.argb } ?: 0
            val colour = if (tint != 0) tint else mask.surface?.argbAt(x, y) ?: mask.backgroundArgb
            target.set(pageX, pageY, colour)
            written++
        }
        return written
    }

    /** Median colour of a horizontal or vertical strip, or null when it lies off the page. */
    private fun stripColour(
        image: ArgbImage,
        left: Int,
        right: Int,
        top: Int,
        bottom: Int,
    ): Int? {
        val l = left.coerceIn(0, image.width)
        val r = right.coerceIn(0, image.width)
        val t = top.coerceIn(0, image.height)
        val b = bottom.coerceIn(0, image.height)
        if (l >= r || t >= b) return null
        val reds = ArrayList<Int>(maxOf(1, (r - l) * (b - t)))
        val greens = ArrayList<Int>(reds.size)
        val blues = ArrayList<Int>(reds.size)
        for (y in t until b) {
            for (x in l until r) {
                val pixel = image.get(x, y)
                reds += Colors.red(pixel)
                greens += Colors.green(pixel)
                blues += Colors.blue(pixel)
            }
        }
        if (reds.isEmpty()) return null
        reds.sort()
        greens.sort()
        blues.sort()
        val middle = reds.size / 2
        return Colors.opaque(reds[middle], greens[middle], blues[middle])
    }

    /** Median colour of a strip, ignoring pixels covered by another line's box and outline. */
    private fun stripColourExcluding(
        image: ArgbImage,
        left: Int,
        right: Int,
        top: Int,
        bottom: Int,
        exclude: List<RectI>,
    ): Int? {
        val l = left.coerceIn(0, image.width)
        val r = right.coerceIn(0, image.width)
        val t = top.coerceIn(0, image.height)
        val b = bottom.coerceIn(0, image.height)
        if (l >= r || t >= b) return null
        val reds = ArrayList<Int>()
        val greens = ArrayList<Int>()
        val blues = ArrayList<Int>()
        for (y in t until b) {
            for (x in l until r) {
                if (exclude.any { it.contains(x, y) }) continue
                val pixel = image.get(x, y)
                reds += Colors.red(pixel)
                greens += Colors.green(pixel)
                blues += Colors.blue(pixel)
            }
        }
        if (reds.isEmpty()) return null
        reds.sort()
        greens.sort()
        blues.sort()
        val middle = reds.size / 2
        return Colors.opaque(reds[middle], greens[middle], blues[middle])
    }

    private fun sameGround(strip: Int?, reference: Int): Boolean =
        strip != null && reference != 0 && Colors.distance(strip, reference) < GROUND_SHIFT

    /**
     * Fills a hole whose bubble changes tone between lines with each line's own background colour.
     *
     * A translucent bubble is the case this exists for: the upper line sits over the white page and
     * the lower one over dark art, so the fitted surface is one of the two tones and the fill paints
     * a bright block across the other. Each line's tint is the median of the line itself, so the
     * paper behind its letters wins over the letters; pixels are blended between neighbouring
     * lines so the two tones meet without a hard stripe.
     * Returns zero when the region has no measurable difference, leaving the geometric path to
     * its surface.
     */
    private fun fillWithLineTints(target: ArgbImage, mask: TextMask, allowFlat: Boolean = false): Int {
        if (!options.matchBackground) return 0
        val tints = mask.lineTints
        if (tints.size < 2) return 0
        // A grainy or stippled page has a different median in every strip; that is texture, not a
        // second background tone. The per-line fill is for paper that is locally flat and changes
        // its tone between lines, and the surface/diffusion path keeps the texture on everything
        // else.
        if (mask.backgroundContrast > MAX_LINE_TINT_TEXTURE) return 0
        var spread = 0f
        for (i in tints.indices) {
            for (j in i + 1 until tints.size) {
                spread = maxOf(spread, Colors.distance(tints[i].argb, tints[j].argb))
            }
        }
        if (spread < SPLIT_TINT_MIN && !(allowFlat && mask.coverage() >= OVERGROWN_COVERAGE)) return 0
        var written = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                target.set(mask.left + x, mask.top + y, tintAt(tints, mask.top + y))
                written++
            }
        }
        return written
    }

    /** The line colour at page row [y], blended between the two nearest line boxes in a gap. */
    private fun tintAt(tints: List<LineTint>, y: Int): Int {
        val distances = IntArray(tints.size) { index ->
            val box = tints[index].box
            when {
                y < box.top -> box.top - y
                y >= box.bottom -> y - box.bottom + 1
                else -> 0
            }
        }
        val inside = distances.indices.filter { distances[it] == 0 }
        if (inside.isNotEmpty()) {
            return inside.minByOrNull { kotlin.math.abs(tints[it].box.centerY - y) }!!.let { tints[it].argb }
        }
        val nearest = distances.indices.sortedBy { distances[it] }.take(2)
        if (nearest.size == 1) return tints[nearest[0]].argb
        val first = tints[nearest[0]]
        val second = tints[nearest[1]]
        val d1 = distances[nearest[0]].toFloat()
        val d2 = distances[nearest[1]].toFloat()
        val total = d1 + d2
        if (total <= 0f) return first.argb
        // A linear blend across the gap keeps the two tones meeting softly instead of in a line.
        val secondWeight = d1 / total
        val firstWeight = 1f - secondWeight
        return Colors.opaque(
            (Colors.red(first.argb) * firstWeight + Colors.red(second.argb) * secondWeight).toInt(),
            (Colors.green(first.argb) * firstWeight + Colors.green(second.argb) * secondWeight).toInt(),
            (Colors.blue(first.argb) * firstWeight + Colors.blue(second.argb) * secondWeight).toInt(),
        )
    }

    /** Copies real page patches into the mask; see [PatchFill]. */
    private fun fillWithPatches(target: ArgbImage, mask: TextMask): Int = try {
        PatchFill(
            pixels = target.pixels,
            pageWidth = target.width,
            pageHeight = target.height,
            cropLeft = mask.left,
            cropTop = mask.top,
            cropWidth = mask.width,
            cropHeight = mask.height,
            mask = mask.data,
            maxWorkSide = options.patchWorkSide,
        ).fill()
    } catch (_: Throwable) {
        // A patch search is a preference, not the only answer: a tiny or degenerate crop must
        // fall back to the surface/diffusion path instead of failing the page.
        0
    }

    private fun finishRegion(target: ArgbImage, mask: TextMask): Int {
        var erased = 0
        if (options.removeResidualInk) erased += eraseResidualInk(target, mask)
        if (options.matchBackground && isFlatPaper(mask)) flattenPaperHalo(target, mask)
        if (options.matchBackground) SpatialTintRepair.repair(target, mask)
        if (options.matchBackground) carryPaperGrain(target, mask)
        return erased
    }

    private companion object {
        const val MODEL_CONTEXT = 64
        const val RING_NEAR = 2
        const val RING_FAR = 7
        /** A tint or grain difference below this is invisible, so the surface fill is already exact. */
        const val SURFACE_EXACT = 1.5f
        /** Surface fit error below which the fitted gradient is trusted over per-line strips. */
        const val SURFACE_FIT_LIMIT = 8f
        /** Two line tints this far apart are two backgrounds, not a gradient of one. */
        const val SPLIT_TINT_MIN = 26f
        /** Above this paper texture the tint differences are grain, not a tone change. */
        const val MAX_LINE_TINT_TEXTURE = 6f
        /** A mask this large covers the bubble itself, not just its letters. */
        const val OVERGROWN_COVERAGE = 0.35f
        /** Width of the clean strip read beside a line, in pixels. */
        const val SIDE_SAMPLE = 6
        /** Colour distance above which a strip is a different ground, not the same bubble. */
        const val GROUND_SHIFT = 38f
        /** How far the glyph mask grows to cover the outline drawn around the letters. */
        const val OUTLINE_GROW = 4
        /** Share of the clean ground above and below a line mixed into its left-to-right fill. */
        const val VERTICAL_MIX = 0.45f
        /** Ground jump that marks a single line sitting on a panel border. */
        const val PANEL_SHIFT = 70f
        const val MODEL_MARGIN_FLOOR = 2f
        /** Colour distance at which a neural fill is treated as a hallucination, not artwork. */
        const val MODEL_COLOR_DRIFT_LIMIT = 120f
        const val FLAT_PAPER_CONTRAST = 3.5f
        const val FLAT_PAPER_ERROR = 6f
        /** Tone travel under which the paper counts as one colour for the halo flattening. */
        const val FLAT_PAPER_TONE_LIMIT = 2
        const val HALO_RADIUS = 4
        /** Tone travel across a region past which one colour cannot stand in for the page. */
        const val SOLID_TONE_LIMIT = 10
        /** Blur radius the patch fill's texture is measured against, in pixels. */
        const val TEXTURE_RADIUS = 3
        /** Most a texture pass may move a pixel from the tone it was given. */
        const val TEXTURE_LIMIT = 24
        const val HALO_TOLERANCE = 10f
        const val MIN_PAPER_SHARE = 0.4f

        /** Largest grain deviation copied from the paper, so a hard edge cannot become noise. */
        const val GRAIN_LIMIT = 24

        /** Ring grain above which the paper counts as structured and gets the patch fill. */
        const val PATCH_GRAIN_FLOOR = 1.5f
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

    /** Writes one packed value per mask pixel into the page, returning how many it painted. */
    private fun writeValues(target: ArgbImage, mask: TextMask, values: IntArray): Int {
        var written = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val index = y * mask.width + x
                if (mask.data[index].toInt() == 0) continue
                target.set(mask.left + x, mask.top + y, values[index])
                written++
            }
        }
        return written
    }

    /**
     * Gives the hole [tone]'s colour with the page's own texture on top.
     *
     * The texture is whatever the patch fill put there above its own local average: the difference
     * between the patched pixel and a blur of it. Adding that to the harmonic value keeps the grain
     * and the stipple — the part a patch copies faithfully — while the low frequency, which is what
     * the patch fill gets wrong across a glow, comes from the rim instead.
     */
    private fun applyToneWithTexture(target: ArgbImage, mask: TextMask, tone: IntArray): Int {
        val width = mask.width
        val height = mask.height
        val patched = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                patched[y * width + x] = target.get(mask.left + x, mask.top + y)
            }
        }
        val blurred = boxBlur(patched, width, height, TEXTURE_RADIUS)
        var written = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (mask.data[index].toInt() == 0) continue
                val base = tone[index]
                val detail = patched[index]
                val smooth = blurred[index]
                // Bounded, because a patch that straddles a hard edge in the page carries a swing of
                // a hundred levels that is not texture: unbounded, it painted the light half of a
                // split bubble with the dark half. Grain and stipple sit well inside the bound.
                val r = (Colors.red(detail) - Colors.red(smooth)).coerceIn(-TEXTURE_LIMIT, TEXTURE_LIMIT)
                val g = (Colors.green(detail) - Colors.green(smooth)).coerceIn(-TEXTURE_LIMIT, TEXTURE_LIMIT)
                val b = (Colors.blue(detail) - Colors.blue(smooth)).coerceIn(-TEXTURE_LIMIT, TEXTURE_LIMIT)
                target.set(
                    mask.left + x,
                    mask.top + y,
                    Colors.opaque(
                        (Colors.red(base) + r).coerceIn(0, 255),
                        (Colors.green(base) + g).coerceIn(0, 255),
                        (Colors.blue(base) + b).coerceIn(0, 255),
                    ),
                )
                written++
            }
        }
        return written
    }

    /** Separable box blur over a packed crop, so the texture pass costs two passes, not a kernel. */
    private fun boxBlur(values: IntArray, width: Int, height: Int, radius: Int): IntArray {
        val horizontal = IntArray(values.size)
        for (y in 0 until height) {
            val row = y * width
            var sumR = 0
            var sumG = 0
            var sumB = 0
            var count = 0
            for (x in -radius..radius) {
                val sx = x.coerceIn(0, width - 1)
                val p = values[row + sx]
                sumR += Colors.red(p)
                sumG += Colors.green(p)
                sumB += Colors.blue(p)
                count++
            }
            for (x in 0 until width) {
                horizontal[row + x] = Colors.opaque(sumR / count, sumG / count, sumB / count)
                val outX = (x - radius).coerceIn(0, width - 1)
                val inX = (x + radius + 1).coerceIn(0, width - 1)
                val leaving = values[row + outX]
                val entering = values[row + inX]
                sumR += Colors.red(entering) - Colors.red(leaving)
                sumG += Colors.green(entering) - Colors.green(leaving)
                sumB += Colors.blue(entering) - Colors.blue(leaving)
            }
        }
        val out = IntArray(values.size)
        for (x in 0 until width) {
            var sumR = 0
            var sumG = 0
            var sumB = 0
            var count = 0
            for (y in -radius..radius) {
                val sy = y.coerceIn(0, height - 1)
                val p = horizontal[sy * width + x]
                sumR += Colors.red(p)
                sumG += Colors.green(p)
                sumB += Colors.blue(p)
                count++
            }
            for (y in 0 until height) {
                out[y * width + x] = Colors.opaque(sumR / count, sumG / count, sumB / count)
                val outY = (y - radius).coerceIn(0, height - 1)
                val inY = (y + radius + 1).coerceIn(0, height - 1)
                val leaving = horizontal[outY * width + x]
                val entering = horizontal[inY * width + x]
                sumR += Colors.red(entering) - Colors.red(leaving)
                sumG += Colors.green(entering) - Colors.green(leaving)
                sumB += Colors.blue(entering) - Colors.blue(leaving)
            }
        }
        return out
    }

    private fun diffuse(target: ArgbImage, mask: TextMask): Int =
        writeValues(target, mask, HarmonicFill.reconstruct(target, mask, options.diffusionPasses))

}
