package com.manhwatranslate.web

import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
    val phase: WebReaderPhase,
    val total: Int,
    val done: Int,
    val failed: Int,
    val active: Int,
    val memoryBudgetMb: Int,
    val focused: List<String>,
    val tasks: List<WebTaskSnapshot>,
    val events: List<WebDiagnosticsEvent>,
)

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
