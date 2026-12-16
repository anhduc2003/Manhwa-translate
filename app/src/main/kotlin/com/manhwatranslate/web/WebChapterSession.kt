package com.manhwatranslate.web

import com.manhwatranslate.core.web.WebChapterIndex

/** The explicit lifecycle of the reader page, independent of WebView progress. */
enum class WebReaderPhase { IDLE, LOADING, SCANNING, TRANSLATING, PAUSED, FINISHED, FAILED }

/** The stable identity of a strip: CDN re-signing changes the query, not the image. */
internal fun webSourceKey(src: String): String =
    src.substringBefore('#').substringBefore('?').ifBlank { src }

/** One strip in the session, with everything the reader and diagnostics need. */
data class WebSessionTask(
    val index: Int,
    val src: String,
    val key: String,
    val state: WebTaskState = WebTaskState.QUEUED,
    val attempt: Int = 1,
    val updatedAt: Long = 0L,
    val reason: String? = null,
    val top: Int = 0,
    val visible: Boolean = false,
)

/**
 * Immutable view of one chapter session. Counts are derived from the task list instead of kept
 * in separate counters, so a duplicate callback or a late result can never count twice.
 */
data class WebSessionState(
    val chapterUrl: String = "",
    val chapterKey: String = "",
    val title: String = "",
    val series: String = "",
    val chapterNumber: String = "",
    val phase: WebReaderPhase = WebReaderPhase.IDLE,
    val tasks: List<WebSessionTask> = emptyList(),
    val focused: List<String> = emptyList(),
    val reports: Map<Int, String> = emptyMap(),
    val warnings: Set<String> = emptySet(),
    val prefetchEnabled: Boolean = false,
    val startedAt: Long = 0L,
    val generation: Long = 0L,
    val lastError: String? = null,
) {
    val total: Int get() = tasks.size
    val succeeded: Int get() = tasks.count { it.state == WebTaskState.DONE || it.state == WebTaskState.STORED }
    val failed: Int get() = tasks.count { it.state == WebTaskState.FAILED }
    val finished: Int get() = succeeded + failed
    val active: Int get() = tasks.count { it.state.isActive() }
    val complete: Boolean get() = total > 0 && finished == total
    val pending: Boolean get() = total > finished

    fun task(src: String): WebSessionTask? {
        val key = webSourceKey(src)
        return tasks.firstOrNull { it.key == key }
    }

    fun isFocused(src: String): Boolean {
        val key = webSourceKey(src)
        return focused.any { webSourceKey(it) == key }
    }
}

private fun WebTaskState.isActive(): Boolean = when (this) {
    WebTaskState.DOWNLOADING,
    WebTaskState.READING,
    WebTaskState.TRANSLATING,
    WebTaskState.PUBLISHING,
    -> true
    else -> false
}

private fun WebTaskState.isTerminal(): Boolean =
    this == WebTaskState.DONE || this == WebTaskState.STORED || this == WebTaskState.FAILED

/** Result of a state transition, including whether this was the transition that completed the batch. */
data class WebTransition(
    val state: WebSessionState,
    val changed: Boolean,
    val completedNow: Boolean,
)

/** Result of replacing the viewport focus: which keys moved back and which ones lead the queue. */
data class WebFocusChange(
    val dropped: List<String>,
    val focused: List<String>,
    val state: WebSessionState,
)

/**
 * The single source of truth for a chapter: URL, strip tasks, focus, counters, reports and phase.
 * Every mutation goes through [discover], [transition], [retry], [focus] or [open], all
 * synchronised and exposed as immutable state snapshots for the bridge, UI and diagnostics.
 */
class WebChapterSession {

    private val lock = Any()

    @Volatile
    private var current: WebSessionState = WebSessionState()

    fun state(): WebSessionState = current

    fun generation(): Long = current.generation

    fun isCurrent(generation: Long): Boolean = current.generation == generation

    /** Opens a chapter (or clears the session when [url] is blank) and invalidates older jobs. */
    fun open(url: String, now: Long = System.currentTimeMillis()): WebSessionState {
        val normalized = WebChapterIndex.normalizeUrl(url).orEmpty()
        synchronized(lock) {
            current = WebSessionState(
                chapterUrl = normalized,
                chapterKey = if (normalized.isBlank()) "" else WebChapterIndex.keyOf(normalized),
                phase = if (normalized.isBlank()) WebReaderPhase.IDLE else WebReaderPhase.LOADING,
                prefetchEnabled = current.prefetchEnabled,
                generation = current.generation + 1,
                startedAt = if (normalized.isBlank()) 0L else now,
            )
            return current
        }
    }

