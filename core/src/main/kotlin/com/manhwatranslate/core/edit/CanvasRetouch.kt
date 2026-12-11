package com.manhwatranslate.core.edit

import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.erase.EraseOptions
import com.manhwatranslate.core.erase.TextEraser
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PointF2(val x: Float, val y: Float)

/**
 * Compact pixel diff storing only the dirty rectangle changed by a retouch operation so undo/redo
 * stays fast and lightweight even on tall webtoon strips.
 */
class ImagePatch(
    val rect: RectI,
    private val beforePixels: IntArray,
    private val afterPixels: IntArray,
) {
    fun applyBefore(image: ArgbImage) {
        blit(image, beforePixels)
    }

    fun applyAfter(image: ArgbImage) {
        blit(image, afterPixels)
    }

    private fun blit(image: ArgbImage, src: IntArray) {
        val w = rect.width
        val h = rect.height
        for (y in 0 until h) {
            val iy = rect.top + y
            if (iy !in 0 until image.height) continue
            for (x in 0 until w) {
                val ix = rect.left + x
                if (ix !in 0 until image.width) continue
                image.set(ix, iy, src[y * w + x])
            }
        }
    }
}

/**
 * Pixel-level canvas retouching and image-FX tools for Manhwa redrawing: brush paint, original
 * artwork restore, clone stamp, smart AI/harmonic inpaint, flood fill, line/box/bubble/tail
 * drawing, mosaic pixelate, dodge/burn, blur, spray halftone, and region/page filters.
 */
object CanvasRetouch {

