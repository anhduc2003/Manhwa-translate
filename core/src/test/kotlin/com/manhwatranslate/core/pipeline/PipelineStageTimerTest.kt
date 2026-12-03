package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.model.PipelineStage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PipelineStageTimerTest {

    private val ms = 1_000_000L

    @Test
    fun `each stage keeps the time it ran`() {
        val timer = PipelineStageTimer()
        timer.onProgress(PipelineStage.DETECTING, nowNanos = 0)
        timer.onProgress(PipelineStage.ERASING, nowNanos = 300 * ms)
        timer.onProgress(PipelineStage.TRANSLATING, nowNanos = 1_500 * ms)
        timer.finish(nowNanos = 3_600 * ms)

        assertEquals(
            listOf(
                PipelineStage.DETECTING to 300L,
                PipelineStage.ERASING to 1_200L,
                PipelineStage.TRANSLATING to 2_100L,
            ),
            timer.summary(),
        )
        assertEquals(3_600L, timer.totalMillis())
    }

    @Test
    fun `a repeated stage is added to its own total, not counted twice`() {
        val timer = PipelineStageTimer()
        timer.onProgress(PipelineStage.DETECTING, nowNanos = 0)
        timer.onProgress(PipelineStage.ERASING, nowNanos = 100 * ms)
        timer.onProgress(PipelineStage.DETECTING, nowNanos = 400 * ms)
        timer.finish(nowNanos = 500 * ms)

        assertEquals(listOf(PipelineStage.DETECTING to 200L, PipelineStage.ERASING to 300L), timer.summary())
    }

    @Test
    fun `the report line names the stages that took time`() {
        val timer = PipelineStageTimer()
        timer.onProgress(PipelineStage.DETECTING, nowNanos = 0)
        timer.onProgress(PipelineStage.ERASING, nowNanos = 300 * ms)
        timer.onProgress(PipelineStage.TRANSLATING, nowNanos = 1_500 * ms)
        timer.finish(nowNanos = 3_600 * ms)

        assertEquals("dò chữ 0,3s · xoá chữ 1,2s · dịch 2,1s", timer.summaryLine())
    }

    @Test
    fun `a page that reported nothing produces no line`() {
        assertTrue(PipelineStageTimer().summaryLine().isEmpty())
    }
}
