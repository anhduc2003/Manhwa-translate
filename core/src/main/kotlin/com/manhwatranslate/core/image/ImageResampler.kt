package com.manhwatranslate.core.image

/**
 * Scales a page buffer with a filter that keeps lettering readable.
 *
 * `Bitmap.createScaledBitmap(..., filter = true)` samples a 2x2 neighbourhood, so a page reduced to
 * three quarters of its width loses thin strokes and picks up aliasing on the edges of a bubble —
 * and the WebView then stretches the result over the reading column, which magnifies exactly that
 * loss. Shrinking with a box filter averages every source pixel a destination pixel covers, so the
 * strokes stay solid and the bubble border stays one clean line. Enlarging uses bilinear sampling,
 * which is what the browser itself would do, but at the resolution we control.
 */
object ImageResampler {

    /** Scales [image] to [width] x [height], keeping aspect ratio only as far as the caller does. */
    fun resize(image: ArgbImage, width: Int, height: Int): ArgbImage {
        if (width == image.width && height == image.height) return image.copy()
        require(width > 0 && height > 0) { "Target size must be positive, got ${width}x$height" }
        val out = IntArray(width * height)
        resizeInto(image.pixels, image.width, image.height, out, width, height)
        return ArgbImage(width, height, out)
    }

    /**
     * Writes a scaled copy of the [srcWidth] x [srcHeight] buffer at the start of [src] into the
     * [dstWidth] x [dstHeight] start of [dst]. The web reader scales one decoded row band at a time
     * through this, so a tall page never holds both its source bitmap and its target at once.
     */
    fun resizeInto(
        src: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        dst: IntArray,
        dstWidth: Int,
        dstHeight: Int,
        dstOffset: Int = 0,
    ) {
        require(srcWidth > 0 && srcHeight > 0 && dstWidth > 0 && dstHeight > 0) {
            "Both buffers need a positive size, got ${srcWidth}x$srcHeight -> ${dstWidth}x$dstHeight"
        }
        require(src.size >= srcWidth * srcHeight) { "Source buffer is smaller than ${srcWidth}x$srcHeight" }
        require(dstOffset >= 0) { "Target offset must not be negative, got $dstOffset" }
        require(dst.size >= dstOffset + dstWidth * dstHeight) {
            "Target buffer cannot hold ${dstWidth}x$dstHeight at $dstOffset"
        }
        when {
            srcWidth == dstWidth && srcHeight == dstHeight ->
                System.arraycopy(src, 0, dst, dstOffset, dstWidth * dstHeight)
            dstWidth <= srcWidth && dstHeight <= srcHeight ->
                shrink(src, srcWidth, srcHeight, dst, dstWidth, dstHeight, dstOffset)
            else -> grow(src, srcWidth, srcHeight, dst, dstWidth, dstHeight, dstOffset)
        }
    }

