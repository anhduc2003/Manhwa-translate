package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextRegion
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class TextAlignment {
    LEFT,
    CENTER,
    RIGHT,
}

/**
 * On-device document layout & container analyzer:
 * 1. Infers original paragraph alignment (`LEFT`, `CENTER`, `RIGHT`) from OCR line positions.
 * 2. Fits the interior of the container around a region by ray marching from its centre, so a
 *    translation can use the whole of a bubble rather than its bounding rectangle.
 * 3. Orders regions by horizontal panel bands (gutter-separated) before left-to-right sorting.
 */
object BubbleLayoutAnalyzer {

    /** Rays cast around the region; 96 is one every 3.75 degrees, fine enough for a bubble wall. */
    private const val RAY_COUNT = 96

    /** How far a ray may travel before the interior is called unbounded, as a share of the box. */
    private const val REACH_FACTOR = 2.5f
    private const val MIN_REACH_PX = 40f
    private const val MAX_REACH_PX = 1400f

    /**
     * How far from the paper a pixel has to be to count as a wall. The seam an eraser leaves
     * between the repainted text area and the paper around it is only a few levels wide, while a
     * bubble outline is a hard edge, so the test is on brightness contrast rather than raw colour.
     */
    private const val WALL_CONTRAST = 40f
    private const val WALL_DISTANCE = 60f
    private const val WALL_SAMPLES = 2
    private const val MAX_WALL_PX = 8

    /** Rays that must find a wall before the geometry is trusted at all. */
    private const val MIN_WALL_SHARE = 0.28f

    /**
     * Every direction is capped at this multiple of the fitted shape. A ray that slipped out
     * through a gap in the outline — the tail's opening, or a stretch the eraser took with it —
     * carries on across the page and lands on whatever is next, which is nowhere near the
     * container. The fit says how far the container plausibly reaches; the cap keeps a ray from
     * inventing a wall beyond it.
     */
    private const val FIT_CAP = 1.08f

    /**
     * Quantile of the hits the shape is read from. Taking the extent of the walls at a high
     * quantile rather than the farthest hit is what makes the fit ignore the handful of rays that
     * escaped: a bubble wall covers most directions, the artwork beyond covers a few.
     */
    private const val FIT_QUANTILE = 0.75
    private const val FIT_MIN_POINTS = 12

    /** |cos| at [FIT_QUANTILE] for directions spread evenly around the circle. */
    private const val QUANTILE_COS = 0.924f

    /**
     * How far past the lettering the interior may reach, in either direction, as a multiple of the
     * lettering's own box.
     *
     * A bubble can be many times the size of the line inside it — one short caption in a tall
     * sphere is a tenth of its height — and a caller deciding whether a measurement is really the
     * bubble around this text has to refuse an interior that far past it, because the same shape
     * also describes a wall missed and a ray that crossed the page. Handing back the part of the
     * interior that scales with the lettering keeps the measurement usable there: the text is set
     * in the bubble's own space instead of in the line box, which is a third of the size.
     */
    private const val MAX_INTERIOR_GROWTH = 4f

    /** A row this much narrower than the widest row is a bubble tail, not somewhere to set text. */
    private const val BODY_SHARE = 0.35f
    private const val SPAN_SMOOTHING = 3

    /** Clearance kept from the outline, as a share of its measured thickness, plus a pixel or two. */
    private const val CLEARANCE_FACTOR = 0.7f
    private const val CLEARANCE_FLOOR_PX = 1.6f

