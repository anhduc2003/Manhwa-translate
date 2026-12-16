package com.manhwatranslate.web

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import java.util.PriorityQueue

/**
 * A page gate that gives the next free slot to the strip the reader is looking at, not to the
 * one that happened to be queued first.
 *
 * The reader queues a whole chapter quickly as its lazy images appear, so a strip that scrolls
 * into view can sit behind ten off-screen pages. This gate keeps the same number of concurrent
 * pages and the same per-page pipeline; it only changes which waiting page starts next.
 */
internal class PagePriorityGate(private val permits: Int) {

    private class Waiter(val key: String, var priority: Int, val order: Long) {
        val granted = CompletableDeferred<Unit>()
        var holdsPermit = false
    }

    private val lock = Any()
    private val waiting = PriorityQueue<Waiter>(compareBy<Waiter>({ it.priority }, { it.order }))
    private var active = 0
    private var nextOrder = 0L

    /** Waits for a slot. Lower [priority] is served sooner; equal priorities keep queue order. */
    suspend fun acquire(key: String, priority: Int) {
        val waiter = synchronized(lock) {
            if (active < permits) {
                active++
                return
            }
            Waiter(key, priority, nextOrder++).also { waiting += it }
        }
        try {
            waiter.granted.await()
        } catch (error: CancellationException) {
            val heldPermit = synchronized(lock) {
                if (waiting.remove(waiter)) false else waiter.holdsPermit
            }
            if (heldPermit) release()
            throw error
        }
    }

    fun release() {
        val grants = ArrayList<Waiter>(permits)
        synchronized(lock) {
            if (active > 0) active--
            while (active < permits) {
                val waiter = waiting.poll() ?: break
                active++
                waiter.holdsPermit = true
                grants += waiter
            }
        }
        grants.forEach { it.granted.complete(Unit) }
    }

    /**
     * Cancels every waiting page without granting it a slot. Called when the reader moves to a
     * new chapter: the old chapter's queued strips must not hold the new chapter's first pages.
     */
    fun abandonWaiting() {
        val abandoned = ArrayList<Waiter>()
        synchronized(lock) {
            while (true) abandoned += waiting.poll() ?: break
        }
        abandoned.forEach {
            it.granted.completeExceptionally(CancellationException("chapter changed"))
        }
    }

    /** Moves every waiting page whose key is in [keys] to [priority]. */
    fun reprioritize(keys: Set<String>, priority: Int) {
        if (keys.isEmpty()) return
        synchronized(lock) {
            val affected = waiting.filter { it.key in keys }
            if (affected.isEmpty()) return
            waiting.removeAll(affected)
            affected.forEach {
                it.priority = priority
                waiting += it
            }
        }
    }
}