    /**
     * Area filter: every destination pixel is the mean of the source rectangle it covers, weighted
     * by how much of each source pixel that rectangle actually takes.
     *
     * A whole-pixel bucket is not enough for a fractional reduction — shrinking [0,255,0,255] to
     * three pixels would keep a fully black and a fully white sample and alias the strokes it is
     * supposed to protect. The coverage weights below are what make a 4→3 or 7→5 reduction smooth.
     */
    private fun shrink(
        src: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        dst: IntArray,
        dstWidth: Int,
        dstHeight: Int,
        dstOffset: Int,
    ) {
        val firstColumn = IntArray(dstWidth)
        val afterColumn = IntArray(dstWidth)
        for (x in 0 until dstWidth) {
            firstColumn[x] = (x.toLong() * srcWidth / dstWidth).toInt()
            afterColumn[x] = (((x + 1L) * srcWidth + dstWidth - 1) / dstWidth).toInt().coerceAtMost(srcWidth)
        }
        for (y in 0 until dstHeight) {
            val ySpanStart = y.toLong() * srcHeight
            val ySpanEnd = (y + 1L) * srcHeight
            val firstRow = (ySpanStart / dstHeight).toInt()
            val afterRow = ((ySpanEnd + dstHeight - 1) / dstHeight).toInt().coerceAtMost(srcHeight)
            val outRow = dstOffset + y * dstWidth
            for (x in 0 until dstWidth) {
                val xSpanStart = x.toLong() * srcWidth
                val xSpanEnd = (x + 1L) * srcWidth
                var a = 0L
                var r = 0L
                var g = 0L
                var b = 0L
                var total = 0L
                for (sy in firstRow until afterRow) {
                    val rowStart = sy.toLong() * dstHeight
                    val wy = minOf(ySpanEnd, rowStart + dstHeight) - maxOf(ySpanStart, rowStart)
                    if (wy <= 0L) continue
                    val rowOffset = sy * srcWidth
                    for (sx in firstColumn[x] until afterColumn[x]) {
                        val columnStart = sx.toLong() * dstWidth
                        val wx = minOf(xSpanEnd, columnStart + dstWidth) - maxOf(xSpanStart, columnStart)
                        if (wx <= 0L) continue
                        val weight = wx * wy
                        val argb = src[rowOffset + sx]
                        a += (argb ushr 24 and 0xFF) * weight
                        r += (argb ushr 16 and 0xFF) * weight
                        g += (argb ushr 8 and 0xFF) * weight
                        b += (argb and 0xFF) * weight
                        total += weight
                    }
                }
                dst[outRow + x] = if (total == 0L) {
                    0
                } else {
                    ((a / total).toInt() shl 24) or ((r / total).toInt() shl 16) or
                        ((g / total).toInt() shl 8) or (b / total).toInt()
                }
            }
        }
    }

    /** Bilinear sampling with edge clamping, for a page that has to be enlarged on this side. */
    private fun grow(
        src: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        dst: IntArray,
        dstWidth: Int,
        dstHeight: Int,
        dstOffset: Int,
    ) {
        val xs = IntArray(dstWidth)
        val fx = IntArray(dstWidth)
        for (x in 0 until dstWidth) {
            val sample = ((2L * x + 1) * srcWidth * 256L / (2L * dstWidth) - 128L)
                .coerceAtLeast(0L)
            xs[x] = (sample / 256L).toInt().coerceIn(0, srcWidth - 1)
            fx[x] = (sample % 256L).toInt()
        }
        for (y in 0 until dstHeight) {
            val sample = ((2L * y + 1) * srcHeight * 256L / (2L * dstHeight) - 128L)
                .coerceAtLeast(0L)
            val y0 = (sample / 256L).toInt().coerceIn(0, srcHeight - 1)
            val fy = (sample % 256L).toInt()
            val y1 = minOf(y0 + 1, srcHeight - 1)
            val row0 = y0 * srcWidth
            val row1 = y1 * srcWidth
            val outRow = dstOffset + y * dstWidth
            for (x in 0 until dstWidth) {
                val x0 = xs[x]
                val x1 = minOf(x0 + 1, srcWidth - 1)
                val wx = fx[x]
                val top = blend(src[row0 + x0], src[row0 + x1], wx)
                val bottom = blend(src[row1 + x0], src[row1 + x1], wx)
                dst[outRow + x] = blend(top, bottom, fy)
            }
        }
    }

    private fun blend(from: Int, to: Int, weight: Int): Int {
        if (weight == 0) return from
        val inverse = 256 - weight
        val a = ((from ushr 24 and 0xFF) * inverse + (to ushr 24 and 0xFF) * weight) ushr 8
        val r = ((from ushr 16 and 0xFF) * inverse + (to ushr 16 and 0xFF) * weight) ushr 8
        val g = ((from ushr 8 and 0xFF) * inverse + (to ushr 8 and 0xFF) * weight) ushr 8
        val b = ((from and 0xFF) * inverse + (to and 0xFF) * weight) ushr 8
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}
