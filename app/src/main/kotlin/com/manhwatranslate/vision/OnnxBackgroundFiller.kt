package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import android.content.Context
import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import java.io.Closeable
import java.nio.FloatBuffer
import java.util.Arrays

/**
 * Bundled on-device neural background inpainter (`fillnet.onnx`). Evaluates a 7-channel input
 * (RGB with masked hole zeroed, binary mask, and 3 estimated paper-colour planes) padded to a
 * multiple of 4 pixels and accelerated via [OnnxAccelerator].
 */
class OnnxBackgroundFiller(
    context: Context,
    private val accelerator: OnnxAccelerator,
) : BackgroundFiller, Closeable {

    private val assets = context.applicationContext.assets
    private val lock = Any()

    private var managed: OnnxAccelerator.ManagedSession? = null
    private var cachedInputName: String? = null

    private fun ensureSession(): Pair<OnnxAccelerator.ManagedSession, String> {
        val current = managed
        if (current != null && current.modeAtCreation == accelerator.mode) {
            return current to cachedInputName!!
        }
        current?.let { runCatching { it.close() } }
        val bytes = assets.open(MODEL_ASSET).use { it.readBytes() }
        // Dynamic spatial dimensions run fastest and most reliably on XNNPACK in AUTO mode,
        // while GPU_NNAPI mode still opts into NNAPI when explicitly requested by the user.
        val opened = accelerator.openFromBytes(
            modelName = "Inpaint (FillNet)",
            bytes = bytes,
            preferGpuForAuto = false,
        )
        val inputName = opened.session.inputNames.first()
        managed = opened
        cachedInputName = inputName
        return opened to inputName
    }

    override fun fill(crop: ArgbImage, mask: TextMask): ArgbImage? {
        val width = crop.width
        val height = crop.height
        if (width <= 0 || height <= 0) return null
        val paddedWidth = width + (-width).mod(PADDING)
        val paddedHeight = height + (-height).mod(PADDING)
        val plane = paddedWidth * paddedHeight
        val input = FloatArray(INPUT_CHANNELS * plane)

        for (y in 0 until height) {
            val rowOffset = y * paddedWidth
            val cropOffset = y * width
            for (x in 0 until width) {
                val marked = x >= mask.left && y >= mask.top && x < mask.right && y < mask.bottom &&
                    mask.at(x - mask.left, y - mask.top)
                val index = rowOffset + x
                if (!marked) {
                    val pixel = crop.pixels[cropOffset + x]
                    input[index] = ((pixel shr 16) and 0xFF) / 255f
                    input[plane + index] = ((pixel shr 8) and 0xFF) / 255f
                    input[2 * plane + index] = (pixel and 0xFF) / 255f
                }
                input[3 * plane + index] = if (marked) 1f else 0f
            }
        }

        val paper = mask.backgroundArgb
        Arrays.fill(input, 4 * plane, 5 * plane, ((paper shr 16) and 0xFF) / 255f)
        Arrays.fill(input, 5 * plane, 6 * plane, ((paper shr 8) and 0xFF) / 255f)
        Arrays.fill(input, 6 * plane, 7 * plane, (paper and 0xFF) / 255f)

        val shape = longArrayOf(1, INPUT_CHANNELS.toLong(), paddedHeight.toLong(), paddedWidth.toLong())
        val output = synchronized(lock) {
            val (opened, inputName) = ensureSession()
            OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(input), shape).use { tensor ->
                opened.session.run(mapOf(inputName to tensor)).use { result ->
                    val values = result[0] as? OnnxTensor ?: return null
                    FloatArray(3 * plane).also { floats ->
                        values.floatBuffer.rewind()
                        values.floatBuffer.get(floats)
                    }
                }
            }
        }

        val rebuilt = ArgbImage(crop.width, crop.height, crop.pixels.copyOf())
        for (y in 0 until mask.height) {
            val dstY = mask.top + y
            val rowBase = dstY * paddedWidth + mask.left
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val index = rowBase + x
                rebuilt.set(
                    mask.left + x,
                    dstY,
                    Colors.opaque(
                        channel(output[index]),
                        channel(output[plane + index]),
                        channel(output[2 * plane + index]),
                    ),
                )
            }
        }
        return rebuilt
    }

    private fun channel(value: Float): Int = (value * 255f).toInt().coerceIn(0, 255)

    override fun close() {
        synchronized(lock) {
            runCatching { managed?.close() }
            managed = null
            cachedInputName = null
        }
    }

    companion object {
        const val MODEL_ASSET = "fillnet.onnx"
        const val PADDING = 4
        const val INPUT_CHANNELS = 7
    }
}
