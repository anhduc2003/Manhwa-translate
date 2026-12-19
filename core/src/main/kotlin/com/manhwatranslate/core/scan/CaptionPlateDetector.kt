package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.max
import kotlin.math.min

/** The plate or bubble interior a block of lettering sits in. */
data class CaptionPlate(
    val box: RectI,
    val paperArgb: Int,
    val fillShare: Float,
)

/**
 * Finds the rectangle a caption or speech bubble occupies around a detected text box.
 *
 * A manga caption is a white plate on artwork; a manhwa line can sit in a white or translucent
 * plate over a coloured panel. In both cases the plate is the real container: the erase mask must
 * stop at its border, and the translation must be laid out inside it rather than in the tight OCR
 * box. The detector grows the box through a uniform paper colour and stops at the first row or
 * column that stops looking like that paper, which is the plate's border or the bubble's outline.
 *
 * It is intentionally conservative: a busy background around the lettering returns null and the
 * pipeline keeps the original box.
 */
object CaptionPlateDetector {

    private const val RING_PADDING = 4
    private const val COLOUR_TOLERANCE = 28f
    private const val UNIFORM_SHARE = 0.55f
    private const val EDGE_SHARE = 0.82f
    private const val BORDER_DARK_SHARE = 0.30f
    private const val MAX_GROWTH = 2.6f
    private const val MAX_AREA_GROWTH = 6f

    fun detect(
        image: ArgbImage,
        box: RectI,
        maxGrowth: Float = MAX_GROWTH,
    ): CaptionPlate? {
        val base = box.clamped(image.width, image.height) ?: return null
        if (base.width < 12 || base.height < 8) return null
        val paper = ringColour(image, base) ?: return null
        if (ringShare(image, base, paper) < UNIFORM_SHARE) return null

        val maxWidth = (base.width * maxGrowth).toInt().coerceAtLeast(base.width + 8)
        val maxHeight = (base.height * maxGrowth).toInt().coerceAtLeast(base.height + 8)
        val limit = RectI(
            base.centerX - maxWidth / 2,
            base.centerY - maxHeight / 2,
            base.centerX + maxWidth / 2,
            base.centerY + maxHeight / 2,
        ).clamped(image.width, image.height) ?: return null

        var rect = base
        var changed = true
        while (changed) {
            changed = false
            if (rect.top > limit.top && rowLooksLikePaper(image, rect.top - 1, rect.left, rect.right, paper)) {
                rect = RectI(rect.left, rect.top - 1, rect.right, rect.bottom)
                changed = true
            }
            if (rect.bottom < limit.bottom && rowLooksLikePaper(image, rect.bottom, rect.left, rect.right, paper)) {
                rect = RectI(rect.left, rect.top, rect.right, rect.bottom + 1)
                changed = true
            }
            if (rect.left > limit.left && columnLooksLikePaper(image, rect.left - 1, rect.top, rect.bottom, paper)) {
                rect = RectI(rect.left - 1, rect.top, rect.right, rect.bottom)
                changed = true
            }
            if (rect.right < limit.right && columnLooksLikePaper(image, rect.right, rect.top, rect.bottom, paper)) {
                rect = RectI(rect.left, rect.top, rect.right + 1, rect.bottom)
                changed = true
            }
        }

        if (rect.width <= base.width && rect.height <= base.height) return null
        // A plate that runs to the page edge while its lettering keeps a margin is the page, not a
        // plate. On a flat background (an inverted panel, a webtoon caption printed straight on the
        // art) every row is the same colour, so the growth has nothing to stop at and only the page
        // does: the measured "plate" is the page width, and the erase that follows it covers art
        // the lettering never touched.
        if (runsToPageEdge(image, rect, base)) return null
        if (rect.area > (base.area * MAX_AREA_GROWTH).toLong()) return null
        val fill = fillShare(image, rect, base, paper)
        if (fill < 0.55f) return null
        return CaptionPlate(rect, paper, fill)
    }

    /**
     * True when [plate] touches a page edge that the lettering itself keeps away from. A caption
     * strip that really is full-bleed keeps its text near the edge, so it is not rejected.
     */
    private fun runsToPageEdge(image: ArgbImage, plate: RectI, text: RectI): Boolean {
        val margin = maxOf(8, minOf(image.width, image.height) / 80)
        val left = plate.left <= 0 && text.left >= margin
        val top = plate.top <= 0 && text.top >= margin
        val right = plate.right >= image.width && image.width - text.right >= margin
        val bottom = plate.bottom >= image.height && image.height - text.bottom >= margin
        return left || top || right || bottom
    }

