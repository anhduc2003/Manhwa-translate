package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.TensorInfo
import android.content.Context
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.scan.ComicDetectorCodec
import com.manhwatranslate.core.scan.CtdSegCodec
import com.manhwatranslate.core.scan.HeatmapRegions
import com.manhwatranslate.core.scan.TextDetector
import com.manhwatranslate.core.scan.TextProposalRefiner
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Bundled on-device comic & lettering detector executed directly inside the app via [OnnxAccelerator]
 * with zero external server dependency:
 * - `assets/onnx/comic-detector.onnx` (D-FINE speech bubble & text region detector)
 * - `assets/onnx/ctd-seg-1024.onnx` (Comic Text Detector pixel segmentation mask)
 * - `assets/textnet.onnx` (lightweight fallback heatmap detector)
 */
class OnnxTextDetector(
    context: Context,
    private val accelerator: OnnxAccelerator,
    private val threshold: Float = DEFAULT_THRESHOLD,
    /** Where the graphs this build no longer carries come from; null keeps it to the assets. */
    private val models: OptionalModelStore? = null,
) : TextDetector, Closeable {

    private val assets = context.applicationContext.assets
    private val lock = Any()

    private var comicDetSession: OnnxAccelerator.ManagedSession? = null
    private var ctdSegSession: OnnxAccelerator.ManagedSession? = null
    private var textNetSession: OnnxAccelerator.ManagedSession? = null
    private val textNetBuffer = FloatArray(3 * HeatmapRegions.INPUT * HeatmapRegions.INPUT)

    private fun openAssetSession(
        current: OnnxAccelerator.ManagedSession?,
        assetPath: String,
        modelName: String,
    ): OnnxAccelerator.ManagedSession? =
        openSession(current, modelName) { runCatching { assets.open(assetPath).use { it.readBytes() } }.getOrNull() }

    /**
     * Opens [current]'s successor from the graph [read] hands over, which is either the fetched copy
     * or the asset it replaces. An absent graph is not an error: the caller falls through to the
     * next detector, and nothing is read when the open session still fits.
     */
    private fun openSession(
        current: OnnxAccelerator.ManagedSession?,
        modelName: String,
        read: () -> ByteArray?,
    ): OnnxAccelerator.ManagedSession? {
        if (current != null && current.modeAtCreation == accelerator.mode) return current
        val graph = read() ?: return null
        current?.let { runCatching { it.close() } }
        return runCatching {
            accelerator.openFromBytes(
                modelName = modelName,
                bytes = graph,
                preferGpuForAuto = false,
            )
        }.getOrNull()
    }

    override fun detect(image: ArgbImage): List<RectI> {
        if (image.width <= 0 || image.height <= 0) return emptyList()
        val proposals = ArrayList<RectI>()

        synchronized(lock) {
            comicDetSession = openSession(comicDetSession, "Bubble/Text (ComicDetector)") {
                models?.bytes(OptionalModelStore.Model.COMIC_DETECTOR)
                    ?: runCatching { assets.open(COMIC_DETECTOR_ASSET).use { it.readBytes() } }.getOrNull()
            }
            comicDetSession?.let { session ->
                proposals += detectComicDetector(session, image)
            }
            // Treat each detector as a true fallback: a model can load successfully yet return
            // no boxes for stylised, rotated, or very small lettering. Previously TextNet was
            // skipped whenever the first two sessions existed, even if both returned nothing.
            if (proposals.isEmpty()) {
                ctdSegSession = openAssetSession(ctdSegSession, CTD_SEG_ASSET, "Text Seg (CTD-1024)")
                ctdSegSession?.let { session ->
                    proposals += detectCtdSeg(session, image)
                }
            }
            if (proposals.isEmpty()) {
                textNetSession = openAssetSession(textNetSession, TEXTNET_ASSET, "Detection (TextNet)")
                textNetSession?.let { session ->
                    proposals += detectTextNet(session, image)
                }
            }
        }

        return TextProposalRefiner.refine(proposals, image.width, image.height).boxes
    }

    private fun detectComicDetector(
        opened: OnnxAccelerator.ManagedSession,
        image: ArgbImage,
    ): List<RectI> {
        val windows = verticalWindows(image.width, image.height, maxWindowHeight = maxOf(image.width, 960))
        val allBoxes = ArrayList<RectI>()
        val imgShape = longArrayOf(1L, 3L, ComicDetectorCodec.INPUT_SIZE.toLong(), ComicDetectorCodec.INPUT_SIZE.toLong())
        val sizeShape = longArrayOf(1L, 2L)

        for (win in windows) {
            val slice = if (win.top == 0 && win.bottom == image.height) image else image.crop(win)
            val packed = ComicDetectorCodec.packInput(slice)
            val origSizes = ComicDetectorCodec.origTargetSizes(slice)

            runCatching {
                OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed), imgShape).use { imgTensor ->
                    OnnxTensor.createTensor(accelerator.env, LongBuffer.wrap(origSizes), sizeShape).use { sizeTensor ->
                        val inputs = mapOf(
                            "images" to imgTensor,
                            "orig_target_sizes" to sizeTensor,
                        )
                        opened.session.run(inputs).use { result ->
                            val labelsTensor = result.get("labels").orElse(null) as? OnnxTensor ?: return@use
                            val boxesTensor = result.get("boxes").orElse(null) as? OnnxTensor ?: return@use
                            val scoresTensor = result.get("scores").orElse(null) as? OnnxTensor ?: return@use

                            val labels = LongArray(labelsTensor.longBuffer.remaining()).also {
                                labelsTensor.longBuffer.rewind()
                                labelsTensor.longBuffer.get(it)
                            }
                            val boxes = FloatArray(boxesTensor.floatBuffer.remaining()).also {
                                boxesTensor.floatBuffer.rewind()
                                boxesTensor.floatBuffer.get(it)
                            }
                            val scores = FloatArray(scoresTensor.floatBuffer.remaining()).also {
                                scoresTensor.floatBuffer.rewind()
                                scoresTensor.floatBuffer.get(it)
                            }
                            val found = ComicDetectorCodec.extractBoxes(
                                labels = labels,
                                boxes = boxes,
                                scores = scores,
                                imageWidth = slice.width,
                                imageHeight = slice.height,
                            )
                            for (box in found) {
                                allBoxes += box.translated(win.left, win.top)
                            }
                        }
                    }
                }
            }
        }
        return allBoxes
    }

    private fun detectCtdSeg(
        opened: OnnxAccelerator.ManagedSession,
        image: ArgbImage,
    ): List<RectI> {
        val windows = verticalWindows(image.width, image.height, maxWindowHeight = maxOf(image.width * 3 / 2, 1280))
        val inputName = opened.session.inputNames.firstOrNull() ?: "images"
        val allBoxes = ArrayList<RectI>()

        for (win in windows) {
            val slice = if (win.top == 0 && win.bottom == image.height) image else image.crop(win)
            val packed = CtdSegCodec.packInput(slice)
            val shape = longArrayOf(1L, 3L, packed.inputHeight.toLong(), packed.inputWidth.toLong())

            runCatching {
                OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                    opened.session.run(mapOf(inputName to tensor)).use { result ->
                        val out = result[0] as? OnnxTensor ?: return@use
                        val outShape = (out.info as? TensorInfo)?.shape ?: return@use
                        val outH = outShape.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: packed.inputHeight
                        val outW = outShape.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: packed.inputWidth
                        val seg = FloatArray(outH * outW).also {
                            out.floatBuffer.rewind()
                            out.floatBuffer.get(it)
                        }
                        val found = CtdSegCodec.extractBoxes(
                            segProb = seg,
                            width = outW,
                            height = outH,
                            scaleX = outW.toFloat() / slice.width.toFloat(),
                            scaleY = outH.toFloat() / slice.height.toFloat(),
                            sourceWidth = slice.width,
                            sourceHeight = slice.height,
                        )
                        for (box in found) {
                            allBoxes += box.translated(win.left, win.top)
                        }
                    }
                }
            }
        }
        return allBoxes
    }

    private fun detectTextNet(
        opened: OnnxAccelerator.ManagedSession,
        image: ArgbImage,
    ): List<RectI> {
        val tiles = HeatmapRegions.tiles(image.width, image.height)
        if (tiles.isEmpty()) return emptyList()
        val inputName = opened.session.inputNames.first()
        val shape = longArrayOf(1, 3, HeatmapRegions.INPUT.toLong(), HeatmapRegions.INPUT.toLong())
        val proposals = ArrayList<RectI>(tiles.size)
        for (tile in tiles) {
            HeatmapRegions.writeInput(image, tile, textNetBuffer)
            val logits = OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(textNetBuffer), shape).use { tensor ->
                opened.session.run(mapOf(inputName to tensor)).use { result ->
                    val output = result[0] as? OnnxTensor ?: return@use null
                    FloatArray(HeatmapRegions.INPUT * HeatmapRegions.INPUT).also { out ->
                        output.floatBuffer.rewind()
                        output.floatBuffer.get(out)
                    }
                }
            } ?: continue
            val probability = HeatmapRegions.probabilities(logits)
            for (box in HeatmapRegions.proposals(probability, threshold)) {
                proposals += box.translated(tile.left, tile.top)
            }
        }
        return proposals
    }

    private fun verticalWindows(width: Int, height: Int, maxWindowHeight: Int): List<RectI> {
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

    override fun close() {
        synchronized(lock) {
            runCatching { comicDetSession?.close() }
            runCatching { ctdSegSession?.close() }
            runCatching { textNetSession?.close() }
            comicDetSession = null
            ctdSegSession = null
            textNetSession = null
        }
    }

    companion object {
        const val COMIC_DETECTOR_ASSET = "onnx/comic-detector.onnx"
        const val CTD_SEG_ASSET = "onnx/ctd-seg-1024.onnx"
        const val TEXTNET_ASSET = "textnet.onnx"
        const val DEFAULT_THRESHOLD = 0.72f
    }
}
