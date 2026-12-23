package com.manhwatranslate.web.auto

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * A byte-budget gate for page buffers. A page reserves its estimated working set before decoding;
 * when the budget shrinks (OOM feedback) the reservation is re-checked instead of letting the
 * process run past the heap.
 */
class AutoMemoryBudget(initialMb: Int) {

    class BudgetTooSmallException(val available: Int) : Exception("Không đủ bộ nhớ cho ảnh")

    private class Waiter(val mb: Int, val deferred: CompletableDeferred<Unit>)

    private val lock = Any()
    private var capacityMb = initialMb.coerceAtLeast(1)
    private var usedMb = 0
    private val waiters = ArrayList<Waiter>()

    fun capacity(): Int = synchronized(lock) { capacityMb }

    fun resize(nextMb: Int) {
        synchronized(lock) {
            capacityMb = nextMb.coerceAtLeast(1)
            wakeLocked()
        }
    }

    suspend fun acquire(mb: Int): Int {
        val wanted = mb.coerceAtLeast(1)
        val waiter = synchronized(lock) {
            if (wanted > capacityMb) throw BudgetTooSmallException(capacityMb)
            if (usedMb + wanted <= capacityMb) {
                usedMb += wanted
                null
            } else {
                Waiter(wanted, CompletableDeferred()).also { waiters += it }
            }
        }
        if (waiter == null) return wanted
        try {
            waiter.deferred.await()
            return wanted
        } catch (error: CancellationException) {
            val handedOff = synchronized(lock) { !waiters.remove(waiter) }
            if (handedOff) release(wanted)
            throw error
        }
    }

    fun release(mb: Int) {
        synchronized(lock) {
            usedMb = (usedMb - mb.coerceAtLeast(0)).coerceAtLeast(0)
            wakeLocked()
        }
    }

    private fun wakeLocked() {
        val iterator = waiters.iterator()
        while (iterator.hasNext()) {
            val waiter = iterator.next()
            if (waiter.mb > capacityMb) {
                iterator.remove()
                waiter.deferred.completeExceptionally(BudgetTooSmallException(capacityMb))
                continue
            }
            if (usedMb + waiter.mb <= capacityMb) {
                usedMb += waiter.mb
                iterator.remove()
                waiter.deferred.complete(Unit)
            }
        }
    }
}
