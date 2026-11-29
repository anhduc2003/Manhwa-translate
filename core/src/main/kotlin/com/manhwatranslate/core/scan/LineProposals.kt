package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Turns a text probability mask into the boxes a reader can actually use.
 *
 * A segmentation model answers "which pixels are lettering", and its connected components are
 * single glyphs, or the pieces of one glyph a stylised sound effect is drawn from. Handing those
 * to the reader reads a word at a time, or a sound effect in fragments, and every fragment costs
 * a full OCR pass. The mask is regrouped here instead: fragments are joined along a baseline, each
 * line keeps the angle it is drawn at, and its box is the tight rectangle around the letters
 * rather than the axis-aligned frame a turned line would inflate.
 */
object LineProposals {

    data class Options(
        /** A component has to reach this probability somewhere to count as lettering at all. */
        val seedProbability: Float = 0.5f,
        /**
         * A seed grows through pixels above this lower probability, so a faint stroke stays with
         * its line while paper grain on its own never starts one.
         */
        val growProbability: Float = 0.24f,
        /** Smallest component kept, in mask pixels; below this it is speckle. */
        val minComponentArea: Int = 20,
        /** Smallest side kept, in mask pixels; a panel border or speed line is thinner. */
        val minComponentSide: Int = 3,
        /** Gap a glyph may leave to its neighbour on the same line, as a share of line height. */
        val joinGapRatio: Float = 1.15f,
        /**
         * How far a neighbour's centre may sit off the line's axis, as a share of line height.
         * Slanted lines step down as they go, so this is looser than the gap; a second line of
         * lettering sits at about one line height and stays out.
         */
        val joinCenterRatio: Float = 0.9f,
        /**
         * How much two components may differ in height and still share a line. Sound effects mix
         * letter sizes on one baseline, so this stays loose; the vertical-overlap test above is
         * what keeps a caption from joining a bubble line.
         */
        val joinHeightRatio: Float = 0.6f,
        /** A group thinner than this is a rule rather than lettering. */
        val minThickness: Int = 3,
        /** Share of its own box a group's letters must fill; empty frames are not text. */
        val minFill: Float = 0.04f,
        /** Below this turn a line is read level, and rotating the crop only blurs it. */
        val levelDegrees: Float = TextProposal.TURNED_DEGREES,
        /** Padding added around each proposal, as a share of its shorter side. */
        val padRatio: Float = 0.06f,
        /** Groups larger than this are background structure, not a line of lettering. */
        val maxComponents: Int = 4000,
    )

    /**
     * Regroups the mask in [probability] (`width` x `height`, values in `[0, 1]`) into line
     * proposals in source pixels, using [scaleX]/[scaleY] to map the mask back onto the page.
     */
    fun fromMask(
        probability: FloatArray,
        width: Int,
        height: Int,
        scaleX: Float,
        scaleY: Float,
        sourceWidth: Int,
        sourceHeight: Int,
        options: Options = Options(),
    ): List<TextProposal> {
        if (width <= 0 || height <= 0) return emptyList()
        if (probability.size < width * height) return emptyList()
        if (scaleX <= 0f || scaleY <= 0f || sourceWidth <= 0 || sourceHeight <= 0) return emptyList()

        val labelled = label(probability, width, height, options)
        val count = labelled.count
        if (count == 0) return emptyList()

        val parent = IntArray(count + 1) { it }
        fun find(node: Int): Int {
            var current = node
            while (parent[current] != current) {
                parent[current] = parent[parent[current]]
                current = parent[current]
            }
            return current
        }

        joinLines(labelled, options) { a, b ->
            val rootA = find(a)
            val rootB = find(b)
            if (rootA != rootB) parent[rootB] = rootA
        }

        val lines = LineAccumulator(count)
        for (component in 1..count) lines.addToGroup(find(component), labelled.stats[component])
        val angles = lines.angles()

        forEachMaskPixel(labelled.labels) { index, component ->
            val root = find(component)
            val x = index % width
            val y = index / width
            lines.project(root, angles[root], x, y)
        }

        val proposals = ArrayList<TextProposal>()
        for (root in lines.roots()) {
            var angle = angles[root]
            if (kotlin.math.abs(angle) < options.levelDegrees) angle = 0f
            var box = lines.proposal(root, angle, options, scaleX, scaleY) ?: continue
            if (angle != 0f &&
                maxOf(box.width, box.height) < minOf(box.width, box.height) * TURNED_ASPECT
            ) {
                // Levelling a nearly square crop gains the reader nothing and spends a turn on an
                // angle measured from the noise inside one glyph.
                angle = 0f
                box = lines.proposal(root, 0f, options, scaleX, scaleY) ?: continue
            }
            val clipped = box.clamped(sourceWidth, sourceHeight) ?: continue
            if (clipped.width < 6 || clipped.height < 6) continue
            proposals += TextProposal(box = clipped, angleDegrees = angle)
        }
        return proposals.sortedWith(compareByDescending<TextProposal> { it.box.area })
    }

