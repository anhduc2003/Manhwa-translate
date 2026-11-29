package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.Colors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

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
        val inkClusterShare: Float = 0.04f,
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
    )

    private companion object {
        /** How far off the paper a grown pixel must sit before it is looked at as foreign. */
        const val FOREIGN_DISTANCE = 52f

        /** A stroke this many line heights long is a container edge rather than a glyph. */
        const val WALL_EXTENT_FACTOR = 2.2f

        /** And it crosses each row it passes fewer times than a row of letters does. */
        const val WALL_RUNS_PER_ROW = 2.2f

        /** And it is thinner than a glyph: a wide block of colour is a letter, not a border. */
        const val WALL_THICKNESS_FACTOR = 0.4f

        /**
         * A thin, long stroke that holds this little of itself inside the detected lines is a wall
         * even when it never gets far from the text: a bubble outline running beside the lettering
         * sits within the erase margin the whole way, so reach alone cannot tell it from a glyph.
         * A share this small only happens when the stroke clips the padded boxes at its ends.
         */
        const val WALL_INSIDE_SHARE = 0.15f

        /** A row of lettering crosses each line it passes more than once on average. */
        const val GLYPH_RUNS_PER_ROW = 1.5f

        /**
         * A stroke that reaches this many times the lettering's measured height runs past the text
         * rather than through it. The region box cannot answer this: a box drawn around one line of
         * hand lettering is often several times the letters' height.
         */
        const val ARTWORK_REACH_FACTOR = 1.4f

        /** And a container edge is this much thinner than the lettering's own median stroke. */
        const val ARTWORK_STROKE_RATIO = 0.8f

        /** And a glyph, however wide, still carries more ink along its length than a spare edge does. */
        const val ARTWORK_MEAN_RATIO = 1.2f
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
            estimateInks(pixels, rough, roi, primaryInk, secondaryInk)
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

        var roiStrong = 0
        for (index in 0 until size) if (strong[index] && roi[index].toInt() != 0) roiStrong++
        if (roiStrong == 0) return null
        val areaCap = max(options.minAreaCap, (roiStrong * options.areaCapFactor).toInt())
        val glyphHeight = max(8f, lineHeight * options.maxGlyphHeightLines)
        val glyphWidth = max(8f, lineHeight * options.maxGlyphWidthLines)

        val labels = IntArray(size)
        java.util.Arrays.fill(labels, -1)
        val componentArea = ArrayList<Int>()
        val componentLeft = ArrayList<Int>()
        val componentTop = ArrayList<Int>()
        val componentRight = ArrayList<Int>()
        val componentBottom = ArrayList<Int>()
        val componentSeeds = ArrayList<Int>()
        val componentInk = ArrayList<Int>()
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
                if (matchesAnyInk(pixel, inkness[index], inks)) inkPixels++
                if (roi[index].toInt() != 0 && isSeed(pixel, inks)) seeds++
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

        // What the lettering itself measures, from the components whose rows it crosses more than
        // once. A box drawn around one hand-lettered line is often far taller than the letters, so
        // the box cannot say what a letter's stroke is; these components can.
        val strokes = componentStrokes(labels, componentArea.size, width, height)
        val glyphComponents = BooleanArray(componentArea.size)
        for (id in componentArea.indices) {
            if (componentSeeds[id] <= 0) continue
            if (componentArea[id] > areaCap) continue
            if (runsPerRow[id] < GLYPH_RUNS_PER_ROW) continue
            glyphComponents[id] = true
        }
        val glyphHeights = IntArray(componentArea.size)
        var glyphCount = 0
        for (id in componentArea.indices) {
            if (glyphComponents[id]) glyphHeights[glyphCount++] = componentBottom[id] - componentTop[id] + 1
        }
        java.util.Arrays.sort(glyphHeights, 0, glyphCount)
        val letteringHeight = if (glyphCount == 0) 0f else glyphHeights[glyphCount / 2].toFloat()
        val glyphStrokes = FloatArray(componentArea.size)
        var glyphStrokeCount = 0
        for (id in componentArea.indices) {
            if (glyphComponents[id]) glyphStrokes[glyphStrokeCount++] = strokes[id]
        }
        java.util.Arrays.sort(glyphStrokes, 0, glyphStrokeCount)
        val letteringStroke = if (glyphStrokeCount == 0) 0f else glyphStrokes[glyphStrokeCount / 2]

        val accepted = BooleanArray(componentArea.size)
        val isWall = BooleanArray(componentArea.size)
        var acceptedAny = false
        for (id in componentArea.indices) {
            val area = componentArea[id]
            if (area <= 0) continue
            if (componentSeeds[id] <= 0) continue
            if (area > areaCap) continue
            val boxHeight = componentBottom[id] - componentTop[id] + 1
            val boxWidth = componentRight[id] - componentLeft[id] + 1
            val inside = insideRoi(id, labels, roi, width)
            // Lettering whose lines touch merges into one tall component, so height alone cannot
            // disqualify it. What is not lettering is a blob that is both far larger than a glyph
            // in every direction and mostly outside the detected lines: a drawing, a border, a tail.
            if (boxHeight > glyphHeight * 2f && boxWidth > glyphWidth * 2f &&
                inside < 0.35f
            ) {
                continue
            }
            // A container wall: a thin stroke far longer than a glyph that crosses each row once.
            // A wide solid glyph block also spans one run per row, so thickness has to agree too.
            // Reach decides the rest: a wall that runs past the text is far from it, and one that
            // runs beside the text — an outline the padded boxes only clip at their ends —
            // barely enters the detected lines at all.
            val extends = maxOf(boxHeight, boxWidth).toFloat()
            val meanWidth = area / extends
            // How thick the component is along its own path: its area over the box diagonal. That
            // diagonal is the stroke's length whether it is drawn upright, level or at an angle, so
            // the ratio stays near its width where area over the longest side would not.
            val thickness = minOf(
                strokes[id],
                area / sqrt(boxHeight.toFloat() * boxHeight + boxWidth.toFloat() * boxWidth),
            )
            if (extends > lineHeight * WALL_EXTENT_FACTOR &&
                meanWidth < lineHeight * WALL_THICKNESS_FACTOR &&
                runsPerRow[id] < WALL_RUNS_PER_ROW &&
                (farFromText(componentLeft[id], componentTop[id], componentRight[id], componentBottom[id], roi, width, height) ||
                    inside < WALL_INSIDE_SHARE)
            ) {
                isWall[id] = true
                continue
            }
            // The same edge, this time measured against the lettering in the region rather than the
            // box: an outline running inside a box far taller than its letters never reaches the
            // box-relative length, so it would be erased as a glyph. A thin stroke crossing each row
            // once that runs past the letters and is thinner than their own median stroke is a
            // container edge, wherever it sits. A letter's stem is either no longer than the letters
            // or no thinner than their stroke, so it stays.
            if (letteringStroke > 0f &&
                extends > letteringHeight * ARTWORK_REACH_FACTOR &&
                meanWidth < letteringStroke * ARTWORK_MEAN_RATIO &&
                thickness < letteringStroke * ARTWORK_STROKE_RATIO &&
                runsPerRow[id] < WALL_RUNS_PER_ROW
            ) {
                isWall[id] = true
                continue
            }
            if (componentInk[id] * 2 < area) continue
            accepted[id] = true
            acceptedAny = true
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
        var marked = 0
        for (index in 0 until size) {
            val id = labels[index]
            if (id < 0 || !accepted[id]) continue
            if (roi[index].toInt() == 0 && !corridor[index]) continue
            mask[index] = 1
            marked++
        }
        if (marked == 0) return null

        if (System.getProperty("glyph.debug") != null) {
            println("SEG paper=$paper thr=$threshold inks=$inks roiStrong=$roiStrong comps=${componentArea.size} accepted=${accepted.count { it }} areaCap=$areaCap")
            for (id in componentArea.indices) println("  comp $id area=${componentArea[id]} seeds=${componentSeeds[id]} ink=${componentInk[id]} box=${componentLeft[id]},${componentTop[id]},${componentRight[id]},${componentBottom[id]} rpr=${runsPerRow[id]} acc=${accepted[id]}")
        }
        val notLettering = ByteArray(size)
        for (index in 0 until size) {
            val id = labels[index]
            if (id < 0) continue
            if (accepted[id]) continue
            notLettering[index] = 1
        }
        growHalo(mask, inkness, corridor, roi, width, height, threshold)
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
    ) {
        repeat(options.haloSteps) {
            val source = mask.copyOf()
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val index = y * width + x
                    if (source[index].toInt() != 0) continue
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
     * Stroke thickness of every component: the shorter of the median run it makes across a row and
     * the median run it makes down a column. A vertical stem's rows are one run as wide as the
     * stem, a horizontal bar's columns are one run as tall as the bar, and a curved edge is as thin
     * as its most upright section. Area over the box would read a diagonal or a curve as fat, which
     * is exactly where a bubble outline runs.
     */
    private fun componentStrokes(
        labels: IntArray,
        components: Int,
        width: Int,
        height: Int,
    ): FloatArray {
        fun medians(horizontal: Boolean): FloatArray {
            val outer = if (horizontal) height else width
            val inner = if (horizontal) width else height
            val counts = IntArray(components)
            for (a in 0 until outer) {
                var runId = -1
                for (b in 0 until inner) {
                    val id = labels[if (horizontal) a * width + b else b * width + a]
                    if (id < 0) {
                        runId = -1
                        continue
                    }
                    if (id == runId) continue
                    counts[id]++
                    runId = id
                }
            }
            val starts = IntArray(components + 1)
            for (id in 0 until components) starts[id + 1] = starts[id] + counts[id]
            val runs = IntArray(starts[components])
            val cursor = IntArray(components)
            for (a in 0 until outer) {
                var runId = -1
                var runStart = 0
                for (b in 0..inner) {
                    val id = if (b < inner) labels[if (horizontal) a * width + b else b * width + a] else -1
                    if (id == runId) continue
                    if (runId >= 0) {
                        runs[starts[runId] + cursor[runId]] = b - runStart
                        cursor[runId]++
                    }
                    runId = id
                    runStart = b
                }
            }
            val result = FloatArray(components)
            for (id in 0 until components) {
                val from = starts[id]
                val to = starts[id + 1]
                if (to <= from) continue
                java.util.Arrays.sort(runs, from, to)
                val count = to - from
                result[id] = (runs[from + (count - 1) / 2] + runs[from + count / 2]) / 2f
            }
            return result
        }

        val across = medians(true)
        val down = medians(false)
        val strokes = FloatArray(components)
        for (id in 0 until components) {
            strokes[id] = when {
                across[id] <= 0f -> down[id]
                down[id] <= 0f -> across[id]
                else -> minOf(across[id], down[id])
            }
        }
        return strokes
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

    private fun isInkPlausible(pixel: Int, background: Int, inks: List<Int>): Boolean {
        for (ink in inks) {
            if (Colors.distance(pixel, ink) <= options.seedTolerance * 1.3f) return true
            if (Colors.isOnColorAxis(pixel, background, ink, residualLimit = 60f, minBlend = 0.18f)) return true
        }
        return false
    }

    private fun isSeed(pixel: Int, inks: List<Int>): Boolean {
        for (ink in inks) {
            if (Colors.distance(pixel, ink) <= options.seedTolerance) return true
        }
        return false
    }

    private fun matchesAnyInk(pixel: Int, inkness: Float, inks: List<Int>): Boolean {
        for (ink in inks) {
            if (Colors.distance(pixel, ink) <= options.seedTolerance) return true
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
            inks += color
        }
        return inks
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
