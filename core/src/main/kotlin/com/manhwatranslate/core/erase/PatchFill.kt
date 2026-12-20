package com.manhwatranslate.core.erase

import com.manhwatranslate.core.image.Colors
import kotlin.random.Random

/**
 * Rebuilds what lettering hid by copying the page's own patches into the hole.
 *
 * A surface fill interpolates colour, so it cannot continue a streak, a highlight or a thin line
 * across the hole; the patch then reads as smooth in a page that has structure. This does what a
 * retoucher does — the hole is closed from its rim inward, each pixel taking the patch of real page
 * that best continues the pixels already around it, and then the whole hole is refined against
 * itself the way PatchMatch does it: every patch searches again for a better match, and every pixel
 * takes the weighted vote of the patches that cover it.
 *
 * The page's furniture is not paper and is never copied. The bubble's own wall, a panel border or a
 * leftover stroke sits at the rim right next to the letters, and a patch centred on one carries the
 * stroke into the hole — a dark smear inside the bubble, and the outline itself left looking doubled.
 * Those pixels are told apart from paper by how far they stand from the paper around them, and only a
 * stroke that runs along the hole is withheld: a line crossing the lettering is short and the fill has
 * to continue it.
 *
 * Runs at a reduced scale so a phone can afford it. The caller puts the paper's grain back
 * afterwards, which is what keeps the upscale from looking soft.
 */
