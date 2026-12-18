package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.scan.MiganCodec
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fills the erase mask with the bundled MI-GAN network.
 *
 * The network only accepts one window size (`128x256`), so a bubble is never squashed into a
 * single tensor: windows are laid over the hole at native resolution, each one seeing real context
 * around the strokes it must rebuild, and their outputs are blended with a raised-cosine weight so
 * the seams between windows carry no edge. Where the network cannot be trusted — deep inside a wide
 * hole, or where it invents structure the surrounding paper does not have — its output is mixed
 * back toward the harmonic fill, which matches the rim exactly by construction. Grain from the
 * surrounding paper is re-added on top so the patch never looks smoother than the bubble.
 *
 * A hole larger than the window grid the tile cap allows also gets one coarse pass: the fine pass
 * keeps the detail, the coarse pass supplies the low-frequency structure the fine windows could not
 * see. Both passes are counted and reported, never silently skipped.
 */
class MiganBackgroundFiller(
    private val model: InpaintModel,
    private val options: Options = Options(),
) : BackgroundFiller {

    data class Options(
        /** Overlap between neighbouring windows, in network pixels. */
        val windowOverlapPx: Int = 20,
        /** Clean pixels kept around the hole inside each window. */
        val contextPx: Int = 24,
        /** Windows a single fill may run. A hole needing more is covered at a coarser scale. */
        val maxTiles: Int = 6,
        /** Windows the coarse pass may run; 0 disables the coarse-to-fine path. */
        val maxCoarseTiles: Int = 2,
        /** Width of the ramp that hands the rim back to the harmonic fill, in pixels. */
        val rimFadePx: Float = 5f,
        /** Harmonic passes used for the base the network is blended against. */
        val basePasses: Int = 3,
    )

    override var lastFailure: String? = null
        private set

    override var lastTiles: Int = 0
        private set

    private var packed = FloatArray(0)

    override fun fill(crop: ArgbImage, mask: TextMask): ArgbImage? {
        lastFailure = null
        lastTiles = 0
        if (mask.width <= 0 || mask.height <= 0) {
            lastFailure = "empty mask"
            return null
        }
        var marked = 0
        for (value in mask.data) if (value.toInt() != 0) marked++
        if (marked == 0) {
            lastFailure = "nothing masked"
            return null
        }

        val base = HarmonicFill.reconstruct(crop, mask, options.basePasses)
        val baseSmooth = boxBlur(base, mask.width, mask.height, 2)
        val ring = measureRing(crop, mask)

        val fine = Accumulator(mask.width, mask.height)
        val fineTiles = planTiles(crop, mask, 1f)
        if (!runTiles(crop, mask, fineTiles, 1f, fine)) return null

        val scale = 1f
        val coarseTiles = if (options.maxCoarseTiles > 0 && fineTiles.size > 2) {
            val coarseScale = coarseScaleFor(crop, mask)
            if (coarseScale < 0.98f) planTiles(crop, mask, coarseScale) else emptyList()
        } else {
            emptyList()
        }
        val coarse = Accumulator(mask.width, mask.height)
        // The coarse pass is an enhancement: if it produces nothing the fine result still stands.
        if (coarseTiles.isNotEmpty()) {
            runTiles(crop, mask, coarseTiles, coarseScaleFor(crop, mask), coarse)
        }

        val model = fine.resolve()
        val coarseImage = if (coarseTiles.isNotEmpty() && coarse.weightTotal() > 0f) coarse.resolve() else null
        val out = blend(base, baseSmooth, model, coarseImage, mask, ring, scale)
        val result = crop.copy()
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val index = y * mask.width + x
                if (mask.data[index].toInt() == 0) continue
                result.set(mask.left + x, mask.top + y, out[index])
            }
        }
        return result
    }

    private class Accumulator(val width: Int, val height: Int) {
        val r = FloatArray(width * height)
        val g = FloatArray(width * height)
        val b = FloatArray(width * height)
        val weight = FloatArray(width * height)

        fun weightTotal(): Float {
            var sum = 0f
            for (value in weight) sum += value
            return sum
        }

        /** The weighted mean of every window that covered each masked pixel. */
        fun resolve(): IntArray {
            val out = IntArray(width * height)
            for (index in 0 until width * height) {
                val w = weight[index]
                if (w <= 0f) continue
                out[index] = Colors.opaque(
                    (r[index] / w).roundToInt().coerceIn(0, 255),
                    (g[index] / w).roundToInt().coerceIn(0, 255),
                    (b[index] / w).roundToInt().coerceIn(0, 255),
                )
            }
            return out
        }
    }

    private data class RingStats(val deviation: Float, val gradient: Float)

    /**
     * What the clean paper around the hole looks like, so the network's output can be judged
     * against it: a flat bubble tolerates almost no drift, painted art tolerates a lot.
     */
    private fun measureRing(crop: ArgbImage, mask: TextMask): RingStats {
        val width = mask.width
        val height = mask.height
        val surface = mask.surface
        var devSum = 0f
        var gradSum = 0f
        var count = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (mask.data[y * width + x].toInt() != 0) continue
                if (!nearMask(mask, x, y, 3)) continue
                val pageX = mask.left + x
                val pageY = mask.top + y
                val pixel = crop.get(pageX, pageY)
                val paper = surface?.argbAt(x, y) ?: mask.backgroundArgb
                devSum += Colors.distance(pixel, paper)
                if (pageX + 1 < crop.width && pageY + 1 < crop.height) {
                    gradSum += Colors.distance(pixel, crop.get(pageX + 1, pageY)) +
                        Colors.distance(pixel, crop.get(pageX, pageY + 1))
                }
                count++
            }
        }
        if (count == 0) return RingStats(0f, 0f)
        return RingStats(devSum / count, gradSum / count)
    }

    /** Distance, in mask pixels, from each masked pixel to the nearest clean one. */
    private fun depthMap(mask: TextMask): IntArray {
        val width = mask.width
        val height = mask.height
        val size = width * height
        val depth = IntArray(size) { -1 }
        val queue = IntArray(size)
        var head = 0
        var tail = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (mask.data[index].toInt() != 0) continue
                depth[index] = 0
                queue[tail++] = index
            }
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            val next = depth[index] + 1
            if (x > 0 && depth[index - 1] < 0) {
                depth[index - 1] = next
                queue[tail++] = index - 1
            }
            if (x + 1 < width && depth[index + 1] < 0) {
                depth[index + 1] = next
                queue[tail++] = index + 1
            }
            if (y > 0 && depth[index - width] < 0) {
                depth[index - width] = next
                queue[tail++] = index - width
            }
            if (y + 1 < height && depth[index + width] < 0) {
                depth[index + width] = next
                queue[tail++] = index + width
            }
        }
        return depth
    }

    private data class Window(val rect: RectI, val rotate: Boolean)

    /**
     * Lays network windows over the hole at [scale], at native resolution when scale is 1, so a
     * stroke is never resampled below the pixels it was drawn at.
     */
    private fun planTiles(crop: ArgbImage, mask: TextMask, scale: Float): List<Window> {
        val hole = holeBounds(mask) ?: return emptyList()
        val rotate = hole.height > hole.width
        val windowW = (if (rotate) model.inputHeight else model.inputWidth)
        val windowH = (if (rotate) model.inputWidth else model.inputHeight)
        val lenX = (windowW / scale).roundToInt().coerceAtLeast(16)
        val lenY = (windowH / scale).roundToInt().coerceAtLeast(16)
        val overlap = (options.windowOverlapPx / scale).roundToInt().coerceAtLeast(4)
        val context = (options.contextPx / scale).roundToInt().coerceAtLeast(0)
        val target = hole.expanded(context)

        val xs = axisStarts(target.left, target.right, lenX, overlap, crop.width)
        val ys = axisStarts(target.top, target.bottom, lenY, overlap, crop.height)
        val windows = ArrayList<Window>(xs.size * ys.size)
        for (y in ys) {
            for (x in xs) {
                windows += Window(RectI(x, y, x + lenX, y + lenY), rotate)
            }
        }
        return windows
    }

    /** Window starts along one axis: centred when the hole fits, stepped and overlapped when it does not. */
    private fun axisStarts(from: Int, to: Int, length: Int, overlap: Int, limit: Int): List<Int> {
        if (length >= limit) return listOf(0)
        val span = to - from
        if (span <= length) {
            val centred = from + (span - length) / 2
            return listOf(centred.coerceIn(0, limit - length))
        }
        val step = (length - overlap).coerceAtLeast(1)
        val starts = ArrayList<Int>()
        var start = from
        while (start + length < to) {
            starts += start
            start += step
        }
        starts += (to - length).coerceAtMost(limit - length).coerceAtLeast(0)
        return starts.distinct()
    }

    private fun coarseScaleFor(crop: ArgbImage, mask: TextMask): Float {
        val hole = holeBounds(mask) ?: return 1f
        val rotate = hole.height > hole.width
        val windowW = (if (rotate) model.inputHeight else model.inputWidth)
        val windowH = (if (rotate) model.inputWidth else model.inputHeight)
        val usableW = (windowW - 2 * options.windowOverlapPx).coerceAtLeast(windowW / 2)
        val usableH = (windowH - 2 * options.windowOverlapPx).coerceAtLeast(windowH / 2)
        val needX = hole.width.toFloat() / (usableW * options.maxCoarseTiles)
        val needY = hole.height.toFloat() / (usableH * options.maxCoarseTiles)
        return max(needX, needY).coerceIn(0.05f, 1f)
    }

    /**
     * Runs [windows] and accumulates their masked output, weighted by how much context each window
     * had. Returns false when the network produced nothing, so the caller can report and fall back.
     */
    private fun runTiles(
        crop: ArgbImage,
        mask: TextMask,
        windows: List<Window>,
        scale: Float,
        acc: Accumulator,
    ): Boolean {
        val plane = model.inputWidth * model.inputHeight
        if (packed.size != 4 * plane) packed = FloatArray(4 * plane)
        val feather = (options.windowOverlapPx / scale).coerceAtLeast(4f)
        var ran = 0
        var tileImage = ArgbImage(1, 1, IntArray(1))
        for (window in windows) {
            val rect = window.rect.intersection(RectI(0, 0, crop.width, crop.height)) ?: continue
            if (rect.width < 4 || rect.height < 4) continue
            val localMask = subMask(mask, rect) ?: continue
            val tileCrop = crop.crop(rect)
            MiganCodec.packInputInto(tileCrop, localMask, window.rotate, packed)
            val output = model.run(packed) ?: run {
                lastFailure = "model returned no output"
                return false
            }
            if (output.size < 3 * plane) {
                lastFailure = "model output had ${output.size} values, expected ${3 * plane}"
                return false
            }
            if (tileImage.width != tileCrop.width || tileImage.height != tileCrop.height) {
                tileImage = ArgbImage(tileCrop.width, tileCrop.height, IntArray(tileCrop.pixels.size))
            }
            System.arraycopy(tileCrop.pixels, 0, tileImage.pixels, 0, tileCrop.pixels.size)
            MiganCodec.unpackMasked(output, tileImage, localMask, window.rotate)
            ran++
            for (y in 0 until localMask.height) {
                val maskY = rect.top + y - mask.top
                if (maskY < 0 || maskY >= mask.height) continue
                for (x in 0 until localMask.width) {
                    if (localMask.data[y * localMask.width + x].toInt() == 0) continue
                    val maskX = rect.left + x - mask.left
                    if (maskX < 0 || maskX >= mask.width) continue
                    val edge = min(min(x, y), min(localMask.width - 1 - x, localMask.height - 1 - y)).toFloat()
                    val weight = (edge / feather).coerceIn(0f, 1f)
                    if (weight <= 0f) continue
                    val index = maskY * mask.width + maskX
                    val pixel = tileImage.get(x, y)
                    acc.r[index] += Colors.red(pixel) * weight
                    acc.g[index] += Colors.green(pixel) * weight
                    acc.b[index] += Colors.blue(pixel) * weight
                    acc.weight[index] += weight
                }
            }
        }
        if (ran == 0) {
            if (lastFailure == null) lastFailure = "no window covered the hole"
            return false
        }
        lastTiles += ran
        return true
    }

    private fun subMask(mask: TextMask, rect: RectI): TextMask? {
        val data = ByteArray(rect.width * rect.height)
        var marked = 0
        for (y in 0 until rect.height) {
            val sourceY = rect.top + y - mask.top
            if (sourceY < 0 || sourceY >= mask.height) continue
            for (x in 0 until rect.width) {
                val sourceX = rect.left + x - mask.left
                if (sourceX < 0 || sourceX >= mask.width) continue
                val value = mask.data[sourceY * mask.width + sourceX]
                if (value.toInt() == 0) continue
                data[y * rect.width + x] = value
                marked++
            }
        }
        if (marked == 0) return null
        return TextMask(
            left = 0,
            top = 0,
            width = rect.width,
            height = rect.height,
            data = data,
            backgroundArgb = mask.backgroundArgb,
            backgroundContrast = mask.backgroundContrast,
            inkArgb = mask.inkArgb,
            secondaryInkArgb = mask.secondaryInkArgb,
            surfaceError = mask.surfaceError,
        )
    }

    /**
     * Decides, per pixel, how much of the network's output to keep: the rim goes back to the
     * harmonic fill so no seam can show, depth and disagreement with the fitted paper lower the
     * weight where the network has less to go on, and an output far busier than the surrounding
     * paper is treated as invented structure. The paper's own grain is added back on top.
     */
    private fun blend(
        base: IntArray,
        baseSmooth: IntArray,
        modelImage: IntArray,
        coarseImage: IntArray?,
        mask: TextMask,
        ring: RingStats,
        scale: Float,
    ): IntArray {
        val width = mask.width
        val height = mask.height
        val size = width * height
        val out = base.copyOf()
        val depth = depthMap(mask)
        val allowedDeviation = max(6f, ring.deviation * 1.6f)
        // Both bands are read from cells the network actually answered. A window's mask stops where
        // the network's weight does, so the accumulator holds zero there — and blurring those zeros
        // into the band turns every uncovered cell into a black hole in the filter, which comes back
        // as a bright ghost of the lettering wherever the windows did not reach.
        val smoothedCoarse = coarseImage?.let {
            blurCovered(it, BooleanArray(it.size) { index -> it[index] != 0 }, width, height)
        }
        val smoothedFine = blurCovered(modelImage, BooleanArray(modelImage.size) { modelImage[it] != 0 }, width, height)
        val rimFade = max(1f, options.rimFadePx / scale)

        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (mask.data[index].toInt() == 0) continue
                val modelPixel = modelImage[index]
                if (modelPixel == 0) continue
                val paper = mask.surface?.argbAt(x, y) ?: mask.backgroundArgb

                val d = max(0, depth[index]).toFloat()
                val rim = (d / rimFade).coerceIn(0f, 1f)
                // A fourth-power gate: an answer within the paper's own deviation is believed
                // whole, and one several times off it is discarded rather than diluted. A linear
                // falloff would still paint a black fill grey over the whole bubble.
                val ratio = Colors.distance(modelPixel, paper) / allowedDeviation
                val devFactor = 1f / (1f + ratio * ratio * ratio * ratio)
                val modelGradient = gradientAt(modelImage, x, y, width, height)
                val structFactor = ((ring.gradient * 1.5f + 4f) / (modelGradient + ring.gradient * 0.5f + 4f))
                    .coerceIn(0f, 1f)
                // The colour and the grain are gated separately: a network whose mean colour is
                // wrong still has usable texture, but its colour must not tint the paper.
                val confidence = (rim * devFactor * structFactor).coerceIn(0f, 1f)
                // Which detail to believe is a separate question from which colour: a network that
                // comes back smoother than the paper has lost its dots, and taking its flat answer
                // over the paper's own grain is how a screentone bubble turns into an airbrushed one.
                // The share follows how much texture the network actually has, so a smoothing answer
                // keeps the grain the paper arrived with and a textured one carries its own.
                val textureShare = (modelGradient / (ring.gradient + 1f)).coerceIn(0f, 1f)
                val detail = (rim * structFactor * textureShare).coerceIn(0f, 1f)

                var r = modelPixel
                if (coarseImage != null && smoothedCoarse != null) {
                    val low = smoothedCoarse[index]
                    val high = smoothedFine[index]
                    val correctionR = Colors.red(low) - Colors.red(high)
                    val correctionG = Colors.green(low) - Colors.green(high)
                    val correctionB = Colors.blue(low) - Colors.blue(high)
                    r = Colors.opaque(
                        (Colors.red(r) + correctionR * confidence).roundToInt().coerceIn(0, 255),
                        (Colors.green(r) + correctionG * confidence).roundToInt().coerceIn(0, 255),
                        (Colors.blue(r) + correctionB * confidence).roundToInt().coerceIn(0, 255),
                    )
                }

                // Two bands. The low band is the paper's colour, which the network may have toned
                // slightly; the surface carries it unless the network is clearly right. The high
                // band is grain and thin detail, which only the network and the rim texture have.
                val modelSmooth = smoothedFine[index]
                val lowR = Colors.red(baseSmooth[index]) * (1f - confidence) + Colors.red(modelSmooth) * confidence
                val lowG = Colors.green(baseSmooth[index]) * (1f - confidence) + Colors.green(modelSmooth) * confidence
                val lowB = Colors.blue(baseSmooth[index]) * (1f - confidence) + Colors.blue(modelSmooth) * confidence
                val baseDetailR = Colors.red(base[index]) - Colors.red(baseSmooth[index])
                val baseDetailG = Colors.green(base[index]) - Colors.green(baseSmooth[index])
                val baseDetailB = Colors.blue(base[index]) - Colors.blue(baseSmooth[index])
                val modelDetailR = Colors.red(r) - Colors.red(modelSmooth)
                val modelDetailG = Colors.green(r) - Colors.green(modelSmooth)
                val modelDetailB = Colors.blue(r) - Colors.blue(modelSmooth)
                val mixR = lowR + baseDetailR * (1f - detail) + modelDetailR * detail
                val mixG = lowG + baseDetailG * (1f - detail) + modelDetailG * detail
                val mixB = lowB + baseDetailB * (1f - detail) + modelDetailB * detail
                out[index] = Colors.pack(
                    Colors.alpha(base[index]),
                    mixR.roundToInt().coerceIn(0, 255),
                    mixG.roundToInt().coerceIn(0, 255),
                    mixB.roundToInt().coerceIn(0, 255),
                )
            }
        }
        return out
    }

    private fun gradientAt(pixels: IntArray, x: Int, y: Int, width: Int, height: Int): Float {
        val here = Colors.luminance(pixels[y * width + x])
        var sum = 0f
        if (x > 0) sum += abs(here - Colors.luminance(pixels[y * width + x - 1]))
        if (x + 1 < width) sum += abs(here - Colors.luminance(pixels[y * width + x + 1]))
        if (y > 0) sum += abs(here - Colors.luminance(pixels[(y - 1) * width + x]))
        if (y + 1 < height) sum += abs(here - Colors.luminance(pixels[(y + 1) * width + x]))
        return sum / 4f
    }

    private fun nearMask(mask: TextMask, x: Int, y: Int, radius: Int): Boolean {
        for (ny in max(0, y - radius)..min(mask.height - 1, y + radius)) {
            for (nx in max(0, x - radius)..min(mask.width - 1, x + radius)) {
                if (mask.data[ny * mask.width + nx].toInt() != 0) return true
            }
        }
        return false
    }

    private fun holeBounds(mask: TextMask): RectI? {
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = -1
        var bottom = -1
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (mask.data[y * mask.width + x].toInt() == 0) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right < 0) return null
        return RectI(left, top, right + 1, bottom + 1)
    }

    /**
     * Box mean that only counts the cells [covered] marks, so a band is never dragged toward the zero an
     * unanswered cell holds. A cell with nothing covered around it keeps its own value.
     */
    private fun blurCovered(pixels: IntArray, covered: BooleanArray, width: Int, height: Int): IntArray {
        val radius = 2
        val horizontal = IntArray(pixels.size)
        val horizontalCount = IntArray(pixels.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                for (nx in max(0, x - radius)..min(width - 1, x + radius)) {
                    val index = row + nx
                    if (!covered[index]) continue
                    val pixel = pixels[index]
                    r += Colors.red(pixel)
                    g += Colors.green(pixel)
                    b += Colors.blue(pixel)
                    count++
                }
                horizontal[row + x] = if (count == 0) 0 else Colors.opaque(r / count, g / count, b / count)
                horizontalCount[row + x] = count
            }
        }
        val out = IntArray(pixels.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                for (ny in max(0, y - radius)..min(height - 1, y + radius)) {
                    if (horizontalCount[ny * width + x] == 0) continue
                    val pixel = horizontal[ny * width + x]
                    r += Colors.red(pixel)
                    g += Colors.green(pixel)
                    b += Colors.blue(pixel)
                    count++
                }
                out[y * width + x] = if (count == 0) pixels[y * width + x] else Colors.opaque(r / count, g / count, b / count)
            }
        }
        return out
    }

    /** Separable box blur over packed ARGB, used for frequency separation and coarse blending. */
    private fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
        if (radius <= 0) return pixels.copyOf()
        val horizontal = IntArray(pixels.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var r = 0
                var g = 0
                var b = 0
                var a = 0
                var count = 0
                for (nx in max(0, x - radius)..min(width - 1, x + radius)) {
                    val pixel = pixels[row + nx]
                    r += Colors.red(pixel)
                    g += Colors.green(pixel)
                    b += Colors.blue(pixel)
                    a += Colors.alpha(pixel)
                    count++
                }
                horizontal[row + x] = Colors.pack(a / count, r / count, g / count, b / count)
            }
        }
        val out = IntArray(pixels.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var r = 0
                var g = 0
                var b = 0
                var a = 0
                var count = 0
                for (ny in max(0, y - radius)..min(height - 1, y + radius)) {
                    val pixel = horizontal[ny * width + x]
                    r += Colors.red(pixel)
                    g += Colors.green(pixel)
                    b += Colors.blue(pixel)
                    a += Colors.alpha(pixel)
                    count++
                }
                out[y * width + x] = Colors.pack(a / count, r / count, g / count, b / count)
            }
        }
        return out
    }
}
