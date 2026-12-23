package com.manhwatranslate.web.auto

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * A small priority gate for page work. Lower priority numbers run first; a scroll can promote a
 * waiting strip without restarting the queue.
 */
class AutoPriorityGate(private val permits: Int) {

    private class Waiter(
        val key: String,
        var priority: Int,
        val deferred: CompletableDeferred<Unit>,
    )

    private val lock = Any()
    private var available = permits.coerceAtLeast(1)
    private val waiters = ArrayList<Waiter>()

    suspend fun acquire(key: String, priority: Int) {
        val waiter = synchronized(lock) {
            if (available > 0) {
                available--
                null
            } else {
                Waiter(key, priority, CompletableDeferred()).also { waiters += it }
            }
        }
        if (waiter == null) return
        try {
            waiter.deferred.await()
        } catch (error: CancellationException) {
            val handedOff = synchronized(lock) { !waiters.remove(waiter) }
            if (handedOff) release()
            throw error
        }
    }

    fun reprioritize(keys: Set<String>, priority: Int) {
        if (keys.isEmpty()) return
        synchronized(lock) {
            waiters.forEach { if (it.key in keys) it.priority = priority }
        }
    }

    fun release() {
        val next = synchronized(lock) {
            val candidate = waiters.minWithOrNull(
                compareBy<Waiter> { it.priority }.thenBy { it.deferred.hashCode() },
            )
            if (candidate != null) {
                waiters.remove(candidate)
                candidate
            } else {
                available = (available + 1).coerceAtMost(permits.coerceAtLeast(1))
                null
            }
        }
        next?.deferred?.complete(Unit)
    }

    fun abandonWaiting() {
        val dropped = synchronized(lock) {
            val copy = waiters.toList()
            waiters.clear()
            copy
        }
        dropped.forEach { it.deferred.cancel() }
    }
}
