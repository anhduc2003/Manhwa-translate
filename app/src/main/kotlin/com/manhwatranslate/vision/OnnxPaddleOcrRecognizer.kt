package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.TensorInfo
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.PaddleOnnxCodec
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.translate.TranslationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer

/**
 * Fully on-device PaddleOCR engine executed via ONNX Runtime ([OnnxAccelerator]).
 *
 * Uses PP-OCR DBNet (`det.onnx`) for line detection when downloaded/imported, automatically falling
 * back to the bundled [OnnxTextDetector] (`textnet.onnx`) if only a recognition model is supplied,
 * then runs CTC batch inference with `rec.onnx` + `dict.txt` (or embedded ONNX metadata characters)
 * locally with no remote server required.
 */
class OnnxPaddleOcrRecognizer(
    private val accelerator: OnnxAccelerator,
    private val modelStore: OnnxOcrModelStore,
    private val fallbackDetector: OnnxTextDetector,
    private val settingsProvider: () -> AppSettings,
) : TileRecognizer, Closeable {

    private val lock = Any()
    private var detSessionKey: Pair<String, com.manhwatranslate.core.model.AccelerationMode>? = null
    private var detManaged: OnnxAccelerator.ManagedSession? = null

    private var recSessionKey: Pair<String, com.manhwatranslate.core.model.AccelerationMode>? = null
    private var recManaged: OnnxAccelerator.ManagedSession? = null
    private var cachedDictKey: String? = null
    private var cachedDict: List<String> = emptyList()

    override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
        withContext(Dispatchers.Default) {
            val settings = settingsProvider()
            val files = modelStore.resolve(settings)
            val recFile = files.recFile
            if (recFile == null || !recFile.isFile) {
                throw TranslationException(
                    "Chưa tải gói mô hình PaddleOCR ONNX trên máy. Hãy tải gói ngôn ngữ trong Cài đặt -> Nhận diện chữ (OCR).",
                )
            }

            synchronized(lock) {
                val detBoxes = detectLineBoxes(tile.image, files.detFile)
                    .sortedWith(compareBy<RectI> { it.top }.thenBy { it.left })
                if (detBoxes.isEmpty()) return@withContext emptyList()

                val rec = ensureRecSession(recFile)
                if (rec.session.inputNames.size != 1) {
                    throw TranslationException(
                        "File rec.onnx (${recFile.name}) không phải mô hình nhận dạng chữ PP-OCR hợp lệ (${rec.session.inputNames.size} input).",
                    )
                }
                val dict = loadDictionary(files.dictFile, rec)
                if (dict.isEmpty()) {
                    throw TranslationException(
                        "Thiếu bảng ký tự (dict.txt) cho mô hình PaddleOCR ONNX đang chọn.",
                    )
                }

                val targetHeight = resolveRecHeight(rec)
                val regions = ArrayList<TextRegion>(detBoxes.size)
                val paddedBoxes = ArrayList<RectI>(detBoxes.size)
                val crops = ArrayList<ArgbImage>(detBoxes.size)

                for (box in detBoxes) {
                    val padded = RectI(
                        left = (box.left - 2).coerceIn(0, tile.image.width - 1),
                        top = (box.top - 2).coerceIn(0, tile.image.height - 1),
                        right = (box.right + 2).coerceIn(1, tile.image.width),
                        bottom = (box.bottom + 2).coerceIn(1, tile.image.height),
                    )
                    if (padded.width < 6 || padded.height < 6) continue
                    paddedBoxes += padded
                    crops += tile.image.crop(padded)
                }

                val inputName = rec.session.inputNames.first()
                var offset = 0
                for (batchCrops in crops.chunked(REC_BATCH_SIZE)) {
                    val packed = PaddleOnnxCodec.packRecBatch(
                        crops = batchCrops,
                        targetHeight = targetHeight,
                    )
                    if (packed.batchSize == 0) continue
                    val shape = longArrayOf(
                        packed.batchSize.toLong(),
                        3L,
                        packed.height.toLong(),
                        packed.width.toLong(),
                    )
                    OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                        rec.session.run(mapOf(inputName to tensor)).use { result ->
                            val outputTensor = result[0] as? OnnxTensor ?: return@use
                            val outShape = (outputTensor.info as? TensorInfo)?.shape ?: return@use
                            if (outShape.size < 3) return@use
                            val batch = outShape[0].toInt()
                            val steps = outShape[1].toInt()
                            val classes = outShape[2].toInt()
                            val sampleStride = steps * classes
                            val rawOut = FloatArray(batch * sampleStride)
                            outputTensor.floatBuffer.rewind()
                            outputTensor.floatBuffer.get(rawOut)

                            for (i in 0 until minOf(batch, batchCrops.size)) {
                                val slice = rawOut.copyOfRange(i * sampleStride, (i + 1) * sampleStride)
                                val decoded = PaddleOnnxCodec.ctcDecode(slice, steps, classes, dict)
                                if (decoded.text.isNotBlank() && decoded.confidence >= MIN_CONFIDENCE) {
                                    val boxInPage = paddedBoxes[offset + i].translated(
                                        tile.rect.left,
                                        tile.rect.top,
                                    )
                                    val cleanText = decoded.text.trim()
                                    regions += TextRegion(
                                        id = regions.size,
                                        box = boxInPage,
                                        lines = listOf(TextLine(boxInPage, cleanText)),
                                        text = cleanText,
                                        script = script,
                                        confidence = decoded.confidence,
                                    )
                                }
                            }
                        }
                    }
                    offset += batchCrops.size
                }
                regions
            }
        }

    private fun detectLineBoxes(image: ArgbImage, detFile: File?): List<RectI> {
        if (detFile == null || !detFile.isFile) {
            return fallbackDetector.detect(image)
        }
        val det = runCatching { ensureDetSession(detFile) }
            .getOrNull()
            ?.takeIf { it.session.inputNames.size == 1 }
            ?: return fallbackDetector.detect(image)
        val packed = PaddleOnnxCodec.packDetInput(image)
        val inputName = det.session.inputNames.first()
        val shape = longArrayOf(1L, 3L, packed.inputHeight.toLong(), packed.inputWidth.toLong())
        return OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
            det.session.run(mapOf(inputName to tensor)).use { result ->
                val out = result[0] as? OnnxTensor ?: return emptyList()
                val outShape = (out.info as? TensorInfo)?.shape ?: return emptyList()
                val outH = outShape.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: packed.inputHeight
                val outW = outShape.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: packed.inputWidth
                val prob = FloatArray(outH * outW)
                out.floatBuffer.rewind()
                out.floatBuffer.get(prob)
                PaddleOnnxCodec.extractDetBoxes(
                    prob = prob,
                    width = outW,
                    height = outH,
                    scaleX = outW.toFloat() / image.width.toFloat(),
                    scaleY = outH.toFloat() / image.height.toFloat(),
                    sourceWidth = image.width,
                    sourceHeight = image.height,
                )
            }
        }
    }

    private fun ensureDetSession(file: File): OnnxAccelerator.ManagedSession {
        val key = file.absolutePath to accelerator.mode
        detManaged?.let { existing ->
            if (detSessionKey == key) return existing
            runCatching { existing.close() }
        }
        val opened = accelerator.openFromFile(
            modelName = "OCR Det (DBNet)",
            filePath = file.absolutePath,
            preferGpuForAuto = false,
        )
        detManaged = opened
        detSessionKey = key
        return opened
    }

    private fun ensureRecSession(file: File): OnnxAccelerator.ManagedSession {
        val key = file.absolutePath to accelerator.mode
        recManaged?.let { existing ->
            if (recSessionKey == key) return existing
            runCatching { existing.close() }
        }
        val opened = accelerator.openFromFile(
            modelName = "OCR Rec (SVTR)",
            filePath = file.absolutePath,
            preferGpuForAuto = false,
        )
        recManaged = opened
        recSessionKey = key
        return opened
    }

    private fun loadDictionary(dictFile: File?, rec: OnnxAccelerator.ManagedSession): List<String> {
        val cacheKey = "${dictFile?.absolutePath.orEmpty()}|${recSessionKey?.first.orEmpty()}"
        if (cachedDictKey == cacheKey && cachedDict.isNotEmpty()) return cachedDict

        val fromFile = dictFile
            ?.takeIf { it.isFile && it.length() > 0L }
            ?.readText(Charsets.UTF_8)
            ?.let(PaddleOnnxCodec::parseDictionary)
            .orEmpty()

        val resolved = if (fromFile.isNotEmpty()) {
            fromFile
        } else {
            val embedded = runCatching { rec.session.metadata.customMetadata["character"] }.getOrNull()
            embedded?.let(PaddleOnnxCodec::parseDictionary).orEmpty()
        }
        cachedDictKey = cacheKey
        cachedDict = resolved
        return resolved
    }

    private fun resolveRecHeight(rec: OnnxAccelerator.ManagedSession): Int {
        val info = rec.session.inputInfo.values.firstOrNull()?.info as? TensorInfo
        val h = info?.shape?.getOrNull(2)?.toInt() ?: -1
        return if (h in 16..96) h else 48
    }

    override fun close() {
        synchronized(lock) {
            runCatching { detManaged?.close() }
            runCatching { recManaged?.close() }
            detManaged = null
            recManaged = null
            detSessionKey = null
            recSessionKey = null
            cachedDictKey = null
            cachedDict = emptyList()
        }
    }

    private companion object {
        const val REC_BATCH_SIZE = 8
        const val MIN_CONFIDENCE = 0.35f
    }
}
