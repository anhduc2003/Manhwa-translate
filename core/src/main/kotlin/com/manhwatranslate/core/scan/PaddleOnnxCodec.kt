package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToInt

/**
 * Pure-JVM tensor packing and post-processing for on-device PaddleOCR / PP-OCR ONNX models
 * (DBNet text detection + SVTR/CRNN CTC recognition). Keeping this math in `:core` allows full
 * unit-test coverage without Android ONNX Runtime bindings.
 */
object PaddleOnnxCodec {

    private val DET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val DET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    data class DetInput(
        val data: FloatArray,
        val inputWidth: Int,
        val inputHeight: Int,
        val scaleX: Float,
        val scaleY: Float,
    )

    data class RecBatch(
        val data: FloatArray,
        val batchSize: Int,
        val height: Int,
        val width: Int,
    )

    data class DecodedText(
        val text: String,
        val confidence: Float,
    )

    /**
     * Resizes [image] so its longest side is at most [maxSide] and both dimensions are multiples
     * of 32 (DBNet pooling requirement), then writes NCHW normalized floats.
     */
    fun packDetInput(image: ArgbImage, maxSide: Int = 960): DetInput {
        val ratio = minOf(1f, maxSide.toFloat() / maxOf(image.width, image.height).toFloat())
        val rawW = (image.width * ratio).roundToInt().coerceAtLeast(32)
        val rawH = (image.height * ratio).roundToInt().coerceAtLeast(32)
        val targetW = ((rawW + 16) / 32 * 32).coerceAtLeast(32)
        val targetH = ((rawH + 16) / 32 * 32).coerceAtLeast(32)

        val plane = targetW * targetH
        val out = FloatArray(3 * plane)
        val scaleX = targetW.toFloat() / image.width.toFloat()
        val scaleY = targetH.toFloat() / image.height.toFloat()

        for (y in 0 until targetH) {
            val fy = ((y + 0.5f) / scaleY - 0.5f).coerceIn(0f, (image.height - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = (y0 + 1).coerceAtMost(image.height - 1)
            val wy = fy - y0
            val row0 = y0 * image.width
            val row1 = y1 * image.width
            val dstRow = y * targetW
            for (x in 0 until targetW) {
                val fx = ((x + 0.5f) / scaleX - 0.5f).coerceIn(0f, (image.width - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = (x0 + 1).coerceAtMost(image.width - 1)
                val wx = fx - x0
                val p00 = image.pixels[row0 + x0]
                val p10 = image.pixels[row0 + x1]
                val p01 = image.pixels[row1 + x0]
                val p11 = image.pixels[row1 + x1]
                // PP-OCR DBNet expects BGR order normalized with ImageNet mean/std.
                val b = bilerpChannel(p00, p10, p01, p11, wx, wy, 0) / 255f
                val g = bilerpChannel(p00, p10, p01, p11, wx, wy, 8) / 255f
                val r = bilerpChannel(p00, p10, p01, p11, wx, wy, 16) / 255f
                val idx = dstRow + x
                out[idx] = (b - DET_MEAN[0]) / DET_STD[0]
                out[plane + idx] = (g - DET_MEAN[1]) / DET_STD[1]
                out[2 * plane + idx] = (r - DET_MEAN[2]) / DET_STD[2]
            }
        }
        return DetInput(out, targetW, targetH, scaleX, scaleY)
    }

    private fun bilerpChannel(
        p00: Int,
        p10: Int,
        p01: Int,
        p11: Int,
        wx: Float,
        wy: Float,
        shift: Int,
    ): Float {
        val c00 = (p00 ushr shift) and 0xFF
        val c10 = (p10 ushr shift) and 0xFF
        val c01 = (p01 ushr shift) and 0xFF
        val c11 = (p11 ushr shift) and 0xFF
        val top = c00 + (c10 - c00) * wx
        val bottom = c01 + (c11 - c01) * wx
        return top + (bottom - top) * wy
    }

    /**
     * Extracts text line boxes from a DBNet probability map ([width] x [height]) and maps them
     * back to original tile coordinates using [scaleX]/[scaleY], unclipping each tight DB box
     * outward so ascenders and descenders are preserved.
     */
    fun extractDetBoxes(
        prob: FloatArray,
        width: Int,
        height: Int,
        scaleX: Float,
        scaleY: Float,
        sourceWidth: Int,
        sourceHeight: Int,
        threshold: Float = 0.30f,
        unclipRatio: Float = 1.5f,
    ): List<RectI> {
        if (prob.size < width * height || width <= 0 || height <= 0) return emptyList()
        val seen = BooleanArray(width * height)
        val stack = IntArray(width * height)
        val boxes = ArrayList<RectI>()

        for (start in 0 until width * height) {
            if (seen[start] || prob[start] < threshold) continue
            var minX = Int.MAX_VALUE
            var minY = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var maxY = Int.MIN_VALUE
            var area = 0
            var top = 0
            stack[top++] = start
            seen[start] = true

            while (top > 0) {
                val idx = stack[--top]
                val x = idx % width
                val y = idx / width
                area++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                if (x > 0) top = pushDb(prob, seen, stack, top, idx - 1, threshold)
                if (x + 1 < width) top = pushDb(prob, seen, stack, top, idx + 1, threshold)
                if (y > 0) top = pushDb(prob, seen, stack, top, idx - width, threshold)
                if (y + 1 < height) top = pushDb(prob, seen, stack, top, idx + width, threshold)
            }

            val boxW = maxX - minX + 1
            val boxH = maxY - minY + 1
            if (area < 12 || minOf(boxW, boxH) < 3) continue

            // Approximate DBNet polygon unclipping along the shorter axis.
            val pad = ((minOf(boxW, boxH) * (unclipRatio - 1f)) * 0.5f).coerceAtLeast(1f)
            val l = ((minX - pad) / scaleX).toInt().coerceIn(0, sourceWidth - 1)
            val t = ((minY - pad) / scaleY).toInt().coerceIn(0, sourceHeight - 1)
            val r = ((maxX + 1 + pad) / scaleX).toInt().coerceIn(l + 1, sourceWidth)
            val b = ((maxY + 1 + pad) / scaleY).toInt().coerceIn(t + 1, sourceHeight)
            if (r - l >= 6 && b - t >= 6) {
                boxes += RectI(l, t, r, b)
            }
        }
        return boxes
    }

    private fun pushDb(
        prob: FloatArray,
        seen: BooleanArray,
        stack: IntArray,
        top: Int,
        idx: Int,
        threshold: Float,
    ): Int {
        if (seen[idx] || prob[idx] < threshold) return top
        seen[idx] = true
        stack[top] = idx
        return top + 1
    }

    /**
     * Packs cropped text lines into an NCHW tensor of shape `[N, 3, targetHeight, targetWidth]`
     * normalized to `[-1, 1]` in BGR order (matching PP-OCRv3/v4/v5 recognition models).
     */
    fun packRecBatch(
        crops: List<ArgbImage>,
        targetHeight: Int = 48,
        maxWidth: Int = 640,
    ): RecBatch {
        if (crops.isEmpty()) return RecBatch(FloatArray(0), 0, targetHeight, 0)
        val scaledWidths = IntArray(crops.size) { index ->
            val crop = crops[index]
            val ratio = crop.width.toFloat() / crop.height.toFloat().coerceAtLeast(1f)
            (targetHeight * ratio).roundToInt().coerceIn(8, maxWidth)
        }
        val batchWidth = scaledWidths.max().coerceAtLeast(16)
        val plane = targetHeight * batchWidth
        val sampleSize = 3 * plane
        val out = FloatArray(crops.size * sampleSize)

        for ((batchIdx, crop) in crops.withIndex()) {
            val w = scaledWidths[batchIdx]
            val baseOffset = batchIdx * sampleSize
            val scaleX = crop.width.toFloat() / w.toFloat()
            val scaleY = crop.height.toFloat() / targetHeight.toFloat()
            for (y in 0 until targetHeight) {
                val fy = ((y + 0.5f) * scaleY - 0.5f).coerceIn(0f, (crop.height - 1).toFloat())
                val y0 = fy.toInt()
                val y1 = (y0 + 1).coerceAtMost(crop.height - 1)
                val wy = fy - y0
                val row0 = y0 * crop.width
                val row1 = y1 * crop.width
                val dstRow = y * batchWidth
                for (x in 0 until w) {
                    val fx = ((x + 0.5f) * scaleX - 0.5f).coerceIn(0f, (crop.width - 1).toFloat())
                    val x0 = fx.toInt()
                    val x1 = (x0 + 1).coerceAtMost(crop.width - 1)
                    val wx = fx - x0
                    val p00 = crop.pixels[row0 + x0]
                    val p10 = crop.pixels[row0 + x1]
                    val p01 = crop.pixels[row1 + x0]
                    val p11 = crop.pixels[row1 + x1]
                    val idx = baseOffset + dstRow + x
                    out[idx] = (bilerpChannel(p00, p10, p01, p11, wx, wy, 0) / 255f - 0.5f) / 0.5f
                    out[idx + plane] = (bilerpChannel(p00, p10, p01, p11, wx, wy, 8) / 255f - 0.5f) / 0.5f
                    out[idx + 2 * plane] = (bilerpChannel(p00, p10, p01, p11, wx, wy, 16) / 255f - 0.5f) / 0.5f
                }
            }
        }
        return RecBatch(out, crops.size, targetHeight, batchWidth)
    }

    /**
     * Parses a PaddleOCR UTF-8 character dictionary, supporting both plain `dict.txt`
     * (`one token per line`) and bundled JSON `{"charDict":[...]}` dictionaries
     * (`tiny_rec_dict.json` / `small_rec_dict.json`).
     */
    /**
     * Whether a character table can drive a CTC head with [classes] outputs. The head carries the
     * blank class, and a PP-OCR model trained with `use_space_char` adds the space class, so a
     * matching table is one to four entries shorter than the model's classes — the wider end leaves
     * room for a table that also lists the blank and the space itself. A table that disagrees
     * decodes every step against the wrong character, which reads as a model that does not work.
     */
    fun dictionaryFits(dictSize: Int, classes: Int): Boolean =
        classes <= 0 || (classes - dictSize) in MIN_CTC_EXTRA_CLASSES..MAX_CTC_EXTRA_CLASSES

    private const val MIN_CTC_EXTRA_CLASSES = 1
    private const val MAX_CTC_EXTRA_CLASSES = 4

    fun parseDictionary(raw: String): List<String> {
        val trimmed = raw.trimStart()
        if (trimmed.startsWith("{")) {
            val parsed = runCatching {
                Json.parseToJsonElement(trimmed)
                    .jsonObject["charDict"]
                    ?.jsonArray
                    ?.map { it.jsonPrimitive.content }
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
        }
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val end = if (lines.isNotEmpty() && lines.last().isEmpty()) lines.size - 1 else lines.size
        return lines.subList(0, end)
    }

    /**
     * Greedy CTC decoding over logits/probabilities of shape `[timeSteps, numClasses]`.
     * Index 0 is the CTC blank token; `1..dict.size` map to `dict`, and if `numClasses == dict.size + 2`
     * the final class represents the space character (PP-OCR `use_space_char=True`).
     */
    fun ctcDecode(
        probs: FloatArray,
        timeSteps: Int,
        numClasses: Int,
        dict: List<String>,
    ): DecodedText {
        if (timeSteps <= 0 || numClasses <= 1 || probs.size < timeSteps * numClasses) {
            return DecodedText("", 0f)
        }
        val hasTrailingSpace = numClasses >= dict.size + 2
        val sb = StringBuilder()
        var prevClass = 0
        var confSum = 0f
        var count = 0

        for (t in 0 until timeSteps) {
            val offset = t * numClasses
            var bestClass = 0
            var bestScore = probs[offset]
            for (c in 1 until numClasses) {
                val score = probs[offset + c]
                if (score > bestScore) {
                    bestScore = score
                    bestClass = c
                }
            }
            if (bestClass != 0 && bestClass != prevClass) {
                val token = when {
                    bestClass - 1 < dict.size -> dict[bestClass - 1]
                    hasTrailingSpace && bestClass == dict.size + 1 -> " "
                    else -> ""
                }
                if (token.isNotEmpty()) {
                    sb.append(token)
                    confSum += bestScore.coerceIn(0f, 1f)
                    count++
                }
            }
            prevClass = bestClass
        }
        val text = sb.toString().trim()
        val confidence = if (count == 0) 0f else confSum / count
        return DecodedText(text, confidence)
    }
}
