package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextRegion

/**
 * Turns a detected text region into a pixel-accurate erase mask.
 *
 * Three colours are estimated before anything is erased: the paper colour (from the bubble collar
 * around the lines), the primary and optional secondary/outline ink colours inside the line boxes,
 * and a robust quadratic surface through clean background samples so gradients and shading are
 * modelled without contamination from anti-aliased halos or bubble borders.
 */
private const val QUIET_PAPER_TEXTURE = 6f
private const val MAX_QUIET_SURFACE_ERROR = 12f

/** Collar residual under which a fitted surface cannot improve on the flat paper colour. */
private const val MAX_FLAT_PAPER_RESIDUAL = 0.5f

/**
 * Colour distance the page flood may step through. Large enough to walk a grainy or tinted page,
 * small enough that the container's edge stops it.
 */
private const val PAGE_REACH_TOLERANCE = 24f

/**
 * How solid a flooded component has to be to be page rather than a glyph the crop clipped: page paper
 * fills its bounding box, while a glyph body fills about half of one. Measured on the demo page: the
 * page beside the caption fills 1.00 of its box; the densest letter fills 0.86.
 */
private const val PAGE_PLATE_FILL = 0.9f

/**
 * Share of the crop a page plate has to run across. Page paper runs out of the crop, so it spans the
 * side it enters by; a glyph the crop clipped reaches the margin as a stroke of one line's height.
 */
private const val PAGE_PLATE_SPAN = 0.8f

/** Colour distance within which a pixel is the region's own paper rather than something on it. */
private const val PAPER_TOLERANCE = 24f

/**
 * Furthest the mask may grow past what it already covers, in pixels. A region whose line height was
 * read as the whole block would otherwise walk a third of that height out of every stroke and paint
 * the page; a letter's own body is never this far from its ink.
 */
private const val ABSORB_MAX_REACH = 48

/** Share of a page plate that may sit inside the text box and still count as page. */
private const val PAGE_PLATE_INSIDE_SHARE = 0.1f

/**
 * Pixels of the interior the mask keeps clear of its outline. The interior's edge is measured at the
 * first paper pixel, which is already the anti-aliased inside of the outline; the fill must not paint
 * over that ramp or the border reads one pixel thinner than the artist drew it.
 */
private const val CONTAINER_EDGE_INSET = 1

/**
 * Clusters the primary-ink search may look through before it gives up and takes the largest one.
 * A box holds the letters plus whatever pattern they are set over, so the ink is normally first or
 * second; the cap only bounds the work on a noisy or photographic crop.
 */
private const val MAX_INK_CANDIDATES = 8

/**
 * Share of the strip just outside a line box that a colour has to cover, on every line, before it
 * is the pattern the lettering is set on rather than the lettering itself. A tone or hatch covers
 * that strip at the same rate as the box; a letter's own colour leaves it empty.
 */
private const val PATTERN_COLLAR_DENSITY = 0.12f

/**
 * Share of its own bounds a colour has to fill out there to be a ground rather than a pattern. A
 * page or a panel fills them; a hatch lattice spans them and fills a third, a tone covers a fifth.
 */
private const val PATTERN_FILL_LIMIT = 0.55f

/** Colour distance within which a pixel is the colour being counted. */
private const val COLOR_MATCH_DISTANCE = 36f

/** How close a pixel has to be to the rim colour to count as part of it. */
private const val INK_CORE_MATCH = 26f

/** Fewest rim pixels that can carry a core, so a stray blend cannot move the ink. */
private const val INK_CORE_MIN_PIXELS = 8

/** Rim-to-paper distance below which the cluster is not a stroke at all. */
private const val INK_CORE_MIN_RIM = 40f

/** How far past the rim a pixel has to sit on the paper-ink line to be the core of the same ink. */
private const val INK_CORE_DEEPER = 1.05f

/** Off-axis distance a core pixel may sit and still be the same ink. */
private const val INK_CORE_AXIS = 18f

/** Share of the box a colour has to own before it can be the ground the line is set on. */
private const val GROUND_SHARE = 0.10f

/**
 * Share of the mask that may sit on a container outline measured from the enclosed paper before
 * the outline is treated as the lettering itself. A wall the text crosses can be a large part of
 * a small mask, so this is far looser than the segmenter's own ring test.
 */
private const val CONTAINER_RING_MAX_SHARE = 0.8f

/** How far the mask may grow into a white outline brighter than the bubble paper. */
private const val BRIGHT_OUTLINE_STEPS = 8

