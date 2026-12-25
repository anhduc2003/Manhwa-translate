package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.TensorInfo
import android.content.Context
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
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.translate.TranslationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * On-device OCR engine built from the bundled CTD-1024 comic text segmenter and the EasyOCR gen2
 * CRNN recognizers. It replaces the legacy OCR stack: no old detector, recognizer or character
 * dictionary is loaded here.
 *
 * CTD finds word/block boxes, [OcrLineLayout] joins them into lines and splits multi-line bubbles,
 * then each line is read by the selected EasyOCR model. Low-confidence crops get EasyOCR's
 * contrast-adjusted second pass before the result is accepted.
 */
class EasyOcrRecognizer(
    context: Context,
    private val accelerator: OnnxAccelerator,
    private val modelStore: EasyOcrModelStore,
    private val fallbackDetector: OnnxTextDetector,
    private val settingsProvider: () -> AppSettings,
) : TileRecognizer, Closeable {

    private val assets = context.applicationContext.assets
    private val lock = Any()
    private var ctdSession: OnnxAccelerator.ManagedSession? = null
    private var recSessionKey: Pair<String, com.manhwatranslate.core.model.AccelerationMode>? = null
    private var recManaged: OnnxAccelerator.ManagedSession? = null
    private var cachedCharsetKey: String? = null
    private var cachedCharset: List<String> = emptyList()

    override fun warmUp() {
        runCatching {
            synchronized(lock) {
                ensureCtdSession()
                val files = modelStore.resolve(settingsProvider(), SourceScript.AUTO)
                if (files != null) ensureRecSession(files.modelSource)
            }
        }
    }

    override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
        withContext(Dispatchers.Default) {
            val files = modelStore.resolve(settingsProvider(), script)
                ?: throw TranslationException(
                    "Chưa tải gói EasyOCR cho ${script.label}. Hãy tải gói trong Cài đặt -> Nhận diện chữ (OCR).",
                )
            synchronized(lock) {
                val rec = ensureRecSession(files.modelSource)
                val charset = loadCharset(files.charsetSource)
                if (charset.isEmpty()) {
                    throw TranslationException("Thiếu bảng ký tự cho mô hình EasyOCR đang chọn.")
                }
                val boxes = detectBoxes(tile.image)
                if (boxes.isEmpty()) return@withContext emptyList()
                val ctd = ensureCtdSession()
                val refined = if (ctd == null) {
                    boxes
                } else {
                    OcrLineLayout.refineTallBlocks(tile.image, boxes) { crop -> detectBoxesInSlice(ctd, crop) }
                }
                val lines = OcrLineLayout.layout(tile.image, refined)
                if (lines.isEmpty()) return@withContext emptyList()

                val crops = ArrayList<ArgbImage>(lines.size)
                val lineBoxes = ArrayList<RectI>(lines.size)
                for (line in lines) {
                    val padY = max(2, (line.height * 0.05f).roundToInt())
                    val padded = RectI(
                        left = (line.left - 2).coerceIn(0, tile.image.width - 1),
                        top = (line.top - padY).coerceIn(0, tile.image.height - 1),
                        right = (line.right + 2).coerceIn(1, tile.image.width),
                        bottom = (line.bottom + padY).coerceIn(1, tile.image.height),
                    )
                    if (padded.width < 6 || padded.height < 6) continue
                    lineBoxes += line
                    crops += tile.image.crop(padded)
                }
                if (crops.isEmpty()) return@withContext emptyList()

                val decoded = recognizeCrops(rec, charset, crops)
                val regions = ArrayList<TextRegion>(decoded.size)
                for (i in decoded.indices) {
                    val result = decoded[i]
                    val text = result.text.trim()
                    if (text.isEmpty() || result.confidence < MIN_CONFIDENCE) continue
                    val boxInPage = lineBoxes[i].translated(tile.rect.left, tile.rect.top)
                    regions += TextRegion(
                        id = regions.size,
                        box = boxInPage,
                        lines = listOf(TextLine(boxInPage, text)),
                        text = text,
                        script = script,
                        confidence = result.confidence,
                    )
                }
                regions
            }
        }

    private fun recognizeCrops(
        rec: OnnxAccelerator.ManagedSession,
        charset: List<String>,
        crops: List<ArgbImage>,
    ): List<EasyOcrCodec.DecodedText> {
        val results = arrayOfNulls<EasyOcrCodec.DecodedText>(crops.size)
        val inputName = rec.session.inputNames.first()
        val targetHeight = resolveRecHeight(rec)
        for (chunk in crops.withIndex().chunked(REC_BATCH_SIZE)) {
            val offset = chunk.first().index
            val batch = chunk.map { it.value }
            val packed = EasyOcrCodec.packBatch(batch, targetHeight = targetHeight)
            if (packed.batchSize == 0) continue
            val shape = longArrayOf(
                packed.batchSize.toLong(),
                1L,
                packed.height.toLong(),
                packed.width.toLong(),
            )
            OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                rec.session.run(mapOf(inputName to tensor)).use { output ->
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
        // EasyOCR's low-contrast second pass: retry only the crops that came back unsure.
        val retry = crops.indices.filter { index ->
            val result = results[index]
            result == null || result.confidence < CONTRAST_RETRY
        }
        for (index in retry) {
            val adjusted = EasyOcrCodec.adjustContrast(crops[index])
            val packed = EasyOcrCodec.packBatch(listOf(adjusted), targetHeight = targetHeight)
            if (packed.batchSize == 0) continue
            val shape = longArrayOf(1L, 1L, packed.height.toLong(), packed.width.toLong())
            OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                rec.session.run(mapOf(inputName to tensor)).use { output ->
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
                val cleaned = EasyOcrCodec.cleanOutlinedText(
                    crops[index],
                    threshold,
                    lightFill,
                    dropThinComponents = true,
                ) ?: continue
                val packed = EasyOcrCodec.packBatch(listOf(cleaned), targetHeight = targetHeight)
                if (packed.batchSize == 0) continue
                val shape = longArrayOf(1L, 1L, packed.height.toLong(), packed.width.toLong())
                OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                    rec.session.run(mapOf(inputName to tensor)).use { output ->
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

    private fun detectBoxes(image: ArgbImage): List<RectI> {
        val session = ensureCtdSession() ?: return fallbackDetector.detect(image)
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
            val boxes = detectBoxesInSlice(session, slice)
            for (box in boxes) all += box.translated(window.left, window.top)
        }
        return all.ifEmpty { fallbackDetector.detect(image) }
    }

    private fun detectBoxesInSlice(session: OnnxAccelerator.ManagedSession, image: ArgbImage): List<RectI> {
        val packed = CtdSegCodec.packInput(image)
        val inputName = session.session.inputNames.firstOrNull() ?: "images"
        val shape = longArrayOf(1L, 3L, packed.inputHeight.toLong(), packed.inputWidth.toLong())
        return runCatching {
            OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                session.session.run(mapOf(inputName to tensor)).use { result ->
                    val out = result[0] as? OnnxTensor ?: return@use emptyList()
                    val outShape = (out.info as? TensorInfo)?.shape ?: return@use emptyList()
                    val outH = outShape.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: packed.inputHeight
                    val outW = outShape.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: packed.inputWidth
                    val prob = FloatArray(outH * outW)
                    out.floatBuffer.rewind()
                    out.floatBuffer.get(prob)
                    CtdSegCodec.extractBoxes(
                        segProb = prob,
                        width = outW,
                        height = outH,
                        scaleX = outW.toFloat() / image.width.toFloat(),
                        scaleY = outH.toFloat() / image.height.toFloat(),
                        sourceWidth = image.width,
                        sourceHeight = image.height,
                        threshold = CTD_THRESHOLD,
                    )
                }
            }
        }.getOrDefault(emptyList())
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

    private fun ensureCtdSession(): OnnxAccelerator.ManagedSession? {
        ctdSession?.let { existing ->
            if (existing.modeAtCreation == accelerator.mode) return existing
            runCatching { existing.close() }
            ctdSession = null
        }
        val bytes = runCatching { assets.open(CTD_ASSET).use { it.readBytes() } }.getOrNull() ?: return null
        return runCatching {
            accelerator.openFromBytes(
                modelName = "OCR Det (CTD-1024)",
                bytes = bytes,
                preferGpuForAuto = false,
            )
        }.getOrNull()?.also { ctdSession = it }
    }

    private fun ensureRecSession(source: EasyOcrModelStore.ModelSource): OnnxAccelerator.ManagedSession {
        val key = source.key to accelerator.mode
        recManaged?.let { existing ->
            if (recSessionKey == key) return existing
            runCatching { existing.close() }
        }
        val opened = when (source) {
            is EasyOcrModelStore.ModelSource.DiskFile -> accelerator.openFromFile(
                modelName = "OCR Rec (EasyOCR Gen2)",
                filePath = source.file.absolutePath,
                preferGpuForAuto = false,
            )
            is EasyOcrModelStore.ModelSource.BundledAsset -> {
                val bytes = assets.open(source.assetPath).use { it.readBytes() }
                accelerator.openFromBytes(
                    modelName = "OCR Rec (EasyOCR Gen2)",
                    bytes = bytes,
                    preferGpuForAuto = false,
                )
            }
        }
        recManaged = opened
        recSessionKey = key
        return opened
    }

    private fun loadCharset(source: EasyOcrModelStore.ModelSource): List<String> {
        val key = source.key
        if (cachedCharsetKey == key && cachedCharset.isNotEmpty()) return cachedCharset
        val raw = when (source) {
            is EasyOcrModelStore.ModelSource.DiskFile ->
                source.file.takeIf { it.isFile }?.readText(Charsets.UTF_8)
            is EasyOcrModelStore.ModelSource.BundledAsset ->
                runCatching { assets.open(source.assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
        }.orEmpty()
        val parsed = EasyOcrCodec.parseCharset(raw)
        cachedCharsetKey = key
        cachedCharset = parsed
        return parsed
    }

    private fun resolveRecHeight(rec: OnnxAccelerator.ManagedSession): Int {
        val info = rec.session.inputInfo.values.firstOrNull()?.info as? TensorInfo
        val height = info?.shape?.getOrNull(2)?.toInt() ?: -1
        return if (height in 16..96) height else EasyOcrCodec.INPUT_HEIGHT
    }

    override fun close() {
        synchronized(lock) {
            runCatching { ctdSession?.close() }
            runCatching { recManaged?.close() }
            ctdSession = null
            recManaged = null
            recSessionKey = null
            cachedCharsetKey = null
            cachedCharset = emptyList()
        }
    }

    private companion object {
        const val CTD_ASSET = "onnx/ctd-seg-1024.onnx"
        const val REC_BATCH_SIZE = 8
        const val CTD_THRESHOLD = 0.32f
        const val MIN_CONFIDENCE = 0.10f
        const val CONTRAST_RETRY = 0.40f
        const val CLEAN_RETRY = 0.35f
    }
}
