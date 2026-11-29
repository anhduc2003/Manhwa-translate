package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Geometric barrier test between two text boxes (`MlKitTextRecognizer`, `RegionMerger`,
 * `RegionGrouper`, `RegionSplitter`).
 *
 * A pure row-gap check fails whenever a hand-lettered note sits beside a speech bubble's curved
 * or diagonal wall: the bounding boxes touch or overlap vertically, or a curved outline crosses
 * multiple rows instead of one flat horizontal line. Tracing a dark border component across the
 * segment joining the two boxes — alongside comparing their local paper luminance — keeps outer
 * margin notes from fusing into inner bubble dialogue.
 */
object BubbleBoundary {

    private const val MAX_BG_LUMINANCE_DIFF = 50f
    private const val PAPER_BRIGHT_FLOOR = 155f
    private const val BORDER_DARK_CEILING = 130f
    private const val BORDER_CONTRAST = 55f
    private const val WALL_RUNS_LIMIT = 2.4f
    private const val HORIZONTAL_WALL_RUNS_LIMIT = 1.65f
    private const val MAX_WALL_FILL = 0.48f

    fun separated(image: ArgbImage, a: RectI, b: RectI, lineHeight: Int): Boolean {
        val lh = lineHeight.coerceAtLeast(10)
        val lumA = localBackgroundLuminance(image, a)
        val lumB = localBackgroundLuminance(image, b)
        if (lumA != null && lumB != null && abs(lumA - lumB) > MAX_BG_LUMINANCE_DIFF) {
            return true
        }
        if (crossesDirectWallRidge(image, a, b, lh)) return true
        return crossesWall(image, a, b, lh)
    }

    /**
     * Fast local wall check strictly across the gap/corridor between [a] and [b]. Unlike connected
     * component labeling, this never breaks down when a speech bubble's outline touches a panel
     * frame or dark artwork elsewhere on the page.
     */
    private fun crossesDirectWallRidge(image: ArgbImage, a: RectI, b: RectI, lineHeight: Int): Boolean {
        // 1) Side-by-side words/boxes separated by a vertical/curved bubble outline.
        val leftBox = if (a.left <= b.left) a else b
        val rightBox = if (leftBox === a) b else a
        val overlapTop = maxOf(leftBox.top, rightBox.top).coerceIn(0, image.height - 1)
        val overlapBottom = minOf(leftBox.bottom, rightBox.bottom).coerceIn(overlapTop, image.height)
        val overlapH = overlapBottom - overlapTop
        if (leftBox.right < rightBox.left && overlapH >= 5) {
            val gapLeft = (leftBox.right + 1).coerceIn(0, image.width - 1)
            val gapRight = (rightBox.left).coerceIn(gapLeft, image.width)
            if (gapRight - gapLeft >= 2 && gapRight - gapLeft <= lineHeight * 4) {
                val band = RectI(gapLeft, overlapTop, gapRight, overlapBottom)
                val paper = cropBackgroundLuminance(image, band.expanded(4).clamped(image.width, image.height) ?: band)
                if (paper >= PAPER_BRIGHT_FLOOR) {
                    val darkCutoff = minOf(BORDER_DARK_CEILING, paper - 50f)
                    var hitRows = 0
                    for (y in overlapTop until overlapBottom) {
                        var hit = false
                        for (x in gapLeft until gapRight) {
                            if (Colors.luminance(image.get(x, y)) < darkCutoff) {
                                hit = true
                                break
                            }
                        }
                        if (hit) hitRows++
                    }
                    if (hitRows >= maxOf(4, (overlapH * 0.65f).roundToInt())) return true
                }
            }
        }

        // 2) Vertically stacked boxes separated by a curved/diagonal bubble border across columns.
        val upper = if (a.top <= b.top) a else b
        val lower = if (upper === a) b else a
        if (upper.bottom + 2 < lower.top) {
            val sharedLeft = maxOf(upper.left, lower.left)
            val sharedRight = minOf(upper.right, lower.right)
            val spanLeft = if (sharedRight - sharedLeft >= 12) sharedLeft else minOf(upper.centerX, lower.centerX)
            val spanRight = if (sharedRight - sharedLeft >= 12) sharedRight else maxOf(upper.centerX, lower.centerX)
            val colLeft = spanLeft.coerceIn(0, image.width - 1)
            val colRight = spanRight.coerceIn(colLeft + 1, image.width)
            val bandTop = (upper.bottom + 1).coerceIn(0, image.height - 1)
            val bandBottom = (lower.top - 1).coerceIn(bandTop, image.height)
            val colSpan = colRight - colLeft
            if (colSpan >= 10 && bandBottom - bandTop in 1..lineHeight * 3) {
                val band = RectI(colLeft, bandTop, colRight, bandBottom)
                val paper = cropBackgroundLuminance(image, band.expanded(4).clamped(image.width, image.height) ?: band)
                if (paper >= PAPER_BRIGHT_FLOOR) {
                    val darkCutoff = minOf(BORDER_DARK_CEILING, paper - 50f)
                    var hitCols = 0
                    for (x in colLeft until colRight) {
                        var hit = false
                        for (y in bandTop until bandBottom) {
                            if (Colors.luminance(image.get(x, y)) < darkCutoff) {
                                hit = true
                                break
                            }
                        }
                        if (hit) hitCols++
                    }
                    if (hitCols >= maxOf(8, (colSpan * 0.50f).roundToInt())) return true
                }
            }
        }

        // 3) Parallel rays between centers: a continuous dark ridge crossing bright paper at a
        // consistent mid-corridor distance across all 5 parallel rays separates two boxes even when
        // they sit diagonally and overlap slightly in both axes.
        val dx = (b.centerX - a.centerX).toDouble()
        val dy = (b.centerY - a.centerY).toDouble()
        val length = hypot(dx, dy)
        if (length >= maxOf(14.0, lineHeight * 0.9)) {
            val nx = -dy / length
            val ny = dx / length
            val steps = (length * 2.0).roundToInt().coerceIn(12, 512)
            val firstT = IntArray(5) { -1 }
            var rayHits = 0
            for ((rayIdx, offset) in intArrayOf(-6, -3, 0, 3, 6).withIndex()) {
                val sx = a.centerX + nx * offset
                val sy = a.centerY + ny * offset
                val ex = b.centerX + nx * offset
                val ey = b.centerY + ny * offset
                var maxLum = 0f
                var minLum = 255f
                var darkStep = -1
                val fromStep = (steps * 0.08).roundToInt().coerceAtLeast(1)
                val toStep = (steps * 0.92).roundToInt().coerceAtMost(steps - 1)
                for (step in fromStep..toStep) {
                    val t = step.toDouble() / steps.toDouble()
                    val px = (sx + (ex - sx) * t).roundToInt()
                    val py = (sy + (ey - sy) * t).roundToInt()
                    if (px !in 0 until image.width || py !in 0 until image.height) continue
                    // Only inspect the corridor strictly outside both glyph boxes so dark letter
                    // strokes inside [a] or [b] are never mistaken for a separating wall.
                    if (a.contains(px, py) || b.contains(px, py)) continue
                    val lum = Colors.luminance(image.get(px, py))
                    if (lum > maxLum) maxLum = lum
                    if (lum < minLum) {
                        minLum = lum
                        darkStep = step
                    }
                }
                if (maxLum >= 175f && minLum < BORDER_DARK_CEILING && maxLum - minLum >= 60f) {
                    firstT[rayIdx] = darkStep
                    rayHits++
                }
            }
            if (rayHits >= 4) {
                val valid = firstT.filter { it >= 0 }
                if (valid.max() - valid.min() <= maxOf(6, (steps * 0.16).roundToInt())) return true
            }
        }
        return false
    }

