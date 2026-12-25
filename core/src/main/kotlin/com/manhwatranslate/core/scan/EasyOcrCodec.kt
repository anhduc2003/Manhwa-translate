package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.image.ImageResampler
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure-JVM tensor packing and CTC decoding for the EasyOCR gen2 CRNN recognizers.
 *
 * The graphs take `[batch, 1, 64, width]` grayscale crops normalized to `[-1, 1]` and return raw
 * CTC logits `[batch, time, classes]`. Class 0 is the blank token; the remaining classes follow
 * the model's own character table (`latin_g2`, `english_g2`, `korean_g2`, `japanese_g2`,
 * `zh_sim_g2`). Keeping this math in `:core` lets the desktop demo and the unit tests exercise the
 * exact same packing and decoding the Android recognizer uses.
 */
object EasyOcrCodec {

    const val INPUT_HEIGHT = 64
    const val MIN_PADDED_WIDTH = 64
    const val MAX_WIDTH = 4096
    const val CONTRAST_THRESHOLD = 0.4f

    data class PackedBatch(
        val data: FloatArray,
        val batchSize: Int,
        val height: Int,
        val width: Int,
    )

    data class DecodedText(
        val text: String,
        val confidence: Float,
    )

    /** A cleaned crop and the top-left corner it was trimmed from in the source image. */
    data class CleanedCrop(
        val image: ArgbImage,
        val left: Int,
        val top: Int,
        val componentCount: Int = 0,
    )

    /**
     * Parses an EasyOCR gen2 character table. The file is one line of characters in class order;
     * the CTC blank is prepended as class 0.
     */
    fun parseCharset(raw: String): List<String> {
        val trimmed = raw.trimEnd('\r', '\n')
        if (trimmed.isEmpty()) return emptyList()
        val out = ArrayList<String>(trimmed.length + 1)
        out += "[blank]"
        var index = 0
        while (index < trimmed.length) {
            val codePoint = trimmed.codePointAt(index)
            out += String(Character.toChars(codePoint))
            index += Character.charCount(codePoint)
        }
        return out
    }

    /**
     * Packs [crops] into one `[N, 1, 64, W]` tensor. Every crop is resized to height 64 keeping
     * its aspect ratio, normalized to `[-1, 1]`, and right-padded by repeating its last column to
     * the widest crop in the batch (floored at 64 so the CRNN's width pooling never collapses).
     */
    fun packBatch(
        crops: List<ArgbImage>,
        targetHeight: Int = INPUT_HEIGHT,
        maxWidth: Int = MAX_WIDTH,
    ): PackedBatch {
        if (crops.isEmpty()) return PackedBatch(FloatArray(0), 0, targetHeight, 0)
        val resized = ArrayList<ArgbImage>(crops.size)
        val widths = IntArray(crops.size)
        for ((index, crop) in crops.withIndex()) {
            val ratio = crop.width.toFloat() / crop.height.toFloat().coerceAtLeast(1f)
            val width = ceil(targetHeight * ratio).toInt().coerceIn(1, maxWidth)
            widths[index] = width
            resized += if (crop.width == width && crop.height == targetHeight) {
                crop
            } else {
                ImageResampler.resize(crop, width, targetHeight)
            }
        }
        val batchWidth = max(widths.maxOrNull() ?: MIN_PADDED_WIDTH, MIN_PADDED_WIDTH)
        val plane = targetHeight * batchWidth
        val out = FloatArray(crops.size * plane)
        for ((batch, image) in resized.withIndex()) {
            val base = batch * plane
            val realWidth = widths[batch]
            for (y in 0 until targetHeight) {
                val srcRow = y * image.width
                val dstRow = base + y * batchWidth
                for (x in 0 until realWidth) {
                    val pixel = image.pixels[srcRow + x]
                    val gray = (
                        0.299f * Colors.red(pixel) +
                            0.587f * Colors.green(pixel) +
                            0.114f * Colors.blue(pixel)
                        ) / 255f
                    out[dstRow + x] = gray * 2f - 1f
                }
                val edge = out[dstRow + realWidth - 1]
                for (x in realWidth until batchWidth) out[dstRow + x] = edge
            }
        }
        return PackedBatch(out, crops.size, targetHeight, batchWidth)
    }

