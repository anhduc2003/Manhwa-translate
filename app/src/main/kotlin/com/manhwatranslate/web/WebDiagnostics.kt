package com.manhwatranslate.web

import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque

/** The lifecycle of one strip inside the web translation pipeline. */
enum class WebTaskState {
    QUEUED,
    DOWNLOADING,
    READING,
    TRANSLATING,
    PUBLISHING,
    STORED,
    DONE,
    FAILED,
}

/** A snapshot of one strip, for the reader's diagnostics sheet. */
data class WebTaskSnapshot(
    val index: Int,
    val src: String,
    val state: WebTaskState,
    val attempt: Int,
    val updatedAt: Long,
    val reason: String? = null,
)

/** One line in the in-memory diagnostics ring. */
data class WebDiagnosticsEvent(
    val at: Long,
    val level: String,
    val message: String,
)

/** Everything the diagnostics sheet needs about the current chapter. */
data class WebDiagnosticsSnapshot(
    val capturedAt: Long,
    val chapterUrl: String,
    val chapterKey: String,
    val total: Int,
    val done: Int,
    val failed: Int,
    val active: Int,
    val memoryBudgetMb: Int,
    val focused: List<String>,
    val tasks: List<WebTaskSnapshot>,
    val events: List<WebDiagnosticsEvent>,
)

/**
 * Tracks the strip lifecycle by source URL without keeping the page bitmaps. This is the single
 * place that knows whether a strip is queued, being read, translating, done or failed; the reader
 * uses it to explain a page instead of guessing from counters.
 */
class WebTaskTracker {

    private class Task(val index: Int, val src: String, val startedAt: Long) {
        @Volatile var state: WebTaskState = WebTaskState.QUEUED
        @Volatile var attempt: Int = 0
        @Volatile var updatedAt: Long = startedAt
        @Volatile var reason: String? = null
    }

    private val tasks = ConcurrentHashMap<String, Task>()

    /**
     * Registers a strip. Returns false when the same image is already known and not failed, so a
     * repeated scan cannot queue it twice. A failed strip is allowed back in for a manual retry.
     */
    fun discover(index: Int, src: String): Boolean {
        val key = keyOf(src)
        val existing = tasks[key]
        if (existing != null && existing.state != WebTaskState.FAILED) return false
        val task = Task(index, src, System.currentTimeMillis())
        task.attempt = (existing?.attempt ?: 0) + 1
        tasks[key] = task
        return true
    }

    fun update(src: String, state: WebTaskState, reason: String? = null) {
        val task = tasks[keyOf(src)] ?: return
        task.state = state
        task.updatedAt = System.currentTimeMillis()
        if (reason != null) task.reason = reason
        if (state == WebTaskState.DONE || state == WebTaskState.FAILED) {
            task.reason = reason ?: if (state == WebTaskState.DONE) null else task.reason
        }
    }

    fun attempt(src: String): Int = tasks[keyOf(src)]?.attempt ?: 0

    fun snapshot(): List<WebTaskSnapshot> = tasks.values
        .sortedBy { it.index }
        .map {
            WebTaskSnapshot(
                index = it.index,
                src = it.src,
                state = it.state,
                attempt = it.attempt,
                updatedAt = it.updatedAt,
                reason = it.reason,
            )
        }

    fun count(state: WebTaskState): Int = tasks.values.count { it.state == state }

    fun clear() = tasks.clear()

    private fun keyOf(src: String): String =
        src.substringBefore('#').substringBefore('?').ifBlank { src }
}

/** A bounded log the reader can copy when a page behaves unexpectedly. */
class WebDiagnostics(private val limit: Int = 300) {

    private val events = ConcurrentLinkedDeque<WebDiagnosticsEvent>()

    fun event(level: String, message: String) {
        events.addLast(WebDiagnosticsEvent(System.currentTimeMillis(), level, message))
        while (events.size > limit) events.pollFirst()
    }

    fun events(): List<WebDiagnosticsEvent> = events.toList()

    fun clear() = events.clear()

    fun format(): String {
        val format = SimpleDateFormat("HH:mm:ss", Locale.US)
        return events.joinToString("\n") {
            "${format.format(Date(it.at))} ${it.level}: ${it.message}"
        }
    }
}

/** Retry rules shared by the bridge and its tests: bounded, and never retrying a bad image. */
object WebRetryPolicy {

    const val MAX_ATTEMPTS = 2

    fun isRetryable(error: Throwable, attempt: Int): Boolean {
        if (attempt >= MAX_ATTEMPTS) return false
        if (error is OutOfMemoryError) return false
        val message = error.message.orEmpty().lowercase(Locale.US)
        if (message.contains("không đọc được") || message.contains("không mã hoá")) return false
        if (message.contains("429") || message.contains("403") || message.contains("timeout")) return true
        if (message.contains("http 5") || message.contains("máy chủ trả http 5")) return true
        return error is IOException && message.isNotBlank()
    }

    fun delayMs(attempt: Int): Long = 2_000L * (1L shl attempt.coerceIn(0, 3))
}
