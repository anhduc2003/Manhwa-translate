package com.manhwatranslate.core.translate

import java.util.Locale

/**
 * A GGUF bigger than the phone's RAM does not translate slowly, it kills the app: llama.cpp mmaps
 * the weights and Android reclaims memory under pressure, so the process dies mid-load with
 * nothing on screen. Refusing before the load turns that silence into a sentence to act on.
 */
object ModelMemoryGuard {

    /** Weights, KV cache and the rest of the process all have to share the same physical RAM. */
    private const val MAX_RAM_SHARE = 0.65

    fun rejection(modelBytes: Long, totalRamBytes: Long): String? {
        if (modelBytes <= 0L || totalRamBytes <= 0L) return null
        if (modelBytes <= totalRamBytes * MAX_RAM_SHARE) return null
        val modelGb = String.format(Locale.US, "%.1f", modelBytes / 1e9)
        val ramGb = String.format(Locale.US, "%.0f", totalRamBytes / 1e9)
        return "Model $modelGb GB vượt RAM máy ($ramGb GB) nên app sẽ bị hệ thống kill khi nạp. " +
            "Chọn bản nhỏ hơn (Qwen 2.5 3B ~2 GB, 7B ~4.7 GB) hoặc dùng bộ dịch online."
    }
}