    /**
     * Greedy CTC decoding over raw logits `[timeSteps, numClasses]`. Confidence follows EasyOCR's
     * `custom_mean`: the product of the non-blank argmax probabilities raised to `2 / sqrt(n)`.
     */
    fun decode(
        logits: FloatArray,
        timeSteps: Int,
        numClasses: Int,
        charset: List<String>,
    ): DecodedText {
        if (timeSteps <= 0 || numClasses <= 1 || logits.size < timeSteps * numClasses) {
            return DecodedText("", 0f)
        }
        val text = StringBuilder()
        var previous = 0
        var logProduct = 0.0
        var count = 0
        for (t in 0 until timeSteps) {
            val offset = t * numClasses
            var bestClass = 0
            var bestScore = logits[offset]
            for (c in 1 until numClasses) {
                val score = logits[offset + c]
                if (score > bestScore) {
                    bestScore = score
                    bestClass = c
                }
            }
            var sum = 0.0
            for (c in 0 until numClasses) {
                sum += exp((logits[offset + c] - bestScore).toDouble())
            }
            val probability = if (sum > 0.0) (1.0 / sum).toFloat() else 0f
            if (bestClass != 0) {
                logProduct += ln(probability.coerceAtLeast(1e-12f).toDouble())
                count++
                if (bestClass != previous && bestClass < charset.size) {
                    text.append(charset[bestClass])
                }
            }
            previous = bestClass
        }
        val confidence = if (count == 0) {
            0f
        } else {
            exp(logProduct * 2.0 / sqrt(count.toDouble())).toFloat().coerceIn(0f, 1f)
        }
        return DecodedText(text.toString(), confidence)
    }

    /**
     * Isolates dark lettering drawn with a light outline over artwork.
     *
     * A comic caption can be black glyphs inside a thick white halo on a painted background. The
     * recogniser sees the halo as part of the stroke and the artwork as part of the line, and the
     * crop comes back as gibberish or below the confidence floor. Thresholding the dark fill,
     * dropping components that touch the crop edge (the artwork the line box caught) and trimming
     * to the remaining ink gives the CRNN a clean black-on-white line.
     */
    fun cleanOutlinedText(
        crop: ArgbImage,
        threshold: Int = 80,
        lightFill: Boolean = false,
        maxComponentBoxShare: Float = 1f,
        dropThinComponents: Boolean = false,
    ): ArgbImage? = cleanOutlinedTextCrop(
        crop,
        threshold,
        lightFill,
        maxComponentBoxShare,
        dropThinComponents,
    )?.image

