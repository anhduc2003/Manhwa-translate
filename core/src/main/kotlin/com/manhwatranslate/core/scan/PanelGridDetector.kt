package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Finds the panel grid of a paged manga page.
 *
 * Manga is read panel by panel, right to left; a page can put two panels side by side in one row,
 * and sorting only by the y coordinate mixes the right-side dialogue into the left panel's turn.
 * Panel borders are the reliable signal: a long dark horizontal line ends a row of panels, and a
 * long dark vertical line inside that row divides it. The detector works on the page's own
 * luminance, so it is only used for paged manga; a webtoon strip keeps the strip analyser.
 *
 * The fallback is deliberate. A borderless page, a page whose art reaches the edge, or a scan with
 * a broken border returns an empty list and the pipeline keeps its older gutter-based ordering,
 * which is no worse than the behaviour before this detector existed.
 */
object PanelGridDetector {

    /** Longest dark run that makes a horizontal panel border, as a share of the page width. */
    private const val HORIZONTAL_RUN = 0.45f

    /** Longest dark run that makes a vertical divider inside a band, as a share of its height. */
    private const val VERTICAL_RUN = 0.55f

    /** A page margin narrower than this share of the page is not a panel. */
    private const val MIN_BAND_HEIGHT = 0.055f
    private const val MIN_PANEL_WIDTH = 0.06f
    private const val MIN_PANEL_AREA = 0.02f

    /** Luminance below paper minus this is a border/ink pixel. */
    private const val DARK_OFFSET = 55f

    /** A panel made almost entirely of paper and touching the page edge is a margin. */
    private const val PAPER_PANEL_SHARE = 0.97f

    fun detect(image: ArgbImage): List<RectI> {
        if (image.width < 80 || image.height < 80) return emptyList()
        val paper = estimatePaperLuminance(image)
        val horizontal = boundaryGroups(image.height) { y -> rowIsBorder(image, y, paper) }
        if (horizontal.size < 2) return emptyList()

        val bands = contentBands(image.height, horizontal)
        if (bands.isEmpty()) return emptyList()

        val panels = ArrayList<RectI>()
        for ((rowIndex, band) in bands.withIndex()) {
            val bandHeight = band.last - band.first + 1
            val vertical = boundaryGroups(image.width) { x ->
                columnIsBorder(image, x, band.first, band.last, paper)
            }
            val segments = contentBands(image.width, vertical)
            for (segment in segments) {
                val width = segment.last - segment.first + 1
                if (width < image.width * MIN_PANEL_WIDTH) continue
                if (bandHeight < image.height * MIN_BAND_HEIGHT) continue
                val rect = RectI(segment.first, band.first, segment.last + 1, band.last + 1)
                val minArea = (image.width.toLong() * image.height * MIN_PANEL_AREA).toLong()
                if (rect.area < minArea) continue
                val reachesEdge = rect.left <= 1 || rect.top <= 1 ||
                    rect.right >= image.width - 1 || rect.bottom >= image.height - 1
                if (reachesEdge && paperShare(image, rect, paper) >= PAPER_PANEL_SHARE) continue
                panels += rect
            }
        }
        if (panels.size < 2) return emptyList()

        // A row is ordered top to bottom; panels in one row are ordered right to left because that
        // is how manga is read. `rowIndex` is recovered from the band's top edge.
        return panels
            .sortedWith(compareBy<RectI> { it.top / max(1, image.height / 24) }.thenByDescending { it.left })
            .distinct()
    }

    private fun boundaryGroups(
        length: Int,
        isBoundary: (Int) -> Boolean,
    ): List<IntRange> {
        val groups = ArrayList<IntRange>()
        var start = -1
        for (index in 0 until length) {
            if (isBoundary(index)) {
                if (start < 0) start = index
            } else if (start >= 0) {
                groups += start until index
                start = -1
            }
        }
        if (start >= 0) groups += start until length
        return groups
    }

    private fun contentBands(length: Int, boundaries: List<IntRange>): List<IntRange> {
        if (boundaries.isEmpty()) return listOf(0 until length)
        val bands = ArrayList<IntRange>()
        var cursor = 0
        for (boundary in boundaries) {
            val end = boundary.first
            if (end > cursor) bands += cursor until end
            cursor = max(cursor, boundary.last + 1)
        }
        if (cursor < length) bands += cursor until length
        return bands
    }

    private fun rowIsBorder(image: ArgbImage, y: Int, paper: Float): Boolean {
        var run = 0
        var longest = 0
        var x = 0
        while (x < image.width) {
            if (Colors.luminance(image.get(x, y)) <= paper - DARK_OFFSET) {
                run++
                if (run > longest) longest = run
            } else {
                run = 0
            }
            x++
        }
        return longest >= image.width * HORIZONTAL_RUN
    }

    private fun columnIsBorder(
        image: ArgbImage,
        x: Int,
        top: Int,
        bottom: Int,
        paper: Float,
    ): Boolean {
        val height = (bottom - top + 1).coerceAtLeast(1)
        var run = 0
        var longest = 0
        var firstDark = -1
        var lastDark = -1
        var y = top
        while (y <= bottom) {
            if (Colors.luminance(image.get(x, y)) <= paper - DARK_OFFSET) {
                if (firstDark < 0) firstDark = y
                lastDark = y
                run++
                if (run > longest) longest = run
            } else {
                run = 0
            }
            y++
        }
        if (longest < height * VERTICAL_RUN) return false
        // A bubble outline can also run most of the band, but it does not reach both panel
        // borders; requiring contact with both ends keeps speech bubbles out of the grid.
        val contact = (height * 0.10f).toInt().coerceAtLeast(2)
        return firstDark >= 0 && firstDark <= top + contact && lastDark >= bottom - contact
    }

    private fun paperShare(image: ArgbImage, rect: RectI, paper: Float): Float {
        val step = max(1, max(rect.width, rect.height) / 120)
        var paperPixels = 0
        var total = 0
        var y = rect.top
        while (y < rect.bottom) {
            var x = rect.left
            while (x < rect.right) {
                if (kotlin.math.abs(Colors.luminance(image.get(x, y)) - paper) <= 28f) paperPixels++
                total++
                x += step
            }
            y += step
        }
        return if (total == 0) 1f else paperPixels.toFloat() / total
    }

    private fun estimatePaperLuminance(image: ArgbImage): Float {
        val buckets = IntArray(32)
        val step = max(1, max(image.width, image.height) / 300)
        var y = 0
        while (y < image.height) {
            var x = 0
            while (x < image.width) {
                val lum = Colors.luminance(image.get(x, y)).roundToInt().coerceIn(0, 255)
                buckets[lum / 8]++
                x += step
            }
            y += step
        }
        val best = buckets.indices.maxByOrNull { buckets[it] } ?: 31
        return (best * 8 + 4).toFloat()
    }
}
