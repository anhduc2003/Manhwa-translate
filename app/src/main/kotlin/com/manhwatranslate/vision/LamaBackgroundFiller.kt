package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.TensorInfo
import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking

/**
 * The optional LaMa manga inpainter, fetched instead of shipped.
 *
 * The graph is a fixed `[1,4,512,512]` tensor: three channels of page and a fourth mask. A region
 * is scaled into that square, the masked pixels are zeroed, and the network's answer is read back
 * at the same mapped coordinates. LaMa rebuilds the whole lettering box, outline included, so the
 * eraser hands it the region's line boxes rather than the tighter glyph mask; the MI-GAN fallback
 * keeps the tighter mask.
 */
class LamaBackgroundFiller(
    private val accelerator: OnnxAccelerator,
    private val models: OptionalModelStore? = null,
    private val fallback: BackgroundFiller? = null,
) : BackgroundFiller, Closeable {

    private val lock = Any()
    private var session: OnnxAccelerator.ManagedSession? = null
    private var failed = false
    private var outputScale = 1f

    // The graph ships in the APK. It is unpacked to app files once, on demand, so the 104 MB model
    // is opened from a file instead of a second 104 MB byte array on the Java heap.
    private fun hasModel(): Boolean = models?.available(OptionalModelStore.Model.LAMA) == true

    private fun ensureSession(): OnnxAccelerator.ManagedSession? {
        if (failed) return null
        val store = models ?: return null
        val current = session
        if (current != null && current.modeAtCreation == accelerator.mode) return current
        val file = store.cached(OptionalModelStore.Model.LAMA) ?: run {
            if (!store.bundled(OptionalModelStore.Model.LAMA)) return null
            runBlocking { store.ensure(OptionalModelStore.Model.LAMA) }
        } ?: return null
        current?.let { runCatching { it.close() } }
        session = null
        return runCatching {
            accelerator.openFromFile(
                modelName = "Inpaint (LaMa)",
                filePath = file.absolutePath,
                preferGpuForAuto = false,
            ).also { session = it }
        }.getOrElse {
            failed = true
            null
        }
    }

    override val prefersFullLetteringMask: Boolean
        get() = hasModel()

    override val budgetMillis: Long
        get() = if (hasModel()) 5_000L else fallback?.budgetMillis ?: 600L

    override var lastFailure: String? = null
        private set

    override var lastTiles: Int = 0
        private set

    override fun fill(crop: ArgbImage, mask: TextMask): ArgbImage? {
        lastFailure = null
        lastTiles = 0
        synchronized(lock) {
            val opened = ensureSession()
            if (opened == null) return fallback?.fill(crop, mask)
            return runCatching { fillWithLama(opened, crop, mask) }
                .getOrElse { error ->
                    lastFailure = "LaMa: ${error::class.simpleName}: ${error.message}"
                    fallback?.fill(crop, mask)
                }
        }
    }

    private fun fillWithLama(
        opened: OnnxAccelerator.ManagedSession,
        crop: ArgbImage,
        mask: TextMask,
    ): ArgbImage? {
        val inputName = opened.session.inputNames.firstOrNull() ?: return null
        val shape = (opened.session.inputInfo[inputName]?.info as? TensorInfo)?.shape ?: return null
        if (shape.size != 4 || shape[1] != 4L) return null
        val side = shape[2].toInt()
        val width = shape[3].toInt()
        if (side <= 0 || width <= 0) return null
        val plane = side * width
        // A region that fits in one window keeps native pixels, exactly like the desktop harness:
        // upscaling a bubble to fill the square softens the lettering halo and the art around it.
        // Only a region larger than 512 is scaled down to fit.
        val scale = if (crop.width <= width && crop.height <= side) {
            1f
        } else {
            minOf(width.toFloat() / crop.width, side.toFloat() / crop.height)
        }
        val targetWidth = (crop.width * scale).roundToInt().coerceIn(1, width)
        val targetHeight = (crop.height * scale).roundToInt().coerceIn(1, side)
        val offsetX = if (scale == 1f) 0 else (width - targetWidth) / 2
        val offsetY = if (scale == 1f) 0 else (side - targetHeight) / 2

        val image = FloatArray(3 * plane)
        val hole = FloatArray(plane)
        for (y in 0 until side) {
            val sy = ((y - offsetY) / scale).toInt().coerceIn(0, crop.height - 1)
            val inY = y in offsetY until offsetY + targetHeight
            for (x in 0 until width) {
                val sx = ((x - offsetX) / scale).toInt().coerceIn(0, crop.width - 1)
                val index = y * width + x
                val pixel = crop.get(sx, sy)
                image[index] = Colors.red(pixel) / 255f
                image[plane + index] = Colors.green(pixel) / 255f
                image[2 * plane + index] = Colors.blue(pixel) / 255f
                if (!inY || x !in offsetX until offsetX + targetWidth) continue
                // A downscaled window can hide a thin stroke between two target pixels. Mark the
                // whole source cell, not only its nearest sample, so no part of the lettering is
                // left to be reproduced as itself.
                val sx0 = (x - offsetX) / scale
                val sx1 = ((x + 1 - offsetX) / scale).coerceAtLeast(sx0 + 0.01f)
                val sy0 = (y - offsetY) / scale
                val sy1 = ((y + 1 - offsetY) / scale).coerceAtLeast(sy0 + 0.01f)
                var marked = false
                var yy = sy0.toInt().coerceIn(0, crop.height - 1)
                while (yy < sy1.toInt().coerceAtMost(crop.height) && !marked) {
                    var xx = sx0.toInt().coerceIn(0, crop.width - 1)
                    while (xx < sx1.toInt().coerceAtMost(crop.width)) {
                        if (mask.at(xx, yy)) {
                            marked = true
                            break
                        }
                        xx++
                    }
                    yy++
                }
                if (!marked) continue
                hole[index] = 1f
                image[index] = 0f
                image[plane + index] = 0f
                image[2 * plane + index] = 0f
            }
        }

        val batch = FloatArray(4 * plane)
        System.arraycopy(image, 0, batch, 0, 3 * plane)
        System.arraycopy(hole, 0, batch, 3 * plane, plane)
        val output = OnnxTensor.createTensor(
            accelerator.env,
            FloatBuffer.wrap(batch),
            longArrayOf(1, 4, side.toLong(), width.toLong()),
        ).use { tensor ->
            opened.session.run(mapOf(inputName to tensor)).use { result ->
                val values = result[0] as? OnnxTensor ?: return null
                FloatArray(3 * plane).also { floats ->
                    values.floatBuffer.rewind()
                    values.floatBuffer.get(floats)
                }
            }
        } ?: return null

        // LaMa exports differ in range: some graphs answer 0..1, others 0..255. A value above 2
        // can only be on the 0..255 scale, so it is used as is; everything else is scaled up.
        if (output.any { it > 2f }) outputScale = 1f else outputScale = 255f
        val rebuilt = ArgbImage(crop.width, crop.height, crop.pixels.copyOf())
        for (y in 0 until mask.height) {
            val dstY = mask.top + y
            if (dstY >= crop.height) break
            val targetY = offsetY + dstY * scale
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val dstX = mask.left + x
                if (dstX >= crop.width) continue
                val targetX = offsetX + dstX * scale
                rebuilt.set(
                    dstX,
                    dstY,
                    Colors.opaque(
                        channel(sample(output, 0, targetX, targetY, width, side)),
                        channel(sample(output, plane, targetX, targetY, width, side)),
                        channel(sample(output, 2 * plane, targetX, targetY, width, side)),
                    ),
                )
            }
        }
        lastTiles = 1
        return rebuilt
    }

    /** Bilinear read of one output plane, so a scaled answer does not arrive as square pixels. */
    private fun sample(
        output: FloatArray,
        offset: Int,
        x: Float,
        y: Float,
        width: Int,
        height: Int,
    ): Float {
        val fx = x.coerceIn(0f, (width - 1).toFloat())
        val fy = y.coerceIn(0f, (height - 1).toFloat())
        val x0 = fx.toInt().coerceAtMost(width - 1)
        val y0 = fy.toInt().coerceAtMost(height - 1)
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val wx = fx - x0
        val wy = fy - y0
        fun at(px: Int, py: Int): Float = output[offset + py * width + px]
        val top = at(x0, y0) + (at(x1, y0) - at(x0, y0)) * wx
        val bottom = at(x0, y1) + (at(x1, y1) - at(x0, y1)) * wx
        return top + (bottom - top) * wy
    }

    private fun channel(value: Float): Int =
        (value * outputScale).roundToInt().coerceIn(0, 255)

    override fun close() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
        }
    }
}
