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
 * Pixel-level canvas retouching tools for Manhwa redrawing: brush paint, original artwork
 * restore, clone stamp, smart AI/harmonic inpaint, solid fill, speech bubble drawing, blur, and
 * eyedropper sampling.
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
    ): ImagePatch? {
        val bounds = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val before = snapshot(target, bounds)
        val r = radiusPx.coerceAtLeast(1f)
        val soft = hardness.coerceIn(0.1f, 1f)
        val aMask = FloatArray(bounds.width * bounds.height)
        stampStrokeCoverage(points, bounds, r, soft, aMask)
        for (y in 0 until bounds.height) {
            for (x in 0 until bounds.width) {
                val alpha = aMask[y * bounds.width + x]
                if (alpha <= 0f) continue
                val dst = target.get(bounds.left + x, bounds.top + y)
                target.set(bounds.left + x, bounds.top + y, Colors.blend(dst, colorArgb, alpha))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun restoreFromSourceStroke(
        target: ArgbImage,
        source: ArgbImage,
        points: List<PointF2>,
        radiusPx: Float,
        hardness: Float = 0.85f,
    ): ImagePatch? {
        if (source.width != target.width || source.height != target.height) return null
        val bounds = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val before = snapshot(target, bounds)
        val aMask = FloatArray(bounds.width * bounds.height)
        stampStrokeCoverage(points, bounds, radiusPx.coerceAtLeast(1f), hardness.coerceIn(0.1f, 1f), aMask)
        for (y in 0 until bounds.height) {
            val py = bounds.top + y
            for (x in 0 until bounds.width) {
                val alpha = aMask[y * bounds.width + x]
                if (alpha <= 0f) continue
                val px = bounds.left + x
                val dst = target.get(px, py)
                val src = source.get(px, py)
                target.set(px, py, Colors.blend(dst, src, alpha))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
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
                val dst = target.get(px, py)
                val src = sourceCopy.get(sx, sy)
                target.set(px, py, Colors.blend(dst, src, alpha))
            }
        }
        return ImagePatch(bounds, before, snapshot(target, bounds))
    }

    fun blurStroke(
        target: ArgbImage,
        points: List<PointF2>,
        radiusPx: Float,
    ): ImagePatch? {
        val bounds = strokeBounds(points, radiusPx, target.width, target.height) ?: return null
        val before = snapshot(target, bounds)
        val sourceCopy = target.copy()
        val aMask = FloatArray(bounds.width * bounds.height)
        stampStrokeCoverage(points, bounds, radiusPx.coerceAtLeast(1f), 0.7f, aMask)
        val kernel = 2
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

    /**
     * Erases leftover text/SFX under the brushed stroke using the core [TextEraser] (neural
     * [filler] when available, or harmonic diffusion over the surrounding background).
     */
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
                // Approximate pixel distance from the ellipse boundary.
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
                        val base = target.get(x, y)
                        target.set(x, y, Colors.blend(base, borderColorArgb, aa))
                    }
                }
            }
        }
        return ImagePatch(padBounds, before, snapshot(target, padBounds))
    }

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
