package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Turns the word/block boxes a comic text detector returns into single-line crops.
 *
 * CTD-1024 segments lettering, not lines: one component can cover a whole bubble while another
 * covers a single word. The layout pass first joins boxes that sit on the same row, then splits
 * any box that still spans several lines by its horizontal ink projection, and finally trims the
 * bubble wall or artwork that the detector's margin caught on either side. EasyOCR's CRNN reads
 * one line at a time, so this is what makes its output usable on comic pages.
 */
object OcrLineLayout {

    data class Options(
        val verticalOverlap: Float = 0.45f,
        val horizontalGapRatio: Float = 1.6f,
        val inkDelta: Float = 40f,
        val rowInkShare: Float = 0.04f,
        val columnInkShare: Float = 0.05f,
        val minRunHeight: Int = 4,
        val minLineHeight: Int = 8,
        val minLineWidth: Int = 6,
    )

    fun layout(
        image: ArgbImage,
        boxes: List<RectI>,
        options: Options = Options(),
    ): List<RectI> {
        val lines = ArrayList<RectI>()
        for (group in group(boxes, options)) {
            lines += splitLines(image, group, options)
        }
        return dedupe(lines).filter { it.width >= options.minLineWidth && it.height >= options.minLineHeight }
    }

    /** Joins boxes on the same row. Two boxes belong together when they overlap vertically and the horizontal gap is small. */
    fun group(boxes: List<RectI>, options: Options = Options()): List<RectI> {
        val lines = ArrayList<RectI>()
        for (box in boxes.filter { !it.isEmpty }.sortedWith(compareBy({ it.centerY }, { it.left }))) {
            var bestIndex = -1
            var bestScore = Float.MAX_VALUE
            for (index in lines.indices) {
                val line = lines[index]
                val overlap = min(box.bottom, line.bottom) - max(box.top, line.top)
                if (overlap < options.verticalOverlap * min(box.height, line.height)) continue
                // A display sound effect and the bubble's dialogue beside it are not one row of
                // lettering: their glyphs are drawn at very different sizes. Joining them hands
                // OCR one crop whose text mixes both, and the bubble's line is then erased and
                // translated together with the effect.
                val shorter = min(box.height, line.height).coerceAtLeast(1)
                if (max(box.height, line.height) > shorter * 2f) continue
                val gap = max(0, max(box.left, line.left) - min(box.right, line.right))
                if (gap > options.horizontalGapRatio * max(box.height, line.height)) continue
                val score = abs(box.centerY - line.centerY).toFloat()
                if (score < bestScore) {
                    bestScore = score
                    bestIndex = index
                }
            }
            if (bestIndex >= 0) {
                lines[bestIndex] = lines[bestIndex].union(box)
            } else {
                lines += box
            }
        }
        return lines
    }

    /** Splits one detected box into line boxes using the rows that actually carry ink. */
    fun splitLines(image: ArgbImage, box: RectI, options: Options = Options()): List<RectI> {
        val clamped = box.clamped(image.width, image.height) ?: return emptyList()
        val crop = image.crop(clamped)
        val gray = grayscale(crop)
        val median = backgroundMedian(crop, gray)
        val ink = BooleanArray(gray.size) { abs(gray[it] - median) > options.inkDelta }
        val rowCounts = IntArray(crop.height)
        for (y in 0 until crop.height) {
            var count = 0
            val row = y * crop.width
            for (x in 0 until crop.width) if (ink[row + x]) count++
            rowCounts[y] = count
        }
        val rowThreshold = max(1, (crop.width * options.rowInkShare).roundToInt())
        val runs = runs(rowCounts, rowThreshold)
        val merged = mergeRuns(runs, maxGap = 2)
        val tallest = merged.maxOfOrNull { it.second - it.first } ?: 0
        val kept = merged.filter { it.second - it.first >= max(options.minRunHeight, (tallest * 0.35f).roundToInt()) }
        if (kept.size <= 1) {
            return listOf(trimHorizontally(image, clamped, options))
        }
        val out = ArrayList<RectI>(kept.size)
        for ((start, end) in kept) {
            val pad = max(1, ((end - start) * 0.15f).roundToInt())
            val top = (clamped.top + start - pad).coerceAtLeast(0)
            val bottom = (clamped.top + end + pad).coerceAtMost(image.height)
            val line = RectI(clamped.left, top, clamped.right, bottom)
            val trimmed = trimHorizontally(image, line, options)
            if (trimmed.width >= options.minLineWidth && trimmed.height >= options.minLineHeight) {
                out += trimmed
            }
        }
        return out
    }