    /**
     * Same cleanup as [cleanOutlinedText], keeping the offset of the trimmed crop so a recogniser
     * that reads the cleaned image can map its boxes back onto the original tile.
     *
     * [maxComponentBoxShare] drops a connected component whose bounding box covers more than that
     * share of the crop. A spiky speech balloon is one large connected outline around small
     * letters; without this, thresholding keeps the spikes and the recogniser still sees a
     * starburst instead of a line of dialogue. The default 1 keeps every interior component.
     *
     * [dropThinComponents] drops long, low-fill strokes such as the separate radial spikes of a
     * burst balloon. Small punctuation inside the cluster of normal glyphs is kept, so "I'LL"
     * and the full stop survive while the spikes around them do not.
     */
    fun cleanOutlinedTextCrop(
        crop: ArgbImage,
        threshold: Int = 80,
        lightFill: Boolean = false,
        maxComponentBoxShare: Float = 1f,
        dropThinComponents: Boolean = false,
    ): CleanedCrop? {
        val width = crop.width
        val height = crop.height
        if (width < 4 || height < 4) return null
        val dark = BooleanArray(width * height)
        for (i in dark.indices) {
            val pixel = crop.pixels[i]
            val lum = 0.299f * Colors.red(pixel) + 0.587f * Colors.green(pixel) + 0.114f * Colors.blue(pixel)
            dark[i] = if (lightFill) lum >= threshold else lum <= threshold
        }
        val seen = BooleanArray(width * height)
        val queue = IntArray(width * height)
        val maxBoxArea = if (maxComponentBoxShare < 1f) {
            (width.toLong() * height.toLong() * maxComponentBoxShare.coerceAtLeast(0f)).toLong()
        } else {
            Long.MAX_VALUE
        }
        var components = 0
        var clusterMinX = width
        var clusterMaxX = -1
        var clusterMinY = height
        var clusterMaxY = -1
        val thinComponents = ArrayList<Component>()
        fun processComponent(start: Int) {
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            var minX = width
            var maxX = -1
            var minY = height
            var maxY = -1
            var touchesEdge = false
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (x == 0 || x == width - 1 || y == 0 || y == height - 1) touchesEdge = true
                if (x > 0) {
                    val next = index - 1
                    if (dark[next] && !seen[next]) { seen[next] = true; queue[tail++] = next }
                }
                if (x + 1 < width) {
                    val next = index + 1
                    if (dark[next] && !seen[next]) { seen[next] = true; queue[tail++] = next }
                }
                if (y > 0) {
                    val next = index - width
                    if (dark[next] && !seen[next]) { seen[next] = true; queue[tail++] = next }
                }
                if (y + 1 < height) {
                    val next = index + width
                    if (dark[next] && !seen[next]) { seen[next] = true; queue[tail++] = next }
                }
            }
            val boxWidth = maxX - minX + 1
            val boxHeight = maxY - minY + 1
            val boxArea = boxWidth.toLong() * boxHeight.toLong()
            if (touchesEdge || boxArea > maxBoxArea) {
                for (i in 0 until tail) dark[queue[i]] = false
                return
            }
            if (dropThinComponents && isThinComponent(boxWidth, boxHeight, tail)) {
                thinComponents += Component(minX, maxX, minY, maxY, queue.copyOf(tail))
                return
            }
            components++
            if (minX < clusterMinX) clusterMinX = minX
            if (maxX > clusterMaxX) clusterMaxX = maxX
            if (minY < clusterMinY) clusterMinY = minY
            if (maxY > clusterMaxY) clusterMaxY = maxY
        }
        for (index in dark.indices) {
            if (dark[index] && !seen[index]) processComponent(index)
        }
        if (dropThinComponents && thinComponents.isNotEmpty()) {
            if (components == 0) {
                components = thinComponents.size
            } else {
                val marginX = maxOf(4, (clusterMaxX - clusterMinX + 1) / 4)
                val marginY = maxOf(4, (clusterMaxY - clusterMinY + 1) / 4)
                for (component in thinComponents) {
                    val inside = component.minX >= clusterMinX - marginX &&
                        component.maxX <= clusterMaxX + marginX &&
                        component.minY >= clusterMinY - marginY &&
                        component.maxY <= clusterMaxY + marginY
                    if (inside) {
                        components++
                    } else {
                        for (index in component.pixels) dark[index] = false
                    }
                }
            }
        }
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (!dark[y * width + x]) continue
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        if (maxX < minX || maxY < minY) return null
        val left = (minX - 2).coerceAtLeast(0)
        val top = (minY - 2).coerceAtLeast(0)
        val right = (maxX + 3).coerceAtMost(width)
        val bottom = (maxY + 3).coerceAtMost(height)
        val outWidth = right - left
        val outHeight = bottom - top
        val out = IntArray(outWidth * outHeight)
        for (y in 0 until outHeight) {
            for (x in 0 until outWidth) {
                val value = if (dark[(top + y) * width + left + x]) 0 else 255
                out[y * outWidth + x] = (0xFF shl 24) or (value shl 16) or (value shl 8) or value
            }
        }
        return CleanedCrop(ArgbImage(outWidth, outHeight, out), left, top, components)
    }

    private data class Component(
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val pixels: IntArray,
    )

    private fun isThinComponent(width: Int, height: Int, area: Int): Boolean {
        val minSide = minOf(width, height)
        val maxSide = maxOf(width, height)
        val fill = area.toFloat() / (width.toFloat() * height.toFloat()).coerceAtLeast(1f)
        if (minSide <= 8) return true
        if (fill < 0.22f && minSide <= 24) return true
        if (maxSide >= minSide * 3 && fill < 0.25f) return true
        return false
    }

    /**
     * EasyOCR's low-contrast second pass: stretch the 10th..90th percentile range when the crop's
     * contrast is below [CONTRAST_THRESHOLD]. Returns the original image when it is already clear.
     */
    fun adjustContrast(crop: ArgbImage): ArgbImage {
        val count = crop.width * crop.height
        if (count == 0) return crop
        val gray = FloatArray(count)
        for (i in 0 until count) {
            val pixel = crop.pixels[i]
            gray[i] = 0.299f * Colors.red(pixel) +
                0.587f * Colors.green(pixel) +
                0.114f * Colors.blue(pixel)
        }
        val sorted = gray.copyOf().apply { sort() }
        val low = percentile(sorted, 10f)
        val high = percentile(sorted, 90f)
        val contrast = (high - low) / max(10f, high + low)
        if (contrast >= CONTRAST_THRESHOLD) return crop
        val ratio = 200f / max(10f, high - low)
        val out = IntArray(count)
        for (i in 0 until count) {
            val adjusted = ((gray[i] - low + 25f) * ratio).coerceIn(0f, 255f).toInt()
            val alpha = crop.pixels[i] ushr 24 and 0xFF
            out[i] = (alpha shl 24) or (adjusted shl 16) or (adjusted shl 8) or adjusted
        }
        return ArgbImage(crop.width, crop.height, out)
    }

    private fun percentile(sorted: FloatArray, percent: Float): Float {
        if (sorted.isEmpty()) return 0f
        if (sorted.size == 1) return sorted[0]
        val rank = percent / 100f * (sorted.size - 1)
        val lower = rank.toInt()
        val upper = ceil(rank).toInt().coerceAtMost(sorted.size - 1)
        val fraction = rank - lower
        return sorted[lower] + (sorted[upper] - sorted[lower]) * fraction
    }
}
