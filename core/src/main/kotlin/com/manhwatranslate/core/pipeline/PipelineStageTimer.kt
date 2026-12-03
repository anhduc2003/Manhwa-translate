package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.model.PipelineStage

/**
 * How long each stage of a page actually took, so the report a reader sees says where the seconds
 * went instead of only how many they were.
 *
 * The pipeline announces a stage through its progress callback; the time between one announcement
 * and the next is that stage's share, and the last stage is closed by [finish]. The clock is passed
 * in rather than read, so the arithmetic can be checked without sleeping.
 */
class PipelineStageTimer {

    private val totals = LinkedHashMap<PipelineStage, Long>()
    private var current: PipelineStage? = null
    private var sinceNanos = 0L
    private var started = false

    /** Records [stage] as the one running now, closing the previous stage's share. */
    fun onProgress(stage: PipelineStage, nowNanos: Long = System.nanoTime()) {
        if (stage == PipelineStage.DONE || stage == PipelineStage.FAILED) {
            finish(nowNanos)
            return
        }
        val previous = current
        if (previous != null) {
            totals[previous] = (totals[previous] ?: 0L) + (nowNanos - sinceNanos).coerceAtLeast(0L)
        }
        current = stage
        sinceNanos = nowNanos
        started = true
    }

    /** Closes the running stage, if any. Calling it twice is harmless. */
    fun finish(nowNanos: Long = System.nanoTime()) {
        val running = current ?: return
        totals[running] = (totals[running] ?: 0L) + (nowNanos - sinceNanos).coerceAtLeast(0L)
        current = null
    }

    fun totalMillis(): Long = totals.values.sum() / 1_000_000

    /** Milliseconds per stage, in the order the stages ran. */
    fun summary(): List<Pair<PipelineStage, Long>> = totals.map { (stage, nanos) -> stage to nanos / 1_000_000 }

    /**
     * One readable line, e.g. `dò chữ 0,3s · xoá chữ 1,2s · dịch 2,1s · ghép 1,4s`. Empty when
     * nothing was recorded, so a caller can append it without checking first.
     */
    fun summaryLine(): String {
        if (!started || totals.isEmpty()) return ""
        return summary()
            .filter { it.second > 0L }
            .joinToString(" · ") { (stage, millis) ->
                val seconds = millis / 1000.0
                val value = if (seconds >= 10) {
                    String.format(java.util.Locale.US, "%.0fs", seconds)
                } else {
                    String.format(java.util.Locale.US, "%.1fs", seconds).replace('.', ',')
                }
                "${label(stage)} $value"
            }
    }

    private fun label(stage: PipelineStage): String = when (stage) {
        PipelineStage.PREPARING -> "chuẩn bị"
        PipelineStage.DETECTING -> "dò chữ"
        PipelineStage.ERASING -> "xoá chữ"
        PipelineStage.TRANSLATING -> "dịch"
        PipelineStage.RENDERING -> "ghép chữ"
        PipelineStage.DONE -> "hoàn tất"
        PipelineStage.FAILED -> "lỗi"
    }
}