    @JvmOverloads
    fun inferAlignment(region: TextRegion, container: TextContainer? = null): TextAlignment {
        // Curved/oval speech bubbles should stay centered even when one or two OCR lines lose an edge glyph.
        if (container != null && container.foundOutline && container.interiorShare < 0.90f) {
            return TextAlignment.CENTER
        }
        val lines = region.lines
        if (lines.size < 2) return TextAlignment.CENTER
        val minLeft = lines.minOf { it.box.left }
        val maxRight = lines.maxOf { it.box.right }
        val leftSpread = lines.maxOf { abs(it.box.left - minLeft) }
        val rightSpread = lines.maxOf { abs(maxRight - it.box.right) }
        val centerAvg = lines.map { it.box.centerX }.average()
        val centerSpread = lines.maxOf { abs(it.box.centerX - centerAvg) }
        return when {
            leftSpread <= 6 && centerSpread > leftSpread + 6.0 && rightSpread > leftSpread + 8 -> TextAlignment.LEFT
            rightSpread <= 6 && centerSpread > rightSpread + 6.0 && leftSpread > rightSpread + 8 -> TextAlignment.RIGHT
            else -> TextAlignment.CENTER
        }
    }

    /**
     * The interior of the container around [baseBox], as far as the cleaned page shows it.
     *
     * Rays leave the region centre in every direction and stop on the first wall they meet, which
     * gives the interior as a star-shaped region: round bubbles come out round, and a rectangle
     * comes out rectangular without being special-cased. A ray that finds no wall is interpolated
     * from the walls on either side of it, because a bubble whose outline is partly covered by
     * artwork or partly eaten by the eraser still has the other three sides. Rays that shoot into
     * a tail are pulled back to their neighbourhood, so words never wander down the point.
     *
     * The page is axis-aligned even when the lettering is not, so the walls are found in page
     * space and the resulting spans are turned into the region's own frame. That is what lets a
     * rotated bubble use its interior instead of falling back to the OCR box.
     */
    fun interior(
        cleaned: ArgbImage,
        baseBox: RectI,
        desired: RectI,
        rotationDegrees: Float = 0f,
    ): TextContainer {
        val fallback = TextContainer.rectangle(desired, paddingOf(desired))
        val base = baseBox.clamped(cleaned.width, cleaned.height) ?: return fallback
        val want = desired.clamped(cleaned.width, cleaned.height) ?: return fallback
        if (base.isEmpty || want.width < 12 || want.height < 12) return fallback

        val cx = base.centerX.coerceIn(1, cleaned.width - 2)
        val cy = base.centerY.coerceIn(1, cleaned.height - 2)
        val paper = cleaned.get(cx, cy)
        if (!interiorIsFlat(cleaned, cx, cy, want, paper)) return fallback

        val reach = (max(want.width, want.height) * REACH_FACTOR)
            .coerceIn(MIN_REACH_PX, MAX_REACH_PX)
        val walls = marchRays(cleaned, cx, cy, reach, paper)
        val found = walls.distance.indices.filter { walls.distance[it] > 0f }
        if (found.size < RAY_COUNT * MIN_WALL_SHARE) return fallback

        val radius = fittedRadius(walls.distance, found) ?: interpolate(walls.distance, found)
        val thickness = medianThickness(walls.thickness)
        val sizeLimit = min(want.width, want.height) * 0.05f
        val pad = max(CLEARANCE_FLOOR_PX, thickness * CLEARANCE_FACTOR + 1f)
            .coerceAtMost(max(CLEARANCE_FLOOR_PX, sizeLimit))

        // Points of the usable interior, in page space, turned into the region's own frame.
        val radians = Math.toRadians(-rotationDegrees.toDouble())
        val cosR = cos(radians).toFloat()
        val sinR = sin(radians).toFloat()
        val px = FloatArray(RAY_COUNT)
        val py = FloatArray(RAY_COUNT)
        for (index in 0 until RAY_COUNT) {
            val angle = index * 2.0 * Math.PI / RAY_COUNT
            val usable = (radius[index] - pad).coerceAtLeast(1f)
            val x = cx + usable * cos(angle).toFloat()
            val y = cy + usable * sin(angle).toFloat()
            val dx = x - cx
            val dy = y - cy
            px[index] = cx + dx * cosR - dy * sinR
            py[index] = cy + dx * sinR + dy * cosR
        }

        val raw = polygonBounds(px, py, cleaned) ?: return fallback
        val spans = rowSpans(px, py, raw) ?: return fallback
        val body = bodyRows(spans.first, spans.second) ?: return fallback
        val fitted = RectI(raw.left, raw.top + body.first, raw.right, raw.top + body.last + 1)
        // The interior is handed back scaled to the lettering: the part of the bubble a block of
        // this size can be set in without the caller having to believe in a shape nine times the
        // line it surrounds. Rows outside the cap are dropped and the rest are trimmed to it, so
        // what comes back is the bubble's own outline, closer in.
        val capWidth = (base.width * MAX_INTERIOR_GROWTH).roundToInt()
        val capHeight = (base.height * MAX_INTERIOR_GROWTH).roundToInt()
        val cap = RectI(
            base.centerX - capWidth / 2,
            base.centerY - capHeight / 2,
            base.centerX - capWidth / 2 + capWidth,
            base.centerY - capHeight / 2 + capHeight,
        )
        val firstRow = (max(fitted.top, cap.top) - fitted.top).coerceIn(0, body.last - body.first)
        val lastRow = (min(fitted.bottom, cap.bottom) - fitted.top).coerceIn(firstRow + 1, body.last - body.first + 1)
        if (lastRow - firstRow < 3) return fallback
        val bounds = RectI(fitted.left, fitted.top + firstRow, fitted.right, fitted.top + lastRow)
        // A flat page with a border around it is not a bubble: the rays run to the page edge and
        // the interior becomes the page, so a translation set in it is laid out across the whole
        // page and spills out of the lettering's own box. A container that spans the page while
        // the lettering keeps a margin from its edges is the page, not a bubble.
        if (spansPage(bounds, base, cleaned.width, cleaned.height)) return fallback
        val lefts = IntArray(lastRow - firstRow) { index ->
            max(spans.first[body.first + firstRow + index], cap.left)
        }
        val rights = IntArray(lastRow - firstRow) { index ->
            min(spans.second[body.first + firstRow + index], cap.right)
        }
        val widest = (0 until lefts.size).maxOfOrNull { rights[it] - lefts[it] } ?: 0
        if (widest <= 0) return fallback
        smooth(lefts, rights)
        val container = TextContainer.ofSpans(
            bounds = bounds,
            paddingPx = 0f,
            outlinePx = thickness,
            foundOutline = true,
            lefts = lefts,
            rights = rights,
        )
        if (container.interiorArea <= 0L || container.maxWidth < 8f) return fallback
        return container
    }

