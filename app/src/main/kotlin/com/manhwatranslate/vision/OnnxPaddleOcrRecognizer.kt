package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.TensorInfo
import android.content.Context
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.AccelerationMode
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.image.ImageRotation
import com.manhwatranslate.core.image.rotated
import com.manhwatranslate.core.scan.PaddleOnnxCodec
import com.manhwatranslate.core.scan.TextProposal
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.translate.TranslationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.nio.FloatBuffer

/**
 * Fully on-device PaddleOCR engine executed via ONNX Runtime ([OnnxAccelerator]).
 *
 * Uses bundled `assets/onnx/tiny_det.onnx` + `tiny_rec.onnx` / `small_rec.onnx` (or downloaded /
 * user-imported PP-OCR files) with zero external server required, automatically falling back to
 * [OnnxTextDetector] (`comic-detector.onnx` + `ctd-seg-1024.onnx`) if a detector is unavailable.
 */
class OnnxPaddleOcrRecognizer(
    context: Context,
    private val accelerator: OnnxAccelerator,
    private val modelStore: OnnxOcrModelStore,
    private val fallbackDetector: OnnxTextDetector,
    private val settingsProvider: () -> AppSettings,
) : TileRecognizer, Closeable {

    private val assets = context.applicationContext.assets
    private val lock = Any()
    private var detSessionKey: Pair<String, AccelerationMode>? = null
    private var detManaged: OnnxAccelerator.ManagedSession? = null

    private var recSessionKey: Pair<String, AccelerationMode>? = null
    private var recManaged: OnnxAccelerator.ManagedSession? = null
    private var cachedDictKey: String? = null
    private var cachedDict: List<String> = emptyList()

    override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
        withContext(Dispatchers.Default) {
            val settings = settingsProvider()
            val files = modelStore.resolve(settings)
            val recSource = files.recSource
                ?: throw TranslationException(
                    "Chưa tải gói mô hình PaddleOCR ONNX trên máy. Hãy chọn gói tích hợp sẵn hoặc tải gói ngôn ngữ trong Cài đặt -> Nhận diện chữ (OCR).",
                )

            synchronized(lock) {
                // A model the device cannot run fails with more than an exception — a missing native
                // library arrives as an Error — and every caller of a reader expects a translation
                // failure it can fall back from, not a process that dies mid-page.
                val rec = runCatching { ensureRecSession(recSource) }.getOrElse { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    throw TranslationException(
                        "Không mở được mô hình nhận dạng chữ ONNX (${recSource.key}): " +
                            (error.message ?: error.javaClass.simpleName),
                    )
                }
                if (rec.session.inputNames.size != 1) {
                    throw TranslationException(
                        "File rec.onnx (${recSource.key}) không phải mô hình nhận dạng chữ PP-OCR hợp lệ (${rec.session.inputNames.size} input).",
                    )
                }
                val dict = loadDictionary(files.dictSource, rec)
                if (dict.isEmpty()) {
                    throw TranslationException(
                        "Thiếu bảng ký tự cho mô hình PaddleOCR ONNX đang chọn.",
                    )
                }
                if (script == SourceScript.KOREAN && !dictSupportsHangul(dict)) {
                    throw TranslationException(
                        "Gói ONNX tích hợp sẵn chưa có ký tự Hangul tiếng Hàn; tự chuyển sang bộ đọc chữ Hàn trên máy.",
                    )
                }

                val detProposals = detectLineBoxes(tile.image, files.detSource)
                    .sortedWith(compareBy<TextProposal> { it.box.top }.thenBy { it.box.left })
                if (detProposals.isEmpty()) return@withContext emptyList()

                val targetHeight = resolveRecHeight(rec)
                val regions = ArrayList<TextRegion>(detProposals.size)
                val paddedBoxes = ArrayList<RectI>(detProposals.size)
                val turns = ArrayList<Float>(detProposals.size)
                val uprightSizes = ArrayList<RectI>(detProposals.size)
                val crops = ArrayList<ArgbImage>(detProposals.size)

                for (proposal in detProposals) {
                    val box = proposal.box
                    val padded = RectI(
                        left = (box.left - 2).coerceIn(0, tile.image.width - 1),
                        top = (box.top - 2).coerceIn(0, tile.image.height - 1),
                        right = (box.right + 2).coerceIn(1, tile.image.width),
                        bottom = (box.bottom + 2).coerceIn(1, tile.image.height),
                    )
                    if (padded.width < 6 || padded.height < 6) continue
                    val crop = tile.image.crop(padded)
                    // A sound effect drawn along a slant reads as nothing until it is levelled, and
                    // the recogniser only sees the crop, so the turn happens here and is carried
                    // back onto the page with the region.
                    if (proposal.isTurned) {
                        val rotation = ImageRotation.of(crop, proposal.angleDegrees)
                        paddedBoxes += padded
                        turns += proposal.angleDegrees
                        uprightSizes += RectI(0, 0, rotation.width, rotation.height)
                        crops += crop.rotated(rotation)
                    } else {
                        paddedBoxes += padded
                        turns += 0f
                        uprightSizes += RectI(0, 0, padded.width, padded.height)
                        crops += crop
                    }
                }

                val inputName = rec.session.inputNames.first()
                // How much of one answer this model produces decides how many lines may ride in one
                // run. The bundled small recorder answers 18,710 classes per step, so eight lines at
                // once is over a hundred megabytes of logits — more than a phone can hold beside the
                // page, which is the crash a reader sees on that model and not on the small ones.
                val batchLimit = recBatchLimit(rec)
                var offset = 0
                var cursor = 0
                while (cursor < crops.size) {
                    val batchCrops = crops.subList(cursor, minOf(crops.size, cursor + batchLimit))
                    cursor += batchCrops.size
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
                            // One answer at a time, read straight out of the tensor: copying the
                            // whole batch first doubles the peak for no benefit, and the copy is the
                            // part the garbage collector cannot free while the run is still open.
                            val buffer = outputTensor.floatBuffer
                            val slice = FloatArray(sampleStride)

                            for (i in 0 until minOf(batch, batchCrops.size)) {
                                buffer.get(i * sampleStride, slice, 0, sampleStride)
                                val decoded = PaddleOnnxCodec.ctcDecode(slice, steps, classes, dict)
                                if (decoded.text.isNotBlank() && decoded.confidence >= MIN_CONFIDENCE) {
                                    val boxInPage = paddedBoxes[offset + i].translated(
                                        tile.rect.left,
                                        tile.rect.top,
                                    )
                                    val cleanText = decoded.text.trim()
                                    val turn = turns[offset + i]
                                    val upright = uprightSizes[offset + i]
                                    regions += TextRegion(
                                        id = regions.size,
                                        box = boxInPage,
                                        lines = listOf(TextLine(boxInPage, cleanText)),
                                        text = cleanText,
                                        script = inferScript(cleanText, script),
                                        confidence = decoded.confidence,
                                        rotationDegrees = turn,
                                        uprightWidthPx = if (turn == 0f) 0 else upright.width,
                                        uprightHeightPx = if (turn == 0f) 0 else upright.height,
                                    )
                                }
                            }
                        }
                    }
                    offset += batchCrops.size
                }
                if (script.isAuto && !dictSupportsHangul(dict) && crops.size >= 2) {
                    val avgConfidence = if (regions.isEmpty()) 0f else {
                        regions.mapNotNull { it.confidence }.average().toFloat()
                    }
                    if (regions.isEmpty() ||
                        (regions.size * 2 < crops.size && avgConfidence < 0.65f) ||
                        avgConfidence < 0.55f
                    ) {
                        throw TranslationException(
                            "Gói ONNX tích hợp sẵn không đọc rõ chữ (có thể là tiếng Hàn); tự chuyển sang bộ đọc chữ trên máy.",
                        )
                    }
                }
                regions
            }
        }

    /**
     * Lines that may share one run, sized by the logits that run returns. A recorder's answer is
     * `steps × classes` floats per line, and the classes are what differ between models: the
     * bundled small recorder carries 18,710 of them, the Latin one 504. Keeping one batch inside a
     * fixed budget keeps a phone out of the native allocator's hands.
     */
    private fun recBatchLimit(rec: OnnxAccelerator.ManagedSession): Int {
        val classes = (rec.session.outputInfo.values.firstOrNull()?.info as? TensorInfo)
            ?.shape?.lastOrNull()?.toInt() ?: 0
        if (classes <= 0) return REC_BATCH_SIZE
        val floatsPerLine = (REC_MAX_STEPS.toLong() * classes.toLong()).coerceAtLeast(1L)
        return (REC_BATCH_FLOAT_BUDGET / floatsPerLine).coerceIn(1L, REC_BATCH_SIZE.toLong()).toInt()
    }

    private fun detectLineBoxes(
        image: ArgbImage,
        detSource: OnnxOcrModelStore.ModelSource?,
    ): List<TextProposal> {
        if (detSource == null) {
            return fallbackDetector.detect(image)
        }
        val det = runCatching { ensureDetSession(detSource) }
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
                // DBNet answers with axis-aligned line boxes; the mask path is what measures a
                // slant, so these proposals stay level.
                PaddleOnnxCodec.extractDetBoxes(
                    prob = prob,
                    width = outW,
                    height = outH,
                    scaleX = outW.toFloat() / image.width.toFloat(),
                    scaleY = outH.toFloat() / image.height.toFloat(),
                    sourceWidth = image.width,
                    sourceHeight = image.height,
                ).map { TextProposal(it) }
            }
        }
    }

    private fun ensureDetSession(source: OnnxOcrModelStore.ModelSource): OnnxAccelerator.ManagedSession {
        val key = source.key to accelerator.mode
        detManaged?.let { existing ->
            if (detSessionKey == key) return existing
            runCatching { existing.close() }
        }
        val opened = openModelSource(modelName = "OCR Det (Tiny/DBNet)", source = source)
        detManaged = opened
        detSessionKey = key
        return opened
    }

    private fun ensureRecSession(source: OnnxOcrModelStore.ModelSource): OnnxAccelerator.ManagedSession {
        val key = source.key to accelerator.mode
        recManaged?.let { existing ->
            if (recSessionKey == key) return existing
            runCatching { existing.close() }
        }
        val opened = openModelSource(modelName = "OCR Rec (Paddle)", source = source)
        recManaged = opened
        recSessionKey = key
        return opened
    }

    private fun openModelSource(
        modelName: String,
        source: OnnxOcrModelStore.ModelSource,
    ): OnnxAccelerator.ManagedSession = when (source) {
        is OnnxOcrModelStore.ModelSource.DiskFile -> accelerator.openFromFile(
            modelName = modelName,
            filePath = source.file.absolutePath,
            preferGpuForAuto = false,
        )
        is OnnxOcrModelStore.ModelSource.BundledAsset -> {
            // A bundled model is opened from a file: a 21 MB model read into a byte array costs that
            // much heap on top of the session itself, on the model that answers the most classes.
            val file = runCatching { modelStore.materialize(source.assetPath) }.getOrNull()
            if (file != null) {
                accelerator.openFromFile(
                    modelName = modelName,
                    filePath = file.absolutePath,
                    preferGpuForAuto = false,
                )
            } else {
                val bytes = assets.open(source.assetPath).use { it.readBytes() }
                accelerator.openFromBytes(
                    modelName = modelName,
                    bytes = bytes,
                    preferGpuForAuto = false,
                )
            }
        }
    }

    private fun loadDictionary(
        dictSource: OnnxOcrModelStore.ModelSource?,
        rec: OnnxAccelerator.ManagedSession,
    ): List<String> {
        val cacheKey = "${dictSource?.key.orEmpty()}|${recSessionKey?.first.orEmpty()}"
        if (cachedDictKey == cacheKey && cachedDict.isNotEmpty()) return cachedDict

        val rawText = when (dictSource) {
            is OnnxOcrModelStore.ModelSource.DiskFile ->
                dictSource.file.takeIf { it.isFile && it.length() > 0L }?.readText(Charsets.UTF_8)
            is OnnxOcrModelStore.ModelSource.BundledAsset ->
                runCatching { assets.open(dictSource.assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
            null -> null
        }

        val fromSource = rawText?.let(PaddleOnnxCodec::parseDictionary).orEmpty()
        val resolved = if (fromSource.isNotEmpty()) {
            fromSource
        } else {
            val embedded = runCatching { rec.session.metadata.customMetadata["character"] }.getOrNull()
            embedded?.let(PaddleOnnxCodec::parseDictionary).orEmpty()
        }
        cachedDictKey = cacheKey
        cachedDict = resolved
        return resolved
    }

    private fun dictSupportsHangul(dict: List<String>): Boolean = dict.any { token ->
        token.any { ch -> ch.code in 0xAC00..0xD7AF }
    }

    private fun inferScript(text: String, fallback: SourceScript): SourceScript {
        if (!fallback.isAuto) return fallback
        var hasHan = false
        var hasLatin = false
        for (ch in text) {
            val code = ch.code
            when {
                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF -> return SourceScript.KOREAN
                code in 0x3040..0x30FF -> return SourceScript.JAPANESE
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> hasHan = true
                ch.isLetter() && code < 0x250 -> hasLatin = true
            }
        }
        return when {
            hasHan -> SourceScript.CHINESE
            hasLatin -> SourceScript.LATIN
            else -> fallback
        }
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

        /** Steps one packed line can produce: the widest crop the codec packs, over its stride. */
        const val REC_MAX_STEPS = 160

        /** Logits held at once by one run, about 24 MB: two lines of the widest recorder. */
        const val REC_BATCH_FLOAT_BUDGET = 6_000_000L
    }
}
