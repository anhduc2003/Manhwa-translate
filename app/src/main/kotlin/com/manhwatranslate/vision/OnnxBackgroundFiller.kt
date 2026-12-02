package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import android.content.Context
import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.scan.MiganCodec
import java.io.Closeable
import java.nio.FloatBuffer
import java.util.Arrays

/**
 * On-device neural background inpainter running directly inside the app via [OnnxAccelerator]:
 * - Primary: MI-GAN `[1, 4, 128, 256]`, fetched once by [OptionalModelStore] rather than shipped
 * - Fallback: `assets/fillnet.onnx` (7-channel inpainter), which answers every page until it lands
 */
class OnnxBackgroundFiller(
    context: Context,
    private val accelerator: OnnxAccelerator,
    /** Where the graph this build no longer carries comes from; null keeps it to the assets. */
    private val models: OptionalModelStore? = null,
) : BackgroundFiller, Closeable {

    private val assets = context.applicationContext.assets
    private val lock = Any()

    private var miganSession: OnnxAccelerator.ManagedSession? = null
    private var miganFailed = false
    private var fillNetSession: OnnxAccelerator.ManagedSession? = null

    private fun ensureMiganSession(): OnnxAccelerator.ManagedSession? {
        if (miganFailed) return null
        val current = miganSession
        if (current != null && current.modeAtCreation == accelerator.mode) return current
        // No graph yet is not a failure: the fetch may still be running, and the next page retries.
        val graph = models?.bytes(OptionalModelStore.Model.MIGAN)
            ?: runCatching { assets.open(MIGAN_ASSET).use { it.readBytes() } }.getOrNull()
            ?: return null
        current?.let { runCatching { it.close() } }
        miganSession = null
        return runCatching {
            accelerator.openFromBytes(
                modelName = "Inpaint (MI-GAN)",
                bytes = graph,
                preferGpuForAuto = false,
            ).also { miganSession = it }
        }.getOrElse {
            miganFailed = true
            null
        }
    }

    private fun ensureFillNetSession(): OnnxAccelerator.ManagedSession? {
        val current = fillNetSession
        if (current != null && current.modeAtCreation == accelerator.mode) return current
        current?.let { runCatching { it.close() } }
        return runCatching {
            val bytes = assets.open(FILLNET_ASSET).use { it.readBytes() }
            accelerator.openFromBytes(
                modelName = "Inpaint (FillNet)",
                bytes = bytes,
                preferGpuForAuto = false,
            ).also { fillNetSession = it }
        }.getOrNull()
    }

    override fun fill(crop: ArgbImage, mask: TextMask): ArgbImage? {
        val width = crop.width
        val height = crop.height
        if (width <= 0 || height <= 0) return null

        synchronized(lock) {
            ensureMiganSession()?.let { migan ->
                runCatching { fillWithMigan(migan, crop, mask) }
                    .getOrNull()
                    ?.let { return it }
            }
            ensureFillNetSession()?.let { fillNet ->
                return fillWithFillNet(fillNet, crop, mask)
            }
        }
        return null
    }

    private fun fillWithMigan(
        opened: OnnxAccelerator.ManagedSession,
        crop: ArgbImage,
        mask: TextMask,
    ): ArgbImage? {
        val rotate90 = crop.height > crop.width * 1.35f
        val packed = MiganCodec.packInput(crop, mask, rotate90 = rotate90)
        val inputName = opened.session.inputNames.firstOrNull() ?: "222"
        val shape = longArrayOf(1L, 4L, MiganCodec.MODEL_HEIGHT.toLong(), MiganCodec.MODEL_WIDTH.toLong())
        val outputSize = 3 * MiganCodec.MODEL_WIDTH * MiganCodec.MODEL_HEIGHT

        val rawOut = OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed), shape).use { tensor ->
            opened.session.run(mapOf(inputName to tensor)).use { result ->
                val values = result[0] as? OnnxTensor ?: return null
                if (values.floatBuffer.remaining() < outputSize) return null
                FloatArray(outputSize).also { floats ->
                    values.floatBuffer.rewind()
                    values.floatBuffer.get(floats)
                }
            }
        }
        return MiganCodec.unpackOutput(rawOut, crop, mask, rotate90 = rotate90)
    }

    private fun fillWithFillNet(
        opened: OnnxAccelerator.ManagedSession,
        crop: ArgbImage,
        mask: TextMask,
    ): ArgbImage? {
        val width = crop.width
        val height = crop.height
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
        val inputName = opened.session.inputNames.first()
        val output = OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(input), shape).use { tensor ->
            opened.session.run(mapOf(inputName to tensor)).use { result ->
                val values = result[0] as? OnnxTensor ?: return null
                FloatArray(3 * plane).also { floats ->
                    values.floatBuffer.rewind()
                    values.floatBuffer.get(floats)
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
            runCatching { miganSession?.close() }
            runCatching { fillNetSession?.close() }
            miganSession = null
            fillNetSession = null
            miganFailed = false
        }
    }

    companion object {
        const val MIGAN_ASSET = "inpaint/migan-core-fp16.onnx"
        const val FILLNET_ASSET = "fillnet.onnx"
        const val PADDING = 4
        const val INPUT_CHANNELS = 7
    }
}
