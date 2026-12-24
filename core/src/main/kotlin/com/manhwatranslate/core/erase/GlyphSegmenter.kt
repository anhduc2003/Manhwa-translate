package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.Colors
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the actual lettering pixels in a region instead of trusting the box OCR reported.
 *
 * The whole area is compared against the fitted bubble surface, so a gradient or a tinted bubble
 * does not read as ink. Everything that stands out is split into connected components; a component
 * is lettering when it is seeded by ink inside a detected line, when its colour matches one of the
 * ink colours measured on the page (up to four now: a caption can carry black, white and a colour
 * in the same region), and when its shape is glyph-sized rather than the shape of a bubble border,
 * a tail or a piece of background art. Components that pass are followed out of the line box, so a
 * stroke drawn past the box OCR reported is erased with the rest of its letter; components that
 * fail — the arc of the bubble outline a wide box happened to include, a drawing that matches the
 * ink colour — are left untouched.
 *
 * The result is then grown one or two pixels along the anti-aliased ramp toward the paper, and
 * enclosed holes smaller than a stroke are filled, so the mask is the glyph plus its edge and
 * nothing else.
 */
class GlyphSegmenter(private val options: Options = Options()) {

    data class Options(
        /** Ink must stand this far off the fitted paper, on top of a multiple of the paper's own grain. */
        val minThreshold: Float = 14f,
        val textureFactor: Float = 3f,
        val maxThreshold: Float = 120f,
        /** How far off the paper an anti-aliased edge may sit and still count as the glyph's edge. */
        val haloThreshold: Float = 7f,
        val haloSteps: Int = 2,
        /** Ink colours a region may carry before the rest are treated as artwork. */
        val maxInks: Int = 4,
        /** A colour covering more of the collar than this is paper, not ink. */
        val collarShareLimit: Float = 0.22f,
        /**
         * Share of the strong pixels a colour cluster needs before it counts as an ink. Lettering
         * drawn with a gradient — a shout filled dark at the top and gold at the bottom — spreads
         * across many buckets, and none of them is large; asking for four percent kept the two
         * darkest and left the rest of every stroke without a seed, so those letters were never
         * erased. A little over one percent reaches the whole gradient.
         */
        val inkClusterShare: Float = 0.012f,
        /** Share of a further ink's pixels that have to touch an already accepted ink. */
        val inkTouchShare: Float = 0.30f,
        val inkClusterDistance: Float = 40f,
        val seedTolerance: Float = 56f,
        /** A component may be this many times the region's own ink before it is read as artwork. */
        val areaCapFactor: Float = 3.5f,
        val minAreaCap: Int = 900,
        /** A glyph is at most this many line heights tall; a bubble border arc is taller. */
        val maxGlyphHeightLines: Float = 1.65f,
        /** And at most this many line heights wide, which a caption row of letters still fits. */
        val maxGlyphWidthLines: Float = 1.4f,
        /** How far outside its line a glyph may reach, as a multiple of the line height. */
        val corridorFactor: Float = 0.8f,
        val minCorridorPx: Int = 8,
        /** Holes inside a glyph smaller than this are filled. */
        val holeFillMax: Int = 64,
        /**
         * How far from a tight ink pixel lettering may sit when it is tangled with a pattern.
         *
         * A component mostly made of something other than ink — a screentone, a hatch, a drawing the
         * letters are set over — is accepted only this close to its own ink, so the mask follows the
         * strokes instead of covering their box. A stroke's anti-aliased edge and a glow or shadow
         * around it are inside this reach; the pattern beyond it is not.
         */
        val sparseReachFactor: Float = 0.25f,
        val minSparseReachPx: Int = 4,
    )

    private companion object {
        /** How far off the paper a grown pixel must sit before it is looked at as foreign. */
        const val FOREIGN_DISTANCE = 52f

        /** And it crosses each row it passes fewer times than a row of letters does. */
        const val WALL_RUNS_PER_ROW = 2.2f

        /** And it is thinner than a glyph: a wide block of colour is a letter, not a border. */
        const val WALL_THICKNESS_FACTOR = 0.4f

        /** Share of its own pixels a component has to carry in the region's ink to be lettering. */
        const val MIN_INK_SHARE = 0.34f

        /**
         * Stroke-body ink pixels a component needs before its ink-poor remains may be taken as
         * lettering. A letter has hundreds; the anti-aliased ledge where a pattern meets its own
         * edge, or the rim of a bubble outline, is one pixel thick and has none.
         */
        const val MIN_SPARSE_BODY = 24

        /** Smallest stroke body that counts as one letter's own: a few pixels of solid ink. */
        const val MIN_LETTER_BODY = 6

    }