    fun setChapterInfo(title: String, series: String, chapter: String) {
        synchronized(lock) {
            current = current.copy(title = title, series = series, chapterNumber = chapter)
        }
    }

    fun pageLoaded(autoTranslate: Boolean) {
        synchronized(lock) {
            current = current.copy(
                phase = when {
                    current.phase != WebReaderPhase.LOADING -> current.phase
                    current.total > 0 -> current.phase
                    autoTranslate -> WebReaderPhase.SCANNING
                    else -> WebReaderPhase.IDLE
                },
            )
        }
    }

    fun setPrefetchEnabled(enabled: Boolean) {
        synchronized(lock) {
            current = current.copy(prefetchEnabled = enabled)
        }
    }

    /**
     * Adds the strips a scan found. A strip already known and not failed is skipped; a failed
     * strip can be offered again, reset to queued and carrying its previous attempt count.
     * Returns the images the caller should actually queue.
     */
    fun discover(images: List<PageImage>, now: Long = System.currentTimeMillis()): List<PageImage> {
        synchronized(lock) {
            val before = current
            if (images.isEmpty()) return emptyList()
            val tasks = before.tasks.toMutableList()
            val positions = tasks.withIndex().associate { (position, task) -> task.key to position }.toMutableMap()
            val accepted = ArrayList<PageImage>()
            for (image in images) {
                if (image.src.isBlank()) continue
                val key = webSourceKey(image.src)
                val position = positions[key]
                val existing = position?.let { tasks[it] }
                if (existing != null && existing.state != WebTaskState.FAILED) continue
                accepted += image
                val task = WebSessionTask(
                    index = image.index,
                    src = image.src,
                    key = key,
                    state = WebTaskState.QUEUED,
                    attempt = (existing?.attempt ?: 0) + 1,
                    updatedAt = now,
                    top = image.top,
                    visible = image.visible,
                )
                if (position != null) {
                    tasks[position] = task
                } else {
                    positions[key] = tasks.size
                    tasks += task
                }
            }
            if (accepted.isEmpty()) return emptyList()
            val freshBatch = before.total == 0 || before.complete
            val ordered = tasks.sortedBy { it.index }
            current = before.copy(
                tasks = ordered,
                phase = when {
                    before.phase == WebReaderPhase.PAUSED -> WebReaderPhase.PAUSED
                    before.phase == WebReaderPhase.TRANSLATING -> WebReaderPhase.TRANSLATING
                    else -> WebReaderPhase.SCANNING
                },
                reports = if (freshBatch) emptyMap() else before.reports,
                warnings = if (freshBatch) emptySet() else before.warnings,
                startedAt = if (freshBatch) now else before.startedAt,
                lastError = if (freshBatch) null else before.lastError,
            )
            return accepted
        }
    }

    /** Sets a non-terminal state on a known strip. */
    fun update(src: String, state: WebTaskState, reason: String? = null, now: Long = System.currentTimeMillis()): WebTransition {
        synchronized(lock) {
            val before = current
            val key = webSourceKey(src)
            val position = before.tasks.indexOfFirst { it.key == key }
            if (position < 0) return WebTransition(before, changed = false, completedNow = false)
            val task = before.tasks[position]
            if (task.state == state && task.reason == reason) {
                return WebTransition(before, changed = false, completedNow = false)
            }
            if (task.state.isTerminal() && state.isTerminal()) {
                return WebTransition(before, changed = false, completedNow = false)
            }
            val updated = task.copy(
                state = state,
                reason = if (state == WebTaskState.QUEUED || state == WebTaskState.FAILED) reason else null,
                updatedAt = now,
            )
            val tasks = before.tasks.toMutableList().also { it[position] = updated }
            val after = before.copy(
                tasks = tasks,
                phase = phaseFor(before.phase, tasks),
                lastError = if (state == WebTaskState.FAILED) updated.reason else before.lastError,
            )
            current = after
            return WebTransition(after, changed = true, completedNow = !before.complete && after.complete)
        }
    }

    /** Queues a strip for an automatic retry, keeping its attempt history and new reason visible. */
    fun retry(src: String, reason: String, now: Long = System.currentTimeMillis()): WebTransition {
        synchronized(lock) {
            val before = current
            val key = webSourceKey(src)
            val position = before.tasks.indexOfFirst { it.key == key }
            if (position < 0) return WebTransition(before, changed = false, completedNow = false)
            val task = before.tasks[position]
            if (task.state == WebTaskState.DONE || task.state == WebTaskState.STORED) {
                return WebTransition(before, changed = false, completedNow = false)
            }
            val updated = task.copy(
                state = WebTaskState.QUEUED,
                attempt = task.attempt + 1,
                reason = reason,
                updatedAt = now,
            )
            val tasks = before.tasks.toMutableList().also { it[position] = updated }
            val after = before.copy(
                tasks = tasks,
                phase = phaseFor(before.phase, tasks),
            )
            current = after
            return WebTransition(after, changed = true, completedNow = false)
        }
    }