    private fun ringColour(image: ArgbImage, box: RectI): Int? {
        val samples = ArrayList<Int>(box.width * 2 + box.height * 2)
        val outer = box.expanded(RING_PADDING).clamped(image.width, image.height) ?: return null
        val inner = box
        for (y in outer.top until outer.bottom) {
            for (x in outer.left until outer.right) {
                if (inner.contains(x, y)) continue
                samples += image.get(x, y)
            }
        }
        if (samples.size < 16) return null
        val sorted = samples.sortedWith(compareBy { Colors.luminance(it) })
        val middle = sorted[sorted.size / 2]
        // Keep only samples near the median colour; the ring can cross a border or a shadow.
        val close = sorted.filter { Colors.distance(it, middle) <= COLOUR_TOLERANCE }
        if (close.isEmpty()) return middle
        val red = close.map { Colors.red(it) }.sorted()[close.size / 2]
        val green = close.map { Colors.green(it) }.sorted()[close.size / 2]
        val blue = close.map { Colors.blue(it) }.sorted()[close.size / 2]
        return Colors.opaque(red, green, blue)
    }

    /** Share of the plate's own area that is its paper, ignoring the lettering box in the middle. */
    private fun fillShare(image: ArgbImage, rect: RectI, textBox: RectI, paper: Int): Float {
        val step = max(1, max(rect.width, rect.height) / 120)
        var close = 0
        var total = 0
        var y = rect.top
        while (y < rect.bottom) {
            var x = rect.left
            while (x < rect.right) {
                if (!textBox.contains(x, y)) {
                    if (Colors.distance(image.get(x, y), paper) <= COLOUR_TOLERANCE) close++
                    total++
                }
                x += step
            }
            y += step
        }
        return if (total == 0) 0f else close.toFloat() / total.toFloat()
    }

    private fun ringShare(image: ArgbImage, box: RectI, paper: Int): Float {
        val outer = box.expanded(RING_PADDING).clamped(image.width, image.height) ?: return 0f
        var close = 0
        var total = 0
        for (y in outer.top until outer.bottom) {
            for (x in outer.left until outer.right) {
                if (box.contains(x, y)) continue
                if (Colors.distance(image.get(x, y), paper) <= COLOUR_TOLERANCE) close++
                total++
            }
        }
        return if (total == 0) 0f else close.toFloat() / total.toFloat()
    }

    private fun rowLooksLikePaper(
        image: ArgbImage,
        y: Int,
        left: Int,
        right: Int,
        paper: Int,
    ): Boolean {
        val step = max(1, (right - left) / 96)
        var close = 0
        var dark = 0
        var total = 0
        var x = left
        while (x < right) {
            val pixel = image.get(x.coerceIn(0, image.width - 1), y.coerceIn(0, image.height - 1))
            if (Colors.distance(pixel, paper) <= COLOUR_TOLERANCE) close++
            if (kotlin.math.abs(Colors.luminance(pixel) - Colors.luminance(paper)) > 55f) dark++
            total++
            x += step
        }
        if (total == 0) return false
        return close.toFloat() / total >= EDGE_SHARE && dark.toFloat() / total < BORDER_DARK_SHARE
    }

    private fun columnLooksLikePaper(
        image: ArgbImage,
        x: Int,
        top: Int,
        bottom: Int,
        paper: Int,
    ): Boolean {
        val step = max(1, (bottom - top) / 96)
        var close = 0
        var dark = 0
        var total = 0
        var y = top
        while (y < bottom) {
            val pixel = image.get(x.coerceIn(0, image.width - 1), y.coerceIn(0, image.height - 1))
            if (Colors.distance(pixel, paper) <= COLOUR_TOLERANCE) close++
            if (kotlin.math.abs(Colors.luminance(pixel) - Colors.luminance(paper)) > 55f) dark++
            total++
            y += step
        }
        if (total == 0) return false
        return close.toFloat() / total >= EDGE_SHARE && dark.toFloat() / total < BORDER_DARK_SHARE
    }
}
