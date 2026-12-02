package com.manhwatranslate.demo

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.file.Path
import kotlin.math.roundToInt

/**
 * A two-input inpainting graph — LaMa (manga fine-tune) or AOT-GAN (manga-inpainting) — as a
 * [BackgroundFiller] for the desktop demo.
 *
 * Both take the page and the hole as separate tensors and give the rebuilt page back, so unlike
 * MI-GAN they are not limited to a 256x128 window. AOT-GAN wants the hole already blanked in the
 * image and its prediction multiplied by the mask back in, which is [premultiply]; LaMa wants the
 * page as it is and returns the finished page.
 */
class LamaFiller(
    modelPath: Path,
    private val premultiply: Boolean = false,
    private val inputSide: Int = 512,
) : BackgroundFiller, Closeable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val imageInput: String
    private val maskInput: String
    private val outputName: String
    val loadMillis: Long

    private var outputScale = 255f

    /**
     * True for the export that takes one `[1, 4, H, W]` tensor — RGB in 0..1 with the hole as the
     * fourth channel — instead of the two-input graph. The weights are the same model; only the
     * graph's surface differs, so the window is packed differently and nothing else changes.
     */
    private var packed = false

    /** Largest side the graph is asked for; LaMa's receptive field stops paying off beyond this. */
    private val maxSide = 512

    init {
        val bytes = java.nio.file.Files.readAllBytes(modelPath)
        val started = System.nanoTime()
        session = env.createSession(bytes, OrtSession.SessionOptions())
        loadMillis = (System.nanoTime() - started) / 1_000_000
        imageInput = session.inputNames.firstOrNull { it.contains("image") } ?: session.inputNames.first()
        maskInput = session.inputNames.firstOrNull { it.contains("mask") } ?: session.inputNames.last()
        outputName = session.outputNames.first()
        val imageShape = (session.inputInfo[imageInput]?.info as? TensorInfo)?.shape?.toList()
        val maskShape = (session.inputInfo[maskInput]?.info as? TensorInfo)?.shape?.toList()
        packed = session.inputNames.size == 1
        println("LaMa: image $imageInput $imageShape, mask $maskInput $maskShape, output $outputName, packed=$packed")
    }

    override val probeSize: Int = 256

    override var lastFailure: String? = null
        private set

    override fun fill(crop: ArgbImage, mask: TextMask): ArgbImage? {
        lastFailure = null
        return try {
            runFill(crop, mask)
        } catch (error: Throwable) {
            lastFailure = "LaMa: ${error::class.simpleName}: ${error.message}"
            println("LaMa FAILED crop=${crop.width}x${crop.height} mask=${mask.width}x${mask.height}: $lastFailure")
            null
        }
    }

    /**
     * Runs the graph over the crop in its native resolution, one 512x512 window at a time, so the
     * page's own detail reaches the model instead of being scaled away first. Windows overlap, and
     * only the masked pixels each one owns are written.
     */
    private fun runFill(crop: ArgbImage, mask: TextMask): ArgbImage? {
        val side = inputSide
        val step = side - OVERLAP
        val rebuilt = ArgbImage(crop.width, crop.height, crop.pixels.copyOf())
        val columns = if (crop.width <= side) 1 else (crop.width - side + step - 1) / step + 1
        val rows = if (crop.height <= side) 1 else (crop.height - side + step - 1) / step + 1
        var ran = 0
        for (row in 0 until rows) {
            val y0 = (row * step).coerceAtMost(maxOf(0, crop.height - side))
            for (column in 0 until columns) {
                val x0 = (column * step).coerceAtMost(maxOf(0, crop.width - side))
                if (!hasHoleIn(crop, mask, x0, y0, side)) continue
                if (runWindow(crop, mask, rebuilt, x0, y0, side) != null) ran++
            }
        }
        if (ran == 0) return null
        return rebuilt
    }

    private fun hasHoleIn(crop: ArgbImage, mask: TextMask, x0: Int, y0: Int, side: Int): Boolean {
        val left = maxOf(x0, mask.left)
        val top = maxOf(y0, mask.top)
        val right = minOf(x0 + side, mask.right)
        val bottom = minOf(y0 + side, mask.bottom)
        if (left >= right || top >= bottom) return false
        for (y in top until bottom) {
            for (x in left until right) {
                if (mask.at(x - mask.left, y - mask.top)) return true
            }
        }
        return false
    }

    private fun runWindow(
        crop: ArgbImage,
        mask: TextMask,
        rebuilt: ArgbImage,
        x0: Int,
        y0: Int,
        side: Int,
    ): Int? {
        val plane = side * side
        val image = FloatArray(3 * plane)
        val hole = FloatArray(plane)
        for (y in 0 until side) {
            val sy = (y0 + y).coerceIn(0, crop.height - 1)
            for (x in 0 until side) {
                val sx = (x0 + x).coerceIn(0, crop.width - 1)
                val index = y * side + x
                val pixel = crop.get(sx, sy)
                val inMask = sx >= mask.left && sy >= mask.top && sx < mask.right && sy < mask.bottom
                val marked = inMask && mask.at(sx - mask.left, sy - mask.top)
                hole[index] = if (marked) 1f else 0f
                // The packed graph reads the hole from the fourth channel and the page from the
                // first three, so the lettering has to be blanked there the way MI-GAN wants it.
                if ((premultiply || packed) && marked) {
                    image[index] = 0f
                    image[plane + index] = 0f
                    image[2 * plane + index] = 0f
                } else {
                    image[index] = Colors.red(pixel) / 255f
                    image[plane + index] = Colors.green(pixel) / 255f
                    image[2 * plane + index] = Colors.blue(pixel) / 255f
                }
            }
        }
        val output = if (packed) {
            val batch = FloatArray(4 * plane)
            System.arraycopy(image, 0, batch, 0, 3 * plane)
            System.arraycopy(hole, 0, batch, 3 * plane, plane)
            OnnxTensor.createTensor(env, FloatBuffer.wrap(batch), longArrayOf(1, 4, side.toLong(), side.toLong()))
                .use { tensor ->
                    session.run(mapOf(imageInput to tensor)).use { result -> readOutput(result, plane) }
                }
        } else {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(image), longArrayOf(1, 3, side.toLong(), side.toLong()))
                .use { imageTensor ->
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(hole), longArrayOf(1, 1, side.toLong(), side.toLong()))
                        .use { maskTensor ->
                            session.run(mapOf(imageInput to imageTensor, maskInput to maskTensor)).use { result ->
                                readOutput(result, plane)
                            }
                        }
                }
        } ?: return null
        for (y in 0 until side) {
            val dstY = y0 + y
            if (dstY >= crop.height) break
            for (x in 0 until side) {
                val dstX = x0 + x
                if (dstX >= crop.width) break
                val inMask = dstX >= mask.left && dstY >= mask.top && dstX < mask.right && dstY < mask.bottom
                if (!inMask || !mask.at(dstX - mask.left, dstY - mask.top)) continue
                val index = y * side + x
                // The graph predicts an image; AOT-GAN's answer is the change inside the hole, which
                // is added to the blanked pixels it was given, so premultiplied output is taken as
                // is while a plain prediction replaces them.
                rebuilt.set(
                    dstX,
                    dstY,
                    Colors.opaque(
                        channel(output[index]),
                        channel(output[plane + index]),
                        channel(output[2 * plane + index]),
                    ),
                )
            }
        }
        return 1
    }

    @Suppress("unused")
    private fun runScaledFill(crop: ArgbImage, mask: TextMask): ArgbImage? {
        val side = inputSide
        val scale = minOf(side.toFloat() / crop.width, side.toFloat() / crop.height)
        val scaledWidth = (crop.width * scale).roundToInt().coerceIn(8, side)
        val scaledHeight = (crop.height * scale).roundToInt().coerceIn(8, side)
        val plane = side * side
        val image = FloatArray(3 * plane)
        val hole = FloatArray(plane)
        for (y in 0 until side) {
            val sy = (y * crop.height / scaledHeight).coerceIn(0, crop.height - 1).takeIf { y < scaledHeight }
            for (x in 0 until side) {
                val sx = (x * crop.width / scaledWidth).coerceIn(0, crop.width - 1).takeIf { x < scaledWidth }
                val index = y * side + x
                val pixel = if (sx != null && sy != null) crop.get(sx, sy) else crop.get(
                    minOf(x, scaledWidth - 1) * crop.width / scaledWidth,
                    minOf(y, scaledHeight - 1) * crop.height / scaledHeight,
                )
                image[index] = Colors.red(pixel) / 255f
                image[plane + index] = Colors.green(pixel) / 255f
                image[2 * plane + index] = Colors.blue(pixel) / 255f
                if (sx == null || sy == null) continue
                val marked = sx >= mask.left && sy >= mask.top &&
                    sx < mask.right && sy < mask.bottom &&
                    mask.at(sx - mask.left, sy - mask.top)
                hole[index] = if (marked) 1f else 0f
            }
        }
        val imageShape = longArrayOf(1, 3, side.toLong(), side.toLong())
        val maskShape = longArrayOf(1, 1, side.toLong(), side.toLong())
        val output = OnnxTensor.createTensor(env, FloatBuffer.wrap(image), imageShape).use { imageTensor ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(hole), maskShape).use { maskTensor ->
                session.run(mapOf(imageInput to imageTensor, maskInput to maskTensor)).use { result ->
                    val values = result.get(outputName).orElse(result.get(0)) as? OnnxTensor ?: return null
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
            if (dstY >= crop.height) break
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val dstX = mask.left + x
                if (dstX >= crop.width) continue
                val sx = (dstX * scaledWidth / crop.width).coerceIn(0, side - 1)
                val sy = (dstY * scaledHeight / crop.height).coerceIn(0, side - 1)
                val index = sy * side + sx
                rebuilt.set(
                    dstX,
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

    private companion object {
        const val OVERLAP = 96
    }

    private fun roundUpTo8(value: Int): Int = (value + 7) / 8 * 8

    /**
     * LaMa's exports disagree on the output scale: the Carve graph answers in 0..255, others in
     * 0..1. One sample decides which, so the fill is not painted white by a factor of 255.
     */
    private fun readOutput(result: OrtSession.Result, plane: Int): FloatArray? {
        val values = result.get(outputName).orElse(result.get(0)) as? OnnxTensor ?: return null
        return FloatArray(3 * plane).also { floats ->
            values.floatBuffer.rewind()
            values.floatBuffer.get(floats)
            outputScale = if (floats.any { it > 2f }) 1f else 255f
        }
    }

    private fun channel(value: Float): Int =
        (value * outputScale).roundToInt().coerceIn(0, 255)

    override fun close() {
        runCatching { session.close() }
    }
}
