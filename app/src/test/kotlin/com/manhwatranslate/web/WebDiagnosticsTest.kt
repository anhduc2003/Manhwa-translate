package com.manhwatranslate.web

import java.io.IOException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebDiagnosticsTest {

    @Test
    fun `a repeated scan does not queue the same strip twice`() {
        val tracker = WebTaskTracker()
        assertTrue(tracker.discover(0, "https://cdn/1.jpg"))
        assertFalse(tracker.discover(0, "https://cdn/1.jpg?token=2"))
        assertEquals(1, tracker.snapshot().size)
    }

    @Test
    fun `a failed strip can be offered again and carries its attempt count`() {
        val tracker = WebTaskTracker()
        tracker.discover(0, "https://cdn/1.jpg")
        tracker.update("https://cdn/1.jpg", WebTaskState.FAILED, "429")
        assertTrue(tracker.discover(0, "https://cdn/1.jpg"))
        assertEquals(2, tracker.attempt("https://cdn/1.jpg"))
        assertEquals(WebTaskState.QUEUED, tracker.snapshot().single().state)
    }

    @Test
    fun `the diagnostics ring keeps only its newest lines`() {
        val diagnostics = WebDiagnostics(limit = 3)
        repeat(5) { diagnostics.event("scan", "round $it") }
        assertEquals(3, diagnostics.events().size)
        assertTrue(diagnostics.format().contains("round 4"))
        assertFalse(diagnostics.format().contains("round 1"))
    }

    @Test
    fun `rate limits and timeouts are retried, a bad image is not`() {
        assertTrue(WebRetryPolicy.isRetryable(IOException("máy chủ trả HTTP 429"), 0))
        assertTrue(WebRetryPolicy.isRetryable(IOException("timeout"), 1))
        assertFalse(WebRetryPolicy.isRetryable(IOException("ảnh không đọc được"), 0))
        assertFalse(WebRetryPolicy.isRetryable(IOException("timeout"), 2))
        assertFalse(WebRetryPolicy.isRetryable(OutOfMemoryError(), 0))
    }
}
