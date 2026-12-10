package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Free crop, rotate and flip of a piece of page artwork. The canvas editor cuts a freely drawn
 * frame out of the source page, lets the reader turn and mirror that patch, then stamps it back.
 */
object PatchTransform {

    /** Largest patch the transform studio accepts, so a whole tall page cannot be turned at once. */
    const val MAX_PATCH_SIDE = 2048
    const val MAX_PATCH_PIXELS = 1_200_000L

    fun isPatchSizeSupported(width: Int, height: Int): Boolean =
        width in 1..MAX_PATCH_SIDE && height in 1..MAX_PATCH_SIDE &&
            width.toLong() * height.toLong() <= MAX_PATCH_PIXELS

    /** Cuts [frame] out of [image], or null when the frame is empty or outside the page. */
    fun crop(image: ArgbImage, frame: RectI): ArgbImage? {
        val clamped = frame.clamped(image.width, image.height) ?: return null
        if (clamped.width < 2 || clamped.height < 2) return null
        return image.crop(clamped)
    }

    /** Mirrors the patch across its own axes. */
    fun flip(patch: ArgbImage, horizontal: Boolean, vertical: Boolean): ArgbImage {
        if (!horizontal && !vertical) return patch
        val out = IntArray(patch.width * patch.height)
        for (y in 0 until patch.height) {
            val sourceY = if (vertical) patch.height - 1 - y else y
            for (x in 0 until patch.width) {
                val sourceX = if (horizontal) patch.width - 1 - x else x
                out[y * patch.width + x] = patch.pixels[sourceY * patch.width + sourceX]
            }
        }
        return ArgbImage(patch.width, patch.height, out)
    }

    /**
     * Turns the patch clockwise by any angle. The canvas grows to the turned rectangle and the
     * corners the artwork no longer covers stay transparent, so the stamp leaves the page intact.
     */
    fun rotate(patch: ArgbImage, degrees: Float): ArgbImage {
        val normalized = ((degrees % 360f) + 360f) % 360f
        if (normalized < 0.01f || normalized > 359.99f) return patch
        if (abs(normalized - 90f) < 0.01f) return rotateQuarter(patch, 1)
        if (abs(normalized - 180f) < 0.01f) return rotateQuarter(patch, 2)
        if (abs(normalized - 270f) < 0.01f) return rotateQuarter(patch, 3)

        val radians = Math.toRadians(normalized.toDouble())
        val cosA = cos(radians)
        val sinA = sin(radians)
        val outWidth = ceil(abs(patch.width * cosA) + abs(patch.height * sinA)).toInt().coerceAtLeast(2)
        val outHeight = ceil(abs(patch.width * sinA) + abs(patch.height * cosA)).toInt().coerceAtLeast(2)
        require(outWidth.toLong() * outHeight <= 16_000_000L) {
            "Turned patch would be ${outWidth}x$outHeight — crop a smaller area"
        }
        val out = IntArray(outWidth * outHeight)
        val sourceCenterX = patch.width / 2.0
        val sourceCenterY = patch.height / 2.0
        val destCenterX = outWidth / 2.0
        val destCenterY = outHeight / 2.0
        for (y in 0 until outHeight) {
            val dy = y + 0.5 - destCenterY
            for (x in 0 until outWidth) {
                val dx = x + 0.5 - destCenterX
                val sx = dx * cosA + dy * sinA + sourceCenterX - 0.5
                val sy = -dx * sinA + dy * cosA + sourceCenterY - 0.5
                out[y * outWidth + x] = sampleBilinear(patch, sx.toFloat(), sy.toFloat())
            }
        }
        return ArgbImage(outWidth, outHeight, out)
    }

    /** Mirror first, then turn, which is the order the studio preview draws them in. */
    fun transform(
        patch: ArgbImage,
        rotationDegrees: Float,
        flipHorizontal: Boolean,
        flipVertical: Boolean,
    ): ArgbImage {
        val mirrored = flip(patch, flipHorizontal, flipVertical)
        return rotate(mirrored, rotationDegrees)
    }

    /**
     * Draws [patch] over [dest] centred on ([centerX], [centerY]) and returns the rectangle that
     * changed. Transparent patch pixels leave the page untouched.
     */
    fun stamp(dest: ArgbImage, patch: ArgbImage, centerX: Int, centerY: Int): RectI? {
        val left = centerX - patch.width / 2
        val top = centerY - patch.height / 2
        val dirty = RectI(left, top, left + patch.width, top + patch.height)
            .clamped(dest.width, dest.height) ?: return null
        for (y in 0 until patch.height) {
            val destY = top + y
            if (destY < 0 || destY >= dest.height) continue
            for (x in 0 until patch.width) {
                val destX = left + x
                if (destX < 0 || destX >= dest.width) continue
                val source = patch.pixels[y * patch.width + x]
                val alpha = Colors.alpha(source)
                if (alpha == 0) continue
                dest.set(
                    destX,
                    destY,
                    if (alpha == 255) source else Colors.blend(dest.get(destX, destY), source, alpha / 255f),
                )
            }
        }
        return dirty
    }