    /**
     * Keeps [constrainToContainer]'s contract for callers that only need a rectangle, but the
     * pipeline now lays out inside the whole interior.
     */
    fun constrainToContainer(
        cleaned: ArgbImage,
        baseBox: RectI,
        desired: RectI,
        rotationDegrees: Float = 0f,
    ): RectI = interior(cleaned, baseBox, desired, rotationDegrees).bounds

    private fun paddingOf(box: RectI): Float =
        maxOf(2f, minOf(box.width, box.height) * 0.05f)

    /**
     * True when [interior] spans the page across or down while [lettering] keeps a margin from
     * those edges. A bubble that really is full-bleed keeps its lettering near the edge, so it is
     * not rejected; a page-wide interior around a block that sits well inside the page is the page.
     */
    private fun spansPage(interior: RectI, lettering: RectI, pageWidth: Int, pageHeight: Int): Boolean {
        val margin = max(8, min(pageWidth, pageHeight) / 80)
        val across = interior.left <= margin && interior.right >= pageWidth - margin &&
            lettering.left >= margin && pageWidth - lettering.right >= margin
        val down = interior.top <= margin && interior.bottom >= pageHeight - margin &&
            lettering.top >= margin && pageHeight - lettering.bottom >= margin
        return across || down
    }

    private class Walls(val distance: FloatArray, val thickness: FloatArray)

