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
    private val workSide: Int = 0,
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

        /**
         * How much search a hole earns.
         *
         * One patch comparison walks [RADIUS]x[RADIUS] pixels and the search makes it once per
         * candidate, per refinement round, per working pixel: a bubble costs a few hundred
         * thousand of them, a panel-sized hole tens of millions, which is seconds on a phone and
         * most of the time a page spends being cleaned. A hole this large is filled at a coarser
         * working grid and read back through an interpolation, so the extra rounds and random
         * candidates only sharpen noise the upscale then spreads. Those holes take fewer of each
         * and get a single smoothing pass, which is what the vote of many rounds was doing for
         * them anyway; a bubble's own fill keeps the full search, where every streak is visible.
         */
        data class Effort(val rounds: Int, val localCandidates: Int, val globalCandidates: Int)

        fun effortFor(holePixels: Int): Effort = when {
            holePixels >= 24_000 -> Effort(rounds = 3, localCandidates = 8, globalCandidates = 3)
            holePixels >= 8_000 -> Effort(rounds = 4, localCandidates = 10, globalCandidates = 4)
            else -> Effort(REFINE_ROUNDS, LOCAL_CANDIDATES, GLOBAL_CANDIDATES)
        }
    }

    /** Pixels written, zero when there was nothing to rebuild. */
    fun fill(): Int {
        if (cropWidth <= 0 || cropHeight <= 0) return 0
        val unknown = BooleanArray(cropWidth * cropHeight) { mask[it].toInt() != 0 }
        var unknownCount = 0
        for (value in unknown) if (value) unknownCount++
        if (unknownCount == 0 || unknownCount == unknown.size) return 0

        val side = if (workSide > 0) {
            workSide
        } else {
            (WORK_SIDE_PER_ROOT_PIXEL * kotlin.math.sqrt(unknownCount.toFloat())).toInt()
                .coerceIn(MIN_WORK_SIDE, MAX_WORK_SIDE)
        }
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

        val estimate = colour.copyOf()
        val filled = known.copyOf()
        val sourceX = IntArray(width * height) { -1 }
        val sourceY = IntArray(width * height) { -1 }
        val cost = LongArray(width * height) { Long.MAX_VALUE }

        val effort = effortFor(unknownCount)
        closeFromRim(holes, estimate, filled, known, sourceX, sourceY, cost, width, height, effort)
        resolveUnfilled(holes, estimate, width, height)
        refine(holes, estimate, filled, known, sourceX, sourceY, cost, width, height, effort)
        if (effort.rounds < REFINE_ROUNDS) smoothHoles(holes, estimate, known, width, height)

        var painted = 0
        for (y in 0 until cropHeight) {
            for (x in 0 until cropWidth) {
                if (!unknown[y * cropWidth + x]) continue
                val pageX = cropLeft + x
                val pageY = cropTop + y
                if (pageX < 0 || pageY < 0 || pageX >= pageWidth || pageY >= pageHeight) continue
                pixels[pageY * pageWidth + pageX] = sampleEstimate(
                    estimate = estimate,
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
     * crop, or nothing it could see scored — and the estimate then keeps the buffer's zero. That
     * zero is a black speck in the middle of the fill, which is what the reader sees as dirt on a
     * page that had none. Taking the colour from the neighbours that did resolve costs one pass and
     * removes the speck.
     */
    private fun resolveUnfilled(holes: List<Int>, estimate: IntArray, width: Int, height: Int) {
        val pending = holes.filter { estimate[it] == 0 }
        if (pending.isEmpty()) return
        val resolved = BooleanArray(width * height) { estimate[it] != 0 }
        var remaining = pending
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
                if (x > 0 && resolved[index - 1]) {
                    val p = estimate[index - 1]
                    r += Colors.red(p); g += Colors.green(p); b += Colors.blue(p); count++
                }
                if (x + 1 < width && resolved[index + 1]) {
                    val p = estimate[index + 1]
                    r += Colors.red(p); g += Colors.green(p); b += Colors.blue(p); count++
                }
                if (y > 0 && resolved[index - width]) {
                    val p = estimate[index - width]
                    r += Colors.red(p); g += Colors.green(p); b += Colors.blue(p); count++
                }
                if (y + 1 < height && resolved[index + width]) {
                    val p = estimate[index + width]
                    r += Colors.red(p); g += Colors.green(p); b += Colors.blue(p); count++
                }
                if (count == 0) {
                    next += index
                    continue
                }
                estimate[index] = Colors.opaque(r / count, g / count, b / count)
                resolved[index] = true
                progress = true
            }
            if (!progress) break
            remaining = next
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
        filled: BooleanArray,
        known: BooleanArray,
        sourceX: IntArray,
        sourceY: IntArray,
        cost: LongArray,
        width: Int,
        height: Int,
        effort: Effort,
    ) {
        val distance = rimDistance(known, width, height)
        val byDistance = holes.sortedBy { distance[it] }
        var cursor = 0
        while (cursor < byDistance.size) {
            val level = distance[byDistance[cursor]]
            var end = cursor
            while (end < byDistance.size && distance[byDistance[end]] == level) end++
            val batch = byDistance.subList(cursor, end)
            for (index in batch) {
                if (filled[index]) continue
                val x = index % width
                val y = index / width
                val best = bestPatch(
                    targetX = x,
                    targetY = y,
                    estimate = estimate,
                    filled = filled,
                    sourceX = sourceX,
                    sourceY = sourceY,
                    width = width,
                    height = height,
                    knownSource = known,
                    effort = effort,
                ) ?: continue
                copyPatch(
                    sourceX = best.first,
                    sourceY = best.second,
                    targetX = x,
                    targetY = y,
                    estimate = estimate,
                    filled = filled,
                    width = width,
                    height = height,
                )
            }
            for (index in batch) filled[index] = true
            cursor = end
        }
    }

    /** PatchMatch's own loop: search again over the closed hole, then take the weighted vote. */
    private fun refine(
        holes: List<Int>,
        estimate: IntArray,
        filled: BooleanArray,
        known: BooleanArray,
        sourceX: IntArray,
        sourceY: IntArray,
        cost: LongArray,
        width: Int,
        height: Int,
        effort: Effort,
    ) {
        repeat(effort.rounds) { round ->
            for (index in holes) {
                val x = index % width
                val y = index / width
                val best = bestPatch(
                    targetX = x,
                    targetY = y,
                    estimate = estimate,
                    filled = filled,
                    sourceX = sourceX,
                    sourceY = sourceY,
                    width = width,
                    height = height,
                    knownSource = known,
                    effort = effort,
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
                        if (known[target]) continue
                        val colourHere = estimate[sourceRow * width + sourceColumn]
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
        filled: BooleanArray,
        sourceX: IntArray,
        sourceY: IntArray,
        width: Int,
        height: Int,
        knownSource: BooleanArray? = null,
        effort: Effort = Effort(REFINE_ROUNDS, LOCAL_CANDIDATES, GLOBAL_CANDIDATES),
    ): Triple<Int, Int, Long>? {
        var bestCost = Long.MAX_VALUE
        var bestX = -1
        var bestY = -1

        fun knownHere(index: Int): Boolean = knownSource != null && knownSource[index]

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
                    if (!filled[target]) continue
                    val source = sourceRow * width + candidateX + dx
                    val a = estimate[target]
                    val b = estimate[source]
                    val dr = Colors.red(a) - Colors.red(b)
                    val dg = Colors.green(a) - Colors.green(b)
                    val db = Colors.blue(a) - Colors.blue(b)
                    // A pixel that was on the page before the lettering covers it is proof; a pixel
                    // this fill invented is only a hint, so it counts for a quarter as much.
                    val weight = if (knownHere(target)) KNOWN_WEIGHT else 1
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
        repeat(effort.localCandidates) {
            consider(
                targetX + random.nextInt(-LOCAL_REACH, LOCAL_REACH + 1),
                targetY + random.nextInt(-LOCAL_REACH, LOCAL_REACH + 1),
            )
        }
        repeat(effort.globalCandidates) {
            consider(random.nextInt(RADIUS, width - RADIUS), random.nextInt(RADIUS, height - RADIUS))
        }
        if (bestX < 0) return null
        return Triple(bestX, bestY, bestCost)
    }

    /**
     * One 3x3 average over the hole, after a fill that took fewer refinement rounds than the full
     * search. The vote of a round is what removes the speckle a thin search leaves behind, and this
     * is that vote's smoothing without its cost. Only invented pixels move; the page's own paper
     * stays exactly as it was.
     */
    private fun smoothHoles(
        holes: List<Int>,
        estimate: IntArray,
        known: BooleanArray,
        width: Int,
        height: Int,
    ) {
        val source = estimate.copyOf()
        for (index in holes) {
            val x = index % width
            val y = index / width
            var r = 0
            var g = 0
            var b = 0
            var count = 0
            for (ny in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
                for (nx in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                    val neighbour = ny * width + nx
                    if (!known[neighbour] && neighbour != index && estimate[neighbour] == 0) continue
                    val pixel = source[neighbour]
                    r += Colors.red(pixel)
                    g += Colors.green(pixel)
                    b += Colors.blue(pixel)
                    count++
                }
            }
            if (count > 0) estimate[index] = Colors.opaque(r / count, g / count, b / count)
        }
    }

    /** Copies the visible part of one patch into the hole, which is what keeps the ring coherent. */
    private fun copyPatch(
        sourceX: Int,
        sourceY: Int,
        targetX: Int,
        targetY: Int,
        estimate: IntArray,
        filled: BooleanArray,
        width: Int,
        height: Int,
    ) {
        for (dy in -RADIUS..RADIUS) {
            val y = targetY + dy
            if (y < 0 || y >= height) continue
            val sourceRow = sourceY + dy
            for (dx in -RADIUS..RADIUS) {
                val x = targetX + dx
                if (x < 0 || x >= width) continue
                val target = y * width + x
                if (filled[target]) continue
                estimate[target] = estimate[sourceRow * width + sourceX + dx]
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
