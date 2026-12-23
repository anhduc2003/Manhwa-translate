package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure-JVM post-processing shared by the on-device OCR detectors. Keeping this math in `:core`
 * allows full unit-test coverage without Android ONNX Runtime bindings.
 */
object OcrOnnxCodec {

    /**
     * Extracts text line boxes from a detector probability map ([width] x [height]) and maps them
     * back to original tile coordinates using [scaleX]/[scaleY], unclipping each tight box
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

            // Approximate polygon unclipping along the shorter axis.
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
     * Parses a UTF-8 character dictionary, supporting both plain `dict.txt` (`one token per line`)
     * and bundled JSON `{"charDict":[...]}` dictionaries.
     */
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
}
