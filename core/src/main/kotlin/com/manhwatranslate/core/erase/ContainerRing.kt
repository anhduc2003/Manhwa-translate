package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The container around the lettering, rebuilt when the text touches or crosses its outline.
 *
 * [GlyphSegmenter] recognises a bubble wall as its own component: a thin, long stroke that the
 * acceptance rules refuse. That works while the text stays clear of the wall. The moment a glyph
 * touches the outline both inks are one connected component — the same dark pixels — and the wall
 * is no longer a wall but part of the lettering blob: the mask takes it and the fill paints the
 * page through it, leaving the bubble with a broken border.
 *
 * The paper inside the container is still readable even then. A flood through non-masked pixels
 * that only steps between colours close to each other follows the paper (including a gradient) and
 * stops at the lettering, at the wall's anti-aliased edge and at every other stroke of ink. When
 * that flooded region is enclosed — it never reaches the edge of the window it was measured in —
 * it is the paper the text was set on, and its shape is the container.
 *
 * The shape is read in two ways. The visible wall pixels around the enclosed paper are fitted with
 * an ellipse; a bubble whose text crosses the wall leaves the outline uncovered everywhere except
 * where the glyphs sit, and the fit bridges those stretches exactly, however wide the text is. When
 * the wall is not an ellipse (a caption plate, a cloud balloon, a rounded box) the fit is refused
 * and the convex hull of the enclosed paper, grown back by a small sealing radius, is the outline.
 *
 * A wall that does not close (a balloon's tail, a broken stroke) lets the flood out onto the page,
 * whose ground can be only a shade away from the bubble's paper. The wall is then thickened by a
 * few pixels for the flood only, which seals the opening and cuts the interior into the pockets
 * between the text and the wall; their union is measured the same way.
 *
 * Only a container that actually surrounds the lettering is accepted: the resulting shape has to
 * cover the region's box and hold its centre. Anything else — text on open artwork, a caption
 * without a frame — answers null and the mask is left exactly as the segmenter built it.
 *
 * The band around the shape is the outline: it is kept out of the erase mask so the fill cannot
 * paint the page through the border, and where a glyph crossed the border the pixels left in
 * place read as the border passing through, a little thicker for the ink that was drawn there.
 */
internal object ContainerRing {

    /** Colour distance between neighbouring pixels the paper flood may step across. */
    private const val STEP_TOLERANCE = 12f

    /** Fewest paper pixels an enclosed region needs before it is a container rather than a gap. */
    private const val MIN_AREA = 240

    /** How much of the region's box the shape has to cover before it is that text's container. */
    private const val MIN_SHAPE_SHARE = 0.85f

    /** Share of the lettering mask inside the region box the container has to enclose. */
    private const val MASK_COVER_SHARE = 0.88f

    /** Colour distance from the paper at which a pixel counts as ink when sampling the wall. */
    private const val WALL_INK_DISTANCE = 60f


    /** Furthest a wall sample may sit from a fitted ellipse for the fit to describe the outline. */
    private const val MAX_ELLIPSE_RESIDUAL = 3.5f

    /** Tight distance for the five-point consensus that rejects samples from other shapes. */
    private const val RANSAC_INLIER_PX = 2.0f

    /** Fewest wall samples an ellipse fit needs before it is a measurement rather than a guess. */
    private const val MIN_WALL_SAMPLES = 60

    private class Enclosure(val selected: ByteArray, val seal: Int)

    /**
     * The outline as a byte map over the mask's crop (`width` x `height`, at [left]/[top] on the
     * page), or null when no container surrounds the lettering.
     *
     * [mask] is the lettering mask in crop coordinates; the flood never crosses a masked pixel.
     * [box] is the region's own box in crop coordinates. [paper] is the region's measured paper
     * colour, used to tell wall ink from paper when sampling the outline. [roi] and [corridor] are
     * the crop's line search area and glyph corridor; wall pixels next to the enclosed paper
     * outside both are protected directly, which keeps the visible wall of a container whose
     * fitted shape is only an approximation of a concave outline. [bandPx] is the half-thickness
     * of the outline band.
     */
    fun detect(
        image: ArgbImage,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
        mask: ByteArray,
        roi: ByteArray,
        corridor: BooleanArray,
        box: RectI,
        paper: Int,
        bandPx: Int,
    ): ByteArray? {
        if (width <= 0 || height <= 0) return null
        val pageWidth = image.width
        val pageHeight = image.height
        if (pageWidth <= 0 || pageHeight <= 0) return null
        if (mask.size < width * height) return null
        val pixels = image.pixels

        val region = RectI(
            left + box.left,
            top + box.top,
            left + box.right,
            top + box.bottom,
        ).clamped(pageWidth, pageHeight) ?: return null

        var pad = max(96, min(256, max(box.width, box.height) / 2))
        for (attempt in 0 until 4) {
            val candidate = RectI(
                left - pad,
                top - pad,
                left + width + pad,
                top + height + pad,
            ).clamped(pageWidth, pageHeight) ?: return null
            val w = candidate.width
            val h = candidate.height
            val maskWin = ByteArray(w * h)
            for (y in 0 until height) {
                val wy = top + y - candidate.top
                if (wy < 0 || wy >= h) continue
                val row = wy * w
                for (x in 0 until width) {
                    if (mask[y * width + x].toInt() == 0) continue
                    val wx = left + x - candidate.left
                    if (wx < 0 || wx >= w) continue
                    maskWin[row + wx] = 1
                }
            }
            var ring = buildRing(
                candidate, maskWin, pixels, pageWidth, region, paper,
                enclosure = localFlood(candidate, maskWin, pixels, pageWidth, region, paper),
                bandPx = bandPx, width = width, height = height, left = left, top = top,
                mask = mask, roi = roi, corridor = corridor,
            )
            if (ring == null) {
                // Seal radius: wide enough to close a balloon's tail opening, never more than
                // half the region's own height or the pockets between the lines and the wall vanish.
                val seal = min(max(8, region.height / 2), max(14, min(24, bandPx + 14)))
                ring = buildRing(
                    candidate, maskWin, pixels, pageWidth, region, paper,
                    enclosure = sealedFlood(candidate, maskWin, pixels, pageWidth, region, seal, paper),
                    bandPx = bandPx, width = width, height = height, left = left, top = top,
                    mask = mask, roi = roi, corridor = corridor,
                )
            }
            if (ring != null) return ring
            val nextPad = pad * 2
            val grown = RectI(
                left - nextPad,
                top - nextPad,
                left + width + nextPad,
                top + height + nextPad,
            ).clamped(pageWidth, pageHeight) ?: return null
            if (grown.width == candidate.width && grown.height == candidate.height) return null
            pad = nextPad
        }
        return null
    }

    /**
     * Turns an enclosure into the outline ring over the crop, or null when the shape does not
     * cover the region's box.
     */
    private fun buildRing(
        win: RectI,
        maskWin: ByteArray,
        pixels: IntArray,
        pageWidth: Int,
        region: RectI,
        paper: Int,
        enclosure: Enclosure?,
        bandPx: Int,
        width: Int,
        height: Int,
        left: Int,
        top: Int,
        mask: ByteArray,
        roi: ByteArray,
        corridor: BooleanArray,
    ): ByteArray? {
        val selected = enclosure?.selected ?: return null
        val sealRadius = enclosure.seal
        val w = win.width
        val h = win.height
        val size = w * h
        val boxArea = region.width.toLong() * region.height

        // Boundary pixels of the enclosed paper, then their convex hull.
        var boundaryCount = 0
        var boundary = IntArray(1024)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val index = row + x
                if (selected[index].toInt() == 0) continue
                val onBoundary = x == 0 || y == 0 || x == w - 1 || y == h - 1 ||
                    selected[index - 1].toInt() == 0 || selected[index + 1].toInt() == 0 ||
                    selected[index - w].toInt() == 0 || selected[index + w].toInt() == 0
                if (!onBoundary) continue
                if (boundaryCount == boundary.size) boundary = boundary.copyOf(boundary.size * 2)
                boundary[boundaryCount++] = (x shl 16) or y
            }
        }
        if (boundaryCount < 3) return null
        val points = boundary.copyOf(boundaryCount)
        points.sort()
        val hull = IntArray(boundaryCount * 2 + 2)
        var k = 0
        for (i in 0 until boundaryCount) {
            val p = points[i]
            while (k >= 2 && cross(hull[k - 2], hull[k - 1], p) <= 0) k--
            hull[k++] = p
        }
        var lower = k + 1
        for (i in boundaryCount - 2 downTo 0) {
            val p = points[i]
            while (k >= lower && cross(hull[k - 2], hull[k - 1], p) <= 0) k--
            hull[k++] = p
        }
        if (k > 1) k--
        if (k < 3) return null
        var area2 = 0L
        for (i in 0 until k) {
            val a = hull[i]
            val b = hull[(i + 1) % k]
            area2 += (a ushr 16).toLong() * (b and 0xFFFF) - (b ushr 16).toLong() * (a and 0xFFFF)
        }
        val hullArea = abs(area2) / 2f

        // Rasterise the hull, grown back by the radius the sealed flood was held off with.
        val inside = ByteArray(size)
        for (y in 0 until h) {
            val scan = y + 0.5f
            var leftX = Float.MAX_VALUE
            var rightX = -Float.MAX_VALUE
            for (i in 0 until k) {
                val a = hull[i]
                val b = hull[(i + 1) % k]
                val ax = a ushr 16
                val ay = a and 0xFFFF
                val bx = b ushr 16
                val by = b and 0xFFFF
                if ((ay <= scan && by > scan) || (by <= scan && ay > scan)) {
                    val at = ax + (scan - ay) * (bx - ax) / (by - ay)
                    if (at < leftX) leftX = at
                    if (at > rightX) rightX = at
                }
            }
            if (leftX > rightX) continue
            val from = ceil(leftX - 0.5f).toInt().coerceIn(0, w)
            val to = floor(rightX - 0.5f).toInt().coerceIn(-1, w - 1)
            val row = y * w
            for (x in from..to) inside[row + x] = 1
        }
        if (sealRadius > 0) grow(inside, w, h, sealRadius)

        // The region's own centre has to sit inside the shape; a shape that merely happens to be
        // large (a nearby panel, a second bubble) is not this text's container. It must also cover
        // the text box: an enclosure made of the pockets between letters does not surround the
        // words, and treating it as a container cuts the lettering instead of protecting a wall.
        val centreX = region.centerX - win.left
        val centreY = region.centerY - win.top
        if (centreX !in 0 until w || centreY !in 0 until h || inside[centreY * w + centreX].toInt() == 0) {
            return null
        }
        var insideBoxCovered = 0
        var insideBoxTotal = 0
        for (py in region.top until region.bottom) {
            val wy = py - win.top
            if (wy !in 0 until h) {
                insideBoxTotal += region.width
                continue
            }
            for (px in region.left until region.right) {
                insideBoxTotal++
                val wx = px - win.left
                if (wx in 0 until w && inside[wy * w + wx].toInt() != 0) insideBoxCovered++
            }
        }
        if (insideBoxTotal == 0 || insideBoxCovered < insideBoxTotal * MIN_SHAPE_SHARE) return null
        // The shape the outline is drawn from: an ellipse fitted to the visible wall pixels when
        // one describes them, the hull band otherwise.
        val ellipse = fitWall(pixels, pageWidth, win, selected, maskWin, paper)
        val shape = if (ellipse != null) {
            val area = Math.PI.toFloat() * ellipse.rx * ellipse.ry
            if (area >= hullArea * 0.7f && area <= hullArea * 1.6f && ellipseCoversBox(ellipse, region)) {
                ellipse
            } else {
                null
            }
        } else {
            null
        }
        // A hull fitted to the pockets between letters can cover 86% of a wide box while cutting
        // off the first word, and clipping the mask to it would leave that word on the page. An
        // ellipse is measured from the wall itself and may legitimately pass through the ends of
        // a line that crosses the wall, so the mask-coverage guard applies to the hull only.
        if (shape == null) {
            var maskTotal = 0
            var maskCovered = 0
            for (y in 0 until height) {
                val pageY = top + y
                if (pageY !in region.top until region.bottom) continue
                val wy = pageY - win.top
                for (x in 0 until width) {
                    if (mask[y * width + x].toInt() == 0) continue
                    val pageX = left + x
                    if (pageX !in region.left until region.right) continue
                    maskTotal++
                    val wx = pageX - win.left
                    if (wy in 0 until h && wx in 0 until w && inside[wy * w + wx].toInt() != 0) maskCovered++
                }
            }
            if (maskTotal > 0 && maskCovered < maskTotal * MASK_COVER_SHARE) return null
        }

        val band = bandPx.coerceAtLeast(1)
        val ring = ByteArray(width * height)
        for (y in 0 until height) {
            val wy = top + y - win.top
            if (wy < 0 || wy >= h) continue
            val row = y * width
            for (x in 0 until width) {
                val wx = left + x - win.left
                if (wx < 0 || wx >= w) continue
                val index = row + x
                if (shape != null) {
                    if (shape.distance((win.left + wx).toFloat(), (win.top + wy).toFloat()) <= band) {
                        ring[index] = 1
                    }
                } else {
                    // Hull band, inside and out.
                    val onEdge = inside[wy * w + wx].toInt() != 0 && (
                        wx == 0 || wy == 0 || wx == w - 1 || wy == h - 1 ||
                            inside[wy * w + wx - 1].toInt() == 0 || inside[wy * w + wx + 1].toInt() == 0 ||
                            inside[(wy - 1) * w + wx].toInt() == 0 || inside[(wy + 1) * w + wx].toInt() == 0
                        )
                    if (onEdge) ring[index] = 1
                }
            }
        }
        if (shape == null) {
            // The hull band as a distance band around the rasterised hull boundary.
            val distance = IntArray(size) { -1 }
            val queue = IntArray(size)
            var head = 0
            var tail = 0
            for (y in 1 until h - 1) {
                val row = y * w
                for (x in 1 until w - 1) {
                    val index = row + x
                    if (inside[index].toInt() == 0) continue
                    if (inside[index - 1].toInt() == 0 || inside[index + 1].toInt() == 0 ||
                        inside[index - w].toInt() == 0 || inside[index + w].toInt() == 0
                    ) {
                        distance[index] = 0
                        queue[tail++] = index
                    }
                }
            }
            if (tail == 0) return null
            while (head < tail) {
                val index = queue[head++]
                val d = distance[index]
                if (d >= band) continue
                val x = index % w
                val y = index / w
                val next = d + 1
                if (x > 0 && distance[index - 1] < 0) {
                    distance[index - 1] = next; queue[tail++] = index - 1
                }
                if (x + 1 < w && distance[index + 1] < 0) {
                    distance[index + 1] = next; queue[tail++] = index + 1
                }
                if (y > 0 && distance[index - w] < 0) {
                    distance[index - w] = next; queue[tail++] = index - w
                }
                if (y + 1 < h && distance[index + w] < 0) {
                    distance[index + w] = next; queue[tail++] = index + w
                }
            }
            for (y in 0 until height) {
                val wy = top + y - win.top
                if (wy < 0 || wy >= h) continue
                val wrow = wy * w
                val row = y * width
                for (x in 0 until width) {
                    val wx = left + x - win.left
                    if (wx < 0 || wx >= w) continue
                    if (distance[wrow + wx] >= 0) ring[row + x] = 1
                }
            }
        }

        // The visible wall of a container whose shape does not follow a concave outline: any
        // non-lettering pixel the enclosed paper touches outside the text search area is outline.
        val hasRoi = roi.size >= width * height
        val hasCorridor = corridor.size >= width * height
        for (y in 0 until height) {
            val wy = top + y - win.top
            if (wy < 0 || wy >= h) continue
            val row = y * width
            for (x in 0 until width) {
                val wx = left + x - win.left
                if (wx < 0 || wx >= w) continue
                if (selected[wy * w + wx].toInt() == 0) continue
                val index = row + x
                if (x > 0) markWall(index - 1, mask, roi, corridor, hasRoi, hasCorridor, ring)
                if (x + 1 < width) markWall(index + 1, mask, roi, corridor, hasRoi, hasCorridor, ring)
                if (y > 0) markWall(index - width, mask, roi, corridor, hasRoi, hasCorridor, ring)
                if (y + 1 < height) markWall(index + width, mask, roi, corridor, hasRoi, hasCorridor, ring)
            }
        }
        return ring
    }

    private fun ellipseCoversBox(ellipse: Ellipse, region: RectI): Boolean {
        val corners = listOf(
            region.left.toFloat() to region.top.toFloat(),
            region.right.toFloat() to region.top.toFloat(),
            region.left.toFloat() to region.bottom.toFloat(),
            region.right.toFloat() to region.bottom.toFloat(),
        )
        if (corners.any { (x, y) -> !ellipse.contains(x, y) }) return false
        var covered = 0
        var total = 0
        for (y in region.top until region.bottom) {
            for (x in region.left until region.right) {
                total++
                if (ellipse.contains(x.toFloat(), y.toFloat())) covered++
            }
        }
        return total > 0 && covered >= total * MIN_SHAPE_SHARE
    }

    /**
     * Fits an ellipse to the visible wall pixels around the enclosed paper: pixels next to the
     * paper that are neither masked lettering nor paper-coloured. Null when too few were found or
     * the fit does not describe them.
     */
    private fun fitWall(
        pixels: IntArray,
        pageWidth: Int,
        win: RectI,
        selected: ByteArray,
        maskWin: ByteArray,
        paper: Int,
    ): Ellipse? {
        val w = win.width
        val h = win.height
        val size = w * h
        val seen = ByteArray(size)
        var xs = FloatArray(256)
        var ys = FloatArray(256)
        var count = 0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val index = row + x
                if (selected[index].toInt() == 0) continue
                for (step in 0 until 4) {
                    val n = if (step == 0) index - 1 else if (step == 1) index + 1 else if (step == 2) index - w else index + w
                    if (selected[n].toInt() != 0 || maskWin[n].toInt() != 0 || seen[n].toInt() != 0) continue
                    val px = win.left + n % w
                    val py = win.top + n / w
                    if (Colors.distance(pixels[py * pageWidth + px], paper) <= WALL_INK_DISTANCE) continue
                    seen[n] = 1
                    if (count == xs.size) {
                        xs = xs.copyOf(xs.size * 2)
                        ys = ys.copyOf(ys.size * 2)
                    }
                    xs[count] = px.toFloat()
                    ys[count] = py.toFloat()
                    count++
                }
            }
        }
        if (count < MIN_WALL_SAMPLES) return null
        return fitEllipse(xs, ys, count)
    }

    /** Dilates [mask] by [radius] steps (4-neighbour). */
    private fun grow(mask: ByteArray, w: Int, h: Int, radius: Int) {
        val size = w * h
        val reach = IntArray(size) { -1 }
        val queue = IntArray(size)
        var head = 0
        var tail = 0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val index = row + x
                if (mask[index].toInt() == 0) continue
                if (mask[index - 1].toInt() == 0 || mask[index + 1].toInt() == 0 ||
                    mask[index - w].toInt() == 0 || mask[index + w].toInt() == 0
                ) {
                    reach[index] = 0
                    queue[tail++] = index
                }
            }
        }
        while (head < tail) {
            val index = queue[head++]
            val d = reach[index]
            if (d >= radius) continue
            val x = index % w
            val y = index / w
            val next = d + 1
            if (x > 0 && reach[index - 1] < 0) {
                reach[index - 1] = next; queue[tail++] = index - 1
            }
            if (x + 1 < w && reach[index + 1] < 0) {
                reach[index + 1] = next; queue[tail++] = index + 1
            }
            if (y > 0 && reach[index - w] < 0) {
                reach[index - w] = next; queue[tail++] = index - w
            }
            if (y + 1 < h && reach[index + w] < 0) {
                reach[index + w] = next; queue[tail++] = index + w
            }
        }
        for (i in 0 until size) if (reach[i] >= 0) mask[i] = 1
    }

    /**
     * The gradient-following flood: labels the non-masked paper components that touch the region's
     * box and keeps the largest one enclosed by the window, or answers null when every one of them
     * reaches the window edge.
     */
    private fun localFlood(
        candidate: RectI,
        maskWin: ByteArray,
        pixels: IntArray,
        pageWidth: Int,
        region: RectI,
        paper: Int,
    ): Enclosure? {
        val w = candidate.width
        val h = candidate.height
        val size = w * h
        val label = IntArray(size)
        val queue = IntArray(size)
        val selected = ByteArray(size)
        var component = 0
        var bestInBox = 0
        for (sy in region.top until region.bottom) {
            val wy = sy - candidate.top
            if (wy < 0 || wy >= h) continue
            for (sx in region.left until region.right) {
                val wx = sx - candidate.left
                if (wx < 0 || wx >= w) continue
                val start = wy * w + wx
                if (maskWin[start].toInt() != 0 || label[start] != 0) continue
                // Only paper starts a flood: a dark wall pixel inside the box is ink, not ground,
                // and a flood from it would read the wall ring itself as the container.
                if (Colors.distance(pixels[sy * pageWidth + sx], paper) > WALL_INK_DISTANCE) continue
                component++
                var head = 0
                var tail = 0
                label[start] = component
                queue[tail++] = start
                var touchesEdge = false
                var area = 0
                var inBox = 0
                while (head < tail) {
                    val index = queue[head++]
                    area++
                    val x = index % w
                    val y = index / w
                    if (x == 0 || y == 0 || x == w - 1 || y == h - 1) touchesEdge = true
                    val px = candidate.left + x
                    val py = candidate.top + y
                    if (px >= region.left && px < region.right && py >= region.top && py < region.bottom) inBox++
                    val here = pixels[py * pageWidth + px]
                    if (x > 0) {
                        val n = index - 1
                        if (label[n] == 0 && maskWin[n].toInt() == 0 &&
                            Colors.distance(pixels[py * pageWidth + px - 1], here) <= STEP_TOLERANCE
                        ) {
                            label[n] = component; queue[tail++] = n
                        }
                    }
                    if (x + 1 < w) {
                        val n = index + 1
                        if (label[n] == 0 && maskWin[n].toInt() == 0 &&
                            Colors.distance(pixels[py * pageWidth + px + 1], here) <= STEP_TOLERANCE
                        ) {
                            label[n] = component; queue[tail++] = n
                        }
                    }
                    if (y > 0) {
                        val n = index - w
                        if (label[n] == 0 && maskWin[n].toInt() == 0 &&
                            Colors.distance(pixels[(py - 1) * pageWidth + px], here) <= STEP_TOLERANCE
                        ) {
                            label[n] = component; queue[tail++] = n
                        }
                    }
                    if (y + 1 < h) {
                        val n = index + w
                        if (label[n] == 0 && maskWin[n].toInt() == 0 &&
                            Colors.distance(pixels[(py + 1) * pageWidth + px], here) <= STEP_TOLERANCE
                        ) {
                            label[n] = component; queue[tail++] = n
                        }
                    }
                }
                if (!touchesEdge && area >= MIN_AREA && inBox > bestInBox) {
                    bestInBox = inBox
                    selected.fill(0)
                    for (i in 0 until tail) selected[queue[i]] = 1
                }
            }
        }
        return if (bestInBox == 0) null else Enclosure(selected, 0)
    }

    /**
     * The wall-thickened flood: the mask is dilated by [seal] for the flood's eyes only, which
     * closes narrow openings in the wall. Every enclosed paper pocket within reach of the region's
     * box is collected; their union is the paper between the text and the wall.
     */
    private fun sealedFlood(
        candidate: RectI,
        maskWin: ByteArray,
        pixels: IntArray,
        pageWidth: Int,
        region: RectI,
        seal: Int,
        paper: Int,
    ): Enclosure? {
        val w = candidate.width
        val h = candidate.height
        val size = w * h
        val blocked = maskWin.copyOf()
        grow(blocked, w, h, seal)
        val margin = seal + max(12, min(region.width, region.height) / 2)
        val near = region.expanded(margin).intersection(candidate) ?: return null
        val label = IntArray(size)
        val queue = IntArray(size)
        val selected = ByteArray(size)
        var component = 0
        var any = false
        for (sy in 0 until h) {
            for (sx in 0 until w) {
                val start = sy * w + sx
                if (blocked[start].toInt() != 0 || label[start] != 0) continue
                component++
                var head = 0
                var tail = 0
                label[start] = component
                queue[tail++] = start
                var touchesEdge = false
                var area = 0
                var inReach = false
                var hasPaper = false
                while (head < tail) {
                    val index = queue[head++]
                    area++
                    val x = index % w
                    val y = index / w
                    if (x == 0 || y == 0 || x == w - 1 || y == h - 1) touchesEdge = true
                    val px = candidate.left + x
                    val py = candidate.top + y
                    if (px >= near.left && px < near.right && py >= near.top && py < near.bottom) inReach = true
                    val here = pixels[py * pageWidth + px]
                    if (Colors.distance(here, paper) <= WALL_INK_DISTANCE) hasPaper = true
                    if (x > 0) {
                        val n = index - 1
                        if (label[n] == 0 && blocked[n].toInt() == 0 &&
                            Colors.distance(pixels[py * pageWidth + px - 1], here) <= STEP_TOLERANCE
                        ) {
                            label[n] = component; queue[tail++] = n
                        }
                    }
                    if (x + 1 < w) {
                        val n = index + 1
                        if (label[n] == 0 && blocked[n].toInt() == 0 &&
                            Colors.distance(pixels[py * pageWidth + px + 1], here) <= STEP_TOLERANCE
                        ) {
                            label[n] = component; queue[tail++] = n
                        }
                    }
                    if (y > 0) {
                        val n = index - w
                        if (label[n] == 0 && blocked[n].toInt() == 0 &&
                            Colors.distance(pixels[(py - 1) * pageWidth + px], here) <= STEP_TOLERANCE
                        ) {
                            label[n] = component; queue[tail++] = n
                        }
                    }
                    if (y + 1 < h) {
                        val n = index + w
                        if (label[n] == 0 && blocked[n].toInt() == 0 &&
                            Colors.distance(pixels[(py + 1) * pageWidth + px], here) <= STEP_TOLERANCE
                        ) {
                            label[n] = component; queue[tail++] = n
                        }
                    }
                }
                // A pocket of paper has to contain paper: a band of wall ink that happens to be
                // enclosed by the mask is outline, not the ground the text sits on.
                if (!touchesEdge && area >= MIN_AREA && inReach && hasPaper) {
                    any = true
                    for (i in 0 until tail) selected[queue[i]] = 1
                }
            }
        }
        return if (any) Enclosure(selected, seal) else null
    }

    private fun markWall(
        neighbour: Int,
        mask: ByteArray,
        roi: ByteArray,
        corridor: BooleanArray,
        hasRoi: Boolean,
        hasCorridor: Boolean,
        ring: ByteArray,
    ) {
        if (mask[neighbour].toInt() != 0) return
        if (hasRoi && roi[neighbour].toInt() != 0) return
        if (hasCorridor && corridor[neighbour]) return
        ring[neighbour] = 1
    }

    /** Twice the signed area of triangle o-a-b for points packed as `(x shl 16) or y`. */
    private fun cross(o: Int, a: Int, b: Int): Int {
        val ox = o ushr 16
        val oy = o and 0xFFFF
        val ax = a ushr 16
        val ay = a and 0xFFFF
        val bx = b ushr 16
        val by = b and 0xFFFF
        return (ax - ox) * (by - oy) - (ay - oy) * (bx - ox)
    }

    /** An axis-rotated ellipse fitted to the wall pixels. */
    private class Ellipse(
        val cx: Float,
        val cy: Float,
        val rx: Float,
        val ry: Float,
        val cos: Float,
        val sin: Float,
    ) {
        /** True when (x, y) lies inside the ellipse. */
        fun contains(x: Float, y: Float): Boolean {
            val dx = x - cx
            val dy = y - cy
            val u = dx * cos + dy * sin
            val v = -dx * sin + dy * cos
            return (u / rx) * (u / rx) + (v / ry) * (v / ry) <= 1f
        }

        /** Approximate geometric distance from (x, y) to the ellipse curve, in pixels. */
        fun distance(x: Float, y: Float): Float {
            val dx = x - cx
            val dy = y - cy
            val u = dx * cos + dy * sin
            val v = -dx * sin + dy * cos
            val q = sqrt((u / rx) * (u / rx) + (v / ry) * (v / ry))
            if (q <= 1e-6f) return min(rx, ry)
            val gradient = sqrt((u / (rx * rx)) * (u / (rx * rx)) + (v / (ry * ry)) * (v / (ry * ry)))
            if (gradient <= 1e-9f) return min(rx, ry)
            // |q - 1| / |grad q| is the first-order distance to the level curve q = 1.
            return abs(q - 1f) / gradient
        }
    }

    /**
     * Least-squares conic through the wall samples, refitted twice without its worst outliers,
     * then converted to an ellipse. Null when the conic is not a real ellipse of sane size or the
     * 75th percentile of the sample distance to it stays above [MAX_ELLIPSE_RESIDUAL].
     *
     * The coordinates are centred and scaled before the solve: raw pixel coordinates put x⁴ terms
     * of 10¹¹ into a 5x5 normal matrix and the elimination loses the shape to rounding.
     */
    private fun fitEllipse(xs: FloatArray, ys: FloatArray, count: Int): Ellipse? {
        // Deterministic RANSAC: five wall samples define a conic exactly, and the ellipse that
        // collects the most samples within a couple of pixels seeds the least-squares fit. A
        // second closed shape caught in the window (another balloon, a panel edge) cannot pull
        // the axes the way a plain least-squares fit over every sample lets it.
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until count) {
            if (xs[i] < minX) minX = xs[i]
            if (xs[i] > maxX) maxX = xs[i]
            if (ys[i] < minY) minY = ys[i]
            if (ys[i] > maxY) maxY = ys[i]
        }
        val mx = (minX + maxX) * 0.5f
        val my = (minY + maxY) * 0.5f
        val scale = max(1f, max(maxX - minX, maxY - minY) * 0.5f)
        var seed = 0x2545F4914F6CDD1DL
        var bestCount = 0
        var best: Ellipse? = null
        val picked = IntArray(5)
        for (trial in 0 until 320) {
            var pickedCount = 0
            while (pickedCount < 5) {
                seed = seed * 6364136223846793005L + 1442695040888963407L
                val index = ((seed ushr 33) % count).toInt()
                var duplicate = false
                for (j in 0 until pickedCount) if (picked[j] == index) duplicate = true
                if (!duplicate) picked[pickedCount++] = index
            }
            val exact = conicThrough5(xs, ys, picked, mx, my, scale) ?: continue
            val candidate = toEllipse(exact) ?: continue
            var inliers = 0
            for (i in 0 until count) if (candidate.distance(xs[i], ys[i]) <= RANSAC_INLIER_PX) inliers++
            if (inliers > bestCount) {
                bestCount = inliers
                best = candidate
            }
        }
        if (best == null || bestCount < MIN_WALL_SAMPLES) return null

        // Least squares on the inliers, then two passes without the worst remaining outliers.
        var indices = IntArray(bestCount)
        var at = 0
        for (i in 0 until count) if (best.distance(xs[i], ys[i]) <= RANSAC_INLIER_PX) indices[at++] = i
        var current = best
        repeat(3) { pass ->
            val fit = conicFit(xs, ys, indices) ?: return current
            val start = toEllipse(fit) ?: return current
            val candidate = refine(xs, ys, indices, start) ?: start
            current = candidate
            val distances = FloatArray(indices.size) { candidate.distance(xs[indices[it]], ys[indices[it]]) }
            val sorted = distances.copyOf()
            sorted.sort()
            val p75 = sorted[(sorted.size * 3) / 4]
            if (p75 > MAX_ELLIPSE_RESIDUAL) return if (pass == 0) null else current
            if (pass == 2 || indices.size < 120) return current
            val cutoff = max(MAX_ELLIPSE_RESIDUAL, sorted[(sorted.size * 0.85f).toInt().coerceIn(0, sorted.size - 1)])
            val kept = IntArray(indices.size)
            var keptCount = 0
            for (i in indices.indices) if (distances[i] <= cutoff) kept[keptCount++] = indices[i]
            if (keptCount < MIN_WALL_SAMPLES || keptCount == indices.size) return current
            indices = kept.copyOf(keptCount)
        }
        return current
    }

    /** The conic through five samples, `a x² + b xy + c y² + d x + e y = 1`, normalised. */
    private fun conicThrough5(
        xs: FloatArray,
        ys: FloatArray,
        picked: IntArray,
        mx: Float,
        my: Float,
        scale: Float,
    ): FloatArray? {
        val matrix = Array(5) { DoubleArray(5) }
        val rhs = DoubleArray(5)
        for (r in 0 until 5) {
            val x = ((xs[picked[r]] - mx) / scale).toDouble()
            val y = ((ys[picked[r]] - my) / scale).toDouble()
            matrix[r][0] = x * x
            matrix[r][1] = x * y
            matrix[r][2] = y * y
            matrix[r][3] = x
            matrix[r][4] = y
            rhs[r] = 1.0
        }
        val solution = solve5(matrix, rhs) ?: return null
        return floatArrayOf(
            solution[0].toFloat(), solution[1].toFloat(), solution[2].toFloat(),
            solution[3].toFloat(), solution[4].toFloat(), mx, my, scale,
        )
    }

    /**
     * Levenberg-Marquardt refinement of the algebraic fit against the first-order geometric
     * distance `F / |grad F|` in pixels. The algebraic conic minimises an equation error whose
     * weight varies around the curve, which pulls the axes in when the samples cover only arcs;
     * the geometric cost does not, so the axes of a wall the text partly covered come out right.
     */
    private fun refine(xs: FloatArray, ys: FloatArray, indices: IntArray, start: Ellipse): Ellipse? {
        val n = indices.size
        val px = FloatArray(n) { xs[indices[it]] }
        val py = FloatArray(n) { ys[indices[it]] }
        var params = doubleArrayOf(
            start.cx.toDouble(), start.cy.toDouble(), start.rx.toDouble(), start.ry.toDouble(),
            atan2(start.sin.toDouble(), start.cos.toDouble()),
        )
        fun residualAt(x: Float, y: Float, p: DoubleArray): Double {
            val c = cos(p[4])
            val s = sin(p[4])
            val dx = x - p[0]
            val dy = y - p[1]
            val u = dx * c + dy * s
            val v = -dx * s + dy * c
            val a = p[2]
            val b = p[3]
            val f = (u / a) * (u / a) + (v / b) * (v / b) - 1.0
            val gx = 2.0 * u / (a * a)
            val gy = 2.0 * v / (b * b)
            val g = sqrt(gx * gx + gy * gy)
            return if (g < 1e-12) 0.0 else f / g
        }
        fun costOf(p: DoubleArray): Double {
            var sum = 0.0
            for (i in 0 until n) {
                val r = residualAt(px[i], py[i], p)
                sum += r * r
            }
            return sum
        }
        var cost = costOf(params)
        var lambda = 1e-3
        val jtj = Array(5) { DoubleArray(5) }
        val jtr = DoubleArray(5)
        val trial = DoubleArray(5)
        val perturbed = DoubleArray(5)
        val res = DoubleArray(n)
        repeat(12) {
            // Residuals and numerical Jacobian.
            val jac = Array(n) { DoubleArray(5) }
            for (i in 0 until n) res[i] = residualAt(px[i], py[i], params)
            for (j in 0 until 5) {
                val eps = if (j == 4) 1e-4 else 1e-3 * max(1.0, abs(params[j]))
                for (k in 0 until 5) perturbed[k] = params[k]
                perturbed[j] += eps
                for (i in 0 until n) {
                    jac[i][j] = (residualAt(px[i], py[i], perturbed) - res[i]) / eps
                }
            }
            for (i in 0 until 5) {
                jtr[i] = 0.0
                for (j in 0 until 5) jtj[i][j] = 0.0
            }
            for (i in 0 until n) {
                for (a in 0 until 5) {
                    jtr[a] += jac[i][a] * res[i]
                    for (b in 0 until 5) jtj[a][b] += jac[i][a] * jac[i][b]
                }
            }
            var accepted = false
            repeat(6) {
                if (accepted) return@repeat
                // Solve (J^T J + lambda diag) step = -J^T r.
                val m = Array(5) { a -> DoubleArray(5) { b -> jtj[a][b] } }
                val rhs = DoubleArray(5) { -jtr[it] }
                for (a in 0 until 5) m[a][a] += lambda * max(1e-9, jtj[a][a])
                val step = solve5(m, rhs) ?: return@repeat
                for (k in 0 until 5) trial[k] = params[k] + step[k]
                if (trial[2] <= 2.0 || trial[3] <= 2.0) {
                    lambda *= 10.0
                    return@repeat
                }
                val trialCost = costOf(trial)
                if (trialCost < cost) {
                    params = trial.copyOf()
                    cost = trialCost
                    lambda = max(1e-7, lambda * 0.3)
                    accepted = true
                } else {
                    lambda *= 10.0
                }
            }
            if (!accepted) return@repeat
        }
        if (!params[2].isFinite() || !params[3].isFinite()) return null
        return Ellipse(
            cx = params[0].toFloat(),
            cy = params[1].toFloat(),
            rx = params[2].toFloat(),
            ry = params[3].toFloat(),
            cos = cos(params[4]).toFloat(),
            sin = sin(params[4]).toFloat(),
        )
    }

    private fun solve5(m: Array<DoubleArray>, rhs: DoubleArray): DoubleArray? {
        val a = Array(5) { m[it].copyOf() }
        val b = rhs.copyOf()
        for (col in 0 until 5) {
            var pivot = col
            for (r in col + 1 until 5) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            if (abs(a[pivot][col]) < 1e-12) return null
            if (pivot != col) {
                val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
                val t = b[col]; b[col] = b[pivot]; b[pivot] = t
            }
            val diag = a[col][col]
            for (j in col until 5) a[col][j] /= diag
            b[col] /= diag
            for (r in 0 until 5) {
                if (r == col) continue
                val factor = a[r][col]
                if (factor == 0.0) continue
                for (j in col until 5) a[r][j] -= factor * a[col][j]
                b[r] -= factor * b[col]
            }
        }
        return b
    }

    /**
     * Five coefficients of `a x² + b xy + c y² + d x + e y = 1` in centred, scaled coordinates,
     * solved by normal equations and returned with the transform that maps them back.
     */
    private fun conicFit(xs: FloatArray, ys: FloatArray, indices: IntArray): FloatArray? {
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (index in indices) {
            val x = xs[index]
            val y = ys[index]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        val mx = (minX + maxX) * 0.5f
        val my = (minY + maxY) * 0.5f
        val scale = max(1f, max(maxX - minX, maxY - minY) * 0.5f)
        val matrix = Array(5) { DoubleArray(5) }
        val rhs = DoubleArray(5)
        val row = DoubleArray(5)
        for (index in indices) {
            val x = ((xs[index] - mx) / scale).toDouble()
            val y = ((ys[index] - my) / scale).toDouble()
            row[0] = x * x
            row[1] = x * y
            row[2] = y * y
            row[3] = x
            row[4] = y
            for (i in 0 until 5) {
                rhs[i] += row[i]
                for (j in 0 until 5) matrix[i][j] += row[i] * row[j]
            }
        }
        // Gaussian elimination with partial pivoting.
        for (col in 0 until 5) {
            var pivot = col
            for (r in col + 1 until 5) if (abs(matrix[r][col]) > abs(matrix[pivot][col])) pivot = r
            if (abs(matrix[pivot][col]) < 1e-12) return null
            if (pivot != col) {
                val tmp = matrix[col]; matrix[col] = matrix[pivot]; matrix[pivot] = tmp
                val t = rhs[col]; rhs[col] = rhs[pivot]; rhs[pivot] = t
            }
            val diag = matrix[col][col]
            for (j in col until 5) matrix[col][j] /= diag
            rhs[col] /= diag
            for (r in 0 until 5) {
                if (r == col) continue
                val factor = matrix[r][col]
                if (factor == 0.0) continue
                for (j in col until 5) matrix[r][j] -= factor * matrix[col][j]
                rhs[r] -= factor * rhs[col]
            }
        }
        // a b c d e mx my scale
        return floatArrayOf(
            rhs[0].toFloat(), rhs[1].toFloat(), rhs[2].toFloat(), rhs[3].toFloat(), rhs[4].toFloat(),
            mx, my, scale,
        )
    }

    private fun toEllipse(f: FloatArray): Ellipse? {
        val a = f[0].toDouble()
        val b = f[1].toDouble()
        val c = f[2].toDouble()
        val d = f[3].toDouble()
        val e = f[4].toDouble()
        val mx = f[5].toDouble()
        val my = f[6].toDouble()
        val scale = f[7].toDouble()
        // a u² + b uv + c v² + d u + e v - 1 = 0 in normalised coordinates.
        val det = 4.0 * a * c - b * b
        if (det <= 1e-9) return null
        val cu = (-2.0 * c * d + b * e) / det
        val cv = (-2.0 * a * e + b * d) / det
        val f0 = a * cu * cu + b * cu * cv + c * cv * cv + d * cu + e * cv - 1.0
        val half = 0.5 * (a + c)
        val delta = sqrt((a - c) * (a - c) + b * b) * 0.5
        val lambda1 = half + delta
        val lambda2 = half - delta
        if (lambda1 <= 0.0 || lambda2 <= 0.0) return null
        if (-f0 / lambda1 <= 0.0 || -f0 / lambda2 <= 0.0) return null
        val r1 = sqrt(-f0 / lambda1) * scale
        val r2 = sqrt(-f0 / lambda2) * scale
        if (!r1.isFinite() || !r2.isFinite()) return null
        if (min(r1, r2) < 4.0 || max(r1, r2) > 4096.0) return null
        if (max(r1, r2) > min(r1, r2) * 12.0) return null
        val theta = 0.5 * atan2(b, a - c)
        // theta is the eigenvector direction of the larger eigenvalue; r1 belongs to lambda1.
        return Ellipse(
            cx = (mx + cu * scale).toFloat(),
            cy = (my + cv * scale).toFloat(),
            rx = r1.toFloat(),
            ry = r2.toFloat(),
            cos = cos(theta).toFloat(),
            sin = sin(theta).toFloat(),
        )
    }
}
