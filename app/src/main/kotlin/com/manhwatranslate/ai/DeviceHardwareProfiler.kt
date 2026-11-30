package com.manhwatranslate.ai

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import java.io.File

/**
 * Inspects Android SoC CPU big.LITTLE topology, SIMD extensions, and Vulkan GPU availability so
 * on-device GGUF (`llama.cpp`) and ONNX Runtime workloads run on fast cores with maximum memory
 * bandwidth and low latency.
 */
data class DeviceHardwareProfile(
    val totalCores: Int,
    val performanceCoreIndices: List<Int>,
    val cpuMaskHex: String?,
    val recommendedThreads: Int,
    val hasArmDotProd: Boolean,
    val hasFp16: Boolean,
    val hasVulkanGpu: Boolean,
    val primaryAbi: String,
    val canRunOnDeviceGpuLayers: Boolean,
) {
    fun summary(): String {
        val simd = buildList {
            add(primaryAbi)
            if (hasArmDotProd) add("dotprod")
            if (hasFp16) add("fp16")
        }.joinToString(" ")
        val gpu = if (hasVulkanGpu) "Vulkan GPU: Sẵn sàng" else "CPU SIMD"
        return "$simd • ${performanceCoreIndices.size}/$totalCores nhân hiệu năng cao (${recommendedThreads}T) • $gpu"
    }
}

object DeviceHardwareProfiler {

    @Volatile
    private var cachedProfile: DeviceHardwareProfile? = null

    fun profile(context: Context? = null): DeviceHardwareProfile {
        cachedProfile?.let { return it }
        val total = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val freqs = readCoreMaxFreqs(total)
        val perfCores = selectPerformanceCores(total, freqs)
        val maskHex = if (perfCores.size in 1 until total) {
            var mask = 0L
            for (core in perfCores) {
                if (core in 0..62) mask = mask or (1L shl core)
            }
            if (mask > 0L) "0x" + mask.toString(16) else null
        } else {
            null
        }
        val cpuInfo = readCpuInfoSafe()
        val hasDotProd = cpuInfo.contains("asimddp") || cpuInfo.contains("dotprod")
        val hasFp16 = cpuInfo.contains("fphp") || cpuInfo.contains("asimdhp")
        val hasVulkan = if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
            }.getOrDefault(false)
        } else {
            false
        }
        val recommendedThreads = when {
            perfCores.size >= 4 -> perfCores.size.coerceAtMost(6)
            total >= 6 -> 4
            else -> total.coerceAtLeast(2)
        }
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "arm64-v8a" }
        val built = DeviceHardwareProfile(
            totalCores = total,
            performanceCoreIndices = perfCores,
            cpuMaskHex = maskHex,
            recommendedThreads = recommendedThreads,
            hasArmDotProd = hasDotProd,
            hasFp16 = hasFp16,
            hasVulkanGpu = hasVulkan,
            primaryAbi = primaryAbi,
            canRunOnDeviceGpuLayers = hasVulkan,
        )
        cachedProfile = built
        return built
    }

    fun resolveOptimalThreads(requested: Int, context: Context? = null): Int {
        if (requested in 2..8) return requested
        return profile(context).recommendedThreads
    }

    /** Elevates inference thread priority briefly while generating tokens or running ONNX vision. */
    inline fun <T> withBoostedInferencePriority(block: () -> T): T {
        val previous = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrNull()
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
        return try {
            block()
        } finally {
            if (previous != null) {
                runCatching { Process.setThreadPriority(previous) }
            }
        }
    }

    private fun readCoreMaxFreqs(total: Int): LongArray {
        val result = LongArray(total)
        for (i in 0 until total) {
            result[i] = runCatching {
                File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
                    .takeIf { it.canRead() }
                    ?.readText()
                    ?.trim()
                    ?.toLongOrNull()
                    ?: 0L
            }.getOrDefault(0L)
        }
        return result
    }

    private fun selectPerformanceCores(total: Int, freqs: LongArray): List<Int> {
        val maxFreq = freqs.maxOrNull() ?: 0L
        if (maxFreq <= 0L) {
            val count = if (total >= 6) 4 else total
            val start = (total - count).coerceAtLeast(0)
            return (start until total).toList()
        }
        // Threshold 78% captures both Prime (X-series) and Performance (A7xx) cores while skipping
        // low-clock Little (A5xx) cores whose slower barrier sync slows down matrix multiplications.
        val threshold = (maxFreq * 78L) / 100L
        val fast = (0 until total).filter { freqs[it] >= threshold }
        if (fast.size >= 2) return fast
        // If only 1 prime core exceeded 78%, take top half fastest cores.
        val targetCount = (total / 2).coerceIn(2, 6)
        return (0 until total).sortedByDescending { freqs[it] }.take(targetCount).sorted()
    }

    private fun readCpuInfoSafe(): String =
        runCatching { File("/proc/cpuinfo").takeIf { it.canRead() }?.readText()?.lowercase().orEmpty() }
            .getOrDefault("")
}