    /**
     * Distance to the first wall in every direction, or -1 where the ray left the page or found
     * none, plus how thick that wall is along the ray.
     */
    private fun marchRays(cleaned: ArgbImage, cx: Int, cy: Int, reach: Float, paper: Int): Walls {
        val distance = FloatArray(RAY_COUNT) { -1f }
        val thickness = FloatArray(RAY_COUNT)
        for (index in 0 until RAY_COUNT) {
            val angle = index * 2.0 * Math.PI / RAY_COUNT
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            var walked = 1f
            var run = 0
            while (walked <= reach) {
                val x = (cx + dx * walked).roundToInt()
                val y = (cy + dy * walked).roundToInt()
                if (x < 0 || y < 0 || x >= cleaned.width || y >= cleaned.height) break
                if (isWall(cleaned.get(x, y), paper)) {
                    run++
                    if (run >= WALL_SAMPLES) {
                        distance[index] = (walked - run + 1).coerceAtLeast(1f)
                        var depth = run.toFloat()
                        var probe = walked + 1f
                        while (depth < MAX_WALL_PX && probe < reach + MAX_WALL_PX) {
                            val px = (cx + dx * probe).roundToInt()
                            val py = (cy + dy * probe).roundToInt()
                            if (px < 0 || py < 0 || px >= cleaned.width || py >= cleaned.height) break
                            if (!isWall(cleaned.get(px, py), paper)) break
                            depth += 1f
                            probe += 1f
                        }
                        thickness[index] = depth
                        break
                    }
                } else {
                    run = 0
                }
                walked += 1f
            }
        }
        return Walls(distance, thickness)
    }

    /**
     * The container's outline as an axis-aligned ellipse fitted to the walls that were found.
     *
     * A bubble wall is smooth, so a few dozen hits describe it even when a third of the outline is
     * gone. The fit is what the directions without a wall fall back to, and what caps directions
     * whose hit is implausibly far: a ray that escaped through a gap lands on the artwork beyond,
     * not on this container's own wall.
     *
     * Returns null when the hits do not describe an ellipse, in which case the caller interpolates
     * between neighbours instead.
     */
    private fun fittedRadius(walls: FloatArray, found: List<Int>): FloatArray? {
        if (found.size < FIT_MIN_POINTS) return null
        val across = FloatArray(found.size) {
            kotlin.math.abs((walls[found[it]] * cos(angle(found[it]))).toFloat())
        }
        val down = FloatArray(found.size) {
            kotlin.math.abs((walls[found[it]] * sin(angle(found[it]))).toFloat())
        }
        across.sort()
        down.sort()
        val semiX = across[(across.size * FIT_QUANTILE).toInt().coerceAtMost(across.lastIndex)] / QUANTILE_COS
        val semiY = down[(down.size * FIT_QUANTILE).toInt().coerceAtMost(down.lastIndex)] / QUANTILE_COS
        if (semiX < 4f || semiY < 4f) return null

        // Detect rectangular narration/caption boxes whose corners extend past an inscribed ellipse
        // so we preserve full line width near top and bottom instead of clipping corners.
        var diagCount = 0
        var rectDiagCount = 0
        for (index in found) {
            val theta = angle(index)
            val absCos = abs(cos(theta)).toFloat()
            val absSin = abs(sin(theta)).toFloat()
            if (absCos < 0.35f || absSin < 0.35f) continue
            diagCount++
            val ellipseDist = (1.0 / kotlin.math.sqrt(
                (absCos / semiX).let { it * it } + (absSin / semiY).let { it * it },
            )).toFloat()
            if (walls[index] > ellipseDist * 1.14f) rectDiagCount++
        }
        val isRectangular = diagCount >= 4 && rectDiagCount * 2 >= diagCount
        val rectHalfX = if (isRectangular) across[(across.size * 0.85).toInt().coerceAtMost(across.lastIndex)] else semiX
        val rectHalfY = if (isRectangular) down[(down.size * 0.85).toInt().coerceAtMost(down.lastIndex)] else semiY

        val radius = FloatArray(RAY_COUNT)
        for (index in 0 until RAY_COUNT) {
            val theta = angle(index)
            val expected = if (isRectangular) {
                val c = abs(cos(theta)).toFloat().coerceAtLeast(1e-4f)
                val s = abs(sin(theta)).toFloat().coerceAtLeast(1e-4f)
                min(rectHalfX / c, rectHalfY / s)
            } else {
                (1.0 / kotlin.math.sqrt(
                    (cos(theta) / semiX).let { it * it } + (sin(theta) / semiY).let { it * it },
                )).toFloat()
            }
            if (expected <= 0f) return null
            val measured = walls[index]
            radius[index] = if (measured > 0f) min(measured, expected * FIT_CAP) else expected
        }
        return radius
    }

