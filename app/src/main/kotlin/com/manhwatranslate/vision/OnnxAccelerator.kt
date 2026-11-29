package com.manhwatranslate.vision

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.manhwatranslate.core.model.AccelerationMode
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages ONNX Runtime hardware acceleration (NNAPI GPU/NPU + XNNPACK SIMD + multi-threaded CPU)
 * across bundled and downloaded models with safe automatic fallback when an EP rejects dynamic
 * tensor shapes or custom operators.
 */
class OnnxAccelerator(
    initialMode: AccelerationMode = AccelerationMode.AUTO,
) {
    @Volatile
    var mode: AccelerationMode = initialMode

    data class ManagedSession(
        val session: OrtSession,
        val backend: String,
        val modeAtCreation: AccelerationMode,
    ) : AutoCloseable {
        override fun close() {
            session.close()
        }
    }

    val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    private val activeBackends = ConcurrentHashMap<String, String>()

    fun statusSummary(): String {
        if (activeBackends.isEmpty()) {
            return "${mode.label} • Sẵn sàng (${cpuThreadCount()} luồng CPU)"
        }
        val details = activeBackends.entries
            .sortedBy { it.key }
            .joinToString(" | ") { (name, backend) -> "$name: $backend" }
        return details
    }

    fun openFromBytes(
        modelName: String,
        bytes: ByteArray,
        preferGpuForAuto: Boolean,
    ): ManagedSession = openInternal(
        modelName = modelName,
        preferGpuForAuto = preferGpuForAuto,
    ) { options ->
        env.createSession(bytes, options)
    }

    fun openFromFile(
        modelName: String,
        filePath: String,
        preferGpuForAuto: Boolean,
    ): ManagedSession = openInternal(
        modelName = modelName,
        preferGpuForAuto = preferGpuForAuto,
    ) { options ->
        env.createSession(filePath, options)
    }

    private fun openInternal(
        modelName: String,
        preferGpuForAuto: Boolean,
        creator: (OrtSession.SessionOptions) -> OrtSession,
    ): ManagedSession {
        val currentMode = mode
        val threads = cpuThreadCount()
        val tryNnapi = when (currentMode) {
            AccelerationMode.GPU_NNAPI -> true
            AccelerationMode.AUTO -> preferGpuForAuto
            AccelerationMode.CPU_FAST -> false
        }

        if (tryNnapi) {
            create(modelName, currentMode, "NNAPI (GPU/NPU)", creator) {
                baseOptions(threads).apply { addNnapi() }
            }?.let { return it }
        }

        create(modelName, currentMode, "XNNPACK (CPU ${threads}T)", creator) {
            baseOptions(threads).apply { addXnnpack(mapOf("intra_op_num_threads" to threads.toString())) }
        }?.let { return it }

        // The last rung: whatever the CPU runtime says about this model is what the caller needs to
        // hear, so its failure is not swallowed.
        return requireNotNull(
            create(modelName, currentMode, "CPU (${threads}T)", creator, rethrow = true) {
                baseOptions(threads)
            },
        )
    }

    /**
     * One rung of the acceleration ladder: null when the execution provider refuses this model, so
     * the next rung is tried. Session options hold native state, so they are closed either way —
     * a model that walks down all three would otherwise leave two sets behind on every open.
     */
    private fun create(
        modelName: String,
        currentMode: AccelerationMode,
        label: String,
        creator: (OrtSession.SessionOptions) -> OrtSession,
        rethrow: Boolean = false,
        options: () -> OrtSession.SessionOptions,
    ): ManagedSession? {
        val built = options()
        val session = try {
            creator(built)
        } catch (error: Throwable) {
            if (rethrow) throw error
            return null
        } finally {
            runCatching { built.close() }
        }
        activeBackends[modelName] = label
        return ManagedSession(session, label, currentMode)
    }

    private fun baseOptions(threads: Int): OrtSession.SessionOptions =
        OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
        }

    private fun cpuThreadCount(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return when {
            cores >= 8 -> 4
            cores >= 4 -> 3
            else -> 2
        }
    }
}