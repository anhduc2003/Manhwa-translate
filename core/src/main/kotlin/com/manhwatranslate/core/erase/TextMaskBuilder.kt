package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextRegion

/**
 * Turns a detected text region into a pixel-accurate erase mask.
 *
 * Three colours are estimated before anything is erased: the paper colour (the dominant colour
 * of the area around the letters), the letter colour (the pixels furthest from that paper), and
 * a quadratic surface through the paper pixels so gradients and shading are modelled. A pixel is
 * lettering when it is far from the surface *and* closer to the letter colour than to the paper,
 * which keeps artwork of a different colour inside the box from being erased.
 */
private const val QUIET_PAPER_TEXTURE = 6f

/**
 * Coverage below which a reading is treated as the wrong way round: lettering fills a good share
 * of its own line boxes, so a reading that keeps almost nothing from them did not find it.
 */
private const val LOW_COVERAGE_RETRY = 0.08f

/** Least reach of a stroke into the paper, so a thin line still has room for its own ink. */
private const val MIN_STROKE_REACH = 4f

/** Heaviest stroke weight the reach follows; a bolder line is treated as this heavy. */
private const val MAX_STROKE_REACH = 14f

/**
 * How many times deeper than the tightest mass a mass has to sit before it is thrown away as
 * artwork rather than kept as lettering.
 */
private const val OUTLIER_FACTOR = 2.5f