    private fun angle(index: Int): Double = index * 2.0 * Math.PI / RAY_COUNT

    /** Fills the directions that found no wall from the nearest directions that did. */
    private fun interpolate(walls: FloatArray, found: List<Int>): FloatArray {
        val radius = FloatArray(RAY_COUNT)
        for (index in 0 until RAY_COUNT) {
            if (walls[index] > 0f) {
                radius[index] = walls[index]
                continue
            }
            var before = -1
            var after = -1
            for (step in 1..RAY_COUNT) {
                val candidate = ((index - step) % RAY_COUNT + RAY_COUNT) % RAY_COUNT
                if (walls[candidate] > 0f) {
                    before = candidate
                    break
                }
            }
            for (step in 1..RAY_COUNT) {
                val candidate = (index + step) % RAY_COUNT
                if (walls[candidate] > 0f) {
                    after = candidate
                    break
                }
            }
            if (before < 0 || after < 0) {
                radius[index] = walls[found.first()]
                continue
            }
            val backSteps = ((index - before) % RAY_COUNT + RAY_COUNT) % RAY_COUNT
            val forwardSteps = ((after - index) % RAY_COUNT + RAY_COUNT) % RAY_COUNT
            val total = (backSteps + forwardSteps).coerceAtLeast(1)
            val t = backSteps.toFloat() / total
            radius[index] = walls[before] * (1f - t) + walls[after] * t
        }
        return radius
    }

    private fun isWall(pixel: Int, paper: Int): Boolean =
        kotlin.math.abs(Colors.luminance(pixel) - Colors.luminance(paper)) >= WALL_CONTRAST ||
            Colors.distance(pixel, paper) >= WALL_DISTANCE

    /**
     * Rows that belong to the body of the container rather than to its tail.
     *
     * A tail is a narrow run of rows hanging off one end: it is connected to the interior, so the
     * rays reach into it, but setting text in it is useless. Cutting the rows that are much
     * narrower than the widest one keeps the block centred on the bubble and keeps the last line
     * from being squeezed into the point.
     */
    private fun bodyRows(lefts: IntArray, rights: IntArray): IntRange? {
        if (lefts.isEmpty()) return null
        val widths = IntArray(lefts.size) { (rights[it] - lefts[it]).coerceAtLeast(0) }
        val widest = widths.max()
        if (widest < 8) return null
        val floor = max(8, (widest * BODY_SHARE).toInt())
        var widestRow = 0
        for (index in widths.indices) if (widths[index] > widths[widestRow]) widestRow = index
        var top = widestRow
        while (top > 0 && widths[top - 1] >= floor) top--
        var bottom = widestRow
        while (bottom < widths.lastIndex && widths[bottom + 1] >= floor) bottom++
        if (bottom < top) return null
        return top..bottom
    }

