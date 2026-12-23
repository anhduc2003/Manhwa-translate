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
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.PaddleOnnxCodec
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.file.Files
import java.nio.file.Path

/**
 * The bundled PP-OCR detector and recogniser running on the desktop ONNX Runtime.
 *
 * The app reads a page with `assets/onnx/tiny_det.onnx` (DBNet) and `assets/onnx/small_rec.onnx`
 * (SVTR + CTC) through its Android adapter. This runs the same graphs, the same tensor packing
 * ([PaddleOnnxCodec]) and the same decoding, so a box read here is a box the app would read: it is
 * what lets a real page be measured without a hand-written OCR file. It lives in the demo module
 * and is never a dependency of the app.
 */
class DesktopPaddleOcr(
    detPath: Path,
    recPath: Path,
    dictPath: Path,
    private val minConfidence: Float = MIN_CONFIDENCE,
) : TileRecognizer, Closeable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val det: OrtSession
    private val rec: OrtSession
    private val dict: List<String>
    private val recHeight: Int
    private val recInputName: String

    /** Time spent loading both graphs, so a report can separate load from reading. */
    val loadMillis: Long

    init {
        val started = System.nanoTime()
        det = env.createSession(Files.readAllBytes(detPath), OrtSession.SessionOptions())
        rec = env.createSession(Files.readAllBytes(recPath), OrtSession.SessionOptions())
        loadMillis = (System.nanoTime() - started) / 1_000_000
        dict = PaddleOnnxCodec.parseDictionary(Files.readString(dictPath))
        require(dict.isNotEmpty()) { "character dictionary $dictPath is empty" }
        recInputName = rec.inputNames.first()
        val shape = (rec.inputInfo[recInputName]?.info as? TensorInfo)?.shape
        val height = shape?.getOrNull(2)?.toInt() ?: -1
        recHeight = if (height in 16..96) height else DEFAULT_REC_HEIGHT
    }

    /**
     * Reads [image] into one region per text line, in [image] coordinates: the detector finds the
     * line boxes, the recogniser reads each crop. Grouping lines into bubbles is the pipeline's
     * job, so it is left to [com.manhwatranslate.core.scan.RegionGrouper] as it is on a device.
     */
    fun read(image: ArgbImage, script: SourceScript = SourceScript.LATIN): List<TextRegion> {
        val boxes = detectLines(image)
        if (boxes.isEmpty()) return emptyList()
        val regions = ArrayList<TextRegion>(boxes.size)
        for (batch in boxes.withIndex().chunked(REC_BATCH_SIZE)) {
            val crops = batch.map { (_, box) -> image.crop(padded(box, image)) }
            val packed = PaddleOnnxCodec.packRecBatch(crops, targetHeight = recHeight)
            if (packed.batchSize == 0) continue
            val shape = longArrayOf(
                packed.batchSize.toLong(),
                3L,
                packed.height.toLong(),
                packed.width.toLong(),
            )
            OnnxTensor.createTensor(env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                rec.run(mapOf(recInputName to tensor)).use { result ->
                    val output = result[0] as? OnnxTensor ?: return@use
                    val outShape = (output.info as? TensorInfo)?.shape ?: return@use
                    if (outShape.size < 3) return@use
                    val steps = outShape[1].toInt()
                    val classes = outShape[2].toInt()
                    val sampleStride = steps * classes
                    val raw = FloatArray(packed.batchSize * sampleStride)
                    output.floatBuffer.rewind()
                    output.floatBuffer.get(raw)
                    for ((index, entry) in batch.withIndex()) {
                        val (_, box) = entry
                        val decoded = PaddleOnnxCodec.ctcDecode(
                            raw.copyOfRange(index * sampleStride, (index + 1) * sampleStride),
                            steps,
                            classes,
                            dict,
                        )
                        val text = decoded.text.trim()
                        if (text.isEmpty() || decoded.confidence < minConfidence) continue
                        regions += TextRegion(
                            id = regions.size,
                            box = box,
                            lines = listOf(TextLine(box, text)),
                            text = text,
                            script = script,
                            confidence = decoded.confidence,
                        )
                    }
                }
            }
        }
        return regions
    }

    /** Line boxes the bundled DBNet graph finds in [image], in [image] coordinates. */
    fun detectLines(image: ArgbImage): List<RectI> {
        val packed = PaddleOnnxCodec.packDetInput(image)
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
                PaddleOnnxCodec.extractDetBoxes(
                    prob = prob,
                    width = width,
                    height = height,
                    scaleX = width.toFloat() / image.width.toFloat(),
                    scaleY = height.toFloat() / image.height.toFloat(),
                    sourceWidth = image.width,
                    sourceHeight = image.height,
                )
            }
        }
    }

    override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
        read(tile.image, script).map { it.translated(tile.rect.left, tile.rect.top) }

    /** The same 2 px of slack around a line box the app gives its recogniser crops. */
    private fun padded(box: RectI, image: ArgbImage): RectI = RectI(
        left = (box.left - 2).coerceIn(0, image.width - 1),
        top = (box.top - 2).coerceIn(0, image.height - 1),
        right = (box.right + 2).coerceIn(1, image.width),
        bottom = (box.bottom + 2).coerceIn(1, image.height),
    )

    override fun close() {
        det.close()
        rec.close()
    }

    private companion object {
        const val REC_BATCH_SIZE = 8
        const val MIN_CONFIDENCE = 0.35f
        const val DEFAULT_REC_HEIGHT = 48
    }
}
