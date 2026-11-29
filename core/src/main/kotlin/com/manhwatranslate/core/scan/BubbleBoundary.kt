package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Geometric barrier test between two text boxes (`RegionGrouper` / `RegionSplitter`).
 *
 * A pure row-gap check fails whenever a hand-lettered note sits beside a speech bubble's curved
 * or diagonal wall: the bounding boxes touch or overlap vertically, or a curved outline crosses
 * multiple rows instead of one flat horizontal line. Tracing a dark border component across the
 * segment joining the two boxes — alongside comparing their local paper luminance — keeps outer
 * margin notes from fusing into inner bubble dialogue.
 */
internal object BubbleBoundary {

    private const val MAX_BG_LUMINANCE_DIFF = 55f
    private const val PAPER_BRIGHT_FLOOR = 160f
    private const val BORDER_DARK_CEILING = 95f
    private const val BORDER_CONTRAST = 80f
    private const val WALL_RUNS_LIMIT = 2.35f
    private const val HORIZONTAL_WALL_RUNS_LIMIT = 1.6f
    private const val MAX_WALL_FILL = 0.45f

    fun separated(image: ArgbImage, a: RectI, b: RectI, lineHeight: Int): Boolean {
        val lh = lineHeight.coerceAtLeast(10)
        val lumA = localBackgroundLuminance(image, a)
        val lumB = localBackgroundLuminance(image, b)
        if (lumA != null && lumB != null && abs(lumA - lumB) > MAX_BG_LUMINANCE_DIFF) {
            return true
        }
        return crossesWall(image, a, b, lh)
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
        val isWall = BooleanArray(total / 4 + 4)
        var nextLabel = 1

        for (startY in 0 until h) {
            for (startX in 0 until w) {
                val startIdx = startY * w + startX
                if (labels[startIdx] != 0) continue
                if (Colors.luminance(image.get(crop.left + startX, crop.top + startY)) >= darkCutoff) continue

                val label = nextLabel++
                if (label >= isWall.size) break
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

                    if (x > 0) tail = pushDark(image, crop, darkCutoff, labels, queue, tail, idx - 1, x - 1, y, label)
                    if (x + 1 < w) tail = pushDark(image, crop, darkCutoff, labels, queue, tail, idx + 1, x + 1, y, label)
                    if (y > 0) tail = pushDark(image, crop, darkCutoff, labels, queue, tail, idx - w, x, y - 1, label)
                    if (y + 1 < h) tail = pushDark(image, crop, darkCutoff, labels, queue, tail, idx + w, x, y + 1, label)
                }

                val compW = maxX - minX + 1
                val compH = maxY - minY + 1
                if (compW < lineHeight && compH < lineHeight) continue

                val avgRuns = averageRunsPerRow(labels, w, minX, maxX, minY, maxY, label)
                val fill = area.toFloat() / (compW * compH).coerceAtLeast(1).toFloat()
                val tallBubbleWall = compH >= maxOf((lineHeight * 1.6f).roundToInt(), 22) &&
                    avgRuns <= WALL_RUNS_LIMIT &&
                    (compW <= 6 || fill <= MAX_WALL_FILL)
                val upperBox = if (a.centerY <= b.centerY) a else b
                val lowerBox = if (upperBox === a) b else a
                val pageMinY = crop.top + minY
                val pageMaxY = crop.top + maxY
                val liesBetweenVertically = pageMinY >= upperBox.top + upperBox.height / 3 &&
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
        val steps = length.roundToInt().coerceIn(8, 512)

        for (offset in intArrayOf(0, -3, 3)) {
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

    private fun pushDark(
        image: ArgbImage,
        crop: RectI,
        darkCutoff: Float,
        labels: IntArray,
        queue: IntArray,
        tail: Int,
        idx: Int,
        x: Int,
        y: Int,
        label: Int,
    ): Int {
        if (labels[idx] != 0) return tail
        if (Colors.luminance(image.get(crop.left + x, crop.top + y)) >= darkCutoff) return tail
        labels[idx] = label
        queue[tail] = idx
        return tail + 1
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
