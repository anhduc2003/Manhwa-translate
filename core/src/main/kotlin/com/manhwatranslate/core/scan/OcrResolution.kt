package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How many pixels the recogniser gets to read a tile at, and how a tall tile is cut so those pixels
 * are spent on lettering instead of on the margin.
 *
 * A webtoon page is scanned in tall tiles — 800x1800 is a typical strip — while the recogniser
 * works on an input of a fixed size, so what a tile's shape decides is how much of that input one
 * letter covers. In an 1800-pixel-tall tile a 40-pixel line of dialogue is a fortieth of the
 * picture's height; in a 1000-pixel-tall slice of the same page that same line is a twenty-fifth.
 * That is the argument the pipeline already makes when it retries a page with shorter tiles,
 * applied per tile: [slices] cuts a tile down until it is no taller than [maxAspect] times its
 * width, so a page of long strips is read at the glyph size the recogniser wants.
 *
 * Both sides of the pipeline use the arithmetic here — [slices] decides how the page is cut and the
 * ML Kit backend uses [scale] to size the bitmap it builds — so a tile is never cropped for a
 * resolution the recogniser will not actually use.
 */
object OcrResolution {

    /** Furthest a tile is enlarged. Past this the strokes only soften, they do not resolve. */
    const val MAX_UPSCALE = 1.75f

    /**
     * Width a narrow tile is brought up to before it is read. ML Kit's detector works on a fixed
     * input size, so a strip narrower than this throws away detail it never gets back.
     */
    const val TARGET_WIDTH = 1180

    /**
     * Shortest slice a cut may produce. Below it the extra recogniser calls cost more than the
     * pixels they buy, and a line of dialogue is more likely to straddle a seam.
     */
    const val MIN_SLICE_HEIGHT = 640

    /** Most slices one tile may be cut into, so a very tall tile cannot multiply the OCR work. */
    const val MAX_SLICES = 4

    /**
     * Scale a [width] x [height] tile is read at under [maxPixels]. Two limits apply: the width the
     * detector wants, and the memory the caller is willing to hold. Neither may exceed
     * [MAX_UPSCALE].
     */
    fun scale(
        width: Int,
        height: Int,
        maxPixels: Int,
        maxScale: Float = MAX_UPSCALE,
        targetWidth: Int = TARGET_WIDTH,
    ): Float {
        require(width > 0 && height > 0) { "Tile must be non-empty, got ${width}x$height" }
        val pixels = width.toFloat() * height.toFloat()
        val byMemory = sqrt(maxPixels.coerceAtLeast(1) / pixels)
        return min(naturalScale(width, maxScale, targetWidth), byMemory).coerceIn(1f, maxScale.coerceAtLeast(1f))
    }

    /**
     * The scale a tile of [width] is read at when memory is not the limit: the width that brings it
     * up to [targetWidth], for a page narrower than that, and 1 for a page already wider. A tile
     * wider than the detector's input has nothing to gain from being made wider.
     */
    fun naturalScale(width: Int, maxScale: Float = MAX_UPSCALE, targetWidth: Int = TARGET_WIDTH): Float =
        if (width >= targetWidth) 1f else (targetWidth.toFloat() / width).coerceAtMost(maxScale)

    /**
     * Tallest slice of a [width]-wide page that the memory budget can still read at the page's
     * natural scale, or [Int.MAX_VALUE] when memory is not what limits it.
     */
    fun memorySliceHeight(width: Int, maxPixels: Int, maxScale: Float = MAX_UPSCALE): Int {
        val natural = naturalScale(width, maxScale)
        val perRow = width * natural * natural
        if (perRow <= 0f) return Int.MAX_VALUE
        return floor(maxPixels.coerceAtLeast(1) / perRow).toInt().coerceAtLeast(1)
    }

    /**
     * [tile] as the slices its recogniser should read, or the tile itself when [maxAspect] turns the
     * cut off, the tile is already short enough, or a slice would fall under [minSliceHeight].
     * Slices overlap by [overlap] so a line on a seam is still whole in one of them, and every slice
     * keeps its own page rectangle: the backend adds that rectangle to the boxes it returns.
     */
    fun slices(
        tile: ImageTile,
        maxPixels: Int,
        maxAspect: Float,
        overlap: Int,
        maxSlices: Int = MAX_SLICES,
        minSliceHeight: Int = MIN_SLICE_HEIGHT,
    ): List<ImageTile> {
        if (maxAspect <= 0f) return listOf(tile)
        val width = tile.image.width
        val height = tile.image.height
        val byAspect = (width * maxAspect).roundToInt().coerceAtLeast(1)
        val tallest = min(byAspect, memorySliceHeight(width, maxPixels))
        if (tallest >= height || tallest < minSliceHeight) return listOf(tile)
        val cap = maxSlices.coerceIn(2, MAX_SLICES)
        val wanted = ceil(height.toFloat() / tallest.toFloat()).toInt().coerceIn(2, cap)
        val safeOverlap = overlap.coerceIn(0, tallest / 3)
        // Each slide after the first starts [safeOverlap] higher than it would without an overlap,
        // so a cut that just fits [wanted] slices without one needs one more slice to cover the
        // page with it. Growing the count (up to the cap) is what keeps the tile whole.
        var count = wanted
        var cut = cutFor(height, count, safeOverlap)
        while (cut > tallest && count < cap) {
            count++
            cut = cutFor(height, count, safeOverlap)
        }
        if (cut >= height) return listOf(tile)
        val step = (cut - safeOverlap).coerceAtLeast(1)
        val slices = ArrayList<ImageTile>(count)
        var y = 0
        var index = 0
        while (y < height && slices.size < MAX_SLICES) {
            val bottom = min(y + cut, height)
            val local = RectI(0, y, width, bottom)
            slices += ImageTile(
                index = if (index == 0) tile.index else tile.index + index,
                rect = local.translated(tile.rect.left, tile.rect.top),
                image = tile.image.crop(local),
            )
            index++
            if (bottom >= height) break
            y += step
        }
        return if (slices.size <= 1) listOf(tile) else slices
    }

    /** Slice height that covers [height] in [count] slices overlapping by [overlap]. */
    private fun cutFor(height: Int, count: Int, overlap: Int): Int =
        ceil((height + (count - 1).toFloat() * overlap) / count.toFloat()).toInt().coerceAtLeast(1)

    /** Width a tile is enlarged to at [scale], rounded the way a bitmap needs it. */
    fun scaledWidth(width: Int, scale: Float): Int = (width * scale).roundToInt().coerceAtLeast(1)

    /** Height a tile is enlarged to at [scale], rounded the way a bitmap needs it. */
    fun scaledHeight(height: Int, scale: Float): Int = (height * scale).roundToInt().coerceAtLeast(1)
}
