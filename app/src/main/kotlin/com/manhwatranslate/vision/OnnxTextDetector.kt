package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.TensorInfo
import android.content.Context
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.scan.ComicDetectorCodec
import com.manhwatranslate.core.scan.ComicTextDetectorCodec
import com.manhwatranslate.core.scan.CtdSegCodec
import com.manhwatranslate.core.scan.HeatmapRegions
import com.manhwatranslate.core.scan.TextDetector
import com.manhwatranslate.core.scan.TextProposal
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Bundled on-device comic & lettering detector executed directly inside the app via [OnnxAccelerator]
 * with zero external server dependency:
 * - `assets/onnx/comic-detector.onnx` (D-FINE speech bubble & text region detector)
 * - `assets/onnx/ctd-seg-1024.onnx` (Comic Text Detector pixel segmentation mask)
 * - `assets/textnet.onnx` (lightweight fallback heatmap detector)
 *
 * The two models answer different questions. The D-FINE detector names whole bubbles and blocks,
 * which is what a level OCR pass needs; the segmentation mask names lettering pixels, including
 * the stylised sound effects and handwritten notes drawn straight onto the artwork. The mask is
 * regrouped into lines with the angle each is drawn at, and those turned proposals outrank the
 * level box that contains them, because a level read of a slanted shout reads nothing.
 */