    /** [stamp] wrapped in an undoable pixel patch, or null when nothing changed. */
    fun stampWithPatch(dest: ArgbImage, patch: ArgbImage, centerX: Int, centerY: Int): ImagePatch? {
        val left = centerX - patch.width / 2
        val top = centerY - patch.height / 2
        val dirty = RectI(left, top, left + patch.width, top + patch.height)
            .clamped(dest.width, dest.height) ?: return null
        val before = snapshot(dest, dirty)
        stamp(dest, patch, centerX, centerY)
        val after = snapshot(dest, dirty)
        if (before.contentEquals(after)) return null
        return ImagePatch(dirty, before, after)
    }

    /**
     * How much of [rect] the stamped patch actually paints, in 0..1. A turned patch has transparent
     * corners inside its bounding box; a block that only sits under one of those is not covered.
     */
    fun coverageOf(
        rect: RectI,
        patchWidth: Int,
        patchHeight: Int,
        centerX: Int,
        centerY: Int,
        rotationDegrees: Float,
        samples: Int = 5,
    ): Float {
        if (rect.isEmpty) return 0f
        val normalized = ((rotationDegrees % 360f) + 360f) % 360f
        val radians = Math.toRadians(normalized.toDouble())
        val cosA = cos(radians)
        val sinA = sin(radians)
        val halfWidth = patchWidth / 2.0
        val halfHeight = patchHeight / 2.0
        val steps = samples.coerceIn(2, 16)
        var inside = 0
        var total = 0
        for (row in 0 until steps) {
            val py = rect.top + rect.height * (row + 0.5) / steps
            for (column in 0 until steps) {
                val px = rect.left + rect.width * (column + 0.5) / steps
                val dx = px - centerX
                val dy = py - centerY
                // Undo the clockwise turn to ask whether that page point came from the patch.
                val sourceX = dx * cosA + dy * sinA + halfWidth
                val sourceY = -dx * sinA + dy * cosA + halfHeight
                total++
                if (sourceX >= 0.0 && sourceX < patchWidth.toDouble() &&
                    sourceY >= 0.0 && sourceY < patchHeight.toDouble()
                ) {
                    inside++
                }
            }
        }
        return if (total == 0) 0f else inside.toFloat() / total
    }

    private fun rotateQuarter(patch: ArgbImage, quarters: Int): ArgbImage {
        var source = patch
        repeat(quarters) {
            val width = source.height
            val height = source.width
            val out = IntArray(width * height)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    // Clockwise quarter turn: the source column becomes the destination row.
                    out[y * width + x] = source.pixels[(source.height - 1 - x) * source.width + y]
                }
            }
            source = ArgbImage(width, height, out)
        }
        return if (source === patch) patch.copy() else source
    }

    private fun sampleBilinear(patch: ArgbImage, x: Float, y: Float): Int {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0
        var alpha = 0f
        var red = 0f
        var green = 0f
        var blue = 0f
        var weightSum = 0f
        for (offsetY in 0..1) {
            val sampleY = y0 + offsetY
            if (sampleY !in 0 until patch.height) continue
            val wy = if (offsetY == 0) 1f - fy else fy
            for (offsetX in 0..1) {
                val sampleX = x0 + offsetX
                if (sampleX !in 0 until patch.width) continue
                val wx = if (offsetX == 0) 1f - fx else fx
                val weight = wx * wy
                if (weight <= 0f) continue
                val argb = patch.pixels[sampleY * patch.width + sampleX]
                val pixelAlpha = Colors.alpha(argb) / 255f
                if (pixelAlpha <= 0f) continue
                // Weight colour by its own coverage so edges fade out instead of turning black.
                val colourWeight = weight * pixelAlpha
                red += Colors.red(argb) * colourWeight
                green += Colors.green(argb) * colourWeight
                blue += Colors.blue(argb) * colourWeight
                alpha += colourWeight
                weightSum += weight
            }
        }
        if (alpha <= 0.0001f || weightSum <= 0f) return 0
        val coverage = (alpha / weightSum).coerceIn(0f, 1f)
        return Colors.pack(
            (coverage * 255f).toInt().coerceIn(0, 255),
            (red / alpha).toInt().coerceIn(0, 255),
            (green / alpha).toInt().coerceIn(0, 255),
            (blue / alpha).toInt().coerceIn(0, 255),
        )
    }

    private fun snapshot(image: ArgbImage, rect: RectI): IntArray {
        val pixels = IntArray(rect.width * rect.height)
        for (y in 0 until rect.height) {
            for (x in 0 until rect.width) {
                pixels[y * rect.width + x] = image.get(rect.left + x, rect.top + y)
            }
        }
        return pixels
    }
}