    private class Labels(
        val labels: IntArray,
        val count: Int,
        val stats: Array<Component?>,
    )

    private class Component(
        val area: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val sumX: Double,
        val sumY: Double,
        val sumXX: Double,
        val sumYY: Double,
        val sumXY: Double,
    ) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val centerX: Double get() = sumX / area
        val centerY: Double get() = sumY / area
    }

    /**
     * Hysteresis labelling: a component must reach [Options.seedProbability] somewhere, then grows
     * through every neighbouring pixel above [Options.growProbability]. A single threshold either
     * loses the faint end of a brush stroke or floods the page with grain, and lettering on dark
     * artwork is exactly the case where the two differ.
     */
    private fun label(
        probability: FloatArray,
        width: Int,
        height: Int,
        options: Options,
    ): Labels {
        val total = width * height
        val labels = IntArray(total)
        val stack = IntArray(total)
        val components = ArrayList<Component>(64)
        val ids = ArrayList<Int>(64)
        var next = 0

        for (start in 0 until total) {
            if (labels[start] != 0) continue
            if (probability[start] < options.seedProbability) continue
            next++
            var top = Int.MAX_VALUE
            var left = Int.MAX_VALUE
            var bottom = Int.MIN_VALUE
            var right = Int.MIN_VALUE
            var area = 0
            var sumX = 0.0
            var sumY = 0.0
            var sumXX = 0.0
            var sumYY = 0.0
            var sumXY = 0.0
            var size = 0
            stack[size++] = start
            labels[start] = next

            while (size > 0) {
                val index = stack[--size]
                val x = index % width
                val y = index / width
                area++
                sumX += x
                sumY += y
                sumXX += x.toDouble() * x
                sumYY += y.toDouble() * y
                sumXY += x.toDouble() * y
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                if (x > 0) size = push(probability, labels, stack, size, index - 1, next, options)
                if (x + 1 < width) size = push(probability, labels, stack, size, index + 1, next, options)
                if (y > 0) size = push(probability, labels, stack, size, index - width, next, options)
                if (y + 1 < height) size = push(probability, labels, stack, size, index + width, next, options)
            }

            if (area < options.minComponentArea) {
                // Speckle keeps its label so it is never re-seeded, but never becomes a component.
                labels[start] = SPECKLE
                continue
            }
            val component = Component(
                area = area,
                left = left,
                top = top,
                right = right + 1,
                bottom = bottom + 1,
                sumX = sumX,
                sumY = sumY,
                sumXX = sumXX,
                sumYY = sumYY,
                sumXY = sumXY,
            )
            if (component.width < options.minComponentSide || component.height < options.minComponentSide) {
                labels[start] = SPECKLE
                continue
            }
            components += component
            ids += next
        }

        val stats = arrayOfNulls<Component>(next + 1)
        for ((index, id) in ids.withIndex()) stats[id] = components[index]
        return Labels(labels, next, stats)
    }

    private fun push(
        probability: FloatArray,
        labels: IntArray,
        stack: IntArray,
        size: Int,
        index: Int,
        component: Int,
        options: Options,
    ): Int {
        if (labels[index] != 0 || probability[index] < options.growProbability) return size
        labels[index] = component
        stack[size] = index
        return size + 1
    }

    /**
     * Joins components that sit on one baseline: they overlap vertically, are of comparable
     * height, and are no further apart than a word gap. Pairwise over components rather than over
     * pixels, because a page holds hundreds of them, not thousands.
     */
    private fun joinLines(labelled: Labels, options: Options, union: (Int, Int) -> Unit) {
        val count = labelled.count
        // Grouping is quadratic in the number of components, and a page with this many of them is
        // texture rather than lettering; leaving them unjoined costs one proposal per fragment,
        // which the reader still tries, where a runaway grouping pass would stall the page.
        if (count > options.maxComponents) return
        for (a in 1..count) {
            val first = labelled.stats[a] ?: continue
            for (b in a + 1..count) {
                val second = labelled.stats[b] ?: continue
                if (!shareLine(first, second, options)) continue
                union(a, b)
            }
        }
    }

    /**
     * Whether two components belong to the same line of lettering, as a row or as a column.
     *
     * The test is on centre distance rather than on overlap, because a line drawn along a slant
     * has neighbours that barely overlap vertically while still being one word, and a column of
     * stacked glyphs overlaps vertically not at all. Comparing the centres against the taller (or
     * wider) of the pair keeps a chain of joins from walking off along the artwork.
     */
    private fun shareLine(a: Component, b: Component, options: Options): Boolean {
        val taller = maxOf(a.height, b.height)
        val wider = maxOf(a.width, b.width)
        val shorter = minOf(a.height, b.height)
        val narrower = minOf(a.width, b.width)
        val gapX = maxOf(a.left, b.left) - minOf(a.right, b.right)
        val gapY = maxOf(a.top, b.top) - minOf(a.bottom, b.bottom)
        val centerGapY = kotlin.math.abs(a.centerY - b.centerY)
        val centerGapX = kotlin.math.abs(a.centerX - b.centerX)

        val sameRow = shorter.toFloat() >= taller * options.joinHeightRatio &&
            centerGapY <= taller * options.joinCenterRatio &&
            gapX <= taller * options.joinGapRatio
        if (sameRow) return true

        // A column is judged by the smaller glyph, not by the group's width: two long lines of
        // lettering are as wide as each other and would otherwise pass the column test with a
        // line-height gap between them.
        val glyph = minOf(a.width, a.height, b.width, b.height)
        val sameColumn = narrower.toFloat() >= wider * options.joinHeightRatio &&
            centerGapX <= glyph * options.joinCenterRatio &&
            gapY <= glyph * options.joinGapRatio
        return sameColumn
    }

    private class LineAccumulator(count: Int) {
        private val areas = IntArray(count + 1)
        private val sumX = DoubleArray(count + 1)
        private val sumY = DoubleArray(count + 1)
        private val sumXX = DoubleArray(count + 1)
        private val sumYY = DoubleArray(count + 1)
        private val sumXY = DoubleArray(count + 1)
        private val minU = DoubleArray(count + 1) { Double.MAX_VALUE }
        private val maxU = DoubleArray(count + 1) { -Double.MAX_VALUE }
        private val minV = DoubleArray(count + 1) { Double.MAX_VALUE }
        private val maxV = DoubleArray(count + 1) { -Double.MAX_VALUE }
        private val used = BooleanArray(count + 1)

        fun addToGroup(root: Int, component: Component?) {
            if (component == null) return
            used[root] = true
            areas[root] += component.area
            sumX[root] += component.sumX
            sumY[root] += component.sumY
            sumXX[root] += component.sumXX
            sumYY[root] += component.sumYY
            sumXY[root] += component.sumXY
        }

        /** Principal-axis turn of each group, in degrees clockwise, from its own second moments. */
        fun angles(): FloatArray {
            val angles = FloatArray(areas.size)
            for (root in areas.indices) {
                if (!used[root] || areas[root] == 0) continue
                val n = areas[root].toDouble()
                val cx = sumX[root] / n
                val cy = sumY[root] / n
                val mu20 = sumXX[root] / n - cx * cx
                val mu02 = sumYY[root] / n - cy * cy
                val mu11 = sumXY[root] / n - cx * cy
                if (abs(mu11) < 1e-6 && abs(mu20 - mu02) < 1e-6) continue
                // A group that is nearly round has no axis: its moments still produce an angle,
                // but it is the angle of the noise inside a glyph rather than of a line. The
                // eigenvalues of the covariance say how elongated the group really is.
                val spread = kotlin.math.sqrt(((mu20 - mu02) / 2).let { it * it } + mu11 * mu11)
                val major = (mu20 + mu02) / 2 + spread
                val minor = (mu20 + mu02) / 2 - spread
                if (minor <= 1e-6 || major / minor < ELONGATION_TO_TILT) continue
                val degrees = Math.toDegrees(0.5 * atan2(2.0 * mu11, mu20 - mu02)).toFloat()
                // Moments cannot tell a line from the same line turned by 180 degrees, and a
                // column of stacked glyphs reads upright whatever its own axis says.
                angles[root] = if (abs(degrees) > 45f) 0f else degrees
            }
            return angles
        }

        fun project(root: Int, angle: Float, x: Int, y: Int) {
            if (!used[root]) return
            val radians = Math.toRadians(angle.toDouble())
            val cos = cos(radians)
            val sin = sin(radians)
            val u = x * cos + y * sin
            val v = -x * sin + y * cos
            if (u < minU[root]) minU[root] = u
            if (u > maxU[root]) maxU[root] = u
            if (v < minV[root]) minV[root] = v
            if (v > maxV[root]) maxV[root] = v
        }

        fun roots(): List<Int> = areas.indices.filter { used[it] }

        /** The tight box around one group, in source pixels, or null when it is not lettering. */
        fun proposal(
            root: Int,
            angle: Float,
            options: Options,
            scaleX: Float,
            scaleY: Float,
        ): RectI? {
            if (!used[root] || minU[root] > maxU[root]) return null
            val widthU = maxU[root] - minU[root] + 1.0
            val heightV = maxV[root] - minV[root] + 1.0
            if (heightV < options.minThickness && widthU > heightV * 8) return null
            if (widthU < options.minThickness && heightV > widthU * 8) return null
            val fill = areas[root] / (widthU * heightV)
            if (fill < options.minFill) return null

            val pad = maxOf(1.0, minOf(widthU, heightV) * options.padRatio)
            val halfU = widthU / 2.0 + pad
            val halfV = heightV / 2.0 + pad
            val centerU = (minU[root] + maxU[root]) / 2.0
            val centerV = (minV[root] + maxV[root]) / 2.0
            val radians = Math.toRadians(angle.toDouble())
            val cos = cos(radians)
            val sin = sin(radians)
            val centerX = centerU * cos - centerV * sin
            val centerY = centerU * sin + centerV * cos

            val cornersX = DoubleArray(4)
            val cornersY = DoubleArray(4)
            val du = doubleArrayOf(-halfU, halfU, halfU, -halfU)
            val dv = doubleArrayOf(-halfV, -halfV, halfV, halfV)
            for (corner in 0 until 4) {
                cornersX[corner] = centerX + du[corner] * cos - dv[corner] * sin
                cornersY[corner] = centerY + du[corner] * sin + dv[corner] * cos
            }
            val left = (cornersX.min() / scaleX).roundToInt()
            val top = (cornersY.min() / scaleY).roundToInt()
            val right = (cornersX.max() / scaleX).roundToInt()
            val bottom = (cornersY.max() / scaleY).roundToInt()
            return RectI(left, top, maxOf(right, left + 1), maxOf(bottom, top + 1))
        }
    }

    private inline fun forEachMaskPixel(labels: IntArray, action: (Int, Int) -> Unit) {
        for (index in labels.indices) {
            val component = labels[index]
            if (component > 0) action(index, component)
        }
    }

    /** Label of a region too small to be lettering; never re-seeded, never reported. */
    private const val SPECKLE = -1

    /** How elongated a group must be before its principal axis is taken for a drawn slant. */
    private const val ELONGATION_TO_TILT = 2.0

    /** How elongated a proposal must be before turning its crop is worth the risk. */
    private const val TURNED_ASPECT = 1.3f
}
