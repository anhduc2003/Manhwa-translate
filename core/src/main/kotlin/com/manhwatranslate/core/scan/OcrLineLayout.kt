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
        /** Two boxes whose heights differ by more than this are different lettering, not one row. */
        val maxHeightRatio: Float = 1.8f,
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
        val usable = boxes.filter { !it.isEmpty }
        if (usable.isEmpty()) return emptyList()
        // A tall narrow box that spans several lines is a vertical slice of a multi-line block,
        // not a line of its own. It is kept aside and used to widen the rows it crosses, so the
        // left edge of a caption is not lost when the detector merged those letters vertically.
        val tallSlices = usable.filter { isTallSlice(it) }
        val normal = usable.filter { it !in tallSlices }
        if (normal.isEmpty()) return usable
        val lines = ArrayList<RectI>()
        for (box in normal.sortedWith(compareBy({ it.centerY }, { it.left }))) {
            var bestIndex = -1
            var bestScore = Float.MAX_VALUE
            for (index in lines.indices) {
                val line = lines[index]
                if (!sameRow(box, line, options)) continue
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
        // A box that arrives before the row it belongs to starts its own group and never joins
        // the row later, leaving a word fragment beside the line it came from. Merge groups that
        // still describe the same row until no pair is left.
        mergeSameRow(lines, options)
        for (slice in tallSlices) {
            for (index in lines.indices) {
                val line = lines[index]
                val overlap = min(slice.bottom, line.bottom) - max(slice.top, line.top)
                if (overlap < min(slice.height, line.height) * 0.25f) continue
                val gap = max(0, max(slice.left, line.left) - min(slice.right, line.right))
                if (gap > options.horizontalGapRatio * max(slice.height, line.height)) continue
                lines[index] = RectI(
                    left = min(line.left, slice.left),
                    top = line.top,
                    right = max(line.right, slice.right),
                    bottom = line.bottom,
                )
            }
        }
        // Widening the rows with the tall slices can close a gap that was too wide before, so
        // two halves of the same line may now touch.
        mergeSameRow(lines, options)
        return lines
    }

    private fun mergeSameRow(lines: MutableList<RectI>, options: Options) {
        var merged = true
        while (merged) {
            merged = false
            outer@ for (i in lines.indices) {
                for (j in i + 1 until lines.size) {
                    if (!sameRow(lines[i], lines[j], options)) continue
                    lines[i] = lines[i].union(lines[j])
                    lines.removeAt(j)
                    merged = true
                    break@outer
                }
            }
        }
    }

    private fun isTallSlice(box: RectI): Boolean =
        box.height >= 80 && box.height > box.width * 1.4f

    private fun sameRow(first: RectI, second: RectI, options: Options): Boolean {
        val overlap = min(first.bottom, second.bottom) - max(first.top, second.top)
        if (overlap < options.verticalOverlap * min(first.height, second.height)) return false
        // A display sound effect and the bubble's dialogue beside it are not one row of
        // lettering: their glyphs are drawn at very different sizes. Joining them hands OCR one
        // crop whose text mixes both, and the bubble's line is then erased and translated
        // together with the effect. A tall box that spans two lines is also not one row.
        val shorter = min(first.height, second.height).coerceAtLeast(1)
        if (max(first.height, second.height) > shorter * options.maxHeightRatio) return false
        val gap = max(0, max(first.left, second.left) - min(first.right, second.right))
        return gap <= options.horizontalGapRatio * max(first.height, second.height)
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


    /**
     * Re-detects a tall detected block inside its own crop.
     *
     * CTD segments lettering on a whole tile; a multi-line caption that is small relative to the
     * tile comes back as one tall box, and the recogniser cannot read three lines from one crop.
     * Cropping the block and running the detector again gives it the whole input, so the same
     * model splits the caption into its word boxes and [layout] can rebuild the lines. A block
     * that is already a single line is left alone.
     */
    fun refineTallBlocks(
        image: ArgbImage,
        boxes: List<RectI>,
        gap: Int = 6,
        detect: (ArgbImage) -> List<RectI>,
    ): List<RectI> {
        if (boxes.isEmpty()) return boxes
        val components = connectedComponents(boxes, gap)
        val result = ArrayList<RectI>(boxes.size)
        for (component in components) {
            val union = component.reduce { first, second -> first.union(second) }
            if (component.none { isTallBlock(it) } || union.width < 120 || union.height < 120) {
                result += component
                continue
            }
            val crop = union.clamped(image.width, image.height)
            if (crop == null) {
                result += component
                continue
            }
            val sub = try {
                detect(image.crop(crop))
            } catch (_: Exception) {
                emptyList()
            }
            if (sub.isEmpty()) {
                result += component
                continue
            }
            val mapped = sub.map { it.translated(crop.left, crop.top) }
            val subUnion = mapped.reduce { first, second -> first.union(second) }
            val covered = subUnion.intersection(union)?.area ?: 0L
            if (covered < union.area * 0.5f) {
                result += component
                continue
            }
            result += mapped
        }
        return result
    }

    private fun isTallBlock(box: RectI): Boolean =
        box.width >= 120 && box.height >= 120 && box.height > box.width * 0.25f

    private fun connectedComponents(boxes: List<RectI>, gap: Int): List<List<RectI>> {
        val remaining = boxes.toMutableList()
        val components = ArrayList<List<RectI>>()
        while (remaining.isNotEmpty()) {
            val seed = remaining.removeAt(remaining.size - 1)
            val component = ArrayList<RectI>()
            component += seed
            var index = 0
            while (index < component.size) {
                val current = component[index++]
                val expanded = current.expanded(gap)
                var i = 0
                while (i < remaining.size) {
                    if (expanded.intersects(remaining[i])) {
                        component += remaining.removeAt(i)
                    } else {
                        i++
                    }
                }
            }
            components += component
        }
        return components
    }

    private fun dedupe(lines: List<RectI>): List<RectI> {
        val kept = ArrayList<RectI>(lines.size)
        for (line in lines.sortedByDescending { it.area }) {
            if (kept.none { existing -> existing.iou(line) > 0.5f || line.coverageBy(existing) > 0.8f }) {
                kept += line
            }
        }
        // A tall box that spans two lines is covered by the union of the lines it crosses even
        // when neither line alone covers most of it. Keeping it hands the recogniser a crop of
        // two lines, which it reads as garbage.
        val filtered = kept.filter { line ->
            val others = kept.filter { it !== line }
            if (others.isEmpty()) return@filter true
            coveredShare(line, others) < 0.7f
        }
        return filtered.sortedWith(compareBy({ it.top }, { it.left }))
    }

    private fun coveredShare(box: RectI, others: List<RectI>): Float {
        if (box.area <= 0L) return 0f
        val steps = 8
        var covered = 0
        var total = 0
        for (iy in 0 until steps) {
            val y = box.top + ((iy + 0.5f) * box.height / steps).toInt()
            for (ix in 0 until steps) {
                val x = box.left + ((ix + 0.5f) * box.width / steps).toInt()
                total++
                if (others.any { it.contains(x, y) }) covered++
            }
        }
        return if (total == 0) 0f else covered.toFloat() / total.toFloat()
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