    private fun localBackgroundLuminance(image: ArgbImage, box: RectI): Float? {
        val clamped = box.clamped(image.width, image.height) ?: return null
        val step = maxOf(1, minOf(clamped.width, clamped.height) / 16)
        val samples = FloatArray(((clamped.width / step) + 1) * ((clamped.height / step) + 1))
        var count = 0
        var y = clamped.top
        while (y < clamped.bottom) {
            var x = clamped.left
            while (x < clamped.right) {
                samples[count++] = Colors.luminance(image.get(x, y))
                x += step
            }
            y += step
        }
        if (count < 4) return null
        val sorted = samples.copyOf(count).apply { sort() }
        // The 75th percentile samples the background paper/artwork rather than dark glyph strokes.
        return sorted[(count * 3) / 4]
    }

    private fun crossesWall(image: ArgbImage, a: RectI, b: RectI, lineHeight: Int): Boolean {
        val pad = maxOf(lineHeight * 2, 28)
        val crop = a.union(b).expanded(pad).clamped(image.width, image.height) ?: return false
        val w = crop.width
        val h = crop.height
        if (w < 8 || h < 8) return false

        val paperLum = cropBackgroundLuminance(image, crop)
        if (paperLum < PAPER_BRIGHT_FLOOR) return false
        val darkCutoff = minOf(BORDER_DARK_CEILING, paperLum - BORDER_CONTRAST)
        if (darkCutoff <= 0f) return false

        val total = w * h
        val labels = IntArray(total)
        val queue = IntArray(total)
        val isWall = BooleanArray(total / 2 + 4)
        var nextLabel = 1

        outer@ for (startY in 0 until h) {
            for (startX in 0 until w) {
                val startIdx = startY * w + startX
                if (labels[startIdx] != 0) continue
                if (Colors.luminance(image.get(crop.left + startX, crop.top + startY)) >= darkCutoff) continue

                val label = nextLabel++
                if (label >= isWall.size) break@outer
                var head = 0
                var tail = 0
                queue[tail++] = startIdx
                labels[startIdx] = label

                var minX = startX
                var maxX = startX
                var minY = startY
                var maxY = startY
                var area = 0
                while (head < tail) {
                    val idx = queue[head++]
                    val x = idx % w
                    val y = idx / w
                    area++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y

                    // 8-connected walk keeps 1px diagonal bubble arcs joined cleanly.
                    val nyFrom = (y - 1).coerceAtLeast(0)
                    val nyTo = (y + 1).coerceAtMost(h - 1)
                    val nxFrom = (x - 1).coerceAtLeast(0)
                    val nxTo = (x + 1).coerceAtMost(w - 1)
                    for (ny in nyFrom..nyTo) {
                        val rowBase = ny * w
                        for (nx in nxFrom..nxTo) {
                            if (nx == x && ny == y) continue
                            val nIdx = rowBase + nx
                            if (labels[nIdx] != 0) continue
                            if (Colors.luminance(image.get(crop.left + nx, crop.top + ny)) >= darkCutoff) continue
                            labels[nIdx] = label
                            queue[tail++] = nIdx
                        }
                    }
                }

                val compW = maxX - minX + 1
                val compH = maxY - minY + 1
                if (compW < lineHeight && compH < lineHeight) continue

                val avgRuns = averageRunsPerRow(labels, w, minX, maxX, minY, maxY, label)
                val fill = area.toFloat() / (compW * compH).coerceAtLeast(1).toFloat()
                // Tall bubble walls (even when touching a panel frame below) have low runs per row
                // and span well past a single line of text.
                val tallBubbleWall = compH >= maxOf((lineHeight * 1.55f).roundToInt(), 20) &&
                    avgRuns <= WALL_RUNS_LIMIT &&
                    (compW <= 6 || fill <= MAX_WALL_FILL || compH >= lineHeight * 2.4f)
                val upperBox = if (a.centerY <= b.centerY) a else b
                val lowerBox = if (upperBox === a) b else a
                val pageMinY = crop.top + minY
                val pageMaxY = crop.top + maxY
                val liesBetweenVertically = upperBox.bottom <= lowerBox.top + 4 &&
                    pageMinY >= upperBox.top + upperBox.height / 3 &&
                    pageMaxY <= lowerBox.bottom - lowerBox.height / 3
                val horizontalDivider = compW >= maxOf(minOf(a.width, b.width) / 2, lineHeight * 2) &&
                    compH <= maxOf(10, lineHeight / 2) &&
                    avgRuns <= HORIZONTAL_WALL_RUNS_LIMIT &&
                    liesBetweenVertically
                isWall[label] = tallBubbleWall || horizontalDivider
            }
        }

        val dx = (b.centerX - a.centerX).toDouble()
        val dy = (b.centerY - a.centerY).toDouble()
        val length = hypot(dx, dy)
        if (length < 4.0) return false
        val nx = -dy / length
        val ny = dx / length
        val steps = (length * 2.0).roundToInt().coerceIn(8, 1024)

        for (offset in intArrayOf(0, -3, 3, -6, 6)) {
            val sx = a.centerX + nx * offset
            val sy = a.centerY + ny * offset
            val ex = b.centerX + nx * offset
            val ey = b.centerY + ny * offset
            for (step in 1 until steps) {
                val t = step.toDouble() / steps.toDouble()
                val px = (sx + (ex - sx) * t).roundToInt() - crop.left
                val py = (sy + (ey - sy) * t).roundToInt() - crop.top
                if (px !in 0 until w || py !in 0 until h) continue
                val label = labels[py * w + px]
                if (label > 0 && label < isWall.size && isWall[label]) return true
            }
        }
        return false
    }

    private fun cropBackgroundLuminance(image: ArgbImage, crop: RectI): Float {
        val step = maxOf(1, minOf(crop.width, crop.height) / 32)
        val samples = FloatArray(((crop.width / step) + 1) * ((crop.height / step) + 1))
        var count = 0
        var y = crop.top
        while (y < crop.bottom) {
            var x = crop.left
            while (x < crop.right) {
                samples[count++] = Colors.luminance(image.get(x, y))
                x += step
            }
            y += step
        }
        if (count == 0) return 0f
        val sorted = samples.copyOf(count).apply { sort() }
        return sorted[(count * 3) / 4]
    }

    private fun averageRunsPerRow(
        labels: IntArray,
        width: Int,
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        label: Int,
    ): Float {
        var rows = 0
        var runs = 0
        for (y in minY..maxY) {
            var inRun = false
            var rowRuns = 0
            val base = y * width
            for (x in minX..maxX) {
                val hit = labels[base + x] == label
                if (hit && !inRun) rowRuns++
                inRun = hit
            }
            if (rowRuns > 0) {
                rows++
                runs += rowRuns
            }
        }
        return if (rows == 0) 0f else runs.toFloat() / rows.toFloat()
    }
}