    /** Median filter along the rows, so a narrow protrusion on one side cannot widen a span. */
    private fun smooth(lefts: IntArray, rights: IntArray) {
        val originalLeft = lefts.copyOf()
        val originalRight = rights.copyOf()
        for (index in lefts.indices) {
            val from = (index - SPAN_SMOOTHING).coerceAtLeast(0)
            val to = (index + SPAN_SMOOTHING).coerceAtMost(lefts.lastIndex)
            if (from == to) continue
            val medianLeft = IntArray(to - from + 1) { originalLeft[from + it] }.sorted()[((to - from) / 2)]
            val medianRight = IntArray(to - from + 1) { originalRight[from + it] }.sorted()[((to - from) / 2)]
            if (medianRight > medianLeft) {
                lefts[index] = medianLeft
                rights[index] = medianRight
            }
        }
    }

    /** Median thickness of the walls the rays hit, which is the outline weight to keep clear of. */
    private fun medianThickness(thickness: FloatArray): Float {
        val hits = thickness.filter { it > 0f }.sorted()
        if (hits.isEmpty()) return 0f
        return hits[hits.size / 2].coerceIn(1f, MAX_WALL_PX.toFloat())
    }

    private fun interiorIsFlat(cleaned: ArgbImage, cx: Int, cy: Int, box: RectI, paper: Int): Boolean {
        val radius = min(box.width, box.height) / 2f
        if (radius < 4f) return false
        val step = max(2f, radius / 6f).toInt()
        var samples = 0
        var varying = 0
        var y = cy - radius.toInt()
        while (y <= cy + radius) {
            var x = cx - radius.toInt()
            while (x <= cx + radius) {
                if (x in 0 until cleaned.width && y in 0 until cleaned.height) {
                    samples++
                    if (Colors.distance(cleaned.get(x, y), paper) >= 46f) varying++
                }
                x += step
            }
            y += step
        }
        if (samples == 0) return false
        return varying.toFloat() / samples <= 0.28f
    }

    private fun polygonBounds(px: FloatArray, py: FloatArray, cleaned: ArgbImage): RectI? {
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (index in px.indices) {
            if (px[index] < left) left = px[index]
            if (px[index] > right) right = px[index]
            if (py[index] < top) top = py[index]
            if (py[index] > bottom) bottom = py[index]
        }
        val l = floor(left).toInt().coerceIn(0, cleaned.width - 2)
        val t = floor(top).toInt().coerceIn(0, cleaned.height - 2)
        val r = kotlin.math.ceil(right).toInt().coerceIn(l + 1, cleaned.width)
        val b = kotlin.math.ceil(bottom).toInt().coerceIn(t + 1, cleaned.height)
        if (r - l < 8 || b - t < 8) return null
        return RectI(l, t, r, b)
    }

    /** Horizontal extent of the interior on every row of [bounds]. */
    private fun rowSpans(px: FloatArray, py: FloatArray, bounds: RectI): Pair<IntArray, IntArray>? {
        val rows = bounds.height
        val lefts = IntArray(rows)
        val rights = IntArray(rows)
        val crossings = FloatArray(px.size)
        for (row in 0 until rows) {
            val y = bounds.top + row + 0.5f
            var count = 0
            for (index in px.indices) {
                val next = (index + 1) % px.size
                val y1 = py[index]
                val y2 = py[next]
                if ((y1 <= y && y2 > y) || (y2 <= y && y1 > y)) {
                    val t = (y - y1) / (y2 - y1)
                    crossings[count++] = px[index] + t * (px[next] - px[index])
                }
            }
            if (count == 0) {
                lefts[row] = (bounds.left + bounds.width / 2)
                rights[row] = lefts[row]
                continue
            }
            var low = Float.MAX_VALUE
            var high = -Float.MAX_VALUE
            for (index in 0 until count) {
                if (crossings[index] < low) low = crossings[index]
                if (crossings[index] > high) high = crossings[index]
            }
            val left = kotlin.math.ceil(low).toInt().coerceIn(bounds.left, bounds.right)
            val right = floor(high).toInt().coerceIn(bounds.left, bounds.right)
            lefts[row] = left
            rights[row] = max(left, right)
        }
        return lefts to rights
    }