class TextMaskBuilder(
    val options: Options = Options(),
) {
    data class Options(
        val padding: Int = 2,
        val contextPadding: Int = 16,
        val linePadding: Int = 1,
        val globalTolerance: Float = 36f,
        val inkAffinity: Float = 0.8f,
        val strongDistanceFactor: Float = 2.5f,
        val localTolerance: Float = 26f,
        val closingRadius: Int = 2,
        val dilation: Int = 3,
        /**
         * Share of the text box the lettering has to account for before a mask is handed back.
         * A box with no letters in it returns null, so nothing is painted and nothing is drawn over
         * it; the default only rejects a box where nothing could be read at all.
         */
        val minCoverage: Float = 0.0005f,
        val fitSurface: Boolean = true,
        /**
         * How far past the detected box a stroke may reach and still be erased, as a share of the
         * box height. Lettering is often drawn wider than the box OCR reported, and a stray Y or P
         * left standing next to the translation is more obvious than the whole original sentence.
         */
        val eraseMarginFactor: Float = 0.35f,
        val eraseMarginLines: Float = 0.6f,
        val eraseMarginMaxPx: Int = 48,
        /**
         * How far off the paper-to-ink colour segment a pixel may sit and still count as lettering
         * or anti-aliased edge.
         */
        val inkResidualLimit: Float = 64f,
    )

    private data class InkEstimate(val primary: Int, val secondary: Int)

    private val segmenter = GlyphSegmenter()

    /**
     * How far a glyph may reach outside its detected line. Generous, because a box that was
     * reported short is exactly the case this stage has to survive; what keeps the mask off the
     * artwork out here is the segmenter's judgement, not this corridor.
     */
    private val glyphReachPx: Int = 12

    /**
     * Where a glyph may legitimately reach: around each detected line, generously enough for a
     * descender or an ascender that ran past the line box, but not so far that it can run along a
     * bubble border or into the drawing beside the text.
     */
    private fun buildCorridor(
        region: TextRegion,
        bounds: RectI,
        width: Int,
        height: Int,
        lineHeight: Int,
        coverage: RectI?,
    ): BooleanArray {
        val corridor = BooleanArray(width * height)
        val reach = maxOf(glyphReachPx, lineHeight * 2)
        val lines = region.eraseBoxes.ifEmpty { listOf(region.box) }
        for (line in lines) {
            val rect = line.expanded(reach).intersection(bounds)?.translated(-bounds.left, -bounds.top) ?: continue
            for (y in rect.top until rect.bottom) {
                val offset = y * width
                for (x in rect.left until rect.right) corridor[offset + x] = true
            }
        }
        // OCR can leave a line's tail outside every line box, especially where two balloons overlap.
        // The plate is known paper, so its interior is a safe place to look for those leftovers.
        val plate = coverage?.intersection(bounds)?.translated(-bounds.left, -bounds.top)
        if (plate != null) {
            for (y in plate.top until plate.bottom) {
                val offset = y * width
                for (x in plate.left until plate.right) corridor[offset + x] = true
            }
        }
        return corridor
    }

    fun build(
        image: ArgbImage,
        region: TextRegion,
        options: Options = this.options,
        coverage: RectI? = null,
    ): TextMask? {
        val coverageBox = coverage?.clamped(image.width, image.height)
        val core = (coverageBox?.let { region.box.union(it) } ?: region.box)
            .expanded(options.padding)
            .clamped(image.width, image.height) ?: return null
        // A box smaller than the cap may only reach as far as it is itself big: a mis-read 9x16
        // box would otherwise take a 105x112 crop and paint most of it, which is a patch on the art
        // rather than the removal of a letter. A box with no width or height — an inverted rect
        // left by a tool or a split — caps the margin at zero instead of asking Kotlin for an
        // empty range and taking the whole page down with it.
        val marginCap = minOf(
            options.eraseMarginMaxPx,
            maxOf(0, region.box.width, region.box.height),
        )
        val margin = maxOf(
            (region.box.height * options.eraseMarginFactor).toInt(),
            (medianLineHeight(region) * options.eraseMarginLines).toInt(),
        ).coerceIn(0, marginCap)
        val bounds = core.expanded(margin).clamped(image.width, image.height) ?: core
        val context = (coverageBox?.let { region.box.union(it) } ?: region.box)
            .expanded(options.contextPadding)
            .clamped(image.width, image.height) ?: bounds
        val crop = image.crop(bounds)
        val width = crop.width
        val height = crop.height
        val pixels = crop.pixels

        val roi = buildRoi(region, bounds, width, height, options.linePadding)
        // The line ROI is what measures paper and ink; the search ROI also covers the plate so a
        // glyph OCR left outside every line box can still be seeded. Keeping the two separate
        // stops the plate border from being read as the paper colour.
        val searchRoi = roi.copyOf()
        coverageBox?.intersection(bounds)?.translated(-bounds.left, -bounds.top)?.let { plate ->
            for (y in plate.top until plate.bottom) {
                val offset = y * width
                for (x in plate.left until plate.right) searchRoi[offset + x] = 1
            }
        }
        val paper = estimatePaperColor(image, pixels, roi, width, height, bounds, context, region, medianLineHeight(region))
        val lineHeightForInk = medianLineHeight(region)
        val lineBoxesInCrop = region.eraseBoxes.ifEmpty { listOf(region.box) }
            .mapNotNull { it.intersection(bounds)?.translated(-bounds.left, -bounds.top) }
        val inks = estimateInkColors(
            pixels = pixels,
            roi = roi,
            width = width,
            height = height,
            paper = paper,
            tolerance = options.globalTolerance,
            lines = lineBoxesInCrop,
            lineHeight = lineHeightForInk,
        )
        val primaryInk = inks.primary
        val secondaryInk = inks.secondary
        val samples = buildSampleMask(pixels, roi, width, height, paper, primaryInk, secondaryInk)
        // The surface exists to follow a gradient or a tint the flat paper colour cannot. Where the
        // flat colour already explains the collar to within a level, fitting one costs a least
        // squares solve per region and reproduces the colour that is there anyway, so it is skipped
        // on a measurement of the collar rather than on an assumption about the page.
        val flatResidual = flatPaperResidual(pixels, samples, paper)
        val surface = if (options.fitSurface && flatResidual > MAX_FLAT_PAPER_RESIDUAL) {
            BackgroundSurface.fit(pixels, width, height, samples)
        } else {
            null
        }
        if (System.getProperty("mask.prof") != null) println("STATS flatResidual=$flatResidual fitted=${surface != null}")
        val backgroundAt = { x: Int, y: Int ->
            surface?.argbAt(x, y) ?: paper
        }

        val texture = paperTexture(pixels, samples, width, height)
        val splitError = if (hasSecondaryBackgroundInCollar(pixels, roi, paper)) 40f else 0f
        val surfaceError = maxOf(
            surface?.let { surfaceResidual(pixels, samples, width, height, it) } ?: 0f,
            splitError,
        )
        val corridor = buildCorridor(region, bounds, width, height, medianLineHeight(region), coverageBox)
        // In tategaki a line box is a whole column: its height is the sentence, not the font.
        // Using that height as the segmenter's line height makes its neighbourhood as tall as the
        // bubble, so the corridor and the fill swallow the bubble outline. The line's thickness is
        // the glyph size on the vertical axis.
        val segmentLineHeight = if (isVerticalRegion(region)) {
            medianLineHeight(region)
        } else {
            maxOf(
                medianLineHeight(region),
                ((region.eraseBoxes.maxOfOrNull { it.height } ?: 0) * 0.75f).toInt(),
            )
        }
        val segmented = segmenter.segment(
            pixels = pixels,
            width = width,
            height = height,
            roi = searchRoi,
            corridor = corridor,
            paper = paper,
            surface = surface,
            texture = texture,
            lineHeight = segmentLineHeight.toFloat(),
            primaryInk = primaryInk,
            secondaryInk = secondaryInk,
            // One ink measured on the page and a collar the flat colour explains: clustering the
            // strong pixels cannot turn up a second ink, so the pass is skipped.
            assumeSingleInk = secondaryInk == 0 && surface == null,
        ) ?: return null
        val mask = segmented.mask
        var marked = segmented.marked

        val glyphCore = mask.copyOf()
        val metrics = InkAnalyzer.analyze(mask, width, height)
        Morphology.close(mask, width, height, minOf(options.closingRadius, 2))
        val lineHeight = medianLineHeight(region)
        val baseDilate = if (lineHeight < 40) minOf(options.dilation, 3) else minOf(options.dilation, 2)
        Morphology.dilateOctagonal(mask, width, height, baseDilate)
        val extraHalo = (options.dilation - baseDilate).coerceIn(0, 1)
        if (extraHalo > 0) {
            expandHalo(
                mask = mask,
                roi = roi,
                pixels = pixels,
                width = width,
                height = height,
                primaryInk = primaryInk,
                secondaryInk = secondaryInk,
                paper = paper,
                backgroundAt = backgroundAt,
                steps = extraHalo,
            )
        }
        segmenter.pruneGrown(mask, glyphCore, pixels, width, height, backgroundAt, segmented.inks)
        expandBrightOutline(
            mask = mask,
            pixels = pixels,
            width = width,
            height = height,
            backgroundAt = backgroundAt,
            roi = roi,
            corridor = corridor,
            blocked = segmented.notLettering,
            steps = BRIGHT_OUTLINE_STEPS,
        )
        clipToGlyphExtent(mask, glyphCore, width, height, lineHeight)
        absorbLetteringBody(
            mask = mask,
            notLettering = segmented.notLettering,
            pixels = pixels,
            width = width,
            height = height,
            backgroundAt = backgroundAt,
            texture = texture,
            reach = maxOf(3, minOf(lineHeight / 3, ABSORB_MAX_REACH)),
        )
        protectArtwork(mask, segmented.notLettering, width, height)
        val pagePlate = pagePlate(
            pixels = pixels,
            width = width,
            height = height,
            box = RectI(
                region.box.left - bounds.left,
                region.box.top - bounds.top,
                region.box.right - bounds.left,
                region.box.bottom - bounds.top,
            ),
        )
        var pagePixelsInMask = 0
        if (pagePlate != null) {
            val removable = pagePlate.removable
            if (removable != null) {
                for (index in mask.indices) if (removable[index].toInt() != 0) mask[index] = 0
            }
            // What survives is page the fill is about to paint. Zero is the healthy answer; anything
            // above it means the plate test declined page it should have taken, and that region is
            // where the dark band comes from.
            for (index in mask.indices) {
                if (mask[index].toInt() != 0 && pagePlate.detected[index].toInt() != 0) pagePixelsInMask++
            }
        }
        // Lettering that accounts for a negligible share of its own box was never found: the ink
        // could not be told apart from the paper, or the strokes were not in the box at all. Erasing
        // it would paint the bubble for no reason, and drawing over it would write the translation
        // across the artist's own words, so no mask is handed back and the region is reported as
        // un-erased instead. Measured before the mask is grown for the fill, because growth is what
        // fills the box on any lettering at all.
        val roiPixels = roi.count { it.toInt() != 0 }
        if (roiPixels == 0 || metrics.inkCount < roiPixels * options.minCoverage) return null
        if (Morphology.countSet(mask) == 0) return null
        // The paper the letters sit on is measured whatever the wall search found, because it is the
        // interior the mask has to stay inside; the segmenter's own frame still wins as the frame.
        val panel = panelFrame(pixels, paper, mask, region, bounds, width, height)
        // The mask may not paint over the container's own outline. A round bubble is narrower at the
        // top and bottom of its own text, so a glyph drawn right up to the wall has its corners on
        // the wall itself; the fill then paints paper over them and the outline reads as broken.
        // The segmenter already refuses that stroke as lettering, but the closing and dilation that
        // follow reach onto it anyway, so it is taken back here: the outline is the artist's line.
        val frameRing = segmented.frame?.ring
        // When a glyph touches or crosses the wall, the wall and the lettering are one connected
        // component and the segmenter cannot refuse the wall on its own. The container is still
        // measurable from the wall pixels the lettering left uncovered, so its outline is rebuilt
        // from that shape and kept out of the mask too — otherwise the fill paints the page
        // through the border wherever the text ran over it.
        val outlineRing = ContainerRing.detect(
            image = image,
            left = bounds.left,
            top = bounds.top,
            width = width,
            height = height,
            mask = mask,
            roi = roi,
            corridor = corridor,
            box = RectI(
                region.box.left - bounds.left,
                region.box.top - bounds.top,
                region.box.right - bounds.left,
                region.box.bottom - bounds.top,
            ),
            paper = paper,
            bandPx = maxOf(4, minOf(8, lineHeight / 5)),
        )
        if (frameRing != null) clipToRing(mask, frameRing)
        if (outlineRing != null) {
            clipToRing(mask, outlineRing, maxRingShare = CONTAINER_RING_MAX_SHARE)
            clipToInterior(
                mask = mask,
                ring = outlineRing,
                width = width,
                height = height,
                seedX = region.box.centerX - bounds.left,
                seedY = region.box.centerY - bounds.top,
            )
        }

        val lineTints = measureLineTints(
            region = region,
            bounds = bounds,
            pixels = pixels,
            width = width,
            height = height,
            paper = paper,
            surface = surface,
            mask = mask,
            primaryInk = primaryInk,
            secondaryInk = secondaryInk,
        )
        return TextMask(
            left = bounds.left,
            top = bounds.top,
            width = width,
            height = height,
            data = mask,
            backgroundArgb = surface?.argbAt(width / 2, height / 2) ?: paper,
            backgroundContrast = texture,
            inkArgb = primaryInk,
            surface = surface,
            metrics = metrics,
            secondaryInkArgb = secondaryInk,
            surfaceError = surfaceError,
            roiMask = roi,
            pagePixelsInMask = pagePixelsInMask,
            inkColours = segmented.inks,
            frame = segmented.frame ?: panel,
            lineTints = lineTints,
            lineBoxes = region.eraseBoxes.ifEmpty { listOf(region.box) },
        )
    }

    /**
     * A line-local mask for lettering whose colour does not fit the page's usual paper model.
     *
     * A tilted UI row, glass panel or painted caption can defeat the paper/surface fit: the
     * dominant off-paper colour is the panel itself, so the normal segmenter either misses the
     * letters or merges them with a whole strip of background. This pass reads each line on its
     * own, decides whether its letters are lighter or darker than the local paper, and keeps only
     * compact components inside the line. It is deliberately conservative about shape, but not
     * about colour, which is what makes it a useful second opinion beside [build].
     */
    fun buildLineContrastFallback(image: ArgbImage, region: TextRegion): TextMask? {
        val lines = region.eraseBoxes.ifEmpty { listOf(region.box) }
        val union = lines.drop(1).fold(lines.first()) { acc, rect -> acc.union(rect) }
        val bounds = union.expanded(8).clamped(image.width, image.height) ?: return null
        val crop = image.crop(bounds)
        val width = crop.width
        val height = crop.height
        val pixels = crop.pixels
        val lineRects = lines.mapNotNull { line ->
            line.expanded(2).intersection(bounds)?.translated(-bounds.left, -bounds.top)
        }
        if (lineRects.isEmpty()) return null
        val paper = contrastPaper(pixels, width, height, lineRects) ?: return null
        val lineHeight = medianLineHeight(region).coerceAtLeast(4)
        // Lettering on a UI panel sits on broad bands that are often lighter or darker than the
        // panel as a whole. Comparing a line against one paper colour therefore reads the band,
        // not the words. Compare every pixel with its own local ground instead: a glyph is a thin
        // mark standing off its neighbourhood, while a row, a highlight or a gradient is not.
        val radius = (lineHeight / 4).coerceIn(5, 12)
        val stride = width + 1
        val integral = LongArray(stride * (height + 1))
        for (y in 0 until height) {
            var rowSum = 0L
            val row = y * width
            for (x in 0 until width) {
                rowSum += Colors.luminance(pixels[row + x]).toLong()
                integral[(y + 1) * stride + x + 1] = rowSum + integral[y * stride + x + 1]
            }
        }
        fun localMean(x: Int, y: Int): Float {
            val left = (x - radius).coerceAtLeast(0)
            val top = (y - radius).coerceAtLeast(0)
            val right = (x + radius + 1).coerceAtMost(width)
            val bottom = (y + radius + 1).coerceAtMost(height)
            val sum = integral[bottom * stride + right] - integral[top * stride + right] -
                integral[bottom * stride + left] + integral[top * stride + left]
            return sum.toFloat() / ((right - left) * (bottom - top)).coerceAtLeast(1)
        }
        val selected = ByteArray(width * height)
        val inkAll = ByteArray(width * height)
        var any = false
        var fillR = 0L
        var fillG = 0L
        var fillB = 0L
        var fillCount = 0
        var outlineR = 0L
        var outlineG = 0L
        var outlineB = 0L
        var outlineCount = 0
        for (rect in lineRects) {
            val localWidth = rect.width
            val localHeight = rect.height
            if (localWidth < 4 || localHeight < 4) continue
            val deltas = FloatArray(localWidth * localHeight)
            var at = 0
            for (y in rect.top until rect.bottom) {
                val row = y * width
                for (x in rect.left until rect.right) {
                    deltas[at++] = Colors.luminance(pixels[row + x]) - localMean(x, y)
                }
            }
            val sorted = deltas.copyOf()
            sorted.sort()
            val low = sorted[(sorted.size * 0.10f).toInt().coerceIn(0, sorted.lastIndex)]
            val high = sorted[(sorted.size * 0.90f).toInt().coerceIn(0, sorted.lastIndex)]
            val span = maxOf(high, -low)
            if (span < 12f) continue
            val threshold = maxOf(9f, span * 0.35f)
            // Read both polarities and let shape decide. A white message on a dark band and a dark
            // caption on a light one are the same problem; the broad band produces one huge
            // component on the wrong side, while lettering produces many compact ones on the right.
            val light = BooleanArray(localWidth * localHeight)
            val dark = BooleanArray(localWidth * localHeight)
            val paperLum = Colors.luminance(paper)
            for (y in rect.top until rect.bottom) {
                val row = y * width
                val localRow = (y - rect.top) * localWidth
                for (x in rect.left until rect.right) {
                    val pixel = pixels[row + x]
                    val lum = Colors.luminance(pixel)
                    val delta = lum - localMean(x, y)
                    // Neutral ink is the common case on UI panels: the words are white or black,
                    // while the row behind them is tinted. The chroma test separates the two even
                    // when the row itself is nearly as bright as the words.
                    val neutral = Colors.chroma(pixel) <= 28f
                    val neutralLight = neutral && lum >= maxOf(190f, paperLum + 35f)
                    val neutralDark = neutral && lum <= minOf(85f, paperLum - 35f)
                    if (delta >= threshold || neutralLight) light[localRow + (x - rect.left)] = true
                    if (delta <= -threshold || neutralDark) dark[localRow + (x - rect.left)] = true
                }
            }
            val minPaperDistance = maxOf(36f, span * 0.45f)
            val lightAccepted = contrastComponents(
                local = light,
                width = localWidth,
                height = localHeight,
                lineHeight = lineHeight,
                pixels = pixels,
                cropWidth = width,
                cropHeight = height,
                rect = rect,
                paper = paper,
                minPaperDistance = minPaperDistance,
            )
            val darkAccepted = contrastComponents(
                local = dark,
                width = localWidth,
                height = localHeight,
                lineHeight = lineHeight,
                pixels = pixels,
                cropWidth = width,
                cropHeight = height,
                rect = rect,
                paper = paper,
                minPaperDistance = minPaperDistance,
            )
            val lightPixels = lightAccepted.count { it }
            val darkPixels = darkAccepted.count { it }
            if (lightPixels == 0 && darkPixels == 0) continue
            // A letter with an outline is two polarities of one glyph. Keep both so the mask
            // removes the whole glyph, and tell the fill from the outline by what surrounds it:
            // the fill's boundary touches the outline, while the outline's outer boundary touches
            // the paper behind the lettering.
            val lightIsFill = when {
                darkPixels == 0 -> true
                lightPixels == 0 -> false
                else -> {
                    val lightCount = contrastComponentCount(lightAccepted, localWidth, localHeight)
                    val darkCount = contrastComponentCount(darkAccepted, localWidth, localHeight)
                    val larger = maxOf(lightCount, darkCount)
                    val smaller = minOf(lightCount, darkCount).coerceAtLeast(1)
                    if (larger * 10 >= smaller * 11) {
                        lightCount > darkCount
                    } else {
                        val lightScore = contrastEnclosure(lightAccepted, darkAccepted, localWidth, localHeight) *
                            (0.25f + contrastSolidity(lightAccepted, localWidth, localHeight))
                        val darkScore = contrastEnclosure(darkAccepted, lightAccepted, localWidth, localHeight) *
                            (0.25f + contrastSolidity(darkAccepted, localWidth, localHeight))
                        lightScore >= darkScore
                    }
                }
            }
            val fillAccepted = contrastComponents(
                local = if (lightIsFill) light else dark,
                width = localWidth,
                height = localHeight,
                lineHeight = lineHeight,
                pixels = pixels,
                cropWidth = width,
                cropHeight = height,
                rect = rect,
                paper = paper,
                minPaperDistance = minPaperDistance,
                minArea = 1,
            )
            val outlineLocal = if (lightIsFill) dark else light
            val fillMask = ByteArray(localWidth * localHeight)
            for (y in 0 until localHeight) {
                for (x in 0 until localWidth) {
                    val local = y * localWidth + x
                    if (fillAccepted[local]) {
                        fillMask[local] = 1
                        inkAll[(rect.top + y) * width + rect.left + x] = 1
                    }
                }
            }
            val nearFill3 = fillMask.copyOf()
            Morphology.dilateOctagonal(nearFill3, localWidth, localHeight, 3)
            var outlineMeanR = 0L
            var outlineMeanG = 0L
            var outlineMeanB = 0L
            var outlineMeanCount = 0
            for (y in 0 until localHeight) {
                for (x in 0 until localWidth) {
                    val local = y * localWidth + x
                    if (!outlineLocal[local] || nearFill3[local].toInt() == 0) continue
                    val target = (rect.top + y) * width + rect.left + x
                    inkAll[target] = 1
                    val pixel = pixels[target]
                    outlineMeanR += Colors.red(pixel)
                    outlineMeanG += Colors.green(pixel)
                    outlineMeanB += Colors.blue(pixel)
                    outlineMeanCount++
                }
            }
            val outlineMean = if (outlineMeanCount > 0) {
                Colors.opaque(
                    (outlineMeanR / outlineMeanCount).toInt(),
                    (outlineMeanG / outlineMeanCount).toInt(),
                    (outlineMeanB / outlineMeanCount).toInt(),
                )
            } else {
                0
            }
            val lineGround = contrastBoxGround(pixels, width, height, lineRects, inkAll)
            val linePaper = lineGround?.first ?: paper
            val outlineIsReal = outlineMean != 0 && Colors.distance(outlineMean, linePaper) >= 80f
            val nearFill = fillMask.copyOf()
            if (outlineIsReal) {
                Morphology.dilateOctagonal(nearFill, localWidth, localHeight, 8)
            }
            for (y in 0 until localHeight) {
                for (x in 0 until localWidth) {
                    val local = y * localWidth + x
                    val isFill = fillMask[local].toInt() != 0
                    val isOutline = outlineIsReal && outlineLocal[local] && nearFill[local].toInt() != 0
                    if (!isFill && !isOutline) continue
                    val target = (rect.top + y) * width + rect.left + x
                    selected[target] = 1
                    any = true
                    val pixel = pixels[target]
                    if (isFill) {
                        fillR += Colors.red(pixel)
                        fillG += Colors.green(pixel)
                        fillB += Colors.blue(pixel)
                        fillCount++
                    }
                    if (isOutline) {
                        outlineR += Colors.red(pixel)
                        outlineG += Colors.green(pixel)
                        outlineB += Colors.blue(pixel)
                        outlineCount++
                    }
                }
            }
        }
        if (!any) return null
        val ink = if (fillCount > 0) {
            Colors.opaque((fillR / fillCount).toInt(), (fillG / fillCount).toInt(), (fillB / fillCount).toInt())
        } else {
            Colors.opaque((outlineR / outlineCount).toInt(), (outlineG / outlineCount).toInt(), (outlineB / outlineCount).toInt())
        }
        val outlineColor = if (outlineCount > 0 && fillCount > 0) {
            Colors.opaque((outlineR / outlineCount).toInt(), (outlineG / outlineCount).toInt(), (outlineB / outlineCount).toInt())
        } else {
            0
        }
        val core = selected.copyOf()
        val boxGround = contrastBoxGround(pixels, width, height, lineRects, core)
        val boxPaper = boxGround?.first ?: paper
        val boxSpread = boxGround?.second ?: 0f
        val secondary = if (outlineColor != 0 && Colors.distance(outlineColor, boxPaper) >= 80f) outlineColor else 0
        val roi = ByteArray(width * height)
        for (rect in lineRects) {
            for (y in rect.top until rect.bottom) {
                val row = y * width
                for (x in rect.left until rect.right) roi[row + x] = 1
            }
        }
        Morphology.close(selected, width, height, 1)
        Morphology.dilateOctagonal(selected, width, height, 2)
        clearEdgeBorders(selected, width, height)
        val metrics = InkAnalyzer.analyze(core, width, height)
        return TextMask(
            left = bounds.left,
            top = bounds.top,
            width = width,
            height = height,
            data = selected,
            backgroundArgb = boxPaper,
            backgroundContrast = boxSpread,
            inkArgb = ink,
            metrics = metrics,
            secondaryInkArgb = secondary,
            surfaceError = 0f,
            roiMask = roi,
            inkColours = listOfNotNull(ink, secondary.takeIf { it != 0 }),
            lineBoxes = region.eraseBoxes.ifEmpty { listOf(region.box) },
        )
    }

    /**
     * The ground inside the line box and how busy it is.
     *
     * A translucent caption plate over art has no single paper colour: the art shows through and
     * the plate is a gradient. The median of the pixels that are not lettering is the plate's own
     * tone, and the mean Laplacian of those pixels says whether the ground is smooth enough to
     * fill from its neighbours or needs the neural fill to rebuild structure.
     */
    private fun contrastBoxGround(
        pixels: IntArray,
        width: Int,
        height: Int,
        lineRects: List<RectI>,
        ink: ByteArray,
    ): Pair<Int, Float>? {
        val red = ArrayList<Int>()
        val green = ArrayList<Int>()
        val blue = ArrayList<Int>()
        for (rect in lineRects) {
            for (y in rect.top until rect.bottom) {
                for (x in rect.left until rect.right) {
                    val index = y * width + x
                    if (ink[index].toInt() != 0) continue
                    var nearInk = false
                    for (dy in -1..1) {
                        val ny = y + dy
                        if (ny < 0 || ny >= height) continue
                        for (dx in -1..1) {
                            val nx = x + dx
                            if (nx < 0 || nx >= width) continue
                            if (ink[ny * width + nx].toInt() != 0) {
                                nearInk = true
                                break
                            }
                        }
                        if (nearInk) break
                    }
                    if (nearInk) continue
                    val pixel = pixels[index]
                    red += Colors.red(pixel)
                    green += Colors.green(pixel)
                    blue += Colors.blue(pixel)
                }
            }
        }
        if (red.size < 24) return null
        red.sort()
        green.sort()
        blue.sort()
        val mid = red.size / 2
        val color = Colors.opaque(red[mid], green[mid], blue[mid])
        var edgeSum = 0.0
        var edgeCount = 0
        for (rect in lineRects) {
            for (y in rect.top + 1 until rect.bottom - 1) {
                for (x in rect.left + 1 until rect.right - 1) {
                    val index = y * width + x
                    if (ink[index].toInt() != 0) continue
                    if (ink[index - 1].toInt() != 0 || ink[index + 1].toInt() != 0 ||
                        ink[index - width].toInt() != 0 || ink[index + width].toInt() != 0
                    ) continue
                    val center = luminance(pixels[index])
                    val lap = kotlin.math.abs(
                        4f * center -
                            luminance(pixels[index - 1]) - luminance(pixels[index + 1]) -
                            luminance(pixels[index - width]) - luminance(pixels[index + width]),
                    )
                    edgeSum += lap
                    edgeCount++
                }
            }
        }
        val texture = if (edgeCount > 0) (edgeSum / edgeCount).toFloat() else 0f
        return color to texture
    }

    private fun luminance(pixel: Int): Float =
        0.299f * Colors.red(pixel) + 0.587f * Colors.green(pixel) + 0.114f * Colors.blue(pixel)

    private fun contrastPaper(
        pixels: IntArray,
        width: Int,
        height: Int,
        lineRects: List<RectI>,
    ): Int? {
        val red = ArrayList<Int>()
        val green = ArrayList<Int>()
        val blue = ArrayList<Int>()
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (lineRects.any { it.contains(x, y) }) continue
                val pixel = pixels[row + x]
                red += Colors.red(pixel)
                green += Colors.green(pixel)
                blue += Colors.blue(pixel)
            }
        }
        if (red.size < 24) return null
        red.sort()
        green.sort()
        blue.sort()
        val mid = red.size / 2
        return Colors.opaque(red[mid], green[mid], blue[mid])
    }

    /**
     * Share of the ring around a polarity's components that is the other polarity. A fill sits
     * inside its outline, so the ring around each fill letter is outline; the ring around an
     * outline word is the paper behind it.
     */
    private fun contrastEnclosure(
        own: BooleanArray,
        other: BooleanArray,
        width: Int,
        height: Int,
    ): Float {
        val seen = BooleanArray(own.size)
        val queue = IntArray(own.size)
        var touching = 0
        var ring = 0
        for (start in own.indices) {
            if (!own[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var left = width
            var top = height
            var right = -1
            var bottom = -1
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                if (x > 0 && own[index - 1] && !seen[index - 1]) {
                    seen[index - 1] = true; queue[tail++] = index - 1
                }
                if (x + 1 < width && own[index + 1] && !seen[index + 1]) {
                    seen[index + 1] = true; queue[tail++] = index + 1
                }
                if (y > 0 && own[index - width] && !seen[index - width]) {
                    seen[index - width] = true; queue[tail++] = index - width
                }
                if (y + 1 < height && own[index + width] && !seen[index + width]) {
                    seen[index + width] = true; queue[tail++] = index + width
                }
            }
            val ringLeft = (left - 1).coerceAtLeast(0)
            val ringTop = (top - 1).coerceAtLeast(0)
            val ringRight = (right + 1).coerceAtMost(width - 1)
            val ringBottom = (bottom + 1).coerceAtMost(height - 1)
            for (y in ringTop..ringBottom) {
                for (x in ringLeft..ringRight) {
                    if (x in left..right && y in top..bottom) continue
                    ring++
                    if (other[y * width + x]) touching++
                }
            }
        }
        return if (ring == 0) 0f else touching.toFloat() / ring.toFloat()
    }

    /**
     * How many separate marks a polarity has inside the line.
     *
     * Lettering is many compact glyphs; the plate behind it is one broad band. Counting components
     * separates dark words on a translucent caption from the light plate showing through, even when
     * the plate's edge gives it a higher enclosure score.
     */
    private fun contrastComponentCount(mask: BooleanArray, width: Int, height: Int): Int {
        val seen = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var count = 0
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var area = 0
            while (head < tail) {
                val index = queue[head++]
                area++
                val x = index % width
                val y = index / width
                if (x > 0 && mask[index - 1] && !seen[index - 1]) {
                    seen[index - 1] = true; queue[tail++] = index - 1
                }
                if (x + 1 < width && mask[index + 1] && !seen[index + 1]) {
                    seen[index + 1] = true; queue[tail++] = index + 1
                }
                if (y > 0 && mask[index - width] && !seen[index - width]) {
                    seen[index - width] = true; queue[tail++] = index - width
                }
                if (y + 1 < height && mask[index + width] && !seen[index + width]) {
                    seen[index + width] = true; queue[tail++] = index + width
                }
            }
            if (area >= 6) count++
        }
        return count
    }

    private fun contrastSolidity(mask: BooleanArray, width: Int, height: Int): Float {
        val seen = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var total = 0f
        var count = 0
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var area = 0
            var left = width
            var top = height
            var right = -1
            var bottom = -1
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                area++
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                if (x > 0 && mask[index - 1] && !seen[index - 1]) {
                    seen[index - 1] = true; queue[tail++] = index - 1
                }
                if (x + 1 < width && mask[index + 1] && !seen[index + 1]) {
                    seen[index + 1] = true; queue[tail++] = index + 1
                }
                if (y > 0 && mask[index - width] && !seen[index - width]) {
                    seen[index - width] = true; queue[tail++] = index - width
                }
                if (y + 1 < height && mask[index + width] && !seen[index + width]) {
                    seen[index + width] = true; queue[tail++] = index + width
                }
            }
            val boxArea = (right - left + 1) * (bottom - top + 1)
            total += area.toFloat() / boxArea.coerceAtLeast(1).toFloat()
            count++
        }
        return if (count == 0) 0f else total / count
    }

    /**
     * Drops a card border or panel rule that survived component filtering and was then joined by
     * the mask's own dilation. Such a mark runs along the crop edge and is long and thin; the
     * lettering sits inside the crop, so anything touching the edge is not a glyph.
     */
    private fun clearEdgeBorders(mask: ByteArray, width: Int, height: Int) {
        val seen = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        val component = IntArray(mask.size)
        for (start in mask.indices) {
            if (mask[start].toInt() == 0 || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var left = width
            var top = height
            var right = -1
            var bottom = -1
            while (head < tail) {
                val index = queue[head++]
                component[head - 1] = index
                val x = index % width
                val y = index / width
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                if (x > 0) {
                    val next = index - 1
                    if (mask[next].toInt() != 0 && !seen[next]) {
                        seen[next] = true
                        queue[tail++] = next
                    }
                }
                if (x + 1 < width) {
                    val next = index + 1
                    if (mask[next].toInt() != 0 && !seen[next]) {
                        seen[next] = true
                        queue[tail++] = next
                    }
                }
                if (y > 0) {
                    val next = index - width
                    if (mask[next].toInt() != 0 && !seen[next]) {
                        seen[next] = true
                        queue[tail++] = next
                    }
                }
                if (y + 1 < height) {
                    val next = index + width
                    if (mask[next].toInt() != 0 && !seen[next]) {
                        seen[next] = true
                        queue[tail++] = next
                    }
                }
            }
            val boxWidth = right - left + 1
            val boxHeight = bottom - top + 1
            val touchesEdge = left <= 4 || top <= 4 || right >= width - 5 || bottom >= height - 5
            val frame = boxWidth >= width * 0.8f && boxHeight >= height * 0.8f
            val borderLine = touchesEdge &&
                (boxWidth >= boxHeight * 2.5f || boxHeight >= boxWidth * 2.5f)
            if (frame || borderLine) {
                for (i in 0 until tail) mask[component[i]] = 0
            }
        }
    }

    /**
     * Keeps compact marks inside a line and drops the panel edge, a row rule or a highlight that
     * runs the width of the line. A word or a stack of touching glyphs still fits these bounds;
     * a UI divider does not.
     */
    private fun contrastComponents(
        local: BooleanArray,
        width: Int,
        height: Int,
        lineHeight: Int,
        pixels: IntArray,
        cropWidth: Int,
        cropHeight: Int,
        rect: RectI,
        paper: Int,
        minPaperDistance: Float,
        minArea: Int = 3,
    ): BooleanArray {
        val labels = IntArray(local.size) { -1 }
        val accepted = BooleanArray(local.size)
        val queue = IntArray(local.size)
        // A line box can cover several wrapped rows and be much taller than the glyphs in it, so
        // the cap follows a plausible glyph height rather than the whole box. A UI row, a panel
        // edge or a bright band is much wider or taller than any one letter.
        val glyphHeight = minOf(lineHeight, 48)
        val maxWidth = maxOf(10, (glyphHeight * 2.8f).toInt())
        val maxHeight = maxOf(8, (glyphHeight * 1.7f).toInt())
        val areaLimit = maxOf(16, (width.toLong() * height / 6).toInt())
        for (start in local.indices) {
            if (!local[start] || labels[start] >= 0) continue
            val id = start
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = id
            var area = 0
            var left = width
            var top = height
            var right = -1
            var bottom = -1
            var red = 0L
            var green = 0L
            var blue = 0L
            var maxPaperDistance = 0f
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                area++
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                val pixel = pixels[(rect.top + y) * cropWidth + rect.left + x]
                red += Colors.red(pixel)
                green += Colors.green(pixel)
                blue += Colors.blue(pixel)
                val paperDistance = Colors.distance(pixel, paper)
                if (paperDistance > maxPaperDistance) maxPaperDistance = paperDistance
                if (x > 0) {
                    val next = index - 1
                    if (local[next] && labels[next] < 0) {
                        labels[next] = id
                        queue[tail++] = next
                    }
                }
                if (x + 1 < width) {
                    val next = index + 1
                    if (local[next] && labels[next] < 0) {
                        labels[next] = id
                        queue[tail++] = next
                    }
                }
                if (y > 0) {
                    val next = index - width
                    if (local[next] && labels[next] < 0) {
                        labels[next] = id
                        queue[tail++] = next
                    }
                }
                if (y + 1 < height) {
                    val next = index + width
                    if (local[next] && labels[next] < 0) {
                        labels[next] = id
                        queue[tail++] = next
                    }
                }
            }
            val boxWidth = right - left + 1
            val boxHeight = bottom - top + 1
            val fillRatio = area.toFloat() / (boxWidth * boxHeight).coerceAtLeast(1).toFloat()
            val divider = boxHeight <= maxOf(2, lineHeight / 2) && boxWidth >= width * 0.65f
            val slab = boxHeight > lineHeight * 0.55f && boxWidth > width * 0.5f && fillRatio > 0.55f
            val tooBig = area > areaLimit
            // A ring around a word is wide and hollow; a background band is wide and solid.
            val ring = fillRatio < 0.5f && boxHeight <= maxHeight && boxWidth <= maxWidth * 2f
            // A card or panel border is a hollow frame around the whole line, not a glyph: it
            // spans nearly the full crop in both directions and would erase the artwork the
            // lettering sits on.
            val frame = boxWidth >= width * 0.8f && boxHeight >= height * 0.8f
            // A card border or panel rule runs along the crop edge and is long and thin; the
            // lettering sits inside the crop, so a mark touching the edge is not a glyph.
            val cropLeft = rect.left + left
            val cropTop = rect.top + top
            val cropRight = rect.left + right
            val cropBottom = rect.top + bottom
            val touchesEdge = cropLeft <= 6 || cropTop <= 6 ||
                cropRight >= cropWidth - 7 || cropBottom >= cropHeight - 7
            val borderLine = touchesEdge &&
                (boxWidth >= boxHeight * 2.5f || boxHeight >= boxWidth * 2.5f)
            val tooWide = ((boxWidth > maxWidth || boxHeight > maxHeight) && !ring) || frame || borderLine
            val mean = Colors.opaque((red / area).toInt(), (green / area).toInt(), (blue / area).toInt())
            val tooCloseToPaper = Colors.distance(mean, paper) < minPaperDistance &&
                !(area <= 12 && maxPaperDistance >= minPaperDistance)
            if (area >= minArea && !divider && !slab && !tooBig && !tooWide && !tooCloseToPaper) {
                for (i in 0 until tail) accepted[queue[i]] = true
            }
        }
        return accepted
    }

    /**
     * Takes page paper out of the mask, by asking where the page reaches.
     *
     * A colour test cannot do this. On a caption that is white on a dark panel, a box wide enough to
     * reach past the panel marks the white page beside it as ink, because the page and the lettering
     * are the same white; the fill then paints the page with the panel's dark paper and a band runs
     * through the art. Five attempts at a colour gate failed on exactly that, so the question here is
     * not what colour a pixel is but whether the page reaches it: flood from the crop's own margin
     * through pixels that resemble the margin, and everything reached is page. Lettering inside a
     * container is unreachable, because the flood stops at the container's edge, which is a different
     * colour from the page — that edge is what makes the lettering visible in the first place.
     *
     * Painting a page pixel can only do harm: it already carries the colour the fill would have to
     * reproduce. Lettering, its antialiased edge and artwork all survive, because none of them is the
     * page's colour where the flood can walk.
     */
    /**
     * The container a wall search cannot see.
     *
     * When the lettering is white on a dark panel the region's paper *is* the panel, and the page
     * beside it is the bright thing: there is no thin dark stroke on light paper for the wall search
     * to find, so the region comes back without a container. What there is, is a closed region of the
     * region's own paper with the text sitting in it, which is the same fact a wall states.
     *
     * So: flood from the text through the region's paper colour, and take what is enclosed as the
     * container — the outline is the paper's own edge, the interior is that region minus the outline
     * and minus the lettering. A paper region that runs out of the crop is not enclosed, so it is not
     * a container and this answers null rather than inventing bounds it cannot see.
     */
    private fun panelFrame(
        pixels: IntArray,
        paper: Int,
        mask: ByteArray,
        region: com.manhwatranslate.core.model.TextRegion,
        bounds: com.manhwatranslate.core.geometry.RectI,
        width: Int,
        height: Int,
    ): GlyphSegmenter.Frame? {
        val boxLeft = (region.box.left - bounds.left).coerceIn(0, width - 1)
        val boxTop = (region.box.top - bounds.top).coerceIn(0, height - 1)
        val boxRight = (region.box.right - bounds.left).coerceIn(boxLeft + 1, width)
        val boxBottom = (region.box.bottom - bounds.top).coerceIn(boxTop + 1, height)
        var seed = -1
        for (y in boxTop until boxBottom) {
            for (x in boxLeft until boxRight) {
                val index = y * width + x
                if (mask[index].toInt() != 0) continue
                if (Colors.distance(pixels[index], paper) > PAPER_TOLERANCE) continue
                seed = index
                break
            }
            if (seed >= 0) break
        }
        if (seed < 0) return null

        val enclosed = ByteArray(width * height)
        val queue = IntArray(width * height)
        var head = 0
        var tail = 0
        var leftEdge = false
        var topEdge = false
        var rightEdge = false
        var bottomEdge = false
        enclosed[seed] = 1
        queue[tail++] = seed
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            if (x == 0) leftEdge = true
            if (y == 0) topEdge = true
            if (x == width - 1) rightEdge = true
            if (y == height - 1) bottomEdge = true
            for (dy in -1..1) {
                val ny = y + dy
                if (ny < 0 || ny >= height) continue
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    if (nx < 0 || nx >= width) continue
                    val neighbour = ny * width + nx
                    if (enclosed[neighbour].toInt() != 0) continue
                    if (Colors.distance(pixels[neighbour], paper) > PAPER_TOLERANCE) continue
                    enclosed[neighbour] = 1
                    queue[tail++] = neighbour
                }
            }
        }

        val ring = ByteArray(width * height)
        var ringLeft = width
        var ringTop = height
        var ringRight = -1
        var ringBottom = -1
        val interior = ByteArray(width * height)
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (enclosed[index].toInt() == 0) continue
                val onEdge = (x > 0 && enclosed[index - 1].toInt() == 0) ||
                    (x + 1 < width && enclosed[index + 1].toInt() == 0) ||
                    (y > 0 && enclosed[index - width].toInt() == 0) ||
                    (y + 1 < height && enclosed[index + width].toInt() == 0)
                if (onEdge) {
                    ring[index] = 1
                    if (x < ringLeft) ringLeft = x
                    if (x > ringRight) ringRight = x
                    if (y < ringTop) ringTop = y
                    if (y > ringBottom) ringBottom = y
                    continue
                }
                if (mask[index].toInt() != 0) continue
                interior[index] = 1
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (ringRight < 0 || right < 0) return null
        // Paper that fills the crop on every side is the page under the text, not a container around
        // it. A panel that only spills out of the crop in one direction still has an edge here, and
        // says the rest of its interior is a local bound rather than a measured one.
        val everywhere = leftEdge && topEdge && rightEdge && bottomEdge
        if (everywhere) return null
        val openToEdge = leftEdge || topEdge || rightEdge || bottomEdge
        val frame = GlyphSegmenter.Frame(
            ring = ring,
            interior = interior,
            ringBounds = com.manhwatranslate.core.geometry.RectI(ringLeft, ringTop, ringRight + 1, ringBottom + 1),
            interiorBounds = com.manhwatranslate.core.geometry.RectI(left, top, right + 1, bottom + 1),
            openToEdge = openToEdge,
        )
        return frame
    }

    /**
     * Takes the container's own outline back out of the mask, one pixel of edge kept.
     *
     * Where the lettering is drawn over the outline the two inks are the same pixels, so something
     * has to give: keeping them erases a bite out of the bubble's border and the fill paints the
     * page through it; dropping them leaves the border whole and the lettering's own overlap reads
     * as a slightly thicker line, which is what the artist drew. The border wins.
     *
     * A region whose mask lies mostly on the "outline" is not lettering inside a container at all —
     * a caption over a drawing whose long strokes read as a wall — so nothing is clipped there.
     */
    /**
     * Keeps the mask inside the container the outline encloses. A mask that spills past the wall
     * paints the page outside the bubble (a white rectangle on the artwork); the flood from the
     * region's centre through non-ring pixels marks the interior, and anything outside it is
     * dropped. An outline open to the crop edge is not a closed container, so nothing is clipped.
     */
    private fun clipToInterior(
        mask: ByteArray,
        ring: ByteArray,
        width: Int,
        height: Int,
        seedX: Int,
        seedY: Int,
    ) {
        val size = width * height
        if (mask.size < size || ring.size < size) return
        var seed = -1
        val sx = seedX.coerceIn(0, width - 1)
        val sy = seedY.coerceIn(0, height - 1)
        if (ring[sy * width + sx].toInt() == 0) {
            seed = sy * width + sx
        } else {
            for (index in 0 until size) {
                if (mask[index].toInt() != 0 && ring[index].toInt() == 0) {
                    seed = index
                    break
                }
            }
        }
        if (seed < 0) return
        val inside = ByteArray(size)
        val queue = IntArray(size)
        var head = 0
        var tail = 0
        inside[seed] = 1
        queue[tail++] = seed
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            if (x > 0 && inside[index - 1].toInt() == 0 && ring[index - 1].toInt() == 0) {
                inside[index - 1] = 1
                queue[tail++] = index - 1
            }
            if (x + 1 < width && inside[index + 1].toInt() == 0 && ring[index + 1].toInt() == 0) {
                inside[index + 1] = 1
                queue[tail++] = index + 1
            }
            if (y > 0 && inside[index - width].toInt() == 0 && ring[index - width].toInt() == 0) {
                inside[index - width] = 1
                queue[tail++] = index - width
            }
            if (y + 1 < height && inside[index + width].toInt() == 0 && ring[index + width].toInt() == 0) {
                inside[index + width] = 1
                queue[tail++] = index + width
            }
        }
        var open = false
        for (x in 0 until width) {
            if (inside[x].toInt() != 0 || inside[(height - 1) * width + x].toInt() != 0) {
                open = true
                break
            }
        }
        if (!open) {
            for (y in 0 until height) {
                if (inside[y * width].toInt() != 0 || inside[y * width + width - 1].toInt() != 0) {
                    open = true
                    break
                }
            }
        }
        if (open) return
        for (index in 0 until size) {
            if (mask[index].toInt() != 0 && inside[index].toInt() == 0) mask[index] = 0
        }
    }

    /**
     * Lettering drawn with a white outline on a shaded bubble: the outline is brighter than the
     * paper around it, so the segmenter reads it as background and the fill leaves a white ghost
     * of every letter. Grow the mask into neutral pixels that stand brighter than the fitted
     * background, stopping at artwork and at the container's own wall.
     */
    private fun expandBrightOutline(
        mask: ByteArray,
        pixels: IntArray,
        width: Int,
        height: Int,
        backgroundAt: (Int, Int) -> Int,
        roi: ByteArray,
        corridor: BooleanArray,
        blocked: ByteArray,
        steps: Int,
    ) {
        repeat(steps) {
            val source = mask.copyOf()
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val index = y * width + x
                    if (source[index].toInt() != 0) continue
                    if (blocked[index].toInt() != 0) continue
                    if (roi[index].toInt() == 0 && !corridor[index]) continue
                    if (!hasSetNeighbor4(source, x, y, width, height)) continue
                    val pixel = pixels[index]
                    if (Colors.saturation(pixel) > 48) continue
                    val background = backgroundAt(x, y)
                    val bgDist = Colors.distance(pixel, background)
                    val brighter = Colors.luminance(pixel) > Colors.luminance(background) + 4f
                    if (bgDist <= 6f && !brighter) continue
                    mask[index] = 1
                }
            }
        }
    }

    private fun clipToRing(mask: ByteArray, ring: ByteArray, maxRingShare: Float = 1f / 3f) {
        var marked = 0
        var onRing = 0
        for (index in mask.indices) {
            if (mask[index].toInt() == 0) continue
            marked++
            if (ring[index].toInt() != 0) onRing++
        }
        if (marked == 0 || onRing > marked * maxRingShare) return
        for (index in mask.indices) {
            if (ring[index].toInt() != 0) mask[index] = 0
        }
    }

    private class PagePlates(val detected: ByteArray, val removable: ByteArray?)

    private fun pagePlate(
        pixels: IntArray,
        width: Int,
        height: Int,
        box: RectI,
    ): PagePlates? {
        var plate: ByteArray? = null
        var removable: ByteArray? = null
        val page = ByteArray(width * height)
        val queue = IntArray(width * height)
        val margin = ArrayList<Int>(2 * (width + height))
        for (x in 0 until width) {
            margin.add(x)
            margin.add((height - 1) * width + x)
        }
        for (y in 1 until height - 1) {
            margin.add(y * width)
            margin.add(y * width + width - 1)
        }
        val component = ArrayList<Int>()
        for (start in margin) {
            if (page[start].toInt() != 0) continue
            // Each component of the page is walked against the colour it started from, not against
            // its previous pixel: chaining pixel to pixel walks down an antialiased edge and floods
            // the lettering it was meant to stay out of.
            val reference = pixels[start]
            var head = 0
            var tail = 0
            page[start] = 1
            queue[tail++] = start
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val neighbour = ny * width + nx
                        if (page[neighbour].toInt() != 0) continue
                        if (Colors.distance(pixels[neighbour], reference) > PAGE_REACH_TOLERANCE) continue
                        page[neighbour] = 1
                        queue[tail++] = neighbour
                    }
                }
            }
            // The page is a plate: a run of it is solid and at least a text line long, while a glyph
            // clipped by the crop reaches the margin as a stroke and floods only its own body.
            component.clear()
            var minX = width
            var maxX = -1
            var minY = height
            var maxY = -1
            for (k in 0 until tail) {
                val index = queue[k]
                component.add(index)
                val x = index % width
                val y = index / width
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
            val boxWidth = maxX - minX + 1
            val boxHeight = maxY - minY + 1
            val solid = tail.toFloat() / (boxWidth * boxHeight) >= PAGE_PLATE_FILL
            val spans = boxWidth >= width * PAGE_PLATE_SPAN || boxHeight >= height * PAGE_PLATE_SPAN
            if (!solid || !spans) continue
            var inside = 0
            for (index in component) {
                val x = index % width - box.left
                val y = index / width - box.top
                if (x >= 0 && y >= 0 && x < box.width && y < box.height) inside++
            }
            val detected = plate ?: ByteArray(width * height).also { plate = it }
            for (index in component) detected[index] = 1
            // Inside the box the ink test is describing real lettering, so page that a box wider than
            // the container pulled in is only reported there, never removed.
            if (inside > tail * PAGE_PLATE_INSIDE_SHARE) continue
            val target = removable ?: ByteArray(width * height).also { removable = it }
            for (index in component) target[index] = 1
        }
        val found = plate ?: return null
        return PagePlates(found, removable)
    }

    /**
     * Keeps the grown mask within a stroke of the lettering that was actually found. Dilation and
     * halo growth are unconditional, and a wide box makes them creep onto a bubble border, a panel
     * edge or the page beyond it; nothing that far from a glyph is the glyph's own edge.
     */
    /**
     * How far the fitted surface sits from the paper it is meant to describe: the median colour
     * distance, over the background samples, from each sample's own pixel to the surface's value.
     *
     * The median, not the mean, and not the fit's own residual. A crop holds more than paper — the
     * page beyond a coloured plate, a band the line crosses — and those samples pull a least
     * squares fit whether or not the robust refit throws them out afterwards. Reading the error
     * over them makes a surface that is exact on the paper look twenty levels wrong, which then
     * sends the region to the diffusion fill: on a flat plate that fill is measurably worse than
     * the surface itself (measured: 15.7 levels off against 1.2).
     */
    private fun surfaceResidual(
        pixels: IntArray,
        samples: ByteArray,
        width: Int,
        height: Int,
        surface: BackgroundSurface,
    ): Float {
        var count = 0
        for (index in samples.indices) if (samples[index].toInt() == 0) count++
        if (count == 0) return 0f
        val residuals = FloatArray(count)
        var at = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (samples[index].toInt() != 0) continue
                residuals[at++] = Colors.distance(pixels[index], surface.argbAt(x, y))
            }
        }
        residuals.sort()
        // A high percentile, not the fit's own worst-case error: the collar around a line carries
        // materials the paper does not (a drop shadow, an outline, a hatch running past) and those
        // must not condemn a surface that follows the paper exactly. A quarter of the collar
        // drifting away, though, means the surface describes only part of the ground — a paper that
        // changes tone halfway through — and the fill has to follow the drift instead.
        return residuals[(residuals.size * 3) / 4]
    }

    /**
     * How far the flat paper colour sits from the collar pixels it is meant to describe: the mean
     * colour distance from every background sample to that one colour. [samples] marks the pixels
     * the surface must *not* use, so zero is the set to measure. Under a couple of levels there is
     * nothing for a fitted surface to follow.
     */
    private fun flatPaperResidual(pixels: IntArray, samples: ByteArray, paper: Int): Float {
        var sum = 0f
        var count = 0
        for (index in samples.indices) {
            if (samples[index].toInt() != 0) continue
            sum += Colors.distance(pixels[index], paper)
            count++
        }
        return if (count == 0) 0f else sum / count
    }

    /**
     * Takes the rest of a letter's own body into the mask.
     *
     * A glyph is not always one colour. On the page this was measured on, the title runs from dark
     * brown into gold along its own height, and only the brown matched the ink the region reported,
     * so the gold half of every letter stayed on the page with the translation drawn over it. The
     * same gap leaves a drop shadow or an outline behind whenever they are a colour of their own.
     *
     * What those pixels share is not a colour but a place: they are attached to lettering already
     * found, and the region's own background does not explain them. So the growth walks out from
     * the mask, takes any pixel the background surface cannot account for, stops at what the
     * segmenter called artwork, and gives up after [reach] steps — a letter is a few tens of pixels
     * tall, and anything further away belongs to the drawing.
     */
    private fun absorbLetteringBody(
        mask: ByteArray,
        notLettering: ByteArray,
        pixels: IntArray,
        width: Int,
        height: Int,
        backgroundAt: (Int, Int) -> Int,
        texture: Float,
        reach: Int,
    ): Int {
        val tolerance = maxOf(45f, texture * 2.2f)
        val distance = IntArray(width * height) { -1 }
        val seed = IntArray(width * height)
        val queue = ArrayDeque<Int>()
        for (index in mask.indices) {
            if (mask[index].toInt() == 0) continue
            distance[index] = 0
            seed[index] = pixels[index]
            queue.addLast(index)
        }
        var absorbed = 0
        while (queue.isNotEmpty()) {
            val index = queue.removeFirst()
            val depth = distance[index]
            if (depth >= reach) continue
            val x = index % width
            val y = index / width
            for (step in 0 until 4) {
                val nextX = x + if (step == 0) -1 else if (step == 1) 1 else 0
                val nextY = y + if (step == 2) -1 else if (step == 3) 1 else 0
                if (nextX < 0 || nextY < 0 || nextX >= width || nextY >= height) continue
                val next = nextY * width + nextX
                if (distance[next] >= 0) continue
                val pixel = pixels[next]
                // The pixel has to be more like the stroke it touches than like the page behind it:
                // that is what separates the gold half of a letter from a hatch stripe running past
                // it, which is a different colour from the letter and only as far from the page as
                // the page's own texture is.
                val fromBackground = Colors.distance(pixel, backgroundAt(nextX, nextY))
                val likeStroke = Colors.distance(pixel, seed[index]) < fromBackground
                if (!likeStroke || fromBackground < tolerance || notLettering[next].toInt() != 0) {
                    distance[next] = reach
                    continue
                }
                mask[next] = 1
                seed[next] = pixel
                distance[next] = depth + 1
                absorbed++
                queue.addLast(next)
            }
        }
        return absorbed
    }

    /**
     * Keeps whatever the segmenter judged to be artwork out of the mask, one pixel of its edge
     * included. A bubble wall that a wide box put next to a letter, or a drawing the letters touch,
     * is painted over by nothing after this: a gap in a container's outline reads as a broken page.
     */
    private fun protectArtwork(mask: ByteArray, notLettering: ByteArray, width: Int, height: Int) {
        val protectedPixels = notLettering.copyOf()
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (notLettering[index].toInt() != 0) continue
                if (x > 0 && notLettering[index - 1].toInt() != 0) {
                    protectedPixels[index] = 1
                    continue
                }
                if (x + 1 < width && notLettering[index + 1].toInt() != 0) {
                    protectedPixels[index] = 1
                    continue
                }
                if (y > 0 && notLettering[index - width].toInt() != 0) {
                    protectedPixels[index] = 1
                    continue
                }
                if (y + 1 < height && notLettering[index + width].toInt() != 0) protectedPixels[index] = 1
            }
        }
        for (index in mask.indices) if (protectedPixels[index].toInt() != 0) mask[index] = 0
    }

    private fun clipToGlyphExtent(mask: ByteArray, core: ByteArray, width: Int, height: Int, lineHeight: Int) {
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (core[y * width + x].toInt() == 0) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right < 0) return
        val reach = maxOf(3, lineHeight / 6)
        val clipLeft = left - reach
        val clipTop = top - reach
        val clipRight = right + reach
        val clipBottom = bottom + reach
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (x in clipLeft..clipRight && y in clipTop..clipBottom) continue
                mask[y * width + x] = 0
            }
        }
    }

    private fun matchesInk(
        pixel: Int,
        paper: Int,
        primaryInk: Int,
        secondaryInk: Int,
        residualLimit: Float,
        affinity: Float,
        backgroundDistance: Float,
    ): Boolean {
        if (Colors.distance(pixel, primaryInk) < backgroundDistance * affinity) return true
        if (Colors.isOnColorAxis(pixel, paper, primaryInk, residualLimit, minBlend = 0.22f)) return true
        if (secondaryInk != 0) {
            if (Colors.distance(pixel, secondaryInk) < backgroundDistance * affinity) return true
            if (Colors.isOnColorAxis(pixel, paper, secondaryInk, residualLimit, minBlend = 0.22f)) return true
            if (Colors.isOnColorAxis(pixel, primaryInk, secondaryInk, residualLimit = 46f, minBlend = 0.05f, maxBlend = 1.05f)) {
                return true
            }
        }
        return false
    }

    /**
     * When both paper and primary ink are near-neutral (black/grey/white), faint or compressed
     * lettering stays near-neutral even if shifted by JPEG compression, whereas coloured artwork
     * (e.g. a red sparkle or blush inside the box) has high chroma and stays untouched.
     */
    private fun isNeutralStrokeMatchingInkPolarity(pixel: Int, paper: Int, primaryInk: Int): Boolean {
        if (Colors.saturation(primaryInk) > 45 || Colors.saturation(pixel) > 48) return false
        val paperLum = Colors.luminance(paper)
        val inkLum = Colors.luminance(primaryInk)
        val pixelLum = Colors.luminance(pixel)
        return if (inkLum < paperLum) {
            pixelLum < paperLum - 22f
        } else {
            pixelLum > paperLum + 22f
        }
    }

    /**
     * Reclaims lettering drawn outside the detected box without spilling into bubble outlines or
     * contrasting outer page margins:
     * - Grown pixels must match the ink-to-paper colour axis (so coloured artwork is untouched,
     *   while anti-aliased stroke tips are still followed).
     * - Grown pixels must stay within the vertical band of a text line (so touching a speech
     *   bubble border does not climb around the ellipse).
     * - Grown pixels must still have true [paper] nearby (so white text in a dark bubble does
     *   not flood-fill out onto a white page).
     */



    /**
     * Expands the mask 1-2px into anti-aliased edges and JPEG ringing halos without touching clean
     * paper or unrelated coloured artwork nearby.
     */
    private fun expandHalo(
        mask: ByteArray,
        roi: ByteArray,
        pixels: IntArray,
        width: Int,
        height: Int,
        primaryInk: Int,
        secondaryInk: Int,
        paper: Int,
        backgroundAt: (Int, Int) -> Int,
        steps: Int,
    ) {
        repeat(steps) {
            val source = mask.copyOf()
            for (y in 0 until height) {
                val rowOffset = y * width
                for (x in 0 until width) {
                    val index = rowOffset + x
                    if (source[index].toInt() != 0) continue
                    if (roi[index].toInt() == 0) continue
                    if (!hasSetNeighbor4(source, x, y, width, height)) continue
                    val pixel = pixels[index]
                    val bg = backgroundAt(x, y)
                    val bgDist = Colors.distance(pixel, bg)
                    if (bgDist <= 10f) continue
                    val isHalo = Colors.isOnColorAxis(pixel, bg, primaryInk, residualLimit = 58f, minBlend = 0.08f) ||
                        (secondaryInk != 0 && Colors.isOnColorAxis(pixel, bg, secondaryInk, residualLimit = 58f, minBlend = 0.08f)) ||
                        (Colors.saturation(primaryInk) <= 45 && Colors.saturation(pixel) <= 48 && bgDist > 16f)
                    if (isHalo) mask[index] = 1
                }
            }
        }
    }

    private fun hasSetNeighbor4(mask: ByteArray, x: Int, y: Int, width: Int, height: Int): Boolean {
        val index = y * width + x
        if (x > 0 && mask[index - 1].toInt() != 0) return true
        if (x + 1 < width && mask[index + 1].toInt() != 0) return true
        if (y > 0 && mask[index - width].toInt() != 0) return true
        if (y + 1 < height && mask[index + width].toInt() != 0) return true
        return false
    }

    private fun roiHasArea(roi: ByteArray): Boolean {
        for (value in roi) if (value.toInt() != 0) return true
        return false
    }

    private fun buildRoi(
        region: TextRegion,
        bounds: RectI,
        width: Int,
        height: Int,
        linePadding: Int,
    ): ByteArray {
        val roi = ByteArray(width * height)
        var anySet = false
        // Rotated regions carry an axis-aligned box whose corners reach onto the bubble outline;
        // masking against the oriented upright rectangle keeps those corners out of the erase ROI,
        // while also unioning any explicit line boxes so grouped multi-line text is never clipped out.
        if (region.rotationDegrees != 0f && region.uprightWidthPx > 0 && region.uprightHeightPx > 0) {
            val radians = Math.toRadians(region.rotationDegrees.toDouble())
            val cos = kotlin.math.cos(radians)
            val sin = kotlin.math.sin(radians)
            val cx = region.box.centerX.toDouble()
            val cy = region.box.centerY.toDouble()
            val halfW = region.uprightWidthPx / 2.0 + linePadding
            val halfH = region.uprightHeightPx / 2.0 + linePadding
            for (y in 0 until height) {
                val py = bounds.top + y - cy
                val rowOffset = y * width
                for (x in 0 until width) {
                    val px = bounds.left + x - cx
                    val localX = cos * px + sin * py
                    val localY = -sin * px + cos * py
                    if (kotlin.math.abs(localX) <= halfW && kotlin.math.abs(localY) <= halfH) {
                        roi[rowOffset + x] = 1
                        anySet = true
                    }
                }
            }
            if (anySet && (region.eraseBoxes.size <= 1 || region.eraseBoxes.any { it.area * 1.0f >= region.box.area * 0.85f })) {
                return roi
            }
        }
        val lineRects = region.eraseBoxes
        if (lineRects.isEmpty()) {
            if (!anySet) java.util.Arrays.fill(roi, 1)
            return roi
        }
        val slack = maxOf(linePadding, 2, (medianLineHeight(region) * 0.5f).toInt())
        val regionSlack = region.box.expanded(slack).intersection(bounds) ?: bounds
        for (line in lineRects) {
            val hPad = maxOf(linePadding, minOf(28, maxOf(6, (line.height * 1.25f).toInt())))
            val vPad = maxOf(linePadding, minOf(4, line.height / 10))
            val rect = RectI(
                line.left - hPad,
                line.top - vPad,
                line.right + hPad,
                line.bottom + vPad,
            )
                .intersection(regionSlack)
                ?.translated(-bounds.left, -bounds.top)
                ?: continue
            for (y in rect.top until rect.bottom) {
                val offset = y * width
                for (x in rect.left until rect.right) {
                    roi[offset + x] = 1
                    anySet = true
                }
            }
        }
        if (!anySet) java.util.Arrays.fill(roi, 1)
        return roi
    }

    private fun measureLineTints(
        region: TextRegion,
        bounds: RectI,
        pixels: IntArray,
        width: Int,
        height: Int,
        paper: Int,
        surface: BackgroundSurface?,
        mask: ByteArray,
        primaryInk: Int,
        secondaryInk: Int,
    ): List<LineTint> {
        val lines = region.eraseBoxes.ifEmpty { listOf(region.box) }
        if (lines.size < 2) return emptyList()
        return lines.map { line ->
            val local = line.translated(-bounds.left, -bounds.top)
            val otherLines = lines.filter { it != line }.map { it.expanded(6) }
            // Measure the ground behind the letters, not the letters themselves. A short line set
            // in heavy ink can cover more than half of its own box, so a plain median of the box
            // follows the ink and paints the erased line grey (or whatever colour the artwork
            // around it has). Skip the mask and ink-coloured pixels, and sample a small margin
            // around the line when the glyphs leave too few clean pixels inside the box.
            val red = ArrayList<Int>()
            val green = ArrayList<Int>()
            val blue = ArrayList<Int>()
            fun collect(left: Int, top: Int, right: Int, bottom: Int) {
                for (y in top.coerceAtLeast(0) until bottom.coerceAtMost(height)) {
                    for (x in left.coerceAtLeast(0) until right.coerceAtMost(width)) {
                        val index = y * width + x
                        if (mask[index].toInt() != 0) continue
                        val pageX = bounds.left + x
                        val pageY = bounds.top + y
                        if (otherLines.any { it.contains(pageX, pageY) }) continue
                        val pixel = pixels[index]
                        if (Colors.distance(pixel, primaryInk) < 48f) continue
                        if (secondaryInk != 0 && Colors.distance(pixel, secondaryInk) < 48f) continue
                        red += Colors.red(pixel)
                        green += Colors.green(pixel)
                        blue += Colors.blue(pixel)
                    }
                }
            }
            // Sample the ground beside the line, beyond the width of any outline drawn around the
            // letters. A white outline sits just outside a tight OCR box and is brighter than the
            // shaded bubble; reading it as the line's ground painted the whole line white and left
            // a ghost of the source lettering on the page.
            val gap = 6
            val side = 6
            collect(local.left - gap - side, local.top, local.left - gap, local.bottom)
            collect(local.right + gap, local.top, local.right + gap + side, local.bottom)
            if (red.size < 16) {
                collect(local.left, local.top, local.right, local.bottom)
            }
            if (red.size < maxOf(16, (local.width * local.height) / 20)) {
                val pad = maxOf(2, local.height / 6)
                collect(local.left - pad, local.top - pad, local.right + pad, local.bottom + pad)
            }
            val argb = if (red.isNotEmpty()) {
                red.sort(); green.sort(); blue.sort()
                val mid = red.size / 2
                Colors.opaque(red[mid], green[mid], blue[mid])
            } else {
                surface?.argbAt(
                    (line.centerX - bounds.left).coerceIn(0, width - 1),
                    (line.centerY - bounds.top).coerceIn(0, height - 1),
                ) ?: paper
            }
            LineTint(line, argb)
        }
    }

    private fun medianLineHeight(region: TextRegion): Int {
        if (region.rotationDegrees != 0f && region.uprightHeightPx > 0) {
            return region.uprightHeightPx / region.lines.size.coerceAtLeast(1)
        }
        val lines = region.eraseBoxes
        if (lines.isEmpty()) return region.box.height
        val heights = lines.map { it.height.coerceAtLeast(1) }.sorted()
        val widths = lines.map { it.width.coerceAtLeast(1) }.sorted()
        val medianHeight = heights[heights.size / 2]
        val medianWidth = widths[widths.size / 2]
        // A Japanese column is tall and narrow: its glyph size is the column width, not the
        // 200-pixel height of the line. Using the height as line height makes the erase margin
        // reach into the bubble wall and dilate the mask across the whole column.
        val cjk = region.text.any {
            it in '\u3040'..'\u30FF' || it in '\u3400'..'\u9FFF' || it in '\uAC00'..'\uD7AF'
        }
        return if (cjk && medianHeight > medianWidth * 1.4f) medianWidth else medianHeight
    }

    private fun isVerticalRegion(region: TextRegion): Boolean {
        if (region.orientation == com.manhwatranslate.core.model.LetteringOrientation.VERTICAL) return true
        val lines = region.eraseBoxes
        if (lines.isEmpty()) return false
        val heights = lines.map { it.height.coerceAtLeast(1) }.sorted()
        val widths = lines.map { it.width.coerceAtLeast(1) }.sorted()
        return heights[heights.size / 2] > widths[widths.size / 2] * 1.4f
    }

    /**
     * Pixels the background surface may be fitted through: excludes both primary/secondary ink and
     * a 2px halo around strong ink inside the ROI so anti-aliased edges and JPEG ringing never pull
     * the fitted paper darker or muddy.
     */
    private fun buildSampleMask(
        pixels: IntArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        paper: Int,
        primaryInk: Int,
        secondaryInk: Int,
    ): ByteArray {
        val samples = ByteArray(pixels.size)
        if (Colors.distance(paper, primaryInk) < 28f &&
            (secondaryInk == 0 || Colors.distance(paper, secondaryInk) < 28f)
        ) {
            java.util.Arrays.fill(samples, 1)
            return samples
        }
        var kept = 0
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val paperDist = Colors.distance(pixel, paper)
            val nearPrimary = Colors.distance(pixel, primaryInk) <= minOf(64f, paperDist) ||
                Colors.isOnColorAxis(pixel, paper, primaryInk, residualLimit = 52f, minBlend = 0.25f)
            val nearSecondary = secondaryInk != 0 && (
                Colors.distance(pixel, secondaryInk) <= minOf(64f, paperDist) ||
                    Colors.isOnColorAxis(pixel, paper, secondaryInk, residualLimit = 52f, minBlend = 0.25f)
                )
            val strongInRoi = roi[index].toInt() != 0 && paperDist > 38f &&
                (nearPrimary || nearSecondary || Colors.saturation(pixel) <= 45)
            if (!nearPrimary && !nearSecondary && !strongInRoi) {
                kept++
            } else {
                samples[index] = 1
            }
        }
        if (kept > pixels.size / 10) {
            val dilated = samples.copyOf()
            Morphology.dilateOctagonal(dilated, width, height, 2)
            var dilatedKept = 0
            for (value in dilated) if (value.toInt() == 0) dilatedKept++
            if (dilatedKept >= maxOf(24, pixels.size / 12)) {
                return dilated
            }
        }
        if (kept < pixels.size / 20) {
            for (index in pixels.indices) {
                samples[index] = if (Colors.distance(pixels[index], paper) <= 58f) 0 else 1
            }
        }
        return samples
    }

    /**
     * Estimates the bubble paper colour. Prefers the immediate collar around the line boxes inside
     * the crop when it forms a coherent background (avoiding sampling outside a small bubble onto
     * a dark panel border), falling back to the outer context ring when lines fill the crop.
     */
    private fun estimatePaperColor(
        image: ArgbImage,
        cropPixels: IntArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        bounds: RectI,
        contextRect: RectI,
        region: TextRegion,
        lineHeight: Int,
    ): Int {
        // The paper the letters sit on is the colour in the collar right around them: a bubble
        // filled dark has a dark collar and a light page has a light one. The collar is only
        // rejected when it reads as the lettering's own colour, which happens when the lines fill
        // the crop and there is no collar at all; then the outer ring is the better sample.
        val lineColour = dominantColourInside(cropPixels, roi)
        var radius = maxOf(4, lineHeight / 3)
        repeat(3) {
            val collar = dominantCollarColor(cropPixels, nearCollar(roi, width, height, radius))
            if (collar != null && collar.second >= 48 && collar.third >= 0.30f) {
                val acceptCloseCollar = lineColour == null ||
                    Colors.distance(collar.first, lineColour) > 40f ||
                    (collar.third >= 0.58f && hasContrastingInkInLines(cropPixels, width, height, bounds, region, collar.first))
                if (acceptCloseCollar) {
                    return collar.first
                }
                return dominantRingColor(image, contextRect)
            }
            radius *= 2
        }
        return dominantRingColor(image, contextRect)
    }

    private fun hasContrastingInkInLines(
        pixels: IntArray,
        width: Int,
        height: Int,
        bounds: RectI,
        region: TextRegion,
        paper: Int,
    ): Boolean {
        val boxes = region.eraseBoxes.ifEmpty { listOf(region.box) }
        var total = 0
        var contrasting = 0
        for (line in boxes) {
            val rect = line.intersection(bounds)?.translated(-bounds.left, -bounds.top) ?: continue
            for (y in rect.top until rect.bottom) {
                val row = y * width
                for (x in rect.left until rect.right) {
                    total++
                    if (Colors.distance(pixels[row + x], paper) > 48f) contrasting++
                }
            }
        }
        return total > 0 && contrasting * 10 >= total
    }

    private fun dominantColourInside(pixels: IntArray, roi: ByteArray): Int? {
        val counts = HashMap<Int, Int>()
        for (index in pixels.indices) {
            if (roi[index].toInt() == 0) continue
            val key = quantize(pixels[index])
            counts[key] = (counts[key] ?: 0) + 1
        }
        val key = bestBucketKey(counts) ?: return null
        return meanColorForKey(pixels, roi, key)
    }

    /**
     * Every pixel *further* than [radius] from the detected lines. Used as a skip mask, so the
     * paper colour is read from the collar right around the letters instead of across the crop.
     */
    private fun nearCollar(roi: ByteArray, width: Int, height: Int, radius: Int): ByteArray {
        val collar = ByteArray(roi.size) { 1 }
        val queue = IntArray(width * height)
        var head = 0
        var tail = 0
        for (index in roi.indices) {
            if (roi[index].toInt() == 0) continue
            collar[index] = 0
            queue[tail++] = index
        }
        repeat(radius) {
            val level = tail - head
            if (level <= 0) return collar
            repeat(level) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                if (x > 0 && collar[index - 1].toInt() != 0) {
                    collar[index - 1] = 0
                    queue[tail++] = index - 1
                }
                if (x + 1 < width && collar[index + 1].toInt() != 0) {
                    collar[index + 1] = 0
                    queue[tail++] = index + 1
                }
                if (y > 0 && collar[index - width].toInt() != 0) {
                    collar[index - width] = 0
                    queue[tail++] = index - width
                }
                if (y + 1 < height && collar[index + width].toInt() != 0) {
                    collar[index + width] = 0
                    queue[tail++] = index + width
                }
            }
        }
        // The lines themselves are never paper: only the ring around them is sampled.
        for (index in roi.indices) if (roi[index].toInt() != 0) collar[index] = 1
        return collar
    }

    private fun dominantCollarColor(
        pixels: IntArray,
        roi: ByteArray,
    ): Triple<Int, Int, Float>? {
        val counts = HashMap<Int, Int>()
        var total = 0
        for (index in pixels.indices) {
            if (roi[index].toInt() != 0) continue
            val pixel = pixels[index]
            val key = quantize(pixel)
            counts[key] = (counts[key] ?: 0) + 1
            total++
        }
        if (total < 24) return null
        val bestKey = bestBucketKey(counts) ?: return null
        val bestCount = counts[bestKey] ?: 0
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0
        for (index in pixels.indices) {
            if (roi[index].toInt() != 0) continue
            val pixel = pixels[index]
            if (quantize(pixel) != bestKey) continue
            r += Colors.red(pixel)
            g += Colors.green(pixel)
            b += Colors.blue(pixel)
            n++
        }
        if (n == 0) return null
        val color = Colors.opaque((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
        return Triple(color, total, bestCount.toFloat() / total.toFloat())
    }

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
        val bestKey = bestBucketKey(counts) ?: return Colors.opaque(255, 255, 255)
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

    private fun bestBucketKey(counts: Map<Int, Int>): Int? {
        var bestKey = 0
        var bestCount = -1
        for ((key, count) in counts) {
            if (count > bestCount) {
                bestCount = count
                bestKey = key
            }
        }
        return if (bestCount < 0) null else bestKey
    }

    private fun quantize(argb: Int): Int {
        val r = Colors.red(argb) shr 4
        val g = Colors.green(argb) shr 4
        val b = Colors.blue(argb) shr 4
        return (r shl 8) or (g shl 4) or b
    }

    /**
     * Estimates the primary ink colour and an optional secondary colour (e.g. a stroke outline or
     * drop shadow around light text, or a contrasting second text colour).
     */
    private fun estimateInkColors(
        pixels: IntArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        paper: Int,
        tolerance: Float,
        lines: List<RectI>,
        lineHeight: Int,
    ): InkEstimate {
        val counts = HashMap<Int, Int>()
        for (index in pixels.indices) {
            if (roi[index].toInt() == 0) continue
            val pixel = pixels[index]
            if (Colors.distance(pixel, paper) < tolerance * 1.15f) continue
            val key = quantize(pixel)
            counts[key] = (counts[key] ?: 0) + 1
        }
        if (counts.isEmpty()) {
            val fallback = if (Colors.isDark(paper)) Colors.opaque(255, 255, 255) else Colors.opaque(0, 0, 0)
            return InkEstimate(fallback, 0)
        }
        val bestKey = dominantInkKey(counts, pixels, roi, width, height, lines, lineHeight)
            ?: return InkEstimate(Colors.opaque(0, 0, 0), 0)
        val primaryCount = counts[bestKey] ?: 0
        val rim = meanColorForKey(pixels, roi, bestKey) ?: Colors.opaque(0, 0, 0)
        // A stroke two pixels wide carries no pure pixel: every pixel on it is a blend of the ink and
        // the paper, the blends outnumber the core, and the cluster's mean is the colour of the
        // lettering's own anti-aliased rim. Where the chosen cluster is that thin and a deeper colour
        // of the same ink sits inside it, the core is the ink.
        val primary = inkCore(pixels, roi, width, height, paper, rim) ?: rim
        // Look for a secondary ink cluster (e.g., black outline around white letters).
        val secCounts = HashMap<Int, Int>()
        for (index in pixels.indices) {
            if (roi[index].toInt() == 0) continue
            val pixel = pixels[index]
            if (Colors.distance(pixel, paper) < tolerance * 1.15f) continue
            if (Colors.distance(pixel, primary) < 48f) continue
            if (Colors.isOnColorAxis(pixel, paper, primary, residualLimit = 36f, minBlend = 0.05f)) continue
            val key = quantize(pixel)
            secCounts[key] = (secCounts[key] ?: 0) + 1
        }
        val secKey = bestBucketKey(secCounts)
        if (secKey == null) return InkEstimate(primary, 0)
        val secCount = secCounts[secKey] ?: 0
        if (secCount < maxOf(8, primaryCount / 12)) return InkEstimate(primary, 0)
        val secColor = meanColorForKey(pixels, roi, secKey) ?: return InkEstimate(primary, 0)
        // A colour that hugs the primary ink is the lettering's own outline or drop shadow, never
        // the ground it is set on: a tone or a hatch runs under the whole line and does not follow
        // every stroke, so the pattern test cannot judge those. Only a colour that is *not* beside
        // the ink can be the pattern, and the ring has to be masked with the glyph it belongs to.
        val wrapsInk = isAdjacentToColor(pixels, roi, width, height, secKey, primary)
        var roiPixels = 0
        for (index in roi.indices) if (roi[index].toInt() != 0) roiPixels++
        // A second paper tone, a painted band, the far half of a split background: the same ground
        // test that keeps the primary off the ground has to run on the second colour, or a paper
        // that changes tone halfway through the box is taken for a second ink and erased.
        if (isCollarGround(pixels, roi, width, height, lines, lineHeight, secColor, roiPixels)) {
            return InkEstimate(primary, 0)
        }
        if (!wrapsInk && isPatternAroundEveryLine(pixels, width, height, lines, lineHeight, secColor)) {
            return InkEstimate(primary, 0)
        }

        // Accept if large enough to be a second text colour, wraps around primary ink (outline),
        // or sits on the same horizontal text rows (inline highlighted word like pink "SPRINT").
        if (secCount * 3 >= primaryCount ||
            wrapsInk ||
            (secCount >= maxOf(12, primaryCount / 10) && isAlignedWithPrimaryRows(pixels, roi, width, height, secKey, primary))
        ) {
            return InkEstimate(primary, secColor)
        }
        return InkEstimate(primary, 0)
    }

    /**
     * The colour a thin cluster was blended from, when the cluster is only the anti-aliased rim.
     *
     * A stroke two pixels wide carries no pure pixel: the rasteriser writes it as a dark core plus
     * two lighter rims, and the rims hold more pixels than the core. The cluster that wins the count
     * is then the rim, and the lettering is measured — and the fill painted — in a mid grey that is
     * on the page nowhere. The rim of a real stroke surrounds a deeper colour of the same ink; the
     * rim of a hatch, a shadow or a painted edge does not.
     */
    private fun inkCore(
        pixels: IntArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        paper: Int,
        rim: Int,
    ): Int? {
        val rimDistance = Colors.distance(rim, paper)
        if (rimDistance < INK_CORE_MIN_RIM) return null
        val onRim = BooleanArray(width * height)
        var rimCount = 0
        for (index in pixels.indices) {
            if (roi[index].toInt() == 0) continue
            if (Colors.distance(pixels[index], rim) > INK_CORE_MATCH) continue
            onRim[index] = true
            rimCount++
        }
        if (rimCount < INK_CORE_MIN_PIXELS) return null
        // Thin: a stroke two pixels wide has no pixel whose four neighbours are all on it.
        var solid = 0
        for (index in pixels.indices) {
            if (!onRim[index]) continue
            val x = index % width
            val y = index / width
            if (x == 0 || y == 0 || x == width - 1 || y == height - 1) continue
            if (onRim[index - 1] && onRim[index + 1] && onRim[index - width] && onRim[index + width]) solid++
        }
        if (solid * 8 > rimCount) return null
        var red = 0L
        var green = 0L
        var blue = 0L
        var count = 0
        for (index in pixels.indices) {
            if (!onRim[index]) continue
            val x = index % width
            val y = index / width
            for (dy in -1..1) {
                val ny = y + dy
                if (ny < 0 || ny >= height) continue
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    if (nx < 0 || nx >= width) continue
                    val neighbour = ny * width + nx
                    if (onRim[neighbour]) continue
                    if (roi[neighbour].toInt() == 0) continue
                    val pixel = pixels[neighbour]
                    if (!isDeeperOnAxis(pixel, paper, rim)) continue
                    red += Colors.red(pixel)
                    green += Colors.green(pixel)
                    blue += Colors.blue(pixel)
                    count++
                }
            }
        }
        if (count < INK_CORE_MIN_PIXELS) return null
        return Colors.opaque((red / count).toInt(), (green / count).toInt(), (blue / count).toInt())
    }

    /** Whether [pixel] lies past [rim] on the line from [paper] through [rim]: the same ink, deeper. */
    private fun isDeeperOnAxis(pixel: Int, paper: Int, rim: Int): Boolean {
        val dr = (Colors.red(rim) - Colors.red(paper)).toFloat()
        val dg = (Colors.green(rim) - Colors.green(paper)).toFloat()
        val db = (Colors.blue(rim) - Colors.blue(paper)).toFloat()
        val length = dr * dr + dg * dg + db * db
        if (length < 1f) return false
        val pr = (Colors.red(pixel) - Colors.red(paper)).toFloat()
        val pg = (Colors.green(pixel) - Colors.green(paper)).toFloat()
        val pb = (Colors.blue(pixel) - Colors.blue(paper)).toFloat()
        val along = (pr * dr + pg * dg + pb * db) / length
        if (along <= INK_CORE_DEEPER) return false
        val er = pr - dr * along
        val eg = pg - dg * along
        val eb = pb - db * along
        return er * er + eg * eg + eb * eb <= INK_CORE_AXIS * INK_CORE_AXIS
    }

    /**
     * The ink colour among the box's off-paper clusters.
     *
     * The most common one is not automatically the ink. A screentone, a hatch or a painted band
     * fills more of the line box than the letters do — a caption set over tone has dots under
     * every letter — and taking that colour for the ink turns the whole pattern into lettering:
     * the mask covers the box, the fill paints a rectangle over the artist's texture and the
     * reader sees a smooth patch where the tone used to be. [isPatternAroundEveryLine] tells the
     * two apart, and the ink is the largest cluster that is not the pattern.
     */
    private fun dominantInkKey(
        counts: Map<Int, Int>,
        pixels: IntArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        lines: List<RectI>,
        lineHeight: Int,
    ): Int? {
        var roiPixels = 0
        for (index in roi.indices) if (roi[index].toInt() != 0) roiPixels++
        val candidates = counts.entries.sortedByDescending { it.value }
        for (entry in candidates.take(MAX_INK_CANDIDATES)) {
            val color = meanColorForKey(pixels, roi, entry.key) ?: continue
            if (isCollarGround(pixels, roi, width, height, lines, lineHeight, color, roiPixels)) continue
            if (!isPatternAroundEveryLine(pixels, width, height, lines, lineHeight, color)) return entry.key
        }
        return bestBucketKey(counts)
    }

    private fun insideAnyLine(x: Int, y: Int, lines: List<RectI>): Boolean {
        for (line in lines) {
            if (x >= line.left && x < line.right && y >= line.top && y < line.bottom) return true
        }
        return false
    }

    /**
     * Whether [color] is the ground a line is set on, judged by how much of the box it fills.
     *
     * A paper split into two tones, a painted band, a panel behind a caption: the ground covers a
     * large share of the box and still runs in the strip beside the line. Lettering does neither —
     * glyphs fill a fraction of their box and stop at its edge — so a colour that owns a big share
     * *and* reaches the collar is the ground, whatever shape it makes out there.
     */
    private fun isCollarGround(
        pixels: IntArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        lines: List<RectI>,
        lineHeight: Int,
        color: Int,
        roiPixels: Int,
    ): Boolean {
        if (roiPixels <= 0) return false
        // Count by colour distance, not by the quantised bucket: one flat ground can be split across
        // several buckets by its own noise, and each bucket alone would look too small to be it.
        var count = 0
        for (index in roi.indices) {
            if (roi[index].toInt() == 0) continue
            if (Colors.distance(pixels[index], color) <= COLOR_MATCH_DISTANCE) count++
        }
        if (count < roiPixels * GROUND_SHARE) return false
        val band = maxOf(4, lineHeight / 3)
        for (line in lines) {
            val outer = RectI(line.left - band, line.top - band, line.right + band, line.bottom + band)
                .intersection(RectI(0, 0, width, height)) ?: continue
            var total = 0
            var matches = 0
            for (y in outer.top until outer.bottom) {
                val row = y * width
                for (x in outer.left until outer.right) {
                    // Adjacent lines of a tightly set bubble reach into this collar; they are
                    // lettering, not the ground the line is set on.
                    if (insideAnyLine(x, y, lines)) continue
                    total++
                    if (Colors.distance(pixels[row + x], color) <= COLOR_MATCH_DISTANCE) matches++
                }
            }
            if (total < 24) continue
            if (matches.toFloat() / total >= PATTERN_COLLAR_DENSITY) return true
        }
        return false
    }

    /**
     * Whether [color] is the pattern a line is set on rather than its lettering.
     *
     * A pattern is drawn under the whole bubble, so the strip just outside a line box carries it:
     * a screentone, a hatch, a stippled panel. Lettering is confined to its line box, so the same
     * colour is absent from that strip — except when the strip is the page itself, which happens
     * for a line that sits near the page's edge.
     *
     * Density alone cannot tell those apart: a big white page beside the line covers the strip more
     * than the tone does. What separates them is the shape the colour makes out there. A page is one
     * solid piece that fills its own bounds; a tone is many small pieces, and a hatch is a thin
     * lattice that fills a fraction of the area it spans. The test runs on the strip of *every* line
     * and requires all of them, so a region spanning two grounds is decided by the line whose own
     * collar is the colour in question.
     */
    private fun isPatternAroundEveryLine(
        pixels: IntArray,
        width: Int,
        height: Int,
        lines: List<RectI>,
        lineHeight: Int,
        color: Int,
    ): Boolean {
        if (lines.isEmpty()) return false
        val band = maxOf(4, lineHeight / 3)
        var tested = 0
        for (line in lines) {
            val outer = RectI(
                line.left - band,
                line.top - band,
                line.right + band,
                line.bottom + band,
            ).intersection(RectI(0, 0, width, height)) ?: continue
            var total = 0
            var left = Int.MAX_VALUE
            var top = Int.MAX_VALUE
            var right = -1
            var bottom = -1
            var matches = 0
            for (y in outer.top until outer.bottom) {
                val row = y * width
                for (x in outer.left until outer.right) {
                    if (insideAnyLine(x, y, lines)) continue
                    total++
                    if (Colors.distance(pixels[row + x], color) > COLOR_MATCH_DISTANCE) continue
                    matches++
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
            if (total < 24) continue
            tested++
            if (matches.toFloat() / total < PATTERN_COLLAR_DENSITY) return false
            // What shape does the colour make out there? A page fills its bounds in one piece; a tone
            // is scattered into many small pieces; a hatch spans the strip and fills a fraction of it.
            val area = (right - left + 1).toLong() * (bottom - top + 1).toLong()
            val fill = matches.toFloat() / area.coerceAtLeast(1L)
            val pieces = piecesAround(pixels, width, outer, lines, color)
            val patternShape = fill < PATTERN_FILL_LIMIT ||
                (pieces.count >= 4 && pieces.largest * 10 < matches * 6)
            if (!patternShape) return false
        }
        return tested > 0
    }

    private class Pieces(val count: Int, val largest: Int)

    /** Connected pieces of [color] in the strip around [line], inside [outer]. */
    private fun piecesAround(
        pixels: IntArray,
        width: Int,
        outer: RectI,
        lines: List<RectI>,
        color: Int,
    ): Pieces {
        val boxWidth = outer.width
        val boxHeight = outer.height
        val match = BooleanArray(boxWidth * boxHeight)
        for (y in 0 until boxHeight) {
            val pageY = outer.top + y
            for (x in 0 until boxWidth) {
                val pageX = outer.left + x
                if (insideAnyLine(pageX, pageY, lines)) continue
                if (Colors.distance(pixels[pageY * width + pageX], color) > COLOR_MATCH_DISTANCE) continue
                match[y * boxWidth + x] = true
            }
        }
        val seen = BooleanArray(match.size)
        val queue = IntArray(match.size)
        var count = 0
        var largest = 0
        for (start in match.indices) {
            if (!match[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            while (head < tail) {
                val index = queue[head++]
                val x = index % boxWidth
                val y = index / boxWidth
                if (x > 0 && match[index - 1] && !seen[index - 1]) {
                    seen[index - 1] = true
                    queue[tail++] = index - 1
                }
                if (x + 1 < boxWidth && match[index + 1] && !seen[index + 1]) {
                    seen[index + 1] = true
                    queue[tail++] = index + 1
                }
                if (y > 0 && match[index - boxWidth] && !seen[index - boxWidth]) {
                    seen[index - boxWidth] = true
                    queue[tail++] = index - boxWidth
                }
                if (y + 1 < boxHeight && match[index + boxWidth] && !seen[index + boxWidth]) {
                    seen[index + boxWidth] = true
                    queue[tail++] = index + boxWidth
                }
            }
            count++
            if (tail > largest) largest = tail
        }
        return Pieces(count, largest)
    }

    private fun isAlignedWithPrimaryRows(
        pixels: IntArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        targetKey: Int,
        primaryInk: Int,
    ): Boolean {
        val primaryRows = BooleanArray(height)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val idx = rowOffset + x
                if (roi[idx].toInt() != 0 && Colors.distance(pixels[idx], primaryInk) <= 48f) {
                    primaryRows[y] = true
                    break
                }
            }
        }
        var total = 0
        var aligned = 0
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val idx = rowOffset + x
                if (roi[idx].toInt() == 0) continue
                if (quantize(pixels[idx]) != targetKey) continue
                total++
                if (primaryRows[y]) aligned++
            }
        }
        return total > 0 && aligned * 10 >= total * 6
    }

    private fun hasSecondaryBackgroundInCollar(pixels: IntArray, roi: ByteArray, paper: Int): Boolean {
        var collarTotal = 0
        var offPaper = 0
        for (index in pixels.indices) {
            if (roi[index].toInt() != 0) continue
            collarTotal++
            if (Colors.distance(pixels[index], paper) >= 42f) offPaper++
        }
        return collarTotal >= 24 && offPaper * 100 >= collarTotal * 18
    }

    private fun meanColorForKey(pixels: IntArray, roi: ByteArray, targetKey: Int): Int? {
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0
        for (index in pixels.indices) {
            if (roi[index].toInt() == 0) continue
            val pixel = pixels[index]
            if (quantize(pixel) != targetKey) continue
            r += Colors.red(pixel)
            g += Colors.green(pixel)
            b += Colors.blue(pixel)
            n++
        }
        if (n == 0) return null
        return Colors.opaque((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    private fun isAdjacentToColor(
        pixels: IntArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        targetKey: Int,
        primaryInk: Int,
    ): Boolean {
        var total = 0
        var adjacent = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (roi[index].toInt() == 0) continue
                if (quantize(pixels[index]) != targetKey) continue
                total++
                var found = false
                val yFrom = maxOf(0, y - 3)
                val yTo = minOf(height - 1, y + 3)
                val xFrom = maxOf(0, x - 3)
                val xTo = minOf(width - 1, x + 3)
                var ny = yFrom
                while (ny <= yTo && !found) {
                    val rowOffset = ny * width
                    var nx = xFrom
                    while (nx <= xTo) {
                        if (Colors.distance(pixels[rowOffset + nx], primaryInk) <= 48f) {
                            found = true
                            break
                        }
                        nx++
                    }
                    ny++
                }
                if (found) adjacent++
            }
        }
        return total > 0 && adjacent * 10 >= total * 3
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
