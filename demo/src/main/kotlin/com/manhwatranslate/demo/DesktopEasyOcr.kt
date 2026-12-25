package com.manhwatranslate.demo

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.scan.CtdSegCodec
import com.manhwatranslate.core.scan.EasyOcrCodec
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.OcrLineLayout
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The bundled CTD-1024 detector and EasyOCR gen2 recogniser running on the desktop ONNX Runtime.
 *
 * This mirrors the Android [com.manhwatranslate.vision.EasyOcrRecognizer]: the same CTD-1024
 * segmentation graph, the same [OcrLineLayout] grouping/splitting/trimming, the same
 * [EasyOcrCodec] packing and CTC decoding, and the same low-contrast second pass. It lives in the
 * demo module and is never a dependency of the app.
 */
class DesktopEasyOcr(
    detPath: Path,
    recPath: Path,
    charsetPath: Path,
    private val minConfidence: Float = MIN_CONFIDENCE,
) : TileRecognizer, Closeable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val det: OrtSession
    private val rec: OrtSession
    private val charset: List<String>
    private val recHeight: Int
    private val recInputName: String

    /** Time spent loading both graphs, so a report can separate load from reading. */
    val loadMillis: Long

    init {
        val started = System.nanoTime()
        det = env.createSession(Files.readAllBytes(detPath), OrtSession.SessionOptions())
        rec = env.createSession(Files.readAllBytes(recPath), OrtSession.SessionOptions())
        loadMillis = (System.nanoTime() - started) / 1_000_000
        charset = EasyOcrCodec.parseCharset(Files.readString(charsetPath))
        require(charset.isNotEmpty()) { "character table $charsetPath is empty" }
        recInputName = rec.inputNames.first()
        val shape = (rec.inputInfo[recInputName]?.info as? TensorInfo)?.shape
        val height = shape?.getOrNull(2)?.toInt() ?: -1
        recHeight = if (height in 16..96) height else EasyOcrCodec.INPUT_HEIGHT
    }

    /**
     * Reads [image] into one region per text line, in [image] coordinates: CTD finds word/block
     * boxes, [OcrLineLayout] joins and splits them into lines, then EasyOCR reads each crop.
     */
    fun read(image: ArgbImage, script: SourceScript = SourceScript.LATIN): List<TextRegion> {
        val boxes = OcrLineLayout.refineTallBlocks(image, detectBoxes(image)) { crop -> detectBoxesInSlice(crop) }
        if (boxes.isEmpty()) return emptyList()
        val lines = OcrLineLayout.layout(image, boxes)
        if (lines.isEmpty()) return emptyList()

        val crops = ArrayList<ArgbImage>(lines.size)
        val lineBoxes = ArrayList<RectI>(lines.size)
        for (line in lines) {
            val padY = max(2, (line.height * 0.05f).roundToInt())
            val padded = RectI(
                left = (line.left - 2).coerceIn(0, image.width - 1),
                top = (line.top - padY).coerceIn(0, image.height - 1),
                right = (line.right + 2).coerceIn(1, image.width),
                bottom = (line.bottom + padY).coerceIn(1, image.height),
            )
            if (padded.width < 6 || padded.height < 6) continue
            lineBoxes += line
            crops += image.crop(padded)
        }
        if (crops.isEmpty()) return emptyList()

        val decoded = recognizeCrops(crops)
        val regions = ArrayList<TextRegion>(decoded.size)
        for (i in decoded.indices) {
            val result = decoded[i]
            val text = result.text.trim()
            if (text.isEmpty() || result.confidence < minConfidence) continue
            val box = lineBoxes[i]
            regions += TextRegion(
                id = regions.size,
                box = box,
                lines = listOf(TextLine(box, text)),
                text = text,
                script = script,
                confidence = result.confidence,
            )
        }
        return regions
    }

    private fun recognizeCrops(crops: List<ArgbImage>): List<EasyOcrCodec.DecodedText> {
        val results = arrayOfNulls<EasyOcrCodec.DecodedText>(crops.size)
        for (chunk in crops.withIndex().chunked(REC_BATCH_SIZE)) {
            val offset = chunk.first().index
            val batch = chunk.map { it.value }
            val packed = EasyOcrCodec.packBatch(batch, targetHeight = recHeight)
            if (packed.batchSize == 0) continue
            val shape = longArrayOf(
                packed.batchSize.toLong(),
                1L,
                packed.height.toLong(),
                packed.width.toLong(),
            )
            OnnxTensor.createTensor(env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                rec.run(mapOf(recInputName to tensor)).use { output ->
                    val out = output[0] as? OnnxTensor ?: return@use
                    val outShape = (out.info as? TensorInfo)?.shape ?: return@use
                    if (outShape.size < 3) return@use
                    val batchSize = outShape[0].toInt()
                    val steps = outShape[1].toInt()
                    val classes = outShape[2].toInt()
                    val stride = steps * classes
                    val raw = FloatArray(batchSize * stride)
                    out.floatBuffer.rewind()
                    out.floatBuffer.get(raw)
                    for (i in 0 until minOf(batchSize, batch.size)) {
                        val slice = raw.copyOfRange(i * stride, (i + 1) * stride)
                        results[offset + i] = EasyOcrCodec.decode(slice, steps, classes, charset)
                    }
                }
            }
        }
        val retry = crops.indices.filter { index ->
            val result = results[index]
            result == null || result.confidence < CONTRAST_RETRY
        }
        for (index in retry) {
            val adjusted = EasyOcrCodec.adjustContrast(crops[index])
            val packed = EasyOcrCodec.packBatch(listOf(adjusted), targetHeight = recHeight)
            if (packed.batchSize == 0) continue
            val shape = longArrayOf(1L, 1L, packed.height.toLong(), packed.width.toLong())
            OnnxTensor.createTensor(env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                rec.run(mapOf(recInputName to tensor)).use { output ->
                    val out = output[0] as? OnnxTensor ?: return@use
                    val outShape = (out.info as? TensorInfo)?.shape ?: return@use
                    if (outShape.size < 3) return@use
                    val steps = outShape[1].toInt()
                    val classes = outShape[2].toInt()
                    val raw = FloatArray(steps * classes)
                    out.floatBuffer.rewind()
                    out.floatBuffer.get(raw)
                    val candidate = EasyOcrCodec.decode(raw, steps, classes, charset)
                    val current = results[index]
                    if (current == null || candidate.confidence >= current.confidence) {
                        results[index] = candidate
                    }
                }
            }
        }
        // Outlined artwork lettering: a dark glyph inside a light halo on painted art defeats the
        // plain crop. Threshold the dark fill, drop artwork touching the crop edge and trim to the
        // remaining ink, then keep the reading only when it is more confident than what we had.
        val cleanRetry = crops.indices.filter { index ->
            (results[index]?.confidence ?: 0f) < CLEAN_RETRY
        }
        for (index in cleanRetry) {
            for ((lightFill, threshold) in listOf(false to 80, true to 200)) {
                val cleaned = EasyOcrCodec.cleanOutlinedText(crops[index], threshold, lightFill) ?: continue
                val packed = EasyOcrCodec.packBatch(listOf(cleaned), targetHeight = recHeight)
                if (packed.batchSize == 0) continue
                val shape = longArrayOf(1L, 1L, packed.height.toLong(), packed.width.toLong())
                OnnxTensor.createTensor(env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                    rec.run(mapOf(recInputName to tensor)).use { output ->
                        val out = output[0] as? OnnxTensor ?: return@use
                        val outShape = (out.info as? TensorInfo)?.shape ?: return@use
                        if (outShape.size < 3) return@use
                        val steps = outShape[1].toInt()
                        val classes = outShape[2].toInt()
                        val raw = FloatArray(steps * classes)
                        out.floatBuffer.rewind()
                        out.floatBuffer.get(raw)
                        val candidate = EasyOcrCodec.decode(raw, steps, classes, charset)
                        val current = results[index]
                        if (current == null || candidate.confidence > current.confidence) {
                            results[index] = candidate
                        }
                    }
                }
            }
        }
        return results.map { it ?: EasyOcrCodec.DecodedText("", 0f) }
    }

    /** Word/block boxes the bundled CTD-1024 graph finds in [image], in [image] coordinates. */
    fun detectBoxes(image: ArgbImage): List<RectI> {
        val windows = verticalWindows(image.width, image.height)
        val all = ArrayList<RectI>()
        for (window in windows) {
            val slice = if (window.left == 0 && window.top == 0 &&
                window.right == image.width && window.bottom == image.height
            ) {
                image
            } else {
                image.crop(window)
            }
            for (box in detectBoxesInSlice(slice)) all += box.translated(window.left, window.top)
        }
        return all
    }

    private fun detectBoxesInSlice(image: ArgbImage): List<RectI> {
        val packed = CtdSegCodec.packInput(image)
        val inputName = det.inputNames.first()
        val shape = longArrayOf(1L, 3L, packed.inputHeight.toLong(), packed.inputWidth.toLong())
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
            det.run(mapOf(inputName to tensor)).use { result ->
                val out = result[0] as? OnnxTensor ?: return emptyList()
                val outShape = (out.info as? TensorInfo)?.shape ?: return emptyList()
                val height = outShape.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: packed.inputHeight
                val width = outShape.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: packed.inputWidth
                val prob = FloatArray(height * width)
                out.floatBuffer.rewind()
                out.floatBuffer.get(prob)
                CtdSegCodec.extractBoxes(
                    segProb = prob,
                    width = width,
                    height = height,
                    scaleX = width.toFloat() / image.width.toFloat(),
                    scaleY = height.toFloat() / image.height.toFloat(),
                    sourceWidth = image.width,
                    sourceHeight = image.height,
                    threshold = CTD_THRESHOLD,
                )
            }
        }
    }

    private fun verticalWindows(width: Int, height: Int): List<RectI> {
        val maxWindowHeight = maxOf(width * 3 / 2, 1800)
        if (height <= maxWindowHeight) return listOf(RectI(0, 0, width, height))
        val stride = (maxWindowHeight * 3) / 4
        val windows = ArrayList<RectI>()
        var top = 0
        while (top + maxWindowHeight < height) {
            windows += RectI(0, top, width, top + maxWindowHeight)
            top += stride
        }
        windows += RectI(0, (height - maxWindowHeight).coerceAtLeast(0), width, height)
        return windows
    }

    override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
        read(tile.image, script).map { it.translated(tile.rect.left, tile.rect.top) }

    override fun close() {
        det.close()
        rec.close()
    }

    private companion object {
        const val REC_BATCH_SIZE = 8
        const val CTD_THRESHOLD = 0.32f
        const val MIN_CONFIDENCE = 0.10f
        const val CONTRAST_RETRY = 0.40f
        const val CLEAN_RETRY = 0.35f
    }
}
