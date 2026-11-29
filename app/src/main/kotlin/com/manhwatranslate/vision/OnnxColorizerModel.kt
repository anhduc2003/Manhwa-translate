package com.manhwatranslate.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.manhwatranslate.core.colorize.ColorFieldModel
import java.io.File
import java.nio.FloatBuffer

/**
 * The colorization graph, as [ColorFieldModel] sees it.
 *
 * Only the graph lives here: what the page is scaled to, how its luminance is kept and how much
 * colour is applied are decided in `core/colorize`, so the demo harness and the app run the same
 * stage and the same tests cover both.
 *
 * The graph takes the page twice — at working size, and as a small overview that carries the page's
 * overall composition — and answers with colour for the working size.
 */
class OnnxColorizerModel(
    modelFile: File,
    private val environment: OrtEnvironment = OrtEnvironment.getEnvironment(),
    private val threads: Int = 2,
) : ColorFieldModel, AutoCloseable {

    private val session: OrtSession
    private val oversize: Int

    init {
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        session = environment.createSession(modelFile.absolutePath, options)
        val names = session.inputNames.toList()
        require(names.size >= 2) { "expected a two-input colorization graph, got $names" }
        val smallShape = (session.inputInfo.getValue(names[1]).info as ai.onnxruntime.TensorInfo).shape
        oversize = if (smallShape.size == 4 && smallShape[2] > 0) smallShape[2].toInt() else OVERSIZE
    }

    override fun colorize(luma: FloatArray, width: Int, height: Int): FloatArray? {
        val plane = width * height
        if (plane == 0 || luma.size < plane) return null
        val names = session.inputNames.toList()
        var gray: OnnxTensor? = null
        var small: OnnxTensor? = null
        var result: ai.onnxruntime.OrtSession.Result? = null
        return try {
            gray = OnnxTensor.createTensor(
                environment,
                FloatBuffer.wrap(luma.copyOf(plane)),
                longArrayOf(1, 1, height.toLong(), width.toLong()),
            )
            val overview = FloatArray(oversize * oversize)
            for (y in 0 until oversize) {
                val sourceY = (y.toFloat() / oversize * height).toInt().coerceIn(0, height - 1)
                for (x in 0 until oversize) {
                    val sourceX = (x.toFloat() / oversize * width).toInt().coerceIn(0, width - 1)
                    overview[y * oversize + x] = luma[sourceY * width + sourceX]
                }
            }
            small = OnnxTensor.createTensor(
                environment,
                FloatBuffer.wrap(overview),
                longArrayOf(1, 1, oversize.toLong(), oversize.toLong()),
            )
            result = session.run(mapOf(names[0] to gray, names[1] to small))
            val output = result[0] as? OnnxTensor ?: return null
            val flat = FloatArray(3 * plane)
            val buffer = output.floatBuffer
            if (buffer.remaining() < 3 * plane) return null
            buffer.get(flat)
            flat
        } catch (_: Throwable) {
            null
        } finally {
            result?.close()
            gray?.close()
            small?.close()
        }
    }

    override fun close() {
        session.close()
    }

    private companion object {
        /** The graph's own overview size, used when the graph leaves it dynamic. */
        const val OVERSIZE = 256
    }
}
