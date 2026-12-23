package com.manhwatranslate.web.auto

import kotlin.math.roundToInt

/** One chapter image the new reader scanner found. */
data class AutoPageImage(
    val index: Int,
    val src: String,
    val width: Int,
    val height: Int,
    val top: Int = 0,
    val visible: Boolean = false,
    val dpr: Float = 1f,
) {
    val key: String get() = autoSourceKey(src)

    fun displayWidthPx(): Int =
        if (width > 0) (width * dpr.coerceIn(1f, 4f)).roundToInt() else 0
}

/** Stable identity of a source URL: CDN re-signing changes the query, not the image. */
fun autoSourceKey(url: String): String =
    url.substringBefore('#').substringBefore('?').ifBlank { url }

enum class AutoPhase { IDLE, LOADING, SCANNING, TRANSLATING, PAUSED, FINISHED, FAILED }

enum class AutoTaskState {
    QUEUED,
    DOWNLOADING,
    READING,
    TRANSLATING,
    PUBLISHING,
    STORED,
    DONE,
    FAILED,
}

data class AutoTask(
    val index: Int,
    val src: String,
    val key: String,
    val state: AutoTaskState = AutoTaskState.QUEUED,
    val attempt: Int = 1,
    val updatedAt: Long = 0L,
    val reason: String? = null,
    val top: Int = 0,
    val visible: Boolean = false,
)

data class AutoSessionState(
    val chapterUrl: String = "",
    val title: String = "",
    val series: String = "",
    val chapterNumber: String = "",
    val phase: AutoPhase = AutoPhase.IDLE,
    val tasks: List<AutoTask> = emptyList(),
    val focused: List<String> = emptyList(),
    val reports: Map<Int, String> = emptyMap(),
    val warnings: Set<String> = emptySet(),
    val generation: Long = 0L,
    val lastError: String? = null,
) {
    val total: Int get() = tasks.size
    val succeeded: Int get() = tasks.count { it.state == AutoTaskState.DONE || it.state == AutoTaskState.STORED }
    val failed: Int get() = tasks.count { it.state == AutoTaskState.FAILED }
    val finished: Int get() = succeeded + failed
    val active: Int get() = tasks.count { it.state.isActive() }
    val complete: Boolean get() = total > 0 && finished == total
    val pending: Boolean get() = total > finished

    fun isFocused(src: String): Boolean {
        val key = autoSourceKey(src)
        return focused.any { autoSourceKey(it) == key }
    }
}

internal fun AutoTaskState.isActive(): Boolean = when (this) {
    AutoTaskState.DOWNLOADING,
    AutoTaskState.READING,
    AutoTaskState.TRANSLATING,
    AutoTaskState.PUBLISHING,
    -> true
    else -> false
}

internal fun AutoTaskState.isTerminal(): Boolean =
    this == AutoTaskState.DONE || this == AutoTaskState.STORED || this == AutoTaskState.FAILED

data class AutoTransition(
    val state: AutoSessionState,
    val changed: Boolean,
    val completedNow: Boolean,
)

data class AutoTranslationReport(
    val summary: String,
    val seconds: Int,
    val warnings: List<String>,
    val details: List<String>,
)

/** Config the page script reads; it is deliberately independent of the old auto-tools config. */
data class AutoTranslateConfig(
    val minColumnWidth: Int = 180,
    val minArea: Int = 30_000,
    val maxAttempts: Int = 2,
    val revealDelayMs: Int = 600,
    val lazyRescue: Boolean = true,
) {
    fun toJson(): String = buildString {
        append('{')
        append("\"minColWidth\":").append(minColumnWidth).append(',')
        append("\"minArea\":").append(minArea).append(',')
        append("\"maxAttempts\":").append(maxAttempts).append(',')
        append("\"revealDelayMs\":").append(revealDelayMs).append(',')
        append("\"lazyRescue\":").append(lazyRescue)
        append('}')
    }
}