    /**
     * Groups regions into horizontal panel bands separated by flat gutters, then orders regions
     * in the reading direction of the page: top-to-bottom and left-to-right for a webtoon, or
     * top-to-bottom and right-to-left for manga.
     */
    fun sortPanelReadingOrder(
        image: ArgbImage,
        regions: List<TextRegion>,
        rightToLeft: Boolean = false,
        panels: List<RectI> = emptyList(),
    ): List<TextRegion> {
        if (regions.size <= 1) return regions
        if (panels.isNotEmpty()) {
            val remaining = regions.toMutableList()
            val ordered = ArrayList<TextRegion>(regions.size)
            val sortedPanels = panels.sortedWith(
                compareBy<RectI> { it.top / 48 }.thenBy { if (rightToLeft) -it.left else it.left },
            )
            for (panel in sortedPanels) {
                val inside = remaining.filter { panel.contains(it.box.centerX, it.box.centerY) }
                if (inside.isEmpty()) continue
                remaining.removeAll(inside)
                ordered += sortWithin(inside, rightToLeft)
            }
            if (remaining.isNotEmpty()) ordered += sortWithin(remaining, rightToLeft)
            return ordered.mapIndexed { index, region -> region.copy(id = index) }
        }
        val sortedByTop = regions.sortedBy { it.box.top }
        val bands = ArrayList<MutableList<TextRegion>>()
        var currentBand = mutableListOf(sortedByTop.first())
        var bandBottom = sortedByTop.first().box.bottom

        for (index in 1 until sortedByTop.size) {
            val region = sortedByTop[index]
            val gap = region.box.top - bandBottom
            if (gap > 20 && hasHorizontalGutter(image, bandBottom, region.box.top)) {
                bands += currentBand
                currentBand = mutableListOf(region)
                bandBottom = region.box.bottom
            } else {
                currentBand += region
                bandBottom = maxOf(bandBottom, region.box.bottom)
            }
        }
        bands += currentBand

        val ordered = ArrayList<TextRegion>(regions.size)
        for (band in bands) {
            ordered += sortWithin(band, rightToLeft)
        }
        return ordered.mapIndexed { index, region -> region.copy(id = index) }
    }

    /**
     * Reading order inside one panel: rows first, then the page direction. Manga bubbles that share
     * a row can differ by a few pixels in their top edge; a wider row bucket keeps a right-hand
     * bubble ahead of the left one while still putting a genuinely lower row below.
     */
    private fun sortWithin(regions: List<TextRegion>, rightToLeft: Boolean): List<TextRegion> =
        regions.sortedWith(
            if (rightToLeft) {
                compareBy<TextRegion> { it.box.top / 48 }.thenByDescending { it.box.right }
            } else {
                compareBy<TextRegion> { it.box.top / 32 }.thenBy { it.box.left }
            },
        )

    private fun hasHorizontalGutter(image: ArgbImage, fromY: Int, toY: Int): Boolean {
        val yStart = (fromY + 2).coerceIn(0, image.height - 1)
        val yEnd = (toY - 2).coerceIn(yStart, image.height)
        if (yEnd <= yStart) return false
        val stepX = maxOf(4, image.width / 40)
        val stepY = maxOf(2, (yEnd - yStart) / 6)
        var y = yStart
        while (y < yEnd) {
            var minLum = 255f
            var maxLum = 0f
            var x = 0
            while (x < image.width) {
                val lum = Colors.luminance(image.get(x, y))
                if (lum < minLum) minLum = lum
                if (lum > maxLum) maxLum = lum
                x += stepX
            }
            if (maxLum - minLum <= 12f) return true
            y += stepY
        }
        return false
    }
}