    /** Removes the empty margin (bubble wall, artwork) on the left and right of a line box. */
    fun trimHorizontally(image: ArgbImage, box: RectI, options: Options = Options()): RectI {
        val clamped = box.clamped(image.width, image.height) ?: return box
        val crop = image.crop(clamped)
        val gray = grayscale(crop)
        val median = backgroundMedian(crop, gray)
        val columnCounts = IntArray(crop.width)
        for (y in 0 until crop.height) {
            val row = y * crop.width
            for (x in 0 until crop.width) {
                if (abs(gray[row + x] - median) > options.inkDelta) columnCounts[x]++
            }
        }
        val threshold = max(1, (crop.height * options.columnInkShare).roundToInt())
        val active = BooleanArray(crop.width) { columnCounts[it] >= threshold }
        val gapLimit = max(2, crop.height / 3)
        val runs = ArrayList<Pair<Int, Int>>()
        var start = -1
        for (x in 0 until crop.width) {
            if (active[x] && start < 0) start = x
            if (!active[x] && start >= 0) {
                runs += start to x
                start = -1
            }
        }
        if (start >= 0) runs += start to crop.width
        if (runs.isEmpty()) return clamped
        val merged = ArrayList<Pair<Int, Int>>()
        for (run in runs) {
            if (merged.isNotEmpty() && run.first - merged.last().second <= gapLimit) {
                merged[merged.size - 1] = merged.last().first to run.second
            } else {
                merged += run
            }
        }
        if (merged.isEmpty()) return clamped
        // Drop a narrow bubble wall or artwork sliver at either edge, but keep every word in
        // between: taking only the widest run used to cut off words separated by a wide space.
        val edgeMinWidth = max(2, (crop.height * 0.35f).roundToInt())
        val kept = merged.toMutableList()
        if (kept.size > 1) {
            val first = kept.first()
            val gap = kept[1].first - first.second
            if (first.second - first.first < edgeMinWidth && gap > edgeMinWidth) kept.removeAt(0)
        }
        if (kept.size > 1) {
            val last = kept.last()
            val gap = last.first - kept[kept.size - 2].second
            if (last.second - last.first < edgeMinWidth && gap > edgeMinWidth) kept.removeAt(kept.size - 1)
        }
        val left = (clamped.left + kept.first().first - 2).coerceAtLeast(0)
        val right = (clamped.left + kept.last().second + 2).coerceAtMost(image.width)
        return RectI(left, clamped.top, right, clamped.bottom)
    }

    private fun dedupe(lines: List<RectI>): List<RectI> {
        val kept = ArrayList<RectI>(lines.size)
        for (line in lines.sortedByDescending { it.area }) {
            if (kept.none { existing -> existing.iou(line) > 0.5f || line.coverageBy(existing) > 0.8f }) {
                kept += line
            }
        }
        return kept.sortedWith(compareBy({ it.top }, { it.left }))
    }

    private fun grayscale(image: ArgbImage): FloatArray {
        val out = FloatArray(image.width * image.height)
        for (i in out.indices) {
            val pixel = image.pixels[i]
            out[i] = 0.299f * Colors.red(pixel) +
                0.587f * Colors.green(pixel) +
                0.114f * Colors.blue(pixel)
        }
        return out
    }

    private fun backgroundMedian(image: ArgbImage, gray: FloatArray): Float {
        val border = ArrayList<Float>((image.width + image.height) * 2)
        val lastRow = (image.height - 1) * image.width
        for (x in 0 until image.width) {
            border += gray[x]
            border += gray[lastRow + x]
        }
        for (y in 0 until image.height) {
            border += gray[y * image.width]
            border += gray[y * image.width + image.width - 1]
        }
        if (border.isEmpty()) return 0f
        val sorted = border.toFloatArray().apply { sort() }
        return sorted[sorted.size / 2]
    }

    private fun runs(counts: IntArray, threshold: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var start = -1
        for (y in counts.indices) {
            val active = counts[y] >= threshold
            if (active && start < 0) start = y
            if (!active && start >= 0) {
                out += start to y
                start = -1
            }
        }
        if (start >= 0) out += start to counts.size
        return out
    }

    private fun mergeRuns(runs: List<Pair<Int, Int>>, maxGap: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>(runs.size)
        for (run in runs) {
            if (out.isNotEmpty() && run.first - out.last().second <= maxGap) {
                out[out.size - 1] = out.last().first to run.second
            } else {
                out += run
            }
        }
        return out
    }
}
