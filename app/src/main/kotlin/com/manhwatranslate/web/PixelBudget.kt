package com.manhwatranslate.web

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Admits pages by the memory they hold, in megabytes, first come first served, so a tall strip is
 * not starved by a stream of small ones. A request takes all its units at once or waits in line, so
 * no page holds half a reservation. The total moves with the session: the reader lowers it when a
 * page ran out of memory, and the pages behind that one then run one at a time until the pages
 * already running hand their memory back.
 */
internal class BudgetTooSmallException(val available: Int) : RuntimeException(
    "page reservation no longer fits the $available MB budget",
)

internal class PixelBudget(total: Int) {

    private class Waiter(val units: Int) {
        val granted = CompletableDeferred<Unit>()
        var admitted = false
    }

    private val mutex = Mutex()
    private val queue = ArrayDeque<Waiter>()
    private var total = total.coerceAtLeast(1)
    private var used = 0

    /** The units that may be held at once right now. */
    suspend fun capacity(): Int = mutex.withLock { total }

    internal suspend fun waiting(): Int = mutex.withLock { queue.size }

    internal suspend fun used(): Int = mutex.withLock { used }

    suspend fun acquire(units: Int): Int {
        val waiter = mutex.withLock {
            val need = units.coerceIn(1, total)
            if (queue.isEmpty() && used + need <= total) {
                used += need
                return need
            }
            Waiter(need).also { queue.addLast(it) }
        }
        try {
            waiter.granted.await()
        } catch (error: BudgetTooSmallException) {
            throw error
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                mutex.withLock {
                    if (waiter.granted.isCompleted && waiter.admitted) {
                        used -= waiter.units
                    } else {
                        queue.remove(waiter)
                    }
                    admitWaiting()
                }
            }
            throw error
        }
        return waiter.units
    }

    suspend fun release(units: Int) {
        mutex.withLock {
            used -= units
            admitWaiting()
        }
    }

    /**
     * Moves the total. A session that ran out of memory calls this with the smaller budget it is
     * willing to spend from then on; pages already running keep what they hold, and the ones waiting
     * are let in as that memory comes back.
     */
    suspend fun resize(total: Int) {
        mutex.withLock {
            this.total = total.coerceAtLeast(1)
            // A queued reservation that no longer fits is rejected so its page can be replanned
            // at the smaller size instead of waiting forever or running past the new limit.
            admitWaiting()
        }
    }

    private fun admitWaiting() {
        while (true) {
            val head = queue.firstOrNull() ?: return
            if (head.units > total) {
                queue.removeFirst()
                head.granted.completeExceptionally(BudgetTooSmallException(total))
                continue
            }
            if (used + head.units > total) return
            queue.removeFirst()
            used += head.units
            head.admitted = true
            head.granted.complete(Unit)
        }
    }
}