class TextMaskBuilder(
    val options: Options = Options(),
) {
    data class Options(
        val padding: Int = 2,
        val contextPadding: Int = 16,
        val linePadding: Int = 3,
        val globalTolerance: Float = 36f,
        val localTolerance: Float = 26f,
        val closingRadius: Int = 2,
        val dilation: Int = 4,
        val minCoverage: Float = 0.003f,
        val fitSurface: Boolean = true,
        /**
         * How far past the detected box a stroke may reach and still be erased, as a share of the
         * box height. Lettering is often drawn wider than the box OCR reported, and a stray Y or P
         * left standing next to the translation is more obvious than the whole original sentence.
         */
        val eraseMarginFactor: Float = 0.18f,
        val eraseMarginMaxPx: Int = 36,
        /**
         * How far off the paper-to-ink colour line a pixel may sit and still count as lettering.
         * A looser limit erases more of a faint or mismatched stroke; a tighter one keeps more
         * artwork that happens to sit inside the box.
         */
        val inkResidualLimit: Float = InkAxis.DEFAULT_RESIDUAL_LIMIT,
    )

    fun build(
        image: ArgbImage,
        region: TextRegion,
        options: Options = this.options,
    ): TextMask? {
        val core = region.box.expanded(options.padding).clamped(image.width, image.height) ?: return null
        val margin = (region.box.height * options.eraseMarginFactor).toInt()
            .coerceIn(0, options.eraseMarginMaxPx)
        val bounds = core.expanded(margin).clamped(image.width, image.height) ?: core
        val context = region.box.expanded(options.contextPadding).clamped(image.width, image.height) ?: bounds
        val crop = image.crop(bounds)
        val width = crop.width
        val height = crop.height
        val pixels = crop.pixels
        val roi = buildRoi(region, bounds, width, height)
        val localMeans = localMeanLuminance(pixels, width, height)
        val ring = dominantRingColor(image, context)
        val inkGuess = estimateInkColor(pixels, roi, ring, options.globalTolerance)
        var built = assemble(region, pixels, roi, width, height, bounds, margin, localMeans, ring, inkGuess, options)
        if (region.letterCount > 0 && (built?.coverage ?: 0f) < LOW_COVERAGE_RETRY) {
            // The ring read the bright side of the scene as paper, but almost nothing along that
            // line survives as lettering: the lettering is the bright side and the background is
            // whatever the ring is not. Read the colours the other way round and keep the reading
            // that actually finds the words.
            val dominant = dominantRoiColor(pixels, roi)
            if (Colors.distance(dominant, ring) > 12f) {
                val flipped = assemble(
                    region, pixels, roi, width, height, bounds, margin, localMeans, dominant, ring, options,
                )
                if (flipped != null && (built == null || flipped.coverage > built.coverage * 2f)) built = flipped
            }
        }
        return built?.mask
    }

    private class Built(val mask: TextMask, val coverage: Float)

    /** One reading of the crop: marks the lettering, seals it and drops the art it took in. */
    private fun assemble(
        region: TextRegion,
        pixels: IntArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        bounds: RectI,
        margin: Int,
        localMeans: FloatArray,
        paper: Int,
        ink: Int,
        options: Options,
    ): Built? {
        val reading = markPixels(pixels, roi, width, height, paper, ink, localMeans, options)
        var mask = reading.mask
        var marked = reading.count
        val coverage = marked.toFloat() / mask.size.toFloat()
        if (coverage < options.minCoverage) {
            if (!roiHasArea(roi) || region.letterCount <= 0) return null
            if (marked == 0) {
                // The mask found nothing at all. Painting the whole box would leave a rectangle of
                // estimated paper over a bubble that is not that colour, which is more visible than
                // the lettering it removed, so only pixels that still look like ink are taken.
                var rescued = 0
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        val index = y * width + x
                        if (roi[index].toInt() == 0) continue
                        val pixel = pixels[index]
                        val background = reading.backgroundAt(x, y)
                        if (Colors.distance(pixel, background) <= options.globalTolerance * 0.5f) continue
                        if (!InkAxis.isInkLike(pixel, background, ink, options.inkResidualLimit)) continue
                        mask[index] = 1
                        rescued++
                    }
                }
                if (rescued == 0) return null
                marked = rescued
            }
        }

        if (margin > 0 && marked > 0) {
            growIntoMargin(
                mask, pixels, width, height, bounds, ink, paper,
                options.globalTolerance, options.inkResidualLimit,
            )
        }

        val metrics = InkAnalyzer.analyze(mask, width, height)
        // Lettering drawn as a light fill inside a dark outline is only the outline as far as the
        // colour test goes; sealing the enclosed fill keeps the word from staying in white.
        val holeLimit = (lineHeightOf(region) * 0.6f).toInt().coerceAtLeast(20)
        Morphology.fillHoles(mask, width, height, holeLimit * holeLimit)
        Morphology.close(mask, width, height, options.closingRadius)
        Morphology.dilate(mask, width, height, options.dilation)
        val beforeDrop = Morphology.countSet(mask)
        val fallen = mask.copyOf()
        var onArtwork = dropMassesNestedInArtwork(
            mask, pixels, width, height, reading.backgroundAt,
            options.globalTolerance, options.dilation, metrics.strokeWidthPx,
        )
        var left = Morphology.countSet(mask)
        // If almost nothing survived the artwork filter, the lettering shares its mass with the
        // art it is drawn on and cannot be separated by shape. Keeping the mask and filling it
        // from the artwork around it reads better than leaving the original words standing.
        if (beforeDrop > 0 && left < beforeDrop * 0.2f) {
            mask = fallen
            onArtwork = true
            left = beforeDrop
        }

        val result = TextMask(
            left = bounds.left,
            top = bounds.top,
            width = width,
            height = height,
            data = mask,
            backgroundArgb = reading.surface?.argbAt(width / 2, height / 2) ?: paper,
            backgroundContrast = paperTexture(pixels, reading.samples, width, height),
            inkArgb = ink,
            surface = reading.surface,
            metrics = metrics,
            onArtwork = onArtwork,
        )
        val roiPixels = roi.count { it.toInt() != 0 }.coerceAtLeast(1)
        return Built(result, left.toFloat() / roiPixels.toFloat())
    }

    private class Reading(
        val paper: Int,
        val ink: Int,
        val samples: ByteArray,
        val surface: BackgroundSurface?,
        val backgroundAt: (Int, Int) -> Int,
        val mask: ByteArray,
        val count: Int,
    )

    /** Marks the pixels of the line boxes that lie along the [paper] to [ink] colour line. */
    private fun markPixels(
        pixels: IntArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        paper: Int,
        ink: Int,
        localMeans: FloatArray,
        options: Options,
    ): Reading {
        val samples = buildSampleMask(pixels, paper, ink)
        val surface = if (options.fitSurface) BackgroundSurface.fit(pixels, width, height, samples) else null
        val backgroundAt = { x: Int, y: Int ->
            if (surface != null) {
                Colors.pack(
                    0xFF,
                    surface.redAt(x, y).toInt().coerceIn(0, 255),
                    surface.greenAt(x, y).toInt().coerceIn(0, 255),
                    surface.blueAt(x, y).toInt().coerceIn(0, 255),
                )
            } else {
                paper
            }
        }
        val quietPaper = paperTexture(pixels, samples, width, height) < QUIET_PAPER_TEXTURE
        val mask = ByteArray(width * height)
        var marked = 0
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val index = rowOffset + x
                if (roi[index].toInt() == 0) continue
                val pixel = pixels[index]
                val background = backgroundAt(x, y)
                val backgroundDistance = Colors.distance(pixel, background)
                // Lettering lies along the paper-to-ink colour line; a coloured decoration inside
                // the box lies off it, so it is left standing however far from the paper it is.
                val lettering = backgroundDistance > 14f &&
                    InkAxis.isInkLike(pixel, background, ink, options.inkResidualLimit)
                if (quietPaper && backgroundDistance > options.globalTolerance * 1.5f) {
                    if (lettering) {
                        mask[index] = 1
                        marked++
                    }
                    continue
                }
                if (backgroundDistance <= options.globalTolerance) {
                    val localContrast = kotlin.math.abs(Colors.luminance(pixel) - localMeans[index])
                    if (localContrast > options.localTolerance * 1.6f && lettering) {
                        mask[index] = 1
                        marked++
                    }
                    continue
                }
                if (lettering) {
                    mask[index] = 1
                    marked++
                }
            }
        }
        return Reading(paper, ink, samples, surface, backgroundAt, mask, marked)
    }

    /**
     * Reclaims lettering drawn outside the detected box: starting from the pixels the mask already
     * found, walk outwards through the margin while the pixels still look like the letter colour.
     * Artwork in that margin is a different colour from the lettering, so it is left alone.
     */
    private fun growIntoMargin(
        mask: ByteArray,
        pixels: IntArray,
        width: Int,
        height: Int,
        bounds: RectI,
        ink: Int,
        paper: Int,
        tolerance: Float,
        residualLimit: Float,
    ) {
        val queued = BooleanArray(width * height)
        val queue = IntArray(width * height)
        var head = 0
        var tail = 0
        for (index in mask.indices) {
            if (mask[index].toInt() != 0) {
                queue[tail++] = index
            }
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            for (dy in -1..1) {
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue
                    val neighbour = ny * width + nx
                    if (queued[neighbour] || mask[neighbour].toInt() != 0) continue
                    val pixel = pixels[neighbour]
                    // Only the letter colour continues into the margin: artwork there is a
                    // different colour, and antialiased edges of the same letter sit close to it.
                    if (Colors.distance(pixel, ink) > tolerance * 1.5f &&
                        !InkAxis.isInkLike(pixel, paper, ink, residualLimit)
                    ) {
                        continue
                    }
                    mask[neighbour] = 1
                    queued[neighbour] = true
                    if (tail < queue.size) queue[tail++] = neighbour
                }
            }
        }
    }

    /**
     * Drops the masses that are not lettering because there is no bubble paper around them.
     *
     * A text box that reaches past the bubble also covers the panel behind it, and a caption over
     * artwork covers the artwork. Those pixels are as far from the paper as the letters are, so
     * colour alone keeps them, and painting one fitted paper colour over them turns a block of
     * the panel white. Lettering sits in paper, with paper within half a stroke on every side;
     * the panel beside a bubble sits in panel. A region whose lettering lies straight on artwork
     * has no paper near any of its strokes and is left alone rather than emptied.
     */
    private fun dropMassesNestedInArtwork(
        mask: ByteArray,
        pixels: IntArray,
        width: Int,
        height: Int,
        backgroundAt: (Int, Int) -> Int,
        tolerance: Float,
        dilation: Int,
        strokeWidthPx: Float,
    ): Boolean {
        // A mask that swallowed a mass measures a huge stroke width, so the reach is capped: the
        // limit follows the lettering weight, not the artwork the mask happened to take in.
        val weight = minOf(strokeWidthPx, MAX_STROKE_REACH) * 0.6f
        val nestingLimit = dilation + maxOf(MIN_STROKE_REACH, weight)
        val paper = BooleanArray(mask.size)
        var paperCount = 0
        for (index in mask.indices) {
            if (mask[index].toInt() != 0) continue
            val x = index % width
            val y = index / width
            if (Colors.distance(pixels[index], backgroundAt(x, y)) > tolerance * 1.5f) continue
            paper[index] = true
            paperCount++
        }
        if (paperCount == 0) return true

        val distance = FloatArray(mask.size) { Float.MAX_VALUE }
        val queue = IntArray(mask.size)
        var head = 0
        var tail = 0
        for (index in mask.indices) {
            if (!paper[index]) continue
            distance[index] = 0f
            queue[tail++] = index
        }
        while (head < tail) {
            val index = queue[head++]
            val next = distance[index] + 1f
            val x = index % width
            val y = index / width
            if (x > 0 && next < distance[index - 1]) {
                distance[index - 1] = next
                queue[tail++] = index - 1
            }
            if (x < width - 1 && next < distance[index + 1]) {
                distance[index + 1] = next
                queue[tail++] = index + 1
            }
            if (y > 0 && next < distance[index - width]) {
                distance[index - width] = next
                queue[tail++] = index - width
            }
            if (y < height - 1 && next < distance[index + width]) {
                distance[index + width] = next
                queue[tail++] = index + width
            }
        }

        val visited = BooleanArray(mask.size)
        val masses = ArrayList<IntArray>()
        val nesting = ArrayList<Float>()
        val sorted = ArrayList<Float>()
        for (start in mask.indices) {
            if (mask[start].toInt() == 0 || visited[start]) continue
            var massHead = 0
            var massTail = 0
            queue[massTail++] = start
            visited[start] = true
            val members = ArrayList<Int>()
            while (massHead < massTail) {
                val index = queue[massHead++]
                members += index
                val x = index % width
                val y = index / width
                if (x > 0 && mask[index - 1].toInt() != 0 && !visited[index - 1]) {
                    visited[index - 1] = true
                    queue[massTail++] = index - 1
                }
                if (x < width - 1 && mask[index + 1].toInt() != 0 && !visited[index + 1]) {
                    visited[index + 1] = true
                    queue[massTail++] = index + 1
                }
                if (y > 0 && mask[index - width].toInt() != 0 && !visited[index - width]) {
                    visited[index - width] = true
                    queue[massTail++] = index - width
                }
                if (y < height - 1 && mask[index + width].toInt() != 0 && !visited[index + width]) {
                    visited[index + width] = true
                    queue[massTail++] = index + width
                }
            }
            val values = FloatArray(members.size) { distance[members[it]] }
            values.sort()
            val median = values[values.size / 2]
            masses += members.toIntArray()
            nesting += median
            sorted += median
        }
        if (masses.isEmpty()) return false
        sorted.sort()
        if (sorted[sorted.size / 2] > nestingLimit * 2f) return true
        // Only a mass that is both deeper than the lettering and several times deeper than the
        // tightest mass on the page is artwork; a bold line sitting a little deeper than a thin
        // one is still lettering.
        val reference = sorted[(sorted.size * 0.25f).toInt().coerceIn(0, sorted.size - 1)]
        var dropped = 0
        for (index in masses.indices) {
            if (nesting[index] <= nestingLimit) continue
            if (nesting[index] <= reference * OUTLIER_FACTOR) continue
            for (pixel in masses[index]) mask[pixel] = 0
            dropped++
        }
        return dropped > 0
    }

    private fun lineHeightOf(region: TextRegion): Float {
        val heights = region.lines.map { it.box.height }.filter { it > 0 }.sorted()
        return if (heights.isEmpty()) region.box.height.toFloat() else heights[heights.size / 2].toFloat()
    }

    private fun roiHasArea(roi: ByteArray): Boolean {
        for (value in roi) if (value.toInt() != 0) return true
        return false
    }

    private fun buildRoi(region: TextRegion, bounds: RectI, width: Int, height: Int): ByteArray {
        val roi = ByteArray(width * height)
        val lineRects = region.lineBoxes
        if (lineRects.isEmpty()) {
            java.util.Arrays.fill(roi, 1)
            return roi
        }
        for (line in lineRects) {
            val rect = line
                .expanded(options.linePadding)
                .intersection(bounds)
                ?.translated(-bounds.left, -bounds.top)
                ?: continue
            for (y in rect.top until rect.bottom) {
                val offset = y * width
                for (x in rect.left until rect.right) roi[offset + x] = 1
            }
        }
        if (!roiHasArea(roi)) java.util.Arrays.fill(roi, 1)
        return roi
    }

    /**
     * Pixels the background surface may be fitted through: the ones closer to the paper colour
     * than to the letter colour, so lettering and artwork of another colour are left out.
     */
    private fun buildSampleMask(pixels: IntArray, paper: Int, ink: Int): ByteArray {
        val samples = ByteArray(pixels.size)
        if (Colors.distance(paper, ink) < 30f) {
            java.util.Arrays.fill(samples, 1)
            return samples
        }
        var kept = 0
        for (index in pixels.indices) {
            val pixel = pixels[index]
            if (Colors.distance(pixel, paper) <= Colors.distance(pixel, ink)) kept++ else samples[index] = 1
        }
        if (kept < pixels.size / 20) {
            for (index in pixels.indices) {
                samples[index] = if (Colors.distance(pixels[index], paper) <= 60f) 0 else 1
            }
        }
        return samples
    }

    /**
     * Colour of the paper around the letters, taken from the rim of the context box. The rim is
     * almost always bubble, even when the box itself is half lettering, which a plain mode over
     * the whole area can get wrong.
     */
    private fun dominantRingColor(image: ArgbImage, rect: RectI): Int {
        val band = maxOf(2, minOf(rect.width, rect.height) / 5)
        val counts = HashMap<Int, Int>()
        var total = 0
        for (y in rect.top until rect.bottom) {
            for (x in rect.left until rect.right) {
                val onRing = x < rect.left + band || x >= rect.right - band ||
                    y < rect.top + band || y >= rect.bottom - band
                if (!onRing) continue
                val key = quantize(image.get(x, y))
                counts[key] = (counts[key] ?: 0) + 1
                total++
            }
        }
        if (total == 0) return Colors.opaque(255, 255, 255)
        var bestKey = 0
        var bestCount = -1
        for ((key, count) in counts) {
            if (count > bestCount) {
                bestCount = count
                bestKey = key
            }
        }
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0
        for (y in rect.top until rect.bottom) {
            for (x in rect.left until rect.right) {
                val onRing = x < rect.left + band || x >= rect.right - band ||
                    y < rect.top + band || y >= rect.bottom - band
                if (!onRing) continue
                val pixel = image.get(x, y)
                if (quantize(pixel) != bestKey) continue
                r += Colors.red(pixel)
                g += Colors.green(pixel)
                b += Colors.blue(pixel)
                n++
            }
        }
        if (n == 0) return Colors.opaque(255, 255, 255)
        return Colors.opaque((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    /** Most common colour across the line boxes, i.e. the background the lettering is drawn on. */
    private fun dominantRoiColor(pixels: IntArray, roi: ByteArray): Int {
        val counts = HashMap<Int, Int>()
        for (index in pixels.indices) {
            if (roi[index].toInt() == 0) continue
            val key = quantize(pixels[index])
            counts[key] = (counts[key] ?: 0) + 1
        }
        var bestKey = 0
        var bestCount = -1
        for ((key, count) in counts) {
            if (count > bestCount) {
                bestCount = count
                bestKey = key
            }
        }
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0
        for (index in pixels.indices) {
            if (roi[index].toInt() == 0) continue
            val pixel = pixels[index]
            if (quantize(pixel) != bestKey) continue
            r += Colors.red(pixel)
            g += Colors.green(pixel)
            b += Colors.blue(pixel)
            n++
        }
        if (n == 0) return Colors.opaque(255, 255, 255)
        return Colors.opaque((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    private fun quantize(argb: Int): Int {
        val r = Colors.red(argb) shr 4
        val g = Colors.green(argb) shr 4
        val b = Colors.blue(argb) shr 4
        return (r shl 8) or (g shl 4) or b
    }

    /**
     * Colour of the lettering.
     *
     * The most common colour far from the paper is not always the letters: on a shaded panel the
     * wider share of the line boxes is another shade of the panel itself, and on a bubble the
     * lettering is a minority of its own box. Counting colours by how common they are *and* how
     * far from the paper they sit picks the colour that stands out, which is the lettering, while
     * a close shade of the background — even one that covers more pixels — loses.
     */
    private fun estimateInkColor(
        pixels: IntArray,
        roi: ByteArray,
        paper: Int,
        tolerance: Float,
    ): Int {
        val counts = HashMap<Int, Int>()
        val reds = HashMap<Int, Long>()
        val greens = HashMap<Int, Long>()
        val blues = HashMap<Int, Long>()
        for (index in pixels.indices) {
            if (roi[index].toInt() == 0) continue
            val pixel = pixels[index]
            if (Colors.distance(pixel, paper) < tolerance * 1.2f) continue
            val key = quantize(pixel)
            counts[key] = (counts[key] ?: 0) + 1
            reds[key] = (reds[key] ?: 0L) + Colors.red(pixel)
            greens[key] = (greens[key] ?: 0L) + Colors.green(pixel)
            blues[key] = (blues[key] ?: 0L) + Colors.blue(pixel)
        }
        if (counts.isEmpty()) {
            return if (Colors.isDark(paper)) Colors.opaque(255, 255, 255) else Colors.opaque(0, 0, 0)
        }
        var bestKey = 0
        var bestScore = -1.0
        for ((key, count) in counts) {
            val r = (reds[key] ?: 0L) / count
            val g = (greens[key] ?: 0L) / count
            val b = (blues[key] ?: 0L) / count
            val distance = Colors.distanceTo(r.toInt(), g.toInt(), b.toInt(), paper)
            val score = count.toDouble() * distance.toDouble() * distance.toDouble()
            if (score > bestScore) {
                bestScore = score
                bestKey = key
            }
        }
        val n = counts[bestKey] ?: return Colors.opaque(0, 0, 0)
        return Colors.opaque(
            ((reds[bestKey] ?: 0L) / n).toInt(),
            ((greens[bestKey] ?: 0L) / n).toInt(),
            ((blues[bestKey] ?: 0L) / n).toInt(),
        )
    }

    /**
     * How busy the paper is from one pixel to the next. A flat bubble scores near zero and is
     * refilled from the surface; grainy, shaded or painted ones score high and are diffused from
     * their neighbours so the fill keeps the texture instead of laying a smooth patch on it.
     */
    private fun paperTexture(
        pixels: IntArray,
        samples: ByteArray,
        width: Int,
        height: Int,
    ): Float {
        var sum = 0.0
        var count = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (samples[index].toInt() != 0) continue
                val here = Colors.luminance(pixels[index])
                if (x + 1 < width && samples[index + 1].toInt() == 0) {
                    sum += kotlin.math.abs(here - Colors.luminance(pixels[index + 1])).toDouble()
                    count++
                }
                if (y + 1 < height && samples[index + width].toInt() == 0) {
                    sum += kotlin.math.abs(here - Colors.luminance(pixels[index + width])).toDouble()
                    count++
                }
            }
        }
        if (count == 0) return 0f
        return (sum / count).toFloat()
    }

    /** Separable 5x5 box mean of luminance, clamped at the borders. */
    private fun localMeanLuminance(pixels: IntArray, width: Int, height: Int): FloatArray {
        val luminance = FloatArray(pixels.size)
        for (index in pixels.indices) luminance[index] = Colors.luminance(pixels[index])
        val horizontal = FloatArray(pixels.size)
        val radius = 2
        for (y in 0 until height) {
            val rowOffset = y * width
            var sum = 0f
            for (x in 0..minOf(radius, width - 1)) sum += luminance[rowOffset + x]
            var count = minOf(radius, width - 1) + 1
            for (x in 0 until width) {
                horizontal[rowOffset + x] = sum / count
                val addIndex = x + radius + 1
                if (addIndex < width) {
                    sum += luminance[rowOffset + addIndex]
                    count++
                }
                val removeIndex = x - radius
                if (removeIndex >= 0) {
                    sum -= luminance[rowOffset + removeIndex]
                    count--
                }
            }
        }
        val result = FloatArray(pixels.size)
        for (x in 0 until width) {
            var sum = 0f
            for (y in 0..minOf(radius, height - 1)) sum += horizontal[y * width + x]
            var count = minOf(radius, height - 1) + 1
            for (y in 0 until height) {
                result[y * width + x] = sum / count
                val addIndex = y + radius + 1
                if (addIndex < height) {
                    sum += horizontal[addIndex * width + x]
                    count++
                }
                val removeIndex = y - radius
                if (removeIndex >= 0) {
                    sum -= horizontal[removeIndex * width + x]
                    count--
                }
            }
        }
        return result
    }
}
