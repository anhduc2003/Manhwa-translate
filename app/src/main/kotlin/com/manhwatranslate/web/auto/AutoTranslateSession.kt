package com.manhwatranslate.web.auto

import com.manhwatranslate.core.web.WebChapterIndex

/**
 * New chapter session for the rewritten web auto-translate flow.
 *
 * Tasks are keyed by the stable source URL (query and fragment stripped), so a re-signed CDN
 * link never creates a second task and a late callback can never count twice. Counts are derived
 * from the task list instead of separate counters.
 */
class AutoTranslateSession {

    private val lock = Any()

    @Volatile
    private var current: AutoSessionState = AutoSessionState()

    fun state(): AutoSessionState = current

    fun generation(): Long = current.generation

    fun isCurrent(generation: Long): Boolean = current.generation == generation

    fun open(url: String, now: Long = System.currentTimeMillis()): AutoSessionState {
        val normalized = WebChapterIndex.normalizeUrl(url).orEmpty()
        synchronized(lock) {
            current = AutoSessionState(
                chapterUrl = normalized,
                phase = if (normalized.isBlank()) AutoPhase.IDLE else AutoPhase.LOADING,
                generation = current.generation + 1,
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
                    current.phase != AutoPhase.LOADING -> current.phase
                    current.total > 0 -> current.phase
                    autoTranslate -> AutoPhase.SCANNING
                    else -> AutoPhase.IDLE
                },
            )
        }
    }

    /**
     * Adds the images a scan found. A known task that is queued, active or done is skipped; a
     * failed task can be offered again (manual retry) and keeps its attempt count.
     */
    fun discover(images: List<AutoPageImage>, now: Long = System.currentTimeMillis()): List<AutoPageImage> {
        synchronized(lock) {
            val before = current
            if (images.isEmpty()) return emptyList()
            val tasks = before.tasks.toMutableList()
            val positions = tasks.withIndex().associate { (position, task) -> task.key to position }.toMutableMap()
            val accepted = ArrayList<AutoPageImage>()
            for (image in images) {
                if (image.src.isBlank()) continue
                val key = image.key
                val position = positions[key]
                val existing = position?.let { tasks[it] }
                if (existing != null && existing.state != AutoTaskState.FAILED) continue
                accepted += image
                val task = AutoTask(
                    index = image.index,
                    src = image.src,
                    key = key,
                    state = AutoTaskState.QUEUED,
                    attempt = (existing?.attempt ?: 0) + 1,
                    updatedAt = now,
                    top = image.top,
                    visible = image.visible,
                )
                if (position != null) tasks[position] = task else {
                    positions[key] = tasks.size
                    tasks += task
                }
            }
            if (accepted.isEmpty()) return emptyList()
            val freshBatch = before.total == 0 || before.complete
            current = before.copy(
                tasks = tasks.sortedBy { it.index },
                phase = when {
                    before.phase == AutoPhase.PAUSED -> AutoPhase.PAUSED
                    before.phase == AutoPhase.TRANSLATING -> AutoPhase.TRANSLATING
                    else -> AutoPhase.SCANNING
                },
                reports = if (freshBatch) emptyMap() else before.reports,
                warnings = if (freshBatch) emptySet() else before.warnings,
                lastError = if (freshBatch) null else before.lastError,
            )
            return accepted
        }
    }

    fun update(
        src: String,
        state: AutoTaskState,
        reason: String? = null,
        now: Long = System.currentTimeMillis(),
    ): AutoTransition {
        synchronized(lock) {
            val before = current
            val key = autoSourceKey(src)
            val position = before.tasks.indexOfFirst { it.key == key }
            if (position < 0) return AutoTransition(before, changed = false, completedNow = false)
            val task = before.tasks[position]
            if (task.state == state && task.reason == reason) {
                return AutoTransition(before, changed = false, completedNow = false)
            }
            if (task.state.isTerminal() && state.isTerminal()) {
                return AutoTransition(before, changed = false, completedNow = false)
            }
            val updated = task.copy(
                state = state,
                reason = if (state == AutoTaskState.QUEUED || state == AutoTaskState.FAILED) reason else null,
                updatedAt = now,
            )
            val tasks = before.tasks.toMutableList().also { it[position] = updated }
            val after = before.copy(
                tasks = tasks,
                phase = phaseFor(before.phase, tasks),
                lastError = if (state == AutoTaskState.FAILED) updated.reason else before.lastError,
            )
            current = after
            return AutoTransition(after, changed = true, completedNow = !before.complete && after.complete)
        }
    }

    fun retry(src: String, reason: String, now: Long = System.currentTimeMillis()): AutoTransition {
        synchronized(lock) {
            val before = current
            val key = autoSourceKey(src)
            val position = before.tasks.indexOfFirst { it.key == key }
            if (position < 0) return AutoTransition(before, changed = false, completedNow = false)
            val task = before.tasks[position]
            if (task.state.isActive() || task.state == AutoTaskState.DONE || task.state == AutoTaskState.STORED) {
                return AutoTransition(before, changed = false, completedNow = false)
            }
            val updated = task.copy(
                state = AutoTaskState.QUEUED,
                attempt = task.attempt + 1,
                reason = reason,
                updatedAt = now,
            )
            val tasks = before.tasks.toMutableList().also { it[position] = updated }
            val after = before.copy(tasks = tasks, phase = phaseFor(before.phase, tasks))
            current = after
            return AutoTransition(after, changed = true, completedNow = false)
        }
    }

    fun focus(sources: List<String>): AutoSessionState {
        synchronized(lock) {
            val keys = sources.map { autoSourceKey(it) }.filter { it.isNotBlank() }.distinct()
            current = current.copy(focused = keys)
            return current
        }
    }

    fun addFocus(sources: Collection<String>): AutoSessionState {
        synchronized(lock) {
            val merged = (current.focused + sources.map { autoSourceKey(it) })
                .filter { it.isNotBlank() }
                .distinct()
                .takeLast(8)
            current = current.copy(focused = merged)
            return current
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
            current = current.copy(
                reports = current.reports + (index to if (existing.isNullOrBlank()) text else "$existing · $text"),
            )
        }
    }

    fun removeNote(index: Int) {
        synchronized(lock) {
            if (index !in current.reports) return
            current = current.copy(reports = current.reports - index)
        }
    }

    fun warn(text: String) {
        synchronized(lock) {
            current = current.copy(warnings = current.warnings + text)
        }
    }

    private fun phaseFor(previous: AutoPhase, tasks: List<AutoTask>): AutoPhase {
        if (previous == AutoPhase.PAUSED) return AutoPhase.PAUSED
        if (tasks.isEmpty()) return previous
        val anyActive = tasks.any { it.state.isActive() }
        val anyQueued = tasks.any { it.state == AutoTaskState.QUEUED }
        val succeeded = tasks.count { it.state == AutoTaskState.DONE || it.state == AutoTaskState.STORED }
        val failed = tasks.count { it.state == AutoTaskState.FAILED }
        if (anyActive) return AutoPhase.TRANSLATING
        if (anyQueued) return AutoPhase.SCANNING
        if (succeeded + failed == tasks.size) {
            return if (succeeded > 0) AutoPhase.FINISHED else AutoPhase.FAILED
        }
        return previous
    }
}
