package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextRegion

/**
 * Builds the erase mask for display lettering set on painted artwork (a chapter title over
 * a coloured gradient). The normal paper/ink model reads the gradient as part of the lettering
 * and leaves holes across the strokes; here the red/dark glyph cores seed the mask, the white
 * outline is grown around them, enclosed holes are filled, and the bounds keep a wide clean
 * margin so the pipeline can rebuild the painted background around the whole title, glow included.
 */
object StylizedLetteringMask {

    fun build(image: ArgbImage, region: TextRegion): TextMask? {
        val bounds = region.box.expanded(MARGIN).clamped(image.width, image.height) ?: return null
        val width = bounds.width
        val height = bounds.height
        if (width < 8 || height < 8) return null
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                pixels[y * width + x] = image.get(bounds.left + x, bounds.top + y)
            }
        }

        val core = BooleanArray(width * height)
        val white = BooleanArray(width * height)
        var coreRed = 0L
        var coreGreen = 0L
        var coreBlue = 0L
        var coreCount = 0
        val seedBounds = region.box.expanded(4)
        for (y in 0 until height) {
            val pageY = bounds.top + y
            for (x in 0 until width) {
                val index = y * width + x
                val pixel = pixels[index]
                val r = Colors.red(pixel)
                val g = Colors.green(pixel)
                val b = Colors.blue(pixel)
                val max = maxOf(r, g, b)
                val min = minOf(r, g, b)
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                if (seedBounds.contains(bounds.left + x, pageY) &&
                    (lum < 165f || (r - maxOf(g, b) >= 105 && lum < 238f))
                ) {
                    core[index] = true
                    coreRed += r
                    coreGreen += g
                    coreBlue += b
                    coreCount++
                }
                if (lum >= 235f && max - min <= 22) white[index] = true
            }
        }
        if (coreCount < 64) return null

        val mask = core.copyOf()
        var grown = true
        var pass = 0
        while (grown && pass < 10) {
            grown = false
            pass++
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) {
                    val index = row + x
                    if (mask[index] || !white[index]) continue
                    var touches = false
                    for (dy in -1..1) {
                        if (touches) break
                        val ny = y + dy
                        if (ny < 0 || ny >= height) continue
                        val nRow = ny * width
                        for (dx in -1..1) {
                            val nx = x + dx
                            if (nx < 0 || nx >= width) continue
                            if (mask[nRow + nx]) {
                                touches = true
                                break
                            }
                        }
                    }
                    if (touches) {
                        mask[index] = true
                        grown = true
                    }
                }
            }
        }

        fillEnclosedHoles(mask, width, height)
        repeat(12) { dilateOne(mask, width, height) }

        var bgRed = 0L
        var bgGreen = 0L
        var bgBlue = 0L
        var bgCount = 0
        for (index in pixels.indices) {
            if (mask[index]) continue
            val pixel = pixels[index]
            bgRed += Colors.red(pixel)
            bgGreen += Colors.green(pixel)
            bgBlue += Colors.blue(pixel)
            bgCount++
        }
        val background = if (bgCount > 0) {
            Colors.opaque((bgRed / bgCount).toInt(), (bgGreen / bgCount).toInt(), (bgBlue / bgCount).toInt())
        } else {
            Colors.opaque(250, 224, 228)
        }
        val ink = Colors.opaque(
            (coreRed / coreCount).toInt(),
            (coreGreen / coreCount).toInt(),
            (coreBlue / coreCount).toInt(),
        )
        val data = ByteArray(width * height) { index -> if (mask[index]) 1 else 0 }
        return TextMask(
            left = bounds.left,
            top = bounds.top,
            width = width,
            height = height,
            data = data,
            backgroundArgb = background,
            backgroundContrast = 0f,
            inkArgb = ink,
            surfaceError = 0f,
            lineBoxes = region.eraseBoxes.ifEmpty { listOf(region.box) },
        )
    }

    private fun fillEnclosedHoles(mask: BooleanArray, width: Int, height: Int) {
        val reached = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var head = 0
        var tail = 0
        fun seed(index: Int) {
            if (!mask[index] && !reached[index]) {
                reached[index] = true
                queue[tail++] = index
            }
        }
        for (x in 0 until width) {
            seed(x)
            seed((height - 1) * width + x)
        }
        for (y in 0 until height) {
            seed(y * width)
            seed(y * width + width - 1)
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            if (x > 0) seed(index - 1)
            if (x + 1 < width) seed(index + 1)
            if (y > 0) seed(index - width)
            if (y + 1 < height) seed(index + width)
        }
        for (index in mask.indices) {
            if (!mask[index] && !reached[index]) mask[index] = true
        }
    }

    private fun dilateOne(mask: BooleanArray, width: Int, height: Int) {
        val source = mask.copyOf()
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val index = row + x
                if (source[index]) continue
                var touches = false
                for (dy in -1..1) {
                    if (touches) break
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    val nRow = ny * width
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        if (source[nRow + nx]) {
                            touches = true
                            break
                        }
                    }
                }
                if (touches) mask[index] = true
            }
        }
    }

    private const val MARGIN = 42
}
