package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import android.content.Context
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.scan.HeatmapRegions
import com.manhwatranslate.core.scan.TextDetector
import java.io.Closeable
import java.nio.FloatBuffer

/**
 * Bundled on-device lettering heatmap detector (`textnet.onnx`). Runs across overlapping 384x384
 * tiles via [OnnxAccelerator] (NNAPI GPU/NPU when available, XNNPACK SIMD CPU fallback) so the
 * pipeline catches slanted, stylized, or small text dropped by a page-wide OCR pass.
 */
class OnnxTextDetector(
    context: Context,
    private val accelerator: OnnxAccelerator,
    private val threshold: Float = DEFAULT_THRESHOLD,
) : TextDetector, Closeable {

    private val assets = context.applicationContext.assets
    private val lock = Any()

    private var managed: OnnxAccelerator.ManagedSession? = null
    private var cachedInputName: String? = null
    private val inputBuffer = FloatArray(3 * HeatmapRegions.INPUT * HeatmapRegions.INPUT)

    private fun ensureSession(): Pair<OnnxAccelerator.ManagedSession, String> {
        val current = managed
        if (current != null && current.modeAtCreation == accelerator.mode) {
            return current to cachedInputName!!
        }
        current?.let { runCatching { it.close() } }
        val bytes = assets.open(MODEL_ASSET).use { it.readBytes() }
        val opened = accelerator.openFromBytes(
            modelName = "Detection (TextNet)",
            bytes = bytes,
            preferGpuForAuto = true,
        )
        val inputName = opened.session.inputNames.first()
        managed = opened
        cachedInputName = inputName
        return opened to inputName
    }

    override fun detect(image: ArgbImage): List<RectI> {
        val tiles = HeatmapRegions.tiles(image.width, image.height)
        if (tiles.isEmpty()) return emptyList()
        val proposals = ArrayList<RectI>(tiles.size)
        synchronized(lock) {
            val (opened, inputName) = ensureSession()
            val shape = longArrayOf(1, 3, HeatmapRegions.INPUT.toLong(), HeatmapRegions.INPUT.toLong())
            for (tile in tiles) {
                HeatmapRegions.writeInput(image, tile, inputBuffer)
                val logits = OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(inputBuffer), shape).use { tensor ->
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
        }
        return HeatmapRegions.mergeOverlapping(proposals)
    }

    override fun close() {
        synchronized(lock) {
            runCatching { managed?.close() }
            managed = null
            cachedInputName = null
        }
    }

    companion object {
        const val MODEL_ASSET = "textnet.onnx"
        const val DEFAULT_THRESHOLD = 0.72f
    }
}
