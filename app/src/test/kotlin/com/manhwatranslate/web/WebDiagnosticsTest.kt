package com.manhwatranslate.web

import java.io.IOException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebDiagnosticsTest {

    @Test
    fun `a repeated scan does not queue the same strip twice`() {
        val session = WebChapterSession()
        session.open("https://site/chapter/1")
        assertEquals(1, session.discover(listOf(PageImage(0, "https://cdn/1.jpg", 800, 1200))).size)
        assertEquals(0, session.discover(listOf(PageImage(0, "https://cdn/1.jpg?token=2", 800, 1200))).size)
        assertEquals(1, session.state().tasks.size)
    }

    @Test
    fun `a failed strip can be offered again and carries its attempt count`() {
        val session = WebChapterSession()
        session.open("https://site/chapter/1")
        session.discover(listOf(PageImage(0, "https://cdn/1.jpg", 800, 1200)))
        session.fail("https://cdn/1.jpg", "429")
        assertEquals(1, session.discover(listOf(PageImage(0, "https://cdn/1.jpg", 800, 1200))).size)
        val task = session.state().tasks.single()
        assertEquals(2, task.attempt)
        assertEquals(WebTaskState.QUEUED, task.state)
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
