package com.manhwatranslate.demo

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.manhwatranslate.core.erase.InpaintModel
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.file.Path

/**
 * The bundled MI-GAN network running on the desktop ONNX Runtime.
 *
 * This exists so the model path is measured instead of assumed: it is the same graph, the same
 * tensor packing and the same tiling the app uses through its Android adapter, so a number
 * produced here is a number about the shipped model. It lives in the demo module and is never a
 * dependency of the app.
 */
class DesktopInpaintModel(modelPath: Path) : InpaintModel, Closeable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String
    private val outputName: String
    override val inputWidth: Int
    override val inputHeight: Int

    /** Time spent loading the graph, so a report can separate load from inference. */
    val loadMillis: Long

    init {
        val bytes = java.nio.file.Files.readAllBytes(modelPath)
        val started = System.nanoTime()
        session = env.createSession(bytes, OrtSession.SessionOptions())
        loadMillis = (System.nanoTime() - started) / 1_000_000
        inputName = session.inputNames.first()
        outputName = session.outputNames.first()
        val shape = (session.inputInfo[inputName]?.info as? ai.onnxruntime.TensorInfo)?.shape
            ?: error("model input $inputName is not a tensor")
        require(shape.size == 4 && shape[0] <= 1 && shape[1] == 4L) { "unexpected input shape ${shape.toList()}" }
        inputHeight = shape[2].toInt()
        inputWidth = shape[3].toInt()
    }

    override fun run(input: FloatArray): FloatArray? {
        val expected = 4 * inputWidth * inputHeight
        if (input.size != expected) error("input had ${input.size} values, expected $expected")
        val shape = longArrayOf(1, 4, inputHeight.toLong(), inputWidth.toLong())
        val outputSize = 3 * inputWidth * inputHeight
        return try {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { result ->
                    val values = result.get(outputName).orElse(result.get(0)) as? OnnxTensor ?: return null
                    FloatArray(outputSize).also { floats ->
                        values.floatBuffer.rewind()
                        values.floatBuffer.get(floats)
                    }
                }
            }
        } catch (error: Exception) {
            println("  ! model run failed: ${error.message?.lineSequence()?.firstOrNull()}")
            null
        }
    }

    override fun close() {
        session.close()
    }
}