class OnnxTextDetector(
    context: Context,
    private val accelerator: OnnxAccelerator,
    private val detectorModelStore: DetectorModelStore? = null,
    private val threshold: Float = DEFAULT_THRESHOLD,
) : TextDetector, Closeable {

    private val assets = context.applicationContext.assets
    private val lock = Any()

    private var comicDetSession: OnnxAccelerator.ManagedSession? = null
    private var ctdSegSession: OnnxAccelerator.ManagedSession? = null
    private var downloadedSession: OnnxAccelerator.ManagedSession? = null
    private var downloadedKey: String? = null
    private var textNetSession: OnnxAccelerator.ManagedSession? = null
    private val textNetBuffer = FloatArray(3 * HeatmapRegions.INPUT * HeatmapRegions.INPUT)

    private fun openAssetSession(
        current: OnnxAccelerator.ManagedSession?,
        assetPath: String,
        modelName: String,
    ): OnnxAccelerator.ManagedSession? {
        if (current != null && current.modeAtCreation == accelerator.mode) return current
        current?.let { runCatching { it.close() } }
        return runCatching {
            val bytes = assets.open(assetPath).use { it.readBytes() }
            accelerator.openFromBytes(
                modelName = modelName,
                bytes = bytes,
                preferGpuForAuto = false,
            )
        }.getOrNull()
    }

    override fun detect(image: ArgbImage): List<TextProposal> {
        if (image.width <= 0 || image.height <= 0) return emptyList()
        val proposals = ArrayList<TextProposal>()

        synchronized(lock) {
            comicDetSession = openAssetSession(comicDetSession, COMIC_DETECTOR_ASSET, "Bubble/Text (ComicDetector)")
            // The downloaded detector answers with blocks as well as a mask, so it takes the place
            // of the bundled segmentation pass; the bubble detector still runs either way.
            downloadedSession = openDownloadedSession(image)
            if (downloadedSession == null) {
                ctdSegSession = openAssetSession(ctdSegSession, CTD_SEG_ASSET, "Text Seg (CTD-1024)")
            } else {
                ctdSegSession = null
            }

            comicDetSession?.let { session ->
                proposals += detectComicDetector(session, image)
            }
            downloadedSession?.let { session ->
                proposals += detectDownloaded(session, image)
            }
            ctdSegSession?.let { session ->
                proposals += detectCtdSeg(session, image)
            }

            if (comicDetSession == null && ctdSegSession == null && downloadedSession == null) {
                textNetSession = openAssetSession(textNetSession, TEXTNET_ASSET, "Detection (TextNet)")
                textNetSession?.let { session ->
                    proposals += detectTextNet(session, image)
                }
            }
        }

        return fuse(proposals)
    }

    /**
     * One answer per place. A turned proposal wins the spot it covers, because it carries the
     * slant the level detector cannot express; what is left is merged the way overlapping boxes
     * from neighbouring windows always were.
     */
    private fun fuse(proposals: List<TextProposal>): List<TextProposal> {
        val kept = ArrayList<TextProposal>(proposals.size)
        for (proposal in proposals.filter { it.isTurned }.sortedByDescending { it.box.area }) {
            if (kept.any { sameSpot(it.box, proposal.box) }) continue
            kept += proposal
        }
        val level = ArrayList<RectI>()
        for (proposal in proposals) {
            if (proposal.isTurned) continue
            if (kept.any { covers(it.box, proposal.box) }) continue
            level += proposal.box
        }
        kept += HeatmapRegions.mergeOverlapping(level).map { TextProposal(it) }
        return kept
    }

    private fun sameSpot(a: RectI, b: RectI): Boolean {
        val shared = a.intersection(b)?.area ?: return false
        val smaller = minOf(a.area, b.area).coerceAtLeast(1L)
        return shared.toFloat() / smaller.toFloat() >= 0.55f
    }

    private fun covers(outer: RectI, inner: RectI): Boolean {
        val shared = outer.intersection(inner)?.area ?: return false
        val area = inner.area.coerceAtLeast(1L)
        return shared.toFloat() / area.toFloat() >= 0.6f
    }

    /**
     * Opens the optional detector when the reader downloaded it. The file is keyed by its size so
     * a download that lands while a page is being read is picked up on the next page instead of
     * being read as a half-written graph.
     */
    private fun openDownloadedSession(image: ArgbImage): OnnxAccelerator.ManagedSession? {
        val store = detectorModelStore ?: return null
        if (!store.isInstalled()) {
            downloadedSession?.let { runCatching { it.close() } }
            downloadedSession = null
            downloadedKey = null
            return null
        }
        val file = store.modelFile
        val key = "${file.absolutePath}:${file.length()}:${accelerator.mode}"
        if (downloadedSession != null && downloadedKey == key) return downloadedSession
        downloadedSession?.let { runCatching { it.close() } }
        downloadedSession = runCatching {
            accelerator.openFromFile(
                modelName = DetectorModelStore.LABEL,
                filePath = file.absolutePath,
                preferGpuForAuto = false,
            )
        }.getOrNull()
        downloadedKey = if (downloadedSession != null) key else null
        return downloadedSession
    }

    private fun detectDownloaded(
        opened: OnnxAccelerator.ManagedSession,
        image: ArgbImage,
    ): List<TextProposal> {
        val proposals = ArrayList<TextProposal>()
        val shape = longArrayOf(1L, 3L, ComicTextDetectorCodec.INPUT.toLong(), ComicTextDetectorCodec.INPUT.toLong())

        for (segment in ComicTextDetectorCodec.segments(image.width, image.height)) {
            val slice = if (segment.top == 0 && segment.bottom == image.height) image else image.crop(segment)
            val packed = ComicTextDetectorCodec.packInput(slice)

            runCatching {
                OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed.data), shape).use { tensor ->
                    opened.session.run(mapOf("images" to tensor)).use { result ->
                        val blocksTensor = result.get("blk").orElse(null) as? OnnxTensor
                        if (blocksTensor != null) {
                            val blockShape = blocksTensor.info.shape
                            val rows = blockShape[1].toInt()
                            val stride = blockShape[2].toInt()
                            val data = FloatArray(rows * stride)
                            blocksTensor.floatBuffer.rewind()
                            blocksTensor.floatBuffer.get(data)
                            for (proposal in ComicTextDetectorCodec.extractBlocks(
                                blocks = data,
                                count = rows,
                                packed = packed,
                                sourceWidth = slice.width,
                                sourceHeight = slice.height,
                            )) {
                                proposals += proposal.copy(box = proposal.box.translated(segment.left, segment.top))
                            }
                        }

                        // The mask is the only half that can say how far a line is turned, so a
                        // graph that answers with one still contributes its angles.
                        val segTensor = result.get("seg").orElse(null) as? OnnxTensor
                        if (segTensor != null) {
                            val segShape = segTensor.info.shape
                            val outH = segShape[2].toInt()
                            val outW = segShape[3].toInt()
                            val seg = FloatArray(outH * outW)
                            segTensor.floatBuffer.rewind()
                            segTensor.floatBuffer.get(seg)
                            for (proposal in ComicTextDetectorCodec.extractLines(
                                segProb = seg,
                                width = outW,
                                height = outH,
                                packed = packed,
                                sourceWidth = slice.width,
                                sourceHeight = slice.height,
                            )) {
                                proposals += proposal.copy(box = proposal.box.translated(segment.left, segment.top))
                            }
                        }
                    }
                }
            }
        }
        return proposals
    }

    private fun detectComicDetector(
        opened: OnnxAccelerator.ManagedSession,
        image: ArgbImage,
    ): List<TextProposal> {
        val windows = verticalWindows(image.width, image.height, maxWindowHeight = maxOf(image.width, 960))
        val allBoxes = ArrayList<TextProposal>()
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
                                allBoxes += TextProposal(box.translated(win.left, win.top))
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
    ): List<TextProposal> {
        // Windows are kept close to square so the mask is measured at, or near, the page's own
        // resolution: a tall window was shrunk to 0.68x, and a 40 px sound effect loses most of
        // its shape at that size before the model ever sees it.
        val windows = verticalWindows(image.width, image.height, maxWindowHeight = maxOf(image.width, CTD_MAX_WINDOW))
        val inputName = opened.session.inputNames.firstOrNull() ?: "images"
        val allProposals = ArrayList<TextProposal>()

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
                        val found = CtdSegCodec.extractProposals(
                            segProb = seg,
                            width = outW,
                            height = outH,
                            scaleX = outW.toFloat() / slice.width.toFloat(),
                            scaleY = outH.toFloat() / slice.height.toFloat(),
                            sourceWidth = slice.width,
                            sourceHeight = slice.height,
                        )
                        for (proposal in found) {
                            allProposals += proposal.copy(box = proposal.box.translated(win.left, win.top))
                        }
                    }
                }
            }
        }
        return allProposals
    }

    private fun detectTextNet(
        opened: OnnxAccelerator.ManagedSession,
        image: ArgbImage,
    ): List<TextProposal> {
        val tiles = HeatmapRegions.tiles(image.width, image.height)
        if (tiles.isEmpty()) return emptyList()
        val inputName = opened.session.inputNames.first()
        val shape = longArrayOf(1, 3, HeatmapRegions.INPUT.toLong(), HeatmapRegions.INPUT.toLong())
        val proposals = ArrayList<TextProposal>(tiles.size)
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
                proposals += TextProposal(box.translated(tile.left, tile.top))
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
            runCatching { downloadedSession?.close() }
            runCatching { textNetSession?.close() }
            comicDetSession = null
            ctdSegSession = null
            downloadedSession = null
            downloadedKey = null
            textNetSession = null
        }
    }

    companion object {
        const val COMIC_DETECTOR_ASSET = "onnx/comic-detector.onnx"
        const val CTD_SEG_ASSET = "onnx/ctd-seg-1024.onnx"
        const val TEXTNET_ASSET = "textnet.onnx"
        const val DEFAULT_THRESHOLD = 0.72f

        /** Shortest window the segmentation pass uses, so narrow pages are not over-sliced. */
        const val CTD_MAX_WINDOW = 1024
    }
}