    fun sampleColor(image: ArgbImage, cx: Int, cy: Int, radius: Int = 2): Int {
        val x0 = (cx - radius).coerceIn(0, image.width - 1)
        val x1 = (cx + radius).coerceIn(0, image.width - 1)
        val y0 = (cy - radius).coerceIn(0, image.height - 1)
        val y1 = (cy + radius).coerceIn(0, image.height - 1)
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0L
        for (y in y0..y1) {
            for (x in x0..x1) {
                val argb = image.get(x, y)
                r += Colors.red(argb)
                g += Colors.green(argb)
                b += Colors.blue(argb)
                count++
            }
        }
        if (count == 0L) return Colors.opaque(255, 255, 255)
        return Colors.opaque((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
    }

    fun paintBrushStroke(
        target: ArgbImage,
        points: List<PointF2>,
        radiusPx: Float,
        colorArgb: Int,
        hardness: Float = 0.85f,
        strength: Float = 1f,
    ): ImagePatch? {
        val bounds = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val before = snapshot(target, bounds)
        val aMask = FloatArray(bounds.width * bounds.height)
        stampStrokeCoverage(points, bounds, radiusPx.coerceAtLeast(1f), hardness.coerceIn(0.1f, 1f), aMask)
        val s = strength.coerceIn(0.05f, 1f)
        for (y in 0 until bounds.height) {
            for (x in 0 until bounds.width) {
                val alpha = aMask[y * bounds.width + x] * s
                if (alpha <= 0f) continue
                val dst = target.get(bounds.left + x, bounds.top + y)
                target.set(bounds.left + x, bounds.top + y, Colors.blend(dst, colorArgb, alpha))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun paintLineSegment(
        target: ArgbImage,
        start: PointF2,
        end: PointF2,
        radiusPx: Float,
        colorArgb: Int,
    ): ImagePatch? = paintBrushStroke(target, listOf(start, end), radiusPx, colorArgb, hardness = 0.95f)

    fun restoreFromSourceStroke(
        target: ArgbImage,
        source: ArgbImage,
        points: List<PointF2>,
        radiusPx: Float,
        hardness: Float = 0.85f,
        clipTo: RectI? = null,
    ): ImagePatch? {
        if (source.width != target.width || source.height != target.height) return null
        val strokeArea = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val bounds = if (clipTo == null) {
            strokeArea
        } else {
            strokeArea.intersection(clipTo) ?: return null
        }
        val before = snapshot(target, bounds)
        val aMask = FloatArray(bounds.width * bounds.height)
        stampStrokeCoverage(points, bounds, radiusPx.coerceAtLeast(1f), hardness.coerceIn(0.1f, 1f), aMask)
        for (y in 0 until bounds.height) {
            val py = bounds.top + y
            for (x in 0 until bounds.width) {
                val alpha = aMask[y * bounds.width + x]
                if (alpha <= 0f) continue
                val px = bounds.left + x
                target.set(px, py, Colors.blend(target.get(px, py), source.get(px, py), alpha))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun restoreRectFromSource(
        target: ArgbImage,
        source: ArgbImage,
        rect: RectI,
        paddingPx: Int = 0,
    ): ImagePatch? {
        if (source.width != target.width || source.height != target.height) return null
        val expanded = if (paddingPx > 0) rect.expanded(paddingPx) else rect
        val clamped = expanded.clamped(target.width, target.height) ?: return null
        if (clamped.isEmpty) return null
        val before = snapshot(target, clamped)
        for (y in clamped.top until clamped.bottom) {
            for (x in clamped.left until clamped.right) {
                target.set(x, y, source.get(x, y))
            }
        }
        return ImagePatch(clamped, before, snapshot(target, clamped))
    }

    fun cloneStampStroke(
        target: ArgbImage,
        points: List<PointF2>,
        offsetX: Float,
        offsetY: Float,
        radiusPx: Float,
        hardness: Float = 0.75f,
    ): ImagePatch? {
        val bounds = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val before = snapshot(target, bounds)
        val sourceCopy = target.copy()
        val aMask = FloatArray(bounds.width * bounds.height)
        stampStrokeCoverage(points, bounds, radiusPx.coerceAtLeast(1f), hardness.coerceIn(0.1f, 1f), aMask)
        val dx = offsetX.roundToInt()
        val dy = offsetY.roundToInt()
        for (y in 0 until bounds.height) {
            val py = bounds.top + y
            val sy = (py + dy).coerceIn(0, target.height - 1)
            for (x in 0 until bounds.width) {
                val alpha = aMask[y * bounds.width + x]
                if (alpha <= 0f) continue
                val px = bounds.left + x
                val sx = (px + dx).coerceIn(0, target.width - 1)
                target.set(px, py, Colors.blend(target.get(px, py), sourceCopy.get(sx, sy), alpha))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun blurStroke(
        target: ArgbImage,
        points: List<PointF2>,
        radiusPx: Float,
        kernel: Int = 2,
    ): ImagePatch? {
        val bounds = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val before = snapshot(target, bounds)
        val sourceCopy = target.copy()
        val aMask = FloatArray(bounds.width * bounds.height)
        stampStrokeCoverage(points, bounds, radiusPx.coerceAtLeast(1f), 0.7f, aMask)
        for (y in 0 until bounds.height) {
            val py = bounds.top + y
            for (x in 0 until bounds.width) {
                val alpha = aMask[y * bounds.width + x]
                if (alpha <= 0f) continue
                val px = bounds.left + x
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                for (ky in (py - kernel).coerceAtLeast(0)..(py + kernel).coerceAtMost(target.height - 1)) {
                    for (kx in (px - kernel).coerceAtLeast(0)..(px + kernel).coerceAtMost(target.width - 1)) {
                        val c = sourceCopy.get(kx, ky)
                        r += Colors.red(c)
                        g += Colors.green(c)
                        b += Colors.blue(c)
                        count++
                    }
                }
                if (count > 0) {
                    val blurred = Colors.opaque(r / count, g / count, b / count)
                    target.set(px, py, Colors.blend(target.get(px, py), blurred, alpha))
                }
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun pixelateStroke(
        target: ArgbImage,
        points: List<PointF2>,
        radiusPx: Float,
        blockSize: Int = 10,
    ): ImagePatch? {
        val bounds = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val before = snapshot(target, bounds)
        val sourceCopy = target.copy()
        val aMask = FloatArray(bounds.width * bounds.height)
        stampStrokeCoverage(points, bounds, radiusPx.coerceAtLeast(1f), 1f, aMask)
        val step = blockSize.coerceIn(4, 32)
        for (y in 0 until bounds.height) {
            val py = bounds.top + y
            val by = (py / step) * step + step / 2
            val sy = by.coerceIn(0, target.height - 1)
            for (x in 0 until bounds.width) {
                val alpha = aMask[y * bounds.width + x]
                if (alpha < 0.3f) continue
                val px = bounds.left + x
                val bx = (px / step) * step + step / 2
                val sx = bx.coerceIn(0, target.width - 1)
                target.set(px, py, sourceCopy.get(sx, sy))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun toneBrushStroke(
        target: ArgbImage,
        points: List<PointF2>,
        radiusPx: Float,
        delta: Int,
    ): ImagePatch? {
        val bounds = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val before = snapshot(target, bounds)
        val aMask = FloatArray(bounds.width * bounds.height)
        stampStrokeCoverage(points, bounds, radiusPx.coerceAtLeast(1f), 0.65f, aMask)
        for (y in 0 until bounds.height) {
            val py = bounds.top + y
            for (x in 0 until bounds.width) {
                val alpha = aMask[y * bounds.width + x]
                if (alpha <= 0f) continue
                val px = bounds.left + x
                val c = target.get(px, py)
                val shift = (delta * alpha).roundToInt()
                target.set(
                    px,
                    py,
                    Colors.opaque(
                        (Colors.red(c) + shift).coerceIn(0, 255),
                        (Colors.green(c) + shift).coerceIn(0, 255),
                        (Colors.blue(c) + shift).coerceIn(0, 255),
                    ),
                )
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    /** Soft ordered halftone-grain blend for smoothing gradient/screentone seams (#108). */
    fun sprayHalftoneStroke(
        target: ArgbImage,
        points: List<PointF2>,
        radiusPx: Float,
        strength: Float = 0.85f,
    ): ImagePatch? {
        val bounds = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val before = snapshot(target, bounds)
        val sourceCopy = target.copy()
        val aMask = FloatArray(bounds.width * bounds.height)
        stampStrokeCoverage(points, bounds, radiusPx.coerceAtLeast(1f), 0.45f, aMask)
        val bayer4 = intArrayOf(
            0, 8, 2, 10,
            12, 4, 14, 6,
            3, 11, 1, 9,
            15, 7, 13, 5,
        )
        val kernel = 4
        val str = strength.coerceIn(0.15f, 1f)
        for (y in 0 until bounds.height) {
            val py = bounds.top + y
            for (x in 0 until bounds.width) {
                val alpha = aMask[y * bounds.width + x] * str
                if (alpha <= 0f) continue
                val threshold = (bayer4[(py and 3) * 4 + (pxOffset(bounds.left + x) and 3)] + 0.5f) / 16f
                val px = bounds.left + x
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                for (ky in (py - kernel).coerceAtLeast(0)..(py + kernel).coerceAtMost(target.height - 1) step 2) {
                    for (kx in (px - kernel).coerceAtLeast(0)..(px + kernel).coerceAtMost(target.width - 1) step 2) {
                        val c = sourceCopy.get(kx, ky)
                        r += Colors.red(c)
                        g += Colors.green(c)
                        b += Colors.blue(c)
                        count++
                    }
                }
                if (count > 0) {
                    val soft = Colors.opaque(r / count, g / count, b / count)
                    val grainAlpha = if (alpha >= threshold) alpha else alpha * 0.45f
                    target.set(px, py, Colors.blend(target.get(px, py), soft, grainAlpha))
                }
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    private fun pxOffset(x: Int): Int = if (x >= 0) x else 0

    fun smartInpaintStroke(
        target: ArgbImage,
        points: List<PointF2>,
        radiusPx: Float,
        filler: BackgroundFiller? = null,
    ): ImagePatch? {
        val stroke = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val context = stroke.expanded(12).clamped(target.width, target.height) ?: stroke
        val before = snapshot(target, context)
        val aMask = FloatArray(context.width * context.height)
        stampStrokeCoverage(points, context, radiusPx.coerceAtLeast(1f), 1f, aMask)
        val maskBytes = ByteArray(context.width * context.height) { i ->
            if (aMask[i] >= 0.35f) 1 else 0
        }
        val paper = estimateBorderColor(target, context)
        val mask = TextMask(
            left = context.left,
            top = context.top,
            width = context.width,
            height = context.height,
            data = maskBytes,
            backgroundArgb = paper,
            backgroundContrast = 32f,
            inkArgb = Colors.opaque(20, 20, 24),
        )
        TextEraser(
            options = EraseOptions(
                mode = if (filler != null) EraseMode.MODEL else EraseMode.DIFFUSION,
                removeResidualInk = false,
            ),
            filler = filler,
        ).erase(target, mask)
        return ImagePatch(context, before, snapshot(target, context))
    }

    fun smartInpaintRect(
        target: ArgbImage,
        rect: RectI,
        filler: BackgroundFiller? = null,
    ): ImagePatch? {
        val clamped = rect.clamped(target.width, target.height) ?: return null
        if (clamped.width < 4 || clamped.height < 4) return null
        val context = clamped.expanded(10).clamped(target.width, target.height) ?: clamped
        val before = snapshot(target, context)
        val maskBytes = ByteArray(context.width * context.height)
        for (y in clamped.top until clamped.bottom) {
            val ry = y - context.top
            for (x in clamped.left until clamped.right) {
                maskBytes[ry * context.width + (x - context.left)] = 1
            }
        }
        val paper = estimateBorderColor(target, context)
        val mask = TextMask(
            left = context.left,
            top = context.top,
            width = context.width,
            height = context.height,
            data = maskBytes,
            backgroundArgb = paper,
            backgroundContrast = 32f,
            inkArgb = Colors.opaque(20, 20, 24),
        )
        TextEraser(
            options = EraseOptions(
                mode = if (filler != null) EraseMode.MODEL else EraseMode.DIFFUSION,
                removeResidualInk = false,
            ),
            filler = filler,
        ).erase(target, mask)
        return ImagePatch(context, before, snapshot(target, context))
    }

    fun floodFillBucket(
        target: ArgbImage,
        startX: Int,
        startY: Int,
        fillColorArgb: Int,
        tolerance: Float = 28f,
        maxRadiusPx: Int = 600,
    ): ImagePatch? {
        val sx = startX.coerceIn(0, target.width - 1)
        val sy = startY.coerceIn(0, target.height - 1)
        val seedColor = target.get(sx, sy)
        if (Colors.distance(seedColor, fillColorArgb) < 2f) return null

        val minX = (sx - maxRadiusPx).coerceAtLeast(0)
        val maxX = (sx + maxRadiusPx).coerceAtMost(target.width - 1)
        val minY = (sy - maxRadiusPx).coerceAtLeast(0)
        val maxY = (sy + maxRadiusPx).coerceAtMost(target.height - 1)
        val w = maxX - minX + 1
        val h = maxY - minY + 1
        val visited = BooleanArray(w * h)
        val filledPts = ArrayList<Int>(1024)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0
        queue[tail++] = (sy - minY) * w + (sx - minX)
        visited[queue[0]] = true

        var dirtyMinX = sx
        var dirtyMaxX = sx
        var dirtyMinY = sy
        var dirtyMaxY = sy

        while (head < tail) {
            val idx = queue[head++]
            val lx = idx % w
            val ly = idx / w
            val px = minX + lx
            val py = minY + ly
            filledPts += (py shl 16) or (px and 0xFFFF)
            if (px < dirtyMinX) dirtyMinX = px
            if (px > dirtyMaxX) dirtyMaxX = px
            if (py < dirtyMinY) dirtyMinY = py
            if (py > dirtyMaxY) dirtyMaxY = py

            if (lx > 0) {
                val n = idx - 1
                if (!visited[n] && Colors.distance(target.get(px - 1, py), seedColor) <= tolerance) {
                    visited[n] = true
                    queue[tail++] = n
                }
            }
            if (lx + 1 < w) {
                val n = idx + 1
                if (!visited[n] && Colors.distance(target.get(px + 1, py), seedColor) <= tolerance) {
                    visited[n] = true
                    queue[tail++] = n
                }
            }
            if (ly > 0) {
                val n = idx - w
                if (!visited[n] && Colors.distance(target.get(px, py - 1), seedColor) <= tolerance) {
                    visited[n] = true
                    queue[tail++] = n
                }
            }
            if (ly + 1 < h) {
                val n = idx + w
                if (!visited[n] && Colors.distance(target.get(px, py + 1), seedColor) <= tolerance) {
                    visited[n] = true
                    queue[tail++] = n
                }
            }
        }
        if (filledPts.isEmpty()) return null
        val dirtyRect = RectI(dirtyMinX, dirtyMinY, dirtyMaxX + 1, dirtyMaxY + 1)
        val before = snapshot(target, dirtyRect)
        for (packed in filledPts) {
            val px = packed and 0xFFFF
            val py = packed ushr 16
            target.set(px, py, fillColorArgb)
        }
        return ImagePatch(dirtyRect, before, snapshot(target, dirtyRect))
    }

    fun fillRect(
        target: ArgbImage,
        rect: RectI,
        explicitColorArgb: Int? = null,
    ): ImagePatch? {
        val clamped = rect.clamped(target.width, target.height) ?: return null
        if (clamped.width < 2 || clamped.height < 2) return null
        val before = snapshot(target, clamped)
        val fill = explicitColorArgb ?: estimateBorderColor(target, clamped)
        for (y in clamped.top until clamped.bottom) {
            for (x in clamped.left until clamped.right) {
                target.set(x, y, fill)
            }
        }
        return ImagePatch(clamped, before, snapshot(target, clamped))
    }

    fun drawBoxClean(
        target: ArgbImage,
        rect: RectI,
        rounded: Boolean,
        fillColorArgb: Int = Colors.opaque(255, 255, 255),
        borderColorArgb: Int = Colors.opaque(16, 16, 20),
        borderWidthPx: Int = 3,
    ): ImagePatch? {
        val clamped = rect.clamped(target.width, target.height) ?: return null
        if (clamped.width < 10 || clamped.height < 10) return null
        val before = snapshot(target, clamped)
        val bw = borderWidthPx.coerceIn(0, 12)
        val corner = if (rounded) min(clamped.width, clamped.height) * 0.2f else 0f
        for (y in clamped.top until clamped.bottom) {
            for (x in clamped.left until clamped.right) {
                val dx = min(x - clamped.left, clamped.right - 1 - x)
                val dy = min(y - clamped.top, clamped.bottom - 1 - y)
                if (corner > 0f && dx < corner && dy < corner) {
                    val dist = hypot((corner - dx).toDouble(), (corner - dy).toDouble()).toFloat()
                    if (dist > corner) continue
                    target.set(x, y, if (dist > corner - bw) borderColorArgb else fillColorArgb)
                } else {
                    val isBorder = dx < bw || dy < bw
                    target.set(x, y, if (isBorder) borderColorArgb else fillColorArgb)
                }
            }
        }
        return ImagePatch(clamped, before, snapshot(target, clamped))
    }

    fun drawSpeechBubble(
        target: ArgbImage,
        rect: RectI,
        fillColorArgb: Int = Colors.opaque(255, 255, 255),
        borderColorArgb: Int = Colors.opaque(16, 16, 20),
        borderWidthPx: Float = 3f,
    ): ImagePatch? {
        val clamped = rect.clamped(target.width, target.height) ?: return null
        if (clamped.width < 12 || clamped.height < 12) return null
        val padBounds = clamped.expanded(borderWidthPx.roundToInt() + 2).clamped(target.width, target.height) ?: clamped
        val before = snapshot(target, padBounds)
        val cx = (clamped.left + clamped.right) / 2f
        val cy = (clamped.top + clamped.bottom) / 2f
        val rx = (clamped.width / 2f).coerceAtLeast(2f)
        val ry = (clamped.height / 2f).coerceAtLeast(2f)
        val border = borderWidthPx.coerceAtLeast(0f)

        for (y in padBounds.top until padBounds.bottom) {
            val dy = (y + 0.5f - cy) / ry
            for (x in padBounds.left until padBounds.right) {
                val dx = (x + 0.5f - cx) / rx
                val distNorm = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                val avgRadius = min(rx, ry)
                val signedPx = (distNorm - 1f) * avgRadius
                when {
                    signedPx <= -border -> target.set(x, y, fillColorArgb)
                    signedPx <= 0f -> {
                        val innerBlend = ((-signedPx) / border.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val borderColor = if (signedPx < -border + 1f && border > 1.5f) {
                            Colors.blend(borderColorArgb, fillColorArgb, (1f - innerBlend).coerceIn(0f, 0.35f))
                        } else {
                            borderColorArgb
                        }
                        target.set(x, y, borderColor)
                    }
                    signedPx < 1f -> {
                        val aa = (1f - signedPx).coerceIn(0f, 1f)
                        target.set(x, y, Colors.blend(target.get(x, y), borderColorArgb, aa))
                    }
                }
            }
        }
        return ImagePatch(padBounds, before, snapshot(target, padBounds))
    }

    /** Draws a sharp white speech-bubble tail triangle pointing from top-center of [rect] to bottom-right/left tip. */
    fun drawSpeechTail(
        target: ArgbImage,
        start: PointF2,
        tip: PointF2,
        baseHalfWidthPx: Float = 14f,
        fillColorArgb: Int = Colors.opaque(255, 255, 255),
        borderColorArgb: Int = Colors.opaque(16, 16, 20),
    ): ImagePatch? {
        val vx = tip.x - start.x
        val vy = tip.y - start.y
        val len = hypot(vx.toDouble(), vy.toDouble()).toFloat()
        if (len < 6f) return null
        val nx = -vy / len * baseHalfWidthPx
        val ny = vx / len * baseHalfWidthPx
        val p1 = PointF2(start.x + nx, start.y + ny)
        val p2 = PointF2(start.x - nx, start.y - ny)
        val bounds = strokeBounds(listOf(p1, p2, tip), 6f, target.width, target.height) ?: return null
        val before = snapshot(target, bounds)

        fun sign(px: Float, py: Float, a: PointF2, b: PointF2): Float =
            (px - b.x) * (a.y - b.y) - (a.x - b.x) * (py - b.y)

        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                val px = x + 0.5f
                val py = y + 0.5f
                val d1 = sign(px, py, p1, tip)
                val d2 = sign(px, py, tip, p2)
                val d3 = sign(px, py, p2, p1)
                val hasNeg = d1 < 0 || d2 < 0 || d3 < 0
                val hasPos = d1 > 0 || d2 > 0 || d3 > 0
                if (!(hasNeg && hasPos)) {
                    target.set(x, y, fillColorArgb)
                }
            }
        }
        paintLineSegment(target, p1, tip, 1.8f, borderColorArgb)
        paintLineSegment(target, p2, tip, 1.8f, borderColorArgb)
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    // ---- Image FX Filters (#111..#119) ----

    fun adjustBrightness(target: ArgbImage, rect: RectI?, delta: Int): ImagePatch? {
        val bounds = resolveFxBounds(target, rect) ?: return null
        val before = snapshot(target, bounds)
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                val c = target.get(x, y)
                target.set(
                    x,
                    y,
                    Colors.opaque(
                        (Colors.red(c) + delta).coerceIn(0, 255),
                        (Colors.green(c) + delta).coerceIn(0, 255),
                        (Colors.blue(c) + delta).coerceIn(0, 255),
                    ),
                )
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun adjustContrast(target: ArgbImage, rect: RectI?, factor: Float): ImagePatch? {
        val bounds = resolveFxBounds(target, rect) ?: return null
        val before = snapshot(target, bounds)
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                val c = target.get(x, y)
                target.set(
                    x,
                    y,
                    Colors.opaque(
                        ((Colors.red(c) - 128) * factor + 128).roundToInt().coerceIn(0, 255),
                        ((Colors.green(c) - 128) * factor + 128).roundToInt().coerceIn(0, 255),
                        ((Colors.blue(c) - 128) * factor + 128).roundToInt().coerceIn(0, 255),
                    ),
                )
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun sharpen(target: ArgbImage, rect: RectI?, strength: Float = 0.45f): ImagePatch? {
        val bounds = resolveFxBounds(target, rect) ?: return null
        val before = snapshot(target, bounds)
        val copy = target.copy()
        for (y in bounds.top until bounds.bottom) {
            val yUp = (y - 1).coerceAtLeast(0)
            val yDn = (y + 1).coerceAtMost(target.height - 1)
            for (x in bounds.left until bounds.right) {
                val xLt = (x - 1).coerceAtLeast(0)
                val xRt = (x + 1).coerceAtMost(target.width - 1)
                val c = copy.get(x, y)
                val n = copy.get(x, yUp)
                val s = copy.get(x, yDn)
                val w = copy.get(xLt, y)
                val e = copy.get(xRt, y)
                val r = (Colors.red(c) * (1f + 4f * strength) - strength * (Colors.red(n) + Colors.red(s) + Colors.red(w) + Colors.red(e))).roundToInt().coerceIn(0, 255)
                val g = (Colors.green(c) * (1f + 4f * strength) - strength * (Colors.green(n) + Colors.green(s) + Colors.green(w) + Colors.green(e))).roundToInt().coerceIn(0, 255)
                val b = (Colors.blue(c) * (1f + 4f * strength) - strength * (Colors.blue(n) + Colors.blue(s) + Colors.blue(w) + Colors.blue(e))).roundToInt().coerceIn(0, 255)
                target.set(x, y, Colors.opaque(r, g, b))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun denoise(target: ArgbImage, rect: RectI?): ImagePatch? {
        val bounds = resolveFxBounds(target, rect) ?: return null
        val before = snapshot(target, bounds)
        val copy = target.copy()
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                for (ky in (y - 1).coerceAtLeast(0)..(y + 1).coerceAtMost(target.height - 1)) {
                    for (kx in (x - 1).coerceAtLeast(0)..(x + 1).coerceAtMost(target.width - 1)) {
                        val c = copy.get(kx, ky)
                        r += Colors.red(c)
                        g += Colors.green(c)
                        b += Colors.blue(c)
                        count++
                    }
                }
                if (count > 0) target.set(x, y, Colors.opaque(r / count, g / count, b / count))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun whitenPaper(target: ArgbImage, rect: RectI?, threshold: Int = 225): ImagePatch? {
        val bounds = resolveFxBounds(target, rect) ?: return null
        val before = snapshot(target, bounds)
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                val c = target.get(x, y)
                if (Colors.red(c) >= threshold && Colors.green(c) >= threshold && Colors.blue(c) >= threshold) {
                    target.set(x, y, Colors.opaque(255, 255, 255))
                }
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun toGrayscale(target: ArgbImage, rect: RectI?): ImagePatch? {
        val bounds = resolveFxBounds(target, rect) ?: return null
        val before = snapshot(target, bounds)
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                val lum = Colors.luminance(target.get(x, y)).roundToInt().coerceIn(0, 255)
                target.set(x, y, Colors.opaque(lum, lum, lum))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun toSepia(target: ArgbImage, rect: RectI?): ImagePatch? {
        val bounds = resolveFxBounds(target, rect) ?: return null
        val before = snapshot(target, bounds)
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                val c = target.get(x, y)
                val r0 = Colors.red(c)
                val g0 = Colors.green(c)
                val b0 = Colors.blue(c)
                val r = (0.393f * r0 + 0.769f * g0 + 0.189f * b0).roundToInt().coerceIn(0, 255)
                val g = (0.349f * r0 + 0.686f * g0 + 0.168f * b0).roundToInt().coerceIn(0, 255)
                val b = (0.272f * r0 + 0.534f * g0 + 0.131f * b0).roundToInt().coerceIn(0, 255)
                target.set(x, y, Colors.opaque(r, g, b))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun invertColors(target: ArgbImage, rect: RectI?): ImagePatch? {
        val bounds = resolveFxBounds(target, rect) ?: return null
        val before = snapshot(target, bounds)
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                val c = target.get(x, y)
                target.set(x, y, Colors.opaque(255 - Colors.red(c), 255 - Colors.green(c), 255 - Colors.blue(c)))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    private fun resolveFxBounds(target: ArgbImage, rect: RectI?): RectI? =
        if (rect == null) RectI(0, 0, target.width, target.height)
        else rect.clamped(target.width, target.height)?.takeIf { !it.isEmpty }

    private fun estimateBorderColor(image: ArgbImage, rect: RectI): Int {
        val samples = ArrayList<Int>()
        val x0 = (rect.left - 2).coerceIn(0, image.width - 1)
        val x1 = (rect.right + 1).coerceIn(0, image.width - 1)
        val y0 = (rect.top - 2).coerceIn(0, image.height - 1)
        val y1 = (rect.bottom + 1).coerceIn(0, image.height - 1)
        for (x in x0..x1 step 2) {
            samples += image.get(x, y0)
            samples += image.get(x, y1)
        }
        for (y in y0..y1 step 2) {
            samples += image.get(x0, y)
            samples += image.get(x1, y)
        }
        if (samples.isEmpty()) return Colors.opaque(255, 255, 255)
        val reds = samples.map { Colors.red(it) }.sorted()
        val greens = samples.map { Colors.green(it) }.sorted()
        val blues = samples.map { Colors.blue(it) }.sorted()
        val mid = samples.size / 2
        return Colors.opaque(reds[mid], greens[mid], blues[mid])
    }

    private fun strokeBounds(points: List<PointF2>, radiusPx: Float, width: Int, height: Int): RectI? {
        if (points.isEmpty()) return null
        val r = radiusPx.coerceAtLeast(1f).roundToInt() + 2
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (p in points) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        return RectI(
            left = (minX.toInt() - r).coerceIn(0, width - 1),
            top = (minY.toInt() - r).coerceIn(0, height - 1),
            right = (maxX.toInt() + r + 1).coerceIn(1, width),
            bottom = (maxY.toInt() + r + 1).coerceIn(1, height),
        ).takeIf { !it.isEmpty }
    }

    private fun stampStrokeCoverage(
        points: List<PointF2>,
        bounds: RectI,
        radius: Float,
        hardness: Float,
        outAlpha: FloatArray,
    ) {
        if (points.isEmpty()) return
        if (points.size == 1) {
            stampCircle(points[0], bounds, radius, hardness, outAlpha)
            return
        }
        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]
            val dist = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()
            val steps = max(1, (dist / max(1f, radius * 0.35f)).roundToInt())
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                stampCircle(
                    PointF2(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t),
                    bounds,
                    radius,
                    hardness,
                    outAlpha,
                )
            }
        }
    }

    private fun stampCircle(
        center: PointF2,
        bounds: RectI,
        radius: Float,
        hardness: Float,
        outAlpha: FloatArray,
    ) {
        val x0 = max(bounds.left, (center.x - radius - 1).toInt())
        val x1 = min(bounds.right - 1, (center.x + radius + 1).toInt())
        val y0 = max(bounds.top, (center.y - radius - 1).toInt())
        val y1 = min(bounds.bottom - 1, (center.y + radius + 1).toInt())
        val inner = radius * hardness
        val feather = (radius - inner).coerceAtLeast(0.75f)
        for (y in y0..y1) {
            val dy = y + 0.5f - center.y
            val rowOffset = (y - bounds.top) * bounds.width
            for (x in x0..x1) {
                val dx = x + 0.5f - center.x
                val d = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (d > radius) continue
                val alpha = if (d <= inner) 1f else (1f - (d - inner) / feather).coerceIn(0f, 1f)
                val idx = rowOffset + (x - bounds.left)
                if (alpha > outAlpha[idx]) outAlpha[idx] = alpha
            }
        }
    }

    private fun snapshot(image: ArgbImage, rect: RectI): IntArray {
        val w = rect.width
        val h = rect.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val iy = rect.top + y
            for (x in 0 until w) {
                pixels[y * w + x] = image.get(rect.left + x, iy)
            }
        }
        return pixels
    }
}