    /** Marks a task failed without granting a retry. */
    fun fail(src: String, reason: String, now: Long = System.currentTimeMillis()): WebTransition =
        update(src, WebTaskState.FAILED, reason, now)

    fun markDone(src: String, now: Long = System.currentTimeMillis()): WebTransition =
        update(src, WebTaskState.DONE, null, now)

    fun stage(src: String, state: WebTaskState, now: Long = System.currentTimeMillis()): WebTransition =
        update(src, state, null, now)

    /** Replaces the focus with [sources], reporting which earlier keys were dropped. */
    fun focus(sources: List<String>, now: Long = System.currentTimeMillis()): WebFocusChange {
        synchronized(lock) {
            val before = current
            val next = linkedMapOf<String, String>()
            sources.forEach { raw ->
                val trimmed = raw.trim()
                if (trimmed.isNotEmpty()) next.putIfAbsent(webSourceKey(trimmed), trimmed)
            }
            val dropped = before.focused.filter { webSourceKey(it) !in next }
            val focused = next.values.toList()
            if (focused == before.focused) {
                return WebFocusChange(emptyList(), focused, before)
            }
            current = before.copy(focused = focused)
            return WebFocusChange(dropped, focused, current)
        }
    }

    /** Adds viewport strips without dropping the last focus, for a scan that just found them. */
    fun addFocus(sources: List<String>): WebFocusChange {
        synchronized(lock) {
            val before = current
            val merged = linkedMapOf<String, String>()
            before.focused.forEach { merged.putIfAbsent(webSourceKey(it), it) }
            val beforeKeys = merged.keys.toSet()
            sources.forEach { raw ->
                val trimmed = raw.trim()
                if (trimmed.isNotEmpty()) merged.putIfAbsent(webSourceKey(trimmed), trimmed)
            }
            if (merged.keys == beforeKeys) {
                return WebFocusChange(emptyList(), before.focused, before)
            }
            current = before.copy(focused = merged.values.toList())
            return WebFocusChange(emptyList(), current.focused, current)
        }
    }

    fun warn(message: String) {
        if (message.isBlank()) return
        synchronized(lock) {
            if (message !in current.warnings) current = current.copy(warnings = current.warnings + message)
        }
    }

    fun note(index: Int, text: String) {
        synchronized(lock) {
            current = current.copy(reports = current.reports + (index to text))
        }
    }

    fun appendNote(index: Int, text: String) {
        synchronized(lock) {
            val existing = current.reports[index]
            current = current.copy(reports = current.reports + (index to (if (existing.isNullOrBlank()) text else "$existing, $text")))
        }
    }

    fun removeNote(index: Int) {
        synchronized(lock) {
            if (index in current.reports) current = current.copy(reports = current.reports - index)
        }
    }

    private fun phaseFor(previous: WebReaderPhase, tasks: List<WebSessionTask>): WebReaderPhase {
        if (previous == WebReaderPhase.PAUSED) return WebReaderPhase.PAUSED
        if (tasks.isEmpty()) return previous
        val anyTranslating = tasks.any {
            it.state == WebTaskState.TRANSLATING || it.state == WebTaskState.PUBLISHING
        }
        if (anyTranslating) return WebReaderPhase.TRANSLATING
        val succeeded = tasks.count { it.state == WebTaskState.DONE || it.state == WebTaskState.STORED }
        val failed = tasks.count { it.state == WebTaskState.FAILED }
        if (succeeded + failed == tasks.size) {
            return if (succeeded > 0) WebReaderPhase.FINISHED else WebReaderPhase.FAILED
        }
        val anyDownloadingOrReading = tasks.any {
            it.state == WebTaskState.DOWNLOADING || it.state == WebTaskState.READING
        }
        if (anyDownloadingOrReading) return WebReaderPhase.TRANSLATING
        return when (previous) {
            WebReaderPhase.FINISHED, WebReaderPhase.FAILED -> WebReaderPhase.SCANNING
            WebReaderPhase.TRANSLATING -> WebReaderPhase.SCANNING
            else -> previous
        }
    }
}
