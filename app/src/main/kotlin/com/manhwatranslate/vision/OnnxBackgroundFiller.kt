package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import android.content.Context
import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.erase.InpaintModel
import com.manhwatranslate.core.erase.MiganBackgroundFiller
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.scan.MiganCodec
import java.io.Closeable
import java.nio.FloatBuffer
import java.util.Arrays

/**
 * Bundled on-device neural background inpainter running directly inside the app via [OnnxAccelerator]:
 * - Primary: `assets/inpaint/migan-core-fp16.onnx` (Picsart MI-GAN `[1, 4, 128, 256]`)
 * - Fallback: `assets/fillnet.onnx` (7-channel inpainter)
 */
class OnnxBackgroundFiller(
    context: Context,
    private val accelerator: OnnxAccelerator,
) : BackgroundFiller, Closeable {

    private val assets = context.applicationContext.assets
    private val lock = Any()

    private var miganSession: OnnxAccelerator.ManagedSession? = null
    private var miganFailed = false
    private var fillNetSession: OnnxAccelerator.ManagedSession? = null

    override var lastFailure: String? = null
        private set

    override var lastTiles: Int = 0
        private set

    private val miganFiller = MiganBackgroundFiller(
        model = object : InpaintModel {
            override val inputWidth: Int = MiganCodec.MODEL_WIDTH
            override val inputHeight: Int = MiganCodec.MODEL_HEIGHT

            override fun run(input: FloatArray): FloatArray? {
                val opened = ensureMiganSession() ?: return null
                return runMiganWindow(opened, input)
            }
        },
    )

    private fun ensureMiganSession(): OnnxAccelerator.ManagedSession? {
        if (miganFailed) return null
        val current = miganSession
        if (current != null && current.modeAtCreation == accelerator.mode) return current
        current?.let { runCatching { it.close() } }
        return runCatching {
            val bytes = assets.open(MIGAN_ASSET).use { it.readBytes() }
            accelerator.openFromBytes(
                modelName = "Inpaint (MI-GAN)",
                bytes = bytes,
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
            lastFailure = null
            lastTiles = 0
            if (ensureMiganSession() != null) {
                val filled = runCatching { miganFiller.fill(crop, mask) }
                    .onFailure { error -> lastFailure = error.message ?: error.javaClass.simpleName }
                    .getOrNull()
                if (filled != null) {
                    lastTiles = miganFiller.lastTiles
                    lastFailure = null
                    return filled
                }
                lastFailure = lastFailure ?: miganFiller.lastFailure
            } else {
                lastFailure = "MI-GAN model unavailable"
            }
            ensureFillNetSession()?.let { fillNet ->
                return runCatching { fillWithFillNet(fillNet, crop, mask) }
                    .onFailure { error -> lastFailure = error.message ?: error.javaClass.simpleName }
                    .getOrNull()
                    ?.also {
                        lastFailure = null
                        lastTiles = 1
                    }
            }
        }
        return null
    }

    private fun runMiganWindow(
        opened: OnnxAccelerator.ManagedSession,
        packed: FloatArray,
    ): FloatArray? {
        val inputName = opened.session.inputNames.firstOrNull() ?: "222"
        val shape = longArrayOf(1L, 4L, MiganCodec.MODEL_HEIGHT.toLong(), MiganCodec.MODEL_WIDTH.toLong())
        val outputSize = 3 * MiganCodec.MODEL_WIDTH * MiganCodec.MODEL_HEIGHT

        return runCatching {
            OnnxTensor.createTensor(accelerator.env, FloatBuffer.wrap(packed), shape).use { tensor ->
                opened.session.run(mapOf(inputName to tensor)).use { result ->
                    val values = result[0] as? OnnxTensor ?: return null
                    if (values.floatBuffer.remaining() < outputSize) return null
                    FloatArray(outputSize).also { floats ->
                        values.floatBuffer.rewind()
                        values.floatBuffer.get(floats)
                    }
                }
            }
        }.getOrNull()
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