    data class Result(
        val mask: ByteArray,
        /** Ink colours actually found, primary first. */
        val inks: List<Int>,
        val marked: Int,
        /**
         * Strong pixels that were judged to be artwork rather than lettering. The eraser must never
         * paint over these, whatever the mask says: this is where a bubble wall, a tail or a drawing
         * inside a wide box is kept.
         */
        val notLettering: ByteArray,
        /** The container the lettering sits in, when one was found; see [Frame]. */
        val frame: Frame? = null,
    )

    /**
     * The container around the lettering, as pixel maps over the same crop the mask is measured on.
     *
     * The outline is the thin, long stroke the acceptance rules already refuse to erase; the
     * interior is everything enclosed by it. A caller that needs to place or bound text inside a
     * bubble can use [interior] instead of approximating the bubble with a fitted ellipse, and can
     * use [ring] to stay off the border.
     */
    data class Frame(
        /** Outline pixels: a bubble border, a panel edge or a tail. Never paint over these. */
        val ring: ByteArray,
        /** Pixels enclosed by the ring, minus the outline itself and minus the lettering. */
        val interior: ByteArray,
        /** Bounds of [ring] in crop coordinates, or null when no outline was found. */
        val ringBounds: com.manhwatranslate.core.geometry.RectI?,
        /** Bounds of [interior] in crop coordinates, or null when nothing is enclosed. */
        val interiorBounds: com.manhwatranslate.core.geometry.RectI?,
        /**
         * True when the enclosed area leaks to the edge of the crop, which means the text sits in
         * an open panel rather than a closed container, and [interior] is a local bound only.
         *
         * A caller laying text out inside a container must read this: `openToEdge = true` means
         * [interior] and [interiorBounds] are a bound local to this crop and **not** the container's
         * extent, so they must not be treated as closed — the container continues past the crop. A
         * layout that needs a closed shape has to fall back to its own bound in that case.
         */
        val openToEdge: Boolean,
    )

    /** A pixel that may belong to a glyph, and how far it stands off the paper. */
    private class Field(
        val inkness: FloatArray,
        val strong: BooleanArray,
        val threshold: Float,
    )

    fun segment(
        pixels: IntArray,
        width: Int,
        height: Int,
        roi: ByteArray,
        corridor: BooleanArray,
        paper: Int,
        surface: BackgroundSurface?,
        texture: Float,
        lineHeight: Float,
        primaryInk: Int,
        secondaryInk: Int,
        /**
         * Set when the caller has already established that the region carries one ink colour and
         * nothing else. Clustering the strong pixels then cannot produce a second ink, so the pass
         * is skipped; the primary ink the caller measured is used as is.
         */
        assumeSingleInk: Boolean = false,
    ): Result? {
        val size = width * height
        val threshold = (texture * options.textureFactor + options.minThreshold).coerceAtMost(options.maxThreshold)
        val inkness = FloatArray(size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                val background = surface?.argbAt(x, y) ?: paper
                inkness[index] = Colors.distance(pixels[index], background)
            }
        }
        val rough = BooleanArray(size) { inkness[it] > threshold }

        val inks = if (assumeSingleInk && secondaryInk == 0) {
            listOf(primaryInk)
        } else {
            estimateInks(pixels, rough, roi, width, height, primaryInk, secondaryInk)
        }
        if (inks.isEmpty()) return null