class PatchFill(
    private val pixels: IntArray,
    private val pageWidth: Int,
    private val pageHeight: Int,
    private val cropLeft: Int,
    private val cropTop: Int,
    private val cropWidth: Int,
    private val cropHeight: Int,
    /** One byte per crop pixel: non-zero where the lettering has to be invented. */
    private val mask: ByteArray,
    /**
     * Longest side of the image the patch search runs on, which is as much detail as the fill can
     * put back. A larger cap keeps a fine streak or a thin highlight in a panel-sized hole at a
     * resolution the reader can see; the default is what a phone can afford per region.
     */
    private val maxWorkSide: Int = MAX_WORK_SIDE,
    private val random: Random = Random(20261202),
) {
    private companion object {
        /**
         * The search runs at the resolution the hole needs: a small bubble is filled exactly at a
         * small size, and a block the size of a panel is averaged down rather than paid for in
         * full. Both ends are bounded so one region can neither be too coarse to keep its streaks
         * nor too expensive to run on a phone.
         */
        const val MIN_WORK_SIDE = 96
        const val MAX_WORK_SIDE = 420

        /** Working side for a hole of [holePixels]: enough resolution to keep its own detail. */
        const val WORK_SIDE_PER_ROOT_PIXEL = 2.2f

        /** Patch radius: a 5x5 window carries a streak's direction without eating a whole curve. */
        const val RADIUS = 7

        /** Refinement passes after the hole is closed. */
        const val REFINE_ROUNDS = 5

        /** How much more a pixel that was already on the page counts than one the fill invented. */
        const val KNOWN_WEIGHT = 4

        const val LOCAL_CANDIDATES = 12
        const val GLOBAL_CANDIDATES = 4
        const val LOCAL_REACH = 16

        /** Radius of the window a pixel's paper is read from: wider than a wall is thick. */
        const val PAPER_RADIUS = 4

        /** How far a clean pixel may sit from the hole and still count as its ring. */
        const val RING_REACH = 12

        /** Deviation below which a pixel is texture, whatever the ring around it measures. */
        const val STROKE_FLOOR = 24f

        /** A stroke touching the hole this often is the page's furniture, not a line crossing it. */
        const val FURNITURE_CONTACT = 8

        /**
         * Deviation that is a hard edge whatever the ring measures, in RGB levels. A painted band or a
         * bold stroke running along the hole is part of the picture and has to be copied on; the
         * bubble's own wall is drawn in a colour the paper it encloses is not, and stands far past it.
         */
        const val FURNITURE_CONTRAST = 70f
    }

    /** Pixels written, zero when there was nothing to rebuild. */
    fun fill(): Int {
        if (cropWidth <= 0 || cropHeight <= 0) return 0
        val unknown = BooleanArray(cropWidth * cropHeight) { mask[it].toInt() != 0 }
        var unknownCount = 0
        for (value in unknown) if (value) unknownCount++
        if (unknownCount == 0 || unknownCount == unknown.size) return 0

        val side = (WORK_SIDE_PER_ROOT_PIXEL * kotlin.math.sqrt(unknownCount.toFloat())).toInt()
            .coerceIn(MIN_WORK_SIDE, maxWorkSide.coerceAtLeast(MIN_WORK_SIDE))
        val longest = maxOf(cropWidth, cropHeight)
        val scale = maxOf(1, (longest + side - 1) / side)
        val width = (cropWidth + scale - 1) / scale
        val height = (cropHeight + scale - 1) / scale
        val colour = IntArray(width * height)
        val known = BooleanArray(width * height)
        downsample(colour, known, width, height, scale)
        if (known.none { it }) return 0
        val holes = ArrayList<Int>()
        for (index in known.indices) if (!known[index]) holes += index
        if (holes.isEmpty()) return 0

        val guard = guard(colour, known, width, height)
        if (System.getProperty("patch.debug") != null) {
            println("PATCH furniture=${guard.furniture.count { it }} known=${known.count { it }} holes=${holes.size}")
        }
        val paper = BooleanArray(colour.size) { known[it] && !guard.furniture[it] }
        if (paper.none { it }) {
            // A crop with no paper of its own — every clean pixel is a stroke. Copying the page as it
            // is beats leaving the hole with the lettering it replaced.
            for (index in paper.indices) paper[index] = known[index]
        }

        // A hole cell starts at zero, which no packed colour can be, so a cell the fill has not
        // written yet is never mistaken for one it has.
        val estimate = colour.copyOf()
        for (index in holes) estimate[index] = 0
        val settled = known.copyOf()
        val sourceX = IntArray(width * height) { -1 }
        val sourceY = IntArray(width * height) { -1 }
        val cost = LongArray(width * height) { Long.MAX_VALUE }

        closeFromRim(holes, estimate, settled, paper, guard.furniture, sourceX, sourceY, cost, width, height)
        settleUnfilled(holes, estimate, settled, guard.paperArgb, width, height)
        refine(holes, estimate, settled, paper, guard.furniture, sourceX, sourceY, cost, width, height)
        val readable = readableEstimate(estimate, guard.furniture, guard.paperArgb)

        var painted = 0
        for (y in 0 until cropHeight) {
            for (x in 0 until cropWidth) {
                if (!unknown[y * cropWidth + x]) continue
                val pageX = cropLeft + x
                val pageY = cropTop + y
                if (pageX < 0 || pageY < 0 || pageX >= pageWidth || pageY >= pageHeight) continue
                pixels[pageY * pageWidth + pageX] = sampleEstimate(
                    estimate = readable,
                    width = width,
                    height = height,
                    x = x,
                    y = y,
                    scale = scale,
                )
                painted++
            }
        }
        return painted
    }

    /**
     * Gives every hole pixel a colour before the refinement reads them.
     *
     * The rim walk can leave a pixel without a patch — its whole search window fell outside the
     * crop, or nothing it could see scored — and that pixel still holds the lettering it must
     * replace. Taking the colour from the neighbours that did resolve costs one pass; the paper
     * around the hole is what a cell with no resolved neighbour takes.
     */
    private fun settleUnfilled(
        holes: List<Int>,
        estimate: IntArray,
        settled: BooleanArray,
        paperArgb: Int,
        width: Int,
        height: Int,
    ) {
        var remaining = holes.filter { !settled[it] }
        while (remaining.isNotEmpty()) {
            val next = ArrayList<Int>()
            var progress = false
            for (index in remaining) {
                val x = index % width
                val y = index / width
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                if (x > 0 && settled[index - 1]) {
                    val p = estimate[index - 1]
                    r += Colors.red(p); g += Colors.green(p); b += Colors.blue(p); count++
                }
                if (x + 1 < width && settled[index + 1]) {
                    val p = estimate[index + 1]
                    r += Colors.red(p); g += Colors.green(p); b += Colors.blue(p); count++
                }
                if (y > 0 && settled[index - width]) {
                    val p = estimate[index - width]
                    r += Colors.red(p); g += Colors.green(p); b += Colors.blue(p); count++
                }
                if (y + 1 < height && settled[index + width]) {
                    val p = estimate[index + width]
                    r += Colors.red(p); g += Colors.green(p); b += Colors.blue(p); count++
                }
                if (count == 0) {
                    next += index
                    continue
                }
                estimate[index] = Colors.opaque(r / count, g / count, b / count)
                settled[index] = true
                progress = true
            }
            if (!progress) break
            remaining = next
        }
        for (index in remaining) {
            estimate[index] = paperArgb
            settled[index] = true
        }
    }

    /**
     * The estimate as the read-back needs it: the page's furniture is the paper behind it, not the
     * stroke.
     *
     * The upscale blends the four working cells around a target, so a hole cell next to a wall would
     * take half of the wall's colour and paint a dark rim inside the bubble. A wall keeps its own
     * pixels on the page — they are known and are never written — but for the interpolation it reads as
     * the paper beside the hole, which is what the hole has to meet.
     */
    private fun readableEstimate(estimate: IntArray, furniture: BooleanArray, paperArgb: Int): IntArray {
        if (furniture.none { it }) return estimate
        val readable = estimate.copyOf()
        for (index in furniture.indices) if (furniture[index]) readable[index] = paperArgb
        return readable
    }

    /** What the fill reads as paper, and what it must never copy: see [guard]. */
    private class PaperGuard(val furniture: BooleanArray, val paperArgb: Int)

    /**
     * Marks the pixels that are the page's furniture rather than paper.
     *
     * A clean pixel is a stroke when its colour stands far from the paper its neighbourhood shows —
     * the median of the clean pixels around it, which a wall thin enough not to fill that window is
     * not. The threshold comes from how far the ring around the hole already deviates, so a
     * screentone's dots, a gradient's step and a page's grain are all paper and only a real stroke is
     * not; and of the strokes, only the ones that run along the hole are withheld. A line crossing the
     * lettering touches the hole for a few pixels and the fill has to continue it; a wall touches it
     * for the whole length of the bubble.
     */
    private fun guard(colour: IntArray, known: BooleanArray, width: Int, height: Int): PaperGuard {
        val size = width * height
        val deviation = FloatArray(size)
        val window = IntArray((2 * PAPER_RADIUS + 1) * (2 * PAPER_RADIUS + 1))
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (!known[index]) continue
                var count = 0
                for (dy in -PAPER_RADIUS..PAPER_RADIUS step 2) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -PAPER_RADIUS..PAPER_RADIUS step 2) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val neighbour = ny * width + nx
                        if (!known[neighbour]) continue
                        window[count++] = colour[neighbour]
                    }
                }
                if (count < 5) continue
                sortPrefix(window, count)
                deviation[index] = Colors.distance(colour[index], window[count / 2])
            }
        }

        val ring = ArrayList<Float>()
        val ringReds = ArrayList<Int>()
        val ringGreens = ArrayList<Int>()
        val ringBlues = ArrayList<Int>()
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (!known[index]) continue
                if (!touchesHole(known, x, y, width, height)) continue
                ring += deviation[index]
                val pixel = colour[index]
                ringReds += Colors.red(pixel)
                ringGreens += Colors.green(pixel)
                ringBlues += Colors.blue(pixel)
            }
        }
        // The median of the ring, not its mean: the wall is a minority of the paper beside the hole, and
        // a mean would follow it half way and then judge the paper against a colour it is not.
        val paperArgb = if (ringReds.isEmpty()) {
            colour.firstOrNull { it != 0 } ?: Colors.opaque(255, 255, 255)
        } else {
            ringReds.sort(); ringGreens.sort(); ringBlues.sort()
            val middle = ringReds.size / 2
            Colors.opaque(ringReds[middle], ringGreens[middle], ringBlues[middle])
        }
        if (ring.isEmpty()) return PaperGuard(BooleanArray(size), paperArgb)
        ring.sort()
        val threshold = maxOf(STROKE_FLOOR, 3.5f * ring[ring.size / 2])
        val hard = maxOf(threshold, FURNITURE_CONTRAST)
        val candidate = BooleanArray(size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (!known[index]) continue
                if (deviation[index] > hard) {
                    candidate[index] = true
                    continue
                }
                // At the crop's edge the neighbourhood a pixel is read against is gone — a wall lying
                // along the crop has only itself in its window and reads as paper there. The ring's
                // median is the paper left to judge it by, and a stroke far past it is still a stroke.
                val truncated = x - PAPER_RADIUS < 0 || x + PAPER_RADIUS >= width ||
                    y - PAPER_RADIUS < 0 || y + PAPER_RADIUS >= height
                if (truncated && Colors.distance(colour[index], paperArgb) > hard) candidate[index] = true
            }
        }
        return PaperGuard(holdBackFurniture(candidate, known, width, height), paperArgb)
    }

    /** True when a clean pixel sits close enough to the hole to be part of the paper the fill reads. */
    private fun touchesHole(known: BooleanArray, x: Int, y: Int, width: Int, height: Int): Boolean {
        for (dy in -RING_REACH..RING_REACH) {
            val ny = y + dy
            if (ny < 0 || ny >= height) continue
            for (dx in -RING_REACH..RING_REACH) {
                val nx = x + dx
                if (nx < 0 || nx >= width) continue
                if (!known[ny * width + nx]) return true
            }
        }
        return false
    }

    /**
     * Keeps the strokes that run along the hole, and gives back the ones that only cross it.
     *
     * A stroke in contact with the hole along its whole length is the wall of the bubble or a panel
     * border, and copying it is what smears the outline across the bubble it encloses. A line the
     * lettering was drawn over touches the hole for a few pixels on each side — it is part of the
     * picture and the fill exists to continue it.
     */
    private fun holdBackFurniture(
        stroke: BooleanArray,
        known: BooleanArray,
        width: Int,
        height: Int,
    ): BooleanArray {
        val furniture = BooleanArray(stroke.size)
        val component = IntArray(stroke.size) { -1 }
        val queue = IntArray(stroke.size)
        var label = 0
        for (start in stroke.indices) {
            if (!stroke[start] || component[start] >= 0) continue
            var head = 0
            var tail = 0
            var contact = 0
            queue[tail++] = start
            component[start] = label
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
                        if (!known[ny * width + nx]) contact++
                        val neighbour = ny * width + nx
                        if (!stroke[neighbour] || component[neighbour] >= 0) continue
                        component[neighbour] = label
                        queue[tail++] = neighbour
                    }
                }
            }
            if (contact >= FURNITURE_CONTACT) {
                for (k in 0 until tail) furniture[queue[k]] = true
            }
            label++
        }
        return furniture
    }

    /** Sorts the first [count] entries of a sample window, which is how its median is read. */
    private fun sortPrefix(values: IntArray, count: Int) {
        for (i in 1 until count) {
            val value = values[i]
            var k = i - 1
            while (k >= 0 && values[k] > value) {
                values[k + 1] = values[k]
                k--
            }
            values[k + 1] = value
        }
    }

    /**
     * Reads the working estimate back at full resolution.
     *
     * The fill runs on a reduced copy, so the answer has to come back up. Taking the nearest
     * working pixel paints the hole in visible squares of the working grid — a blocky mosaic of
     * flat cells, which is what a speech block then looks like next to the artist's own streaks.
     * Interpolating between the four cells around the target keeps the same colours without the
     * grid, and the paper grain the caller adds afterwards covers the rest.
     */
    private fun sampleEstimate(
        estimate: IntArray,
        width: Int,
        height: Int,
        x: Int,
        y: Int,
        scale: Int,
    ): Int {
        if (scale <= 1) return estimate[(y.coerceIn(0, height - 1)) * width + x.coerceIn(0, width - 1)]
        val fx = ((x + 0.5f) / scale - 0.5f).coerceIn(0f, (width - 1).toFloat())
        val fy = ((y + 0.5f) / scale - 0.5f).coerceIn(0f, (height - 1).toFloat())
        val x0 = fx.toInt().coerceIn(0, width - 1)
        val y0 = fy.toInt().coerceIn(0, height - 1)
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val wx = fx - x0
        val wy = fy - y0
        val p00 = estimate[y0 * width + x0]
        val p10 = estimate[y0 * width + x1]
        val p01 = estimate[y1 * width + x0]
        val p11 = estimate[y1 * width + x1]
        fun blend(shift: Int): Int {
            val top = ((p00 shr shift) and 0xFF) + (((p10 shr shift) and 0xFF) - ((p00 shr shift) and 0xFF)) * wx
            val bottom = ((p01 shr shift) and 0xFF) + (((p11 shr shift) and 0xFF) - ((p01 shr shift) and 0xFF)) * wx
            return (top + (bottom - top) * wy).toInt().coerceIn(0, 255)
        }
        return Colors.opaque(blend(16), blend(8), blend(0))
    }

    /**
     * Closes the hole outwards-in: every pixel at distance d from the rim is filled from the
     * patches already around it, so each ring is guided by the one before it.
     */
    private fun closeFromRim(
        holes: List<Int>,
        estimate: IntArray,
        settled: BooleanArray,
        paper: BooleanArray,
        furniture: BooleanArray,
        sourceX: IntArray,
        sourceY: IntArray,
        cost: LongArray,
        width: Int,
        height: Int,
    ) {
        val distance = rimDistance(paper, width, height)
        val byDistance = holes.sortedBy { distance[it] }
        var cursor = 0
        while (cursor < byDistance.size) {
            val level = distance[byDistance[cursor]]
            var end = cursor
            while (end < byDistance.size && distance[byDistance[end]] == level) end++
            val batch = byDistance.subList(cursor, end)
            for (index in batch) {
                if (settled[index]) continue
                val x = index % width
                val y = index / width
                val best = bestPatch(
                    targetX = x,
                    targetY = y,
                    estimate = estimate,
                    settled = settled,
                    sourceX = sourceX,
                    sourceY = sourceY,
                    width = width,
                    height = height,
                    paper = paper,
                    furniture = furniture,
                ) ?: continue
                copyPatch(
                    sourceX = best.first,
                    sourceY = best.second,
                    targetX = x,
                    targetY = y,
                    estimate = estimate,
                    settled = settled,
                    furniture = furniture,
                    width = width,
                    height = height,
                )
            }
            for (index in batch) if (estimate[index] != 0) settled[index] = true
            cursor = end
        }
    }

    /** PatchMatch's own loop: search again over the closed hole, then take the weighted vote. */
    private fun refine(
        holes: List<Int>,
        estimate: IntArray,
        settled: BooleanArray,
        paper: BooleanArray,
        furniture: BooleanArray,
        sourceX: IntArray,
        sourceY: IntArray,
        cost: LongArray,
        width: Int,
        height: Int,
    ) {
        repeat(REFINE_ROUNDS) { round ->
            for (index in holes) {
                val x = index % width
                val y = index / width
                val best = bestPatch(
                    targetX = x,
                    targetY = y,
                    estimate = estimate,
                    settled = settled,
                    sourceX = sourceX,
                    sourceY = sourceY,
                    width = width,
                    height = height,
                    paper = paper,
                    furniture = furniture,
                ) ?: return@repeat
                sourceX[index] = best.first
                sourceY[index] = best.second
                cost[index] = best.third
            }
            val sumR = LongArray(width * height)
            val sumG = LongArray(width * height)
            val sumB = LongArray(width * height)
            val weight = LongArray(width * height)
            for (index in holes) {
                val sx = sourceX[index]
                val sy = sourceY[index]
                if (sx < 0 || sy < 0) continue
                val tx = index % width
                val ty = index / width
                val patchCost = cost[index]
                val vote = 1_000_000L / (1_000L + patchCost)
                for (dy in -RADIUS..RADIUS) {
                    val y = ty + dy
                    if (y < 0 || y >= height) continue
                    val sourceRow = sy + dy
                    if (sourceRow < 0 || sourceRow >= height) continue
                    for (dx in -RADIUS..RADIUS) {
                        val x = tx + dx
                        if (x < 0 || x >= width) continue
                        val sourceColumn = sx + dx
                        if (sourceColumn < 0 || sourceColumn >= width) continue
                        val target = y * width + x
                        if (paper[target] || !settled[target]) continue
                        val source = sourceRow * width + sourceColumn
                        if (!settled[source] || furniture[source]) continue
                        val colourHere = estimate[source]
                        val centre = if (dx == 0 && dy == 0) vote * 4 else vote
                        sumR[target] += Colors.red(colourHere) * centre
                        sumG[target] += Colors.green(colourHere) * centre
                        sumB[target] += Colors.blue(colourHere) * centre
                        weight[target] += centre
                    }
                }
            }
            for (index in holes) {
                val w = weight[index]
                if (w == 0L) continue
                estimate[index] = Colors.opaque(
                    (sumR[index] / w).toInt().coerceIn(0, 255),
                    (sumG[index] / w).toInt().coerceIn(0, 255),
                    (sumB[index] / w).toInt().coerceIn(0, 255),
                )
            }
            if (System.getProperty("patch.debug") != null) {
                println("PATCH refine round=$round holes=${holes.size}")
            }
        }
    }

    /**
     * Best patch centre for one hole pixel: propagated from the neighbours that already have a
     * match, then a local and a global random sample, scored on the pixels this patch can see.
     */
    private fun bestPatch(
        targetX: Int,
        targetY: Int,
        estimate: IntArray,
        settled: BooleanArray,
        sourceX: IntArray,
        sourceY: IntArray,
        width: Int,
        height: Int,
        paper: BooleanArray,
        furniture: BooleanArray,
    ): Triple<Int, Int, Long>? {
        var bestCost = Long.MAX_VALUE
        var bestX = -1
        var bestY = -1

        fun consider(candidateX: Int, candidateY: Int) {
            if (candidateX < RADIUS || candidateY < RADIUS) return
            if (candidateX >= width - RADIUS || candidateY >= height - RADIUS) return
            var total = 0L
            var counted = 0
            for (dy in -RADIUS..RADIUS) {
                val targetRow = targetY + dy
                if (targetRow < 0 || targetRow >= height) continue
                val sourceRow = candidateY + dy
                for (dx in -RADIUS..RADIUS) {
                    val targetColumn = targetX + dx
                    if (targetColumn < 0 || targetColumn >= width) continue
                    val target = targetRow * width + targetColumn
                    if (!settled[target] || furniture[target]) continue
                    val source = sourceRow * width + candidateX + dx
                    // A cell the fill has not written still holds the lettering, and a cell of the
                    // page's furniture is a stroke: neither is evidence about what belongs here.
                    if (!settled[source] || furniture[source]) continue
                    val a = estimate[target]
                    val b = estimate[source]
                    val dr = Colors.red(a) - Colors.red(b)
                    val dg = Colors.green(a) - Colors.green(b)
                    val db = Colors.blue(a) - Colors.blue(b)
                    // A pixel that was on the page before the lettering covers it is proof; a pixel
                    // this fill invented is only a hint, so it counts for a quarter as much.
                    val weight = if (paper[target]) KNOWN_WEIGHT else 1
                    total += (dr * dr + dg * dg + db * db).toLong() * weight
                    counted += weight
                }
            }
            if (counted < 3) return
            val normalized = total / counted
            if (normalized < bestCost) {
                bestCost = normalized
                bestX = candidateX
                bestY = candidateY
            }
        }

        for (dy in -1..1) {
            for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = targetX + dx
                val ny = targetY + dy
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue
                val neighbour = ny * width + nx
                if (sourceX[neighbour] < 0) continue
                consider(sourceX[neighbour] - dx, sourceY[neighbour] - dy)
            }
        }
        repeat(LOCAL_CANDIDATES) {
            consider(
                targetX + random.nextInt(-LOCAL_REACH, LOCAL_REACH + 1),
                targetY + random.nextInt(-LOCAL_REACH, LOCAL_REACH + 1),
            )
        }
        if (width > RADIUS * 2 && height > RADIUS * 2) {
            repeat(GLOBAL_CANDIDATES) {
                consider(
                    boundedRandom(RADIUS, width - RADIUS),
                    boundedRandom(RADIUS, height - RADIUS),
                )
            }
        }
        if (bestX < 0) return null
        return Triple(bestX, bestY, bestCost)
    }

    /** Kotlin's nextInt rejects an empty range; a tiny working grid can produce one. */
    private fun boundedRandom(from: Int, until: Int): Int =
        if (until <= from) from else random.nextInt(from, until)

    /** Copies the visible part of one patch into the hole, which is what keeps the ring coherent. */
    private fun copyPatch(
        sourceX: Int,
        sourceY: Int,
        targetX: Int,
        targetY: Int,
        estimate: IntArray,
        settled: BooleanArray,
        furniture: BooleanArray,
        width: Int,
        height: Int,
    ) {
        for (dy in -RADIUS..RADIUS) {
            val y = targetY + dy
            if (y < 0 || y >= height) continue
            val sourceRow = sourceY + dy
            if (sourceRow < 0 || sourceRow >= height) continue
            for (dx in -RADIUS..RADIUS) {
                val x = targetX + dx
                if (x < 0 || x >= width) continue
                val target = y * width + x
                if (settled[target]) continue
                val sourceColumn = sourceX + dx
                if (sourceColumn < 0 || sourceColumn >= width) continue
                val source = sourceRow * width + sourceColumn
                if (!settled[source] || furniture[source]) continue
                estimate[target] = estimate[source]
            }
        }
    }

    /** Distance, in the working image, from every hole pixel to the nearest known pixel. */
    private fun rimDistance(known: BooleanArray, width: Int, height: Int): IntArray {
        val distance = IntArray(width * height) { Int.MAX_VALUE / 2 }
        val queue = IntArray(width * height)
        var head = 0
        var tail = 0
        for (index in known.indices) {
            if (!known[index]) continue
            distance[index] = 0
            queue[tail++] = index
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            val next = distance[index] + 1
            if (x > 0 && distance[index - 1] > next) {
                distance[index - 1] = next
                queue[tail++] = index - 1
            }
            if (x + 1 < width && distance[index + 1] > next) {
                distance[index + 1] = next
                queue[tail++] = index + 1
            }
            if (y > 0 && distance[index - width] > next) {
                distance[index - width] = next
                queue[tail++] = index - width
            }
            if (y + 1 < height && distance[index + width] > next) {
                distance[index + width] = next
                queue[tail++] = index + width
            }
        }
        return distance
    }

    /** Box-averages the crop down to the working size, counting the known pixels only. */
    private fun downsample(
        colour: IntArray,
        known: BooleanArray,
        width: Int,
        height: Int,
        scale: Int,
    ) {
        for (sy in 0 until height) {
            for (sx in 0 until width) {
                var r = 0L
                var g = 0L
                var b = 0L
                var count = 0
                for (dy in 0 until scale) {
                    val y = sy * scale + dy
                    if (y >= cropHeight) break
                    for (dx in 0 until scale) {
                        val x = sx * scale + dx
                        if (x >= cropWidth) break
                        if (mask[y * cropWidth + x].toInt() != 0) continue
                        val pixel = pixels[(cropTop + y) * pageWidth + cropLeft + x]
                        r += Colors.red(pixel)
                        g += Colors.green(pixel)
                        b += Colors.blue(pixel)
                        count++
                    }
                }
                val index = sy * width + sx
                if (count == 0) continue
                colour[index] = Colors.opaque(
                    (r / count).toInt().coerceIn(0, 255),
                    (g / count).toInt().coerceIn(0, 255),
                    (b / count).toInt().coerceIn(0, 255),
                )
                known[index] = true
            }
        }
    }
}