        // Standing out from the fitted paper is not enough on a background the fit could not
        // explain: a split bubble, or text over art, would merge every off-paper pixel of the
        // region into one blob with the letters. So a glyph pixel must also carry one of the ink
        // colours, or sit on the paper-to-ink ramp that anti-aliasing and compression follow.
        val strong = BooleanArray(size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (!rough[index]) continue
                val background = surface?.argbAt(x, y) ?: paper
                strong[index] = isInkPlausible(pixels[index], background, inks)
            }
        }

        // How deep inside a stroke each ink pixel sits: 1 on the anti-aliased rim, 2 and more in the
        // body. A glyph stroke is several pixels thick and carries a body; the ledge where a pattern
        // meets its own edge, an outline's rim or a hatch line is one or two pixels and carries none,
        // which is what keeps the sparse rule below off the artist's artwork.
        val inkDepth = IntArray(size)
        for (index in 0 until size) {
            if (!strong[index]) continue
            val x = index % width
            val y = index / width
            val background = surface?.argbAt(x, y) ?: paper
            if (matchesAnyInk(pixels[index], inkness[index], background, inks)) inkDepth[index] = 3
        }
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val index = row + x
                if (inkDepth[index] == 0) continue
                var limit = 3
                if (x > 0) limit = minOf(limit, inkDepth[index - 1] + 1)
                if (x + 1 < width) limit = minOf(limit, inkDepth[index + 1] + 1)
                if (y > 0) limit = minOf(limit, inkDepth[index - width] + 1)
                if (y + 1 < height) limit = minOf(limit, inkDepth[index + width] + 1)
                if (limit < inkDepth[index]) inkDepth[index] = limit
            }
        }
        for (y in height - 1 downTo 0) {
            val row = y * width
            for (x in width - 1 downTo 0) {
                val index = row + x
                if (inkDepth[index] == 0) continue
                var limit = inkDepth[index]
                if (x > 0) limit = minOf(limit, inkDepth[index - 1] + 1)
                if (x + 1 < width) limit = minOf(limit, inkDepth[index + 1] + 1)
                if (y > 0) limit = minOf(limit, inkDepth[index - width] + 1)
                if (y + 1 < height) limit = minOf(limit, inkDepth[index + width] + 1)
                inkDepth[index] = limit
            }
        }
        val inkBody = BooleanArray(size) { inkDepth[it] >= 2 }

        var roiStrong = 0
        for (index in 0 until size) if (strong[index] && roi[index].toInt() != 0) roiStrong++
        if (roiStrong == 0) return null
        val areaCap = max(options.minAreaCap, (roiStrong * options.areaCapFactor).toInt())
        val glyphHeight = max(8f, lineHeight * options.maxGlyphHeightLines)
        val glyphWidth = max(8f, lineHeight * options.maxGlyphWidthLines)
        // A stroke's body only counts as lettering when it is letter-sized: a wall, an outline or a
        // hatch line has a body too, but its body runs the length of the bubble rather than fitting
        // a glyph, and masking it is what eats the artist's border.
        val sparseSeed = letterSizedBodies(inkBody, width, height, glyphWidth, glyphHeight)

        val labels = IntArray(size)
        java.util.Arrays.fill(labels, -1)
        val componentArea = ArrayList<Int>()
        val componentLeft = ArrayList<Int>()
        val componentTop = ArrayList<Int>()
        val componentRight = ArrayList<Int>()
        val componentBottom = ArrayList<Int>()
        val componentSeeds = ArrayList<Int>()
        val componentInk = ArrayList<Int>()
        val componentBody = ArrayList<Int>()
        val queue = IntArray(size)

        for (start in 0 until size) {
            if (!strong[start] || labels[start] >= 0) continue
            val id = componentArea.size
            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = id
            var area = 0
            var left = width
            var top = height
            var right = -1
            var bottom = -1
            var seeds = 0
            var inkPixels = 0
            var bodyPixels = 0
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                area++
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                val pixel = pixels[index]
                val background = surface?.argbAt(x, y) ?: paper
                if (matchesAnyInk(pixel, inkness[index], background, inks)) inkPixels++
                if (sparseSeed[index]) bodyPixels++
                if (roi[index].toInt() != 0 && isSeed(pixel, inks, background)) seeds++
                if (x > 0) {
                    val neighbour = index - 1
                    if (strong[neighbour] && labels[neighbour] < 0) {
                        labels[neighbour] = id
                        queue[tail++] = neighbour
                    }
                }
                if (x + 1 < width) {
                    val neighbour = index + 1
                    if (strong[neighbour] && labels[neighbour] < 0) {
                        labels[neighbour] = id
                        queue[tail++] = neighbour
                    }
                }
                if (y > 0) {
                    val neighbour = index - width
                    if (strong[neighbour] && labels[neighbour] < 0) {
                        labels[neighbour] = id
                        queue[tail++] = neighbour
                    }
                }
                if (y + 1 < height) {
                    val neighbour = index + width
                    if (strong[neighbour] && labels[neighbour] < 0) {
                        labels[neighbour] = id
                        queue[tail++] = neighbour
                    }
                }
            }
            componentArea += area
            componentLeft += left
            componentTop += top
            componentRight += right
            componentBottom += bottom
            componentSeeds += seeds
            componentInk += inkPixels
            componentBody += bodyPixels
        }

        // Horizontal runs per occupied row separates lettering from a border stroke: a wall arc
        // crosses each row it passes once, while a row of letters, and a stack of lines that touch,
        // cross it many times.
        val runsPerRow = FloatArray(componentArea.size)
        for (y in 0 until height) {
            var runId = -1
            var inRun = false
            for (x in 0 until width) {
                val id = labels[y * width + x]
                if (id < 0) {
                    inRun = false
                    continue
                }
                if (!inRun || id != runId) {
                    runsPerRow[id] += 1f
                    runId = id
                    inRun = true
                }
            }
        }
        for (id in runsPerRow.indices) {
            val extent = maxOf(
                componentBottom[id] - componentTop[id] + 1,
                componentRight[id] - componentLeft[id] + 1,
            )
            runsPerRow[id] = if (extent <= 0) 0f else runsPerRow[id] / extent
        }

        val accepted = BooleanArray(componentArea.size)
        val isWall = BooleanArray(componentArea.size)
        // Components mostly made of something other than ink, whose own lettering is still inside
        // them; only the part within reach of that lettering is masked.
        val sparse = BooleanArray(componentArea.size)
        var acceptedAny = false
        for (id in componentArea.indices) {
            val area = componentArea[id]
            if (area <= 0) continue
            if (componentSeeds[id] <= 0) continue
            val roiShare = insideRoi(id, labels, roi, width)
            if (area > areaCap && roiShare < 0.55f) continue
            if (area > areaCap * 2 && roiShare < 0.72f) continue
            val boxHeight = componentBottom[id] - componentTop[id] + 1
            val boxWidth = componentRight[id] - componentLeft[id] + 1
            // Lettering whose lines touch merges into one tall component, so height alone cannot
            // disqualify it. What is not lettering is a blob that is both far larger than a glyph
            // in every direction and mostly outside the detected lines: a drawing, a border, a tail.
            if (boxHeight > glyphHeight * 2f && boxWidth > glyphWidth * 2f && roiShare < 0.35f) {
                continue
            }
            // A container wall: a thin stroke far longer than a glyph that crosses each row once,
            // and that reaches well past the text it sits beside. A wide solid glyph block also
            // spans one run per row, so thickness has to agree too, and so does the reach.
            val extends = maxOf(boxHeight, boxWidth).toFloat()
            val meanWidth = area / extends
            // A wall can run alongside the text without reaching far past the expanded ROI: the
            // ROI reaches half a line height past the box so punctuation outside OCR's box is
            // still seeded, and a bubble border a few pixels beyond the text then picks up seeds
            // of its own. A thin stroke longer than a glyph that is mostly outside the ROI is the
            // artist's outline, not a letter, even when its bbox overlaps the ROI's slack.
            val mostlyOutsideRoi = componentSeeds[id] * 2 < area
            if (extends > glyphHeight &&
                meanWidth < lineHeight * WALL_THICKNESS_FACTOR &&
                runsPerRow[id] < WALL_RUNS_PER_ROW &&
                (farFromText(componentLeft[id], componentTop[id], componentRight[id], componentBottom[id], roi, width, height) ||
                    mostlyOutsideRoi)
            ) {
                isWall[id] = true
                continue
            }
            // A border merged with the artwork behind it is too thick for the thin-wall test, but
            // it still carries no letter-sized body and only a few seeds from the ROI's slack.
            // A hatch or screentone has many runs per row and stays with the sparse rule below.
            if (mostlyOutsideRoi && runsPerRow[id] < WALL_RUNS_PER_ROW && extends > glyphHeight &&
                componentBody[id] == 0
            ) {
                continue
            }
            // The same border can pick up a small letter-sized body from the artwork it touches.
            // Once it is larger than a glyph and almost all of it lies outside the ROI, it is
            // artwork, not a line of text that OCR boxed short.
            if (mostlyOutsideRoi && runsPerRow[id] < WALL_RUNS_PER_ROW && extends > glyphHeight &&
                componentSeeds[id] * 4 < area
            ) {
                continue
            }
            // Lettering drawn with a glow or a drop shadow merges with its own halo into one
            // component, and the halo is not the ink colour: white letters on dark art measure
            // about two fifths ink. A third is the floor that still lets those strokes through
            // while a painted shape the ink test only clips keeps falling below it.
            if (componentInk[id] < area * MIN_INK_SHARE) {
                // Below that floor the component is mostly something else: a screentone lattice, a
                // hatch or a drawing the letters are set on, all of which the ink test clips and the
                // growth then bridges into a solid block over the box. The letters inside it are
                // still ink, and they are what has to go; the rest is the artist's texture and is
                // kept. Only the part of such a component within reach of tight ink is masked, so
                // the mask follows the strokes instead of covering their box.
                if (componentBody[id] < MIN_SPARSE_BODY) continue
                sparse[id] = true
                accepted[id] = true
                acceptedAny = true
                continue
            }
            accepted[id] = true
            acceptedAny = true
        }
        val sparseReach = max(options.minSparseReachPx, (lineHeight * options.sparseReachFactor).toInt())
        val inkReach = if (sparse.any { it }) {
            seedReach(pixels, width, height, inks, sparseReach, sparseSeed)
        } else {
            null
        }
        if (System.getProperty("glyph.debug") != null) {
            for (id in componentArea.indices) {
                println("DBG comp $id area=${componentArea[id]} seeds=${componentSeeds[id]} ink=${componentInk[id]} box=${componentLeft[id]},${componentTop[id]},${componentRight[id]},${componentBottom[id]} cap=$areaCap glyphH=$glyphHeight glyphW=$glyphWidth accepted=${accepted[id]}")
            }
        }
        if (System.getProperty("glyph.debug") != null) {
            for (id in componentArea.indices) {
                if (accepted[id]) continue
                println("DBG reject area=${componentArea[id]} seeds=${componentSeeds[id]} ink=${componentInk[id]} h=${componentBottom[id] - componentTop[id] + 1} w=${componentRight[id] - componentLeft[id] + 1} cap=$areaCap glyphH=$glyphHeight glyphW=$glyphWidth lineHeight=$lineHeight")
            }
            println("DBG inks=$inks accepted=${accepted.count { it }} cap=$areaCap")
        }
        if (!acceptedAny) return null

        val mask = ByteArray(size)
        val notLettering = ByteArray(size)
        // A wall's own stroke must never be reached by the halo growth that rounds off glyph edges:
        // it is ink, so growth would walk along it and eat the border the letters sit against.
        val wallStroke = ByteArray(size)
        for (index in 0 until size) {
            val id = labels[index]
            if (id >= 0 && isWall[id]) wallStroke[index] = 1
        }
        var marked = 0
        for (index in 0 until size) {
            val id = labels[index]
            if (id < 0) continue
            if (!accepted[id]) {
                notLettering[index] = 1
                continue
            }
            if (roi[index].toInt() == 0 && !corridor[index]) continue
            // A pattern the letters are set on keeps everything but the strokes themselves: the
            // fill must never paint over the artist's tone, and the eraser must not either.
            if (sparse[id] && inkReach != null && inkReach[index] > sparseReach) {
                notLettering[index] = 1
                continue
            }
            mask[index] = 1
            marked++
        }
        if (marked == 0) return null

        if (System.getProperty("glyph.debug") != null) {
            println("SEG paper=$paper thr=$threshold inks=$inks roiStrong=$roiStrong comps=${componentArea.size} accepted=${accepted.count { it }} areaCap=$areaCap")
            for (id in componentArea.indices) println("  comp $id area=${componentArea[id]} seeds=${componentSeeds[id]} ink=${componentInk[id]} body=${componentBody[id]} box=${componentLeft[id]},${componentTop[id]},${componentRight[id]},${componentBottom[id]} rpr=${runsPerRow[id]} acc=${accepted[id]} sparse=${sparse[id]}")
        }
        growHalo(mask, inkness, corridor, roi, width, height, threshold, wallStroke)
        fillHoles(mask, width, height)
        marked = 0
        for (value in mask) if (value.toInt() != 0) marked++
        if (marked == 0) return null
        return Result(mask, inks, marked, notLettering, buildFrame(labels, isWall, width, height, roi))
    }

    /**
     * Collects the container the lettering sits in from what the acceptance rules already decided:
     * the thin long strokes they refused are the outline, and everything the outline encloses is
     * the interior. The fill starts inside the detected text, so it cannot leak out through the
     * text itself, only around the ends of a stroke that does not close.
     */
    private fun buildFrame(
        labels: IntArray,
        isWall: BooleanArray,
        width: Int,
        height: Int,
        roi: ByteArray,
    ): Frame? {
        var wallCount = 0
        for (index in labels.indices) {
            val id = labels[index]
            if (id >= 0 && isWall[id]) wallCount++
        }
        if (wallCount == 0) return null

        val ring = ByteArray(width * height)
        var ringLeft = width
        var ringTop = height
        var ringRight = -1
        var ringBottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                val id = labels[index]
                if (id < 0 || !isWall[id]) continue
                ring[index] = 1
                if (x < ringLeft) ringLeft = x
                if (x > ringRight) ringRight = x
                if (y < ringTop) ringTop = y
                if (y > ringBottom) ringBottom = y
            }
        }

        // Seed inside the detected text; the letters are the middle of the container by definition.
        var seed = -1
        for (index in roi.indices) {
            if (roi[index].toInt() != 0 && ring[index].toInt() == 0) {
                seed = index
                break
            }
        }
        if (seed < 0) return Frame(ring, ByteArray(width * height), RectI(ringLeft, ringTop, ringRight + 1, ringBottom + 1), null, true)

        val interior = ByteArray(width * height)
        val queue = IntArray(width * height)
        var head = 0
        var tail = 0
        queue[tail++] = seed
        interior[seed] = 1
        var openToEdge = false
        var left = width
        var top = height
        var right = -1
        var bottom = -1

        fun fill(neighbour: Int, nx: Int, ny: Int) {
            if (ring[neighbour].toInt() != 0 || interior[neighbour].toInt() != 0) return
            interior[neighbour] = 1
            queue[tail++] = neighbour
            if (nx < left) left = nx
            if (nx > right) right = nx
            if (ny < top) top = ny
            if (ny > bottom) bottom = ny
        }

        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            if (x == 0 || y == 0 || x == width - 1 || y == height - 1) openToEdge = true
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
            if (x > 0) fill(index - 1, x - 1, y)
            if (x + 1 < width) fill(index + 1, x + 1, y)
            if (y > 0) fill(index - width, x, y - 1)
            if (y + 1 < height) fill(index + width, x, y + 1)
        }
        val interiorBounds = if (right < 0) null else RectI(left, top, right + 1, bottom + 1)
        return Frame(
            ring = ring,
            interior = interior,
            ringBounds = RectI(ringLeft, ringTop, ringRight + 1, ringBottom + 1),
            interiorBounds = interiorBounds,
            openToEdge = openToEdge,
        )
    }

    /**
     * Takes back what the closing and dilation added where it should not have gone: a pixel that is
     * far off the paper and carries none of the ink colours is artwork, not the edge of a glyph, so
     * growing the mask over it would notch the bubble border or erase a drawing beside the text.
     */
    fun pruneGrown(
        mask: ByteArray,
        core: ByteArray,
        pixels: IntArray,
        width: Int,
        height: Int,
        background: (Int, Int) -> Int,
        inks: List<Int>,
    ) {
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (mask[index].toInt() == 0 || core[index].toInt() != 0) continue
                val pixel = pixels[index]
                val paper = background(x, y)
                val distance = Colors.distance(pixel, paper)
                if (distance <= FOREIGN_DISTANCE) continue
                if (isInkPlausible(pixel, paper, inks)) continue
                mask[index] = 0
            }
        }
    }

    /** Anti-aliased edges: pixels on the ramp toward the paper that touch the glyph. */
    private fun growHalo(
        mask: ByteArray,
        inkness: FloatArray,
        corridor: BooleanArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        threshold: Float,
        blocked: ByteArray,
    ) {
        repeat(options.haloSteps) {
            val source = mask.copyOf()
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val index = y * width + x
                    if (source[index].toInt() != 0) continue
                    if (blocked[index].toInt() != 0) continue
                    if (roi[index].toInt() == 0 && !corridor[index]) continue
                    if (inkness[index] <= options.haloThreshold) continue
                    var touches = false
                    if (x > 0 && source[index - 1].toInt() != 0) touches = true
                    if (!touches && x + 1 < width && source[index + 1].toInt() != 0) touches = true
                    if (!touches && y > 0 && source[index - width].toInt() != 0) touches = true
                    if (!touches && y + 1 < height && source[index + width].toInt() != 0) touches = true
                    if (touches) mask[index] = 1
                }
            }
        }
    }

    /**
     * Fills the speckles JPEG leaves inside a stroke, without swallowing a gap of real size: a
     * background region not reachable from the crop border is a hole, and only a small one is filled.
     */
    private fun fillHoles(mask: ByteArray, width: Int, height: Int) {
        val size = width * height
        val reached = BooleanArray(size)
        val queue = IntArray(size)
        var head = 0
        var tail = 0
        fun seed(index: Int) {
            if (mask[index].toInt() == 0 && !reached[index]) {
                reached[index] = true
                queue[tail++] = index
            }
        }
        for (x in 0 until width) {
            seed(x)
            seed((height - 1) * width + x)
        }
        for (y in 0 until height) {
            seed(y * width)
            seed(y * width + width - 1)
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            if (x > 0) seed(index - 1)
            if (x + 1 < width) seed(index + 1)
            if (y > 0) seed(index - width)
            if (y + 1 < height) seed(index + width)
        }

        val visited = BooleanArray(size)
        val hole = IntArray(size)
        for (index in 0 until size) {
            if (mask[index].toInt() != 0 || reached[index] || visited[index]) continue
            var holeHead = 0
            var holeTail = 0
            hole[holeTail++] = index
            visited[index] = true
            while (holeHead < holeTail) {
                val current = hole[holeHead++]
                val x = current % width
                val y = current / width
                fun take(neighbour: Int) {
                    if (mask[neighbour].toInt() == 0 && !reached[neighbour] && !visited[neighbour]) {
                        visited[neighbour] = true
                        hole[holeTail++] = neighbour
                    }
                }
                if (x > 0) take(current - 1)
                if (x + 1 < width) take(current + 1)
                if (y > 0) take(current - width)
                if (y + 1 < height) take(current + width)
            }
            if (holeTail <= options.holeFillMax) {
                for (k in 0 until holeTail) mask[hole[k]] = 1
            }
        }
    }

    /**
     * Whether a component's box reaches further than a glyph could from the detected lines: the
     * wall of a bubble passes the text at a distance the letters themselves never do.
     */
    private fun farFromText(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        roi: ByteArray,
        width: Int,
        height: Int,
    ): Boolean {
        var roiLeft = width
        var roiTop = height
        var roiRight = -1
        var roiBottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (roi[y * width + x].toInt() == 0) continue
                if (x < roiLeft) roiLeft = x
                if (x > roiRight) roiRight = x
                if (y < roiTop) roiTop = y
                if (y > roiBottom) roiBottom = y
            }
        }
        if (roiRight < 0) return false
        val margin = max(2, (roiBottom - roiTop) / 2)
        return left < roiLeft - margin || top < roiTop - margin ||
            right > roiRight + margin || bottom > roiBottom + margin
    }

    /** Share of a component's pixels that lie inside the detected line boxes. */
    private fun insideRoi(id: Int, labels: IntArray, roi: ByteArray, width: Int): Float {
        var total = 0
        var inside = 0
        for (index in labels.indices) {
            if (labels[index] != id) continue
            total++
            if (roi[index].toInt() != 0) inside++
        }
        if (total == 0) return 0f
        return inside.toFloat() / total.toFloat()
    }

    /**
     * Stroke bodies whose connected shape fits a glyph.
     *
     * The body of a letter is a few pixels of ink that fill a letter-sized box once they are joined;
     * the body of a bubble outline or a hatch line is the same ink but runs across the whole crop.
     * Only the first kind may seed the sparse rule, so a wall tangled up with a pattern cannot be
     * taken for the lettering it is drawn around.
     */
    private fun letterSizedBodies(
        body: BooleanArray,
        width: Int,
        height: Int,
        glyphWidth: Float,
        glyphHeight: Float,
    ): BooleanArray {
        val seeds = BooleanArray(body.size)
        val seen = BooleanArray(body.size)
        val queue = IntArray(body.size)
        for (start in body.indices) {
            if (!body[start] || seen[start]) continue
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
                if (x > 0 && body[index - 1] && !seen[index - 1]) {
                    seen[index - 1] = true
                    queue[tail++] = index - 1
                }
                if (x + 1 < width && body[index + 1] && !seen[index + 1]) {
                    seen[index + 1] = true
                    queue[tail++] = index + 1
                }
                if (y > 0 && body[index - width] && !seen[index - width]) {
                    seen[index - width] = true
                    queue[tail++] = index - width
                }
                if (y + 1 < height && body[index + width] && !seen[index + width]) {
                    seen[index + width] = true
                    queue[tail++] = index + width
                }
            }
            val boxWidth = right - left + 1
            val boxHeight = bottom - top + 1
            if (tail < MIN_LETTER_BODY) continue
            if (boxWidth > glyphWidth * 1.2f || boxHeight > glyphHeight * 1.2f) continue
            for (k in 0 until tail) seeds[queue[k]] = true
        }
        return seeds
    }

    /**
     * Distance from every pixel to the nearest tight ink pixel, saturated one step past [cap].
     *
     * A stroke's own anti-aliased edge sits a pixel or two from its body, and a glow or shadow a few
     * more; anything further out that only shares a component with the letters through a pattern
     * they are drawn over is that pattern, not the lettering.
     */
    private fun seedReach(
        pixels: IntArray,
        width: Int,
        height: Int,
        inks: List<Int>,
        cap: Int,
        body: BooleanArray,
    ): IntArray {
        val reach = IntArray(width * height) { cap + 1 }
        val queue = IntArray(width * height)
        var head = 0
        var tail = 0
        for (index in pixels.indices) {
            if (!body[index] && !isSeed(pixels[index], inks)) continue
            reach[index] = 0
            queue[tail++] = index
        }
        if (tail == 0) return reach
        while (head < tail) {
            val index = queue[head++]
            val depth = reach[index]
            if (depth >= cap) continue
            val x = index % width
            val y = index / width
            val next = depth + 1
            for (dy in -1..1) {
                val ny = y + dy
                if (ny < 0 || ny >= height) continue
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    if (nx < 0 || nx >= width) continue
                    val neighbour = ny * width + nx
                    if (reach[neighbour] <= next) continue
                    reach[neighbour] = next
                    queue[tail++] = neighbour
                }
            }
        }
        return reach
    }

    private fun isInkPlausible(pixel: Int, background: Int, inks: List<Int>): Boolean {
        for (ink in inks) {
            if (Colors.distance(pixel, ink) <= options.seedTolerance * 1.3f) return true
            if (Colors.isOnColorAxis(pixel, background, ink, residualLimit = 60f, minBlend = 0.18f)) return true
        }
        return false
    }

    private fun isOnInkAxis(pixel: Int, background: Int, ink: Int): Boolean {
        if (Colors.saturation(background) >= 32 || Colors.saturation(ink) >= 32) {
            return Colors.isOnColorAxis(pixel, background, ink, residualLimit = 60f, minBlend = 0.18f)
        }
        // Neutral ink measured as its anti-aliased rim (a grey cluster): the black core inside
        // that rim still belongs to the stroke, while grey artwork between paper and ink does not.
        return Colors.isOnColorAxis(pixel, background, ink, residualLimit = 60f, minBlend = 1.05f, maxBlend = 1.8f)
    }

    private fun isSeed(pixel: Int, inks: List<Int>, background: Int = 0): Boolean {
        for (ink in inks) {
            if (Colors.distance(pixel, ink) <= options.seedTolerance) return true
            if (background != 0 && isOnInkAxis(pixel, background, ink)) return true
        }
        return false
    }

    private fun matchesAnyInk(pixel: Int, inkness: Float, background: Int, inks: List<Int>): Boolean {
        for (ink in inks) {
            if (Colors.distance(pixel, ink) <= options.seedTolerance) return true
            if (isOnInkAxis(pixel, background, ink)) return true
            if (inkness > 24f && Colors.saturation(pixel) >= 40 &&
                Colors.distance(pixel, ink) <= options.seedTolerance * 2.2f
            ) {
                return true
            }
        }
        return false
    }

    /**
     * Ink colours in this region, most common first: the measured primary, then any further
     * cluster big enough to be a word of coloured lettering rather than a splash of art.
     */
    private fun estimateInks(
        pixels: IntArray,
        strong: BooleanArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        primaryInk: Int,
        secondaryInk: Int,
    ): List<Int> {
        val inks = ArrayList<Int>(options.maxInks)
        if (primaryInk != 0) inks += primaryInk
        if (secondaryInk != 0) inks += secondaryInk

        val counts = HashMap<Int, Int>()
        var total = 0
        for (index in pixels.indices) {
            if (!strong[index] || roi[index].toInt() == 0) continue
            val key = quantize(pixels[index])
            counts[key] = (counts[key] ?: 0) + 1
            total++
        }
        if (total == 0) return inks
        val minimum = max(6, (total * options.inkClusterShare).toInt())
        val collarSize = roi.count { it.toInt() == 0 }
        val candidates = counts.entries.sortedByDescending { it.value }
        for (entry in candidates) {
            if (inks.size >= options.maxInks) break
            if (entry.value < minimum) break
            val color = meanFor(pixels, strong, roi, entry.key) ?: continue
            if (inks.any { Colors.distance(it, color) < options.inkClusterDistance }) continue
            // A colour the surrounding paper also has is paper, not lettering: on a bubble split
            // into two tones, the tone outside the lines must not become an ink colour.
            if (collarSize > 0 && collarShare(pixels, roi, color) > options.collarShareLimit) continue
            // A colour that only counts as ink because the threshold was lowered for a gradient
            // still has to be part of the lettering: the colours of one gradient meet on the same
            // stroke, while a decoration that happens to sit inside the box is its own shape.
            if (inks.isNotEmpty() &&
                touchesInks(pixels, strong, roi, width, height, entry.key, inks) < options.inkTouchShare
            ) {
                continue
            }
            inks += color
        }
        return inks
    }

    /** Share of a colour's pixels that sit next to one of the inks already accepted. */
    private fun touchesInks(
        pixels: IntArray,
        strong: BooleanArray,
        roi: ByteArray,
        width: Int,
        height: Int,
        key: Int,
        inks: List<Int>,
    ): Float {
        var total = 0
        var touching = 0
        for (index in pixels.indices) {
            if (!strong[index] || roi[index].toInt() == 0) continue
            if (quantize(pixels[index]) != key) continue
            total++
            val x = index % width
            val y = index / width
            var found = false
            var dy = -1
            while (dy <= 1 && !found) {
                val ny = y + dy
                if (ny in 0 until height) {
                    var dx = -1
                    while (dx <= 1) {
                        val nx = x + dx
                        if (nx in 0 until width) {
                            val neighbourIndex = ny * width + nx
                            if (strong[neighbourIndex]) {
                                val neighbour = pixels[neighbourIndex]
                                if (inks.any { Colors.distance(neighbour, it) <= options.seedTolerance }) {
                                    found = true
                                }
                            }
                        }
                        dx++
                    }
                }
                dy++
            }
            if (found) touching++
        }
        return if (total == 0) 0f else touching.toFloat() / total
    }

    private fun meanFor(pixels: IntArray, strong: BooleanArray, roi: ByteArray, key: Int): Int? {
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0
        for (index in pixels.indices) {
            if (!strong[index] || roi[index].toInt() == 0) continue
            val pixel = pixels[index]
            if (quantize(pixel) != key) continue
            r += Colors.red(pixel)
            g += Colors.green(pixel)
            b += Colors.blue(pixel)
            n++
        }
        if (n == 0) return null
        return Colors.opaque((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    private fun collarShare(pixels: IntArray, roi: ByteArray, color: Int): Float {
        var total = 0
        var matches = 0
        for (index in pixels.indices) {
            if (roi[index].toInt() != 0) continue
            total++
            if (Colors.distance(pixels[index], color) <= 40f) matches++
        }
        return if (total == 0) 0f else matches.toFloat() / total.toFloat()
    }

    private fun quantize(argb: Int): Int {
        val r = Colors.red(argb) shr 4
        val g = Colors.green(argb) shr 4
        val b = Colors.blue(argb) shr 4
        return (r shl 8) or (g shl 4) or b
    }
}
