package com.manhwatranslate.web

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Admits pages by the pixel buffers they hold, first come first served, so a tall strip is not
 * starved by a stream of small ones. A request takes all its units at once or waits in line, so no
 * page holds half a reservation.
 */
internal class PixelBudget(private val total: Int) {

    private class Waiter(val units: Int) {
        val granted = CompletableDeferred<Unit>()
    }

    private val mutex = Mutex()
    private val queue = ArrayDeque<Waiter>()
    private var used = 0

    suspend fun acquire(units: Int): Int {
        val need = units.coerceIn(1, total)
        val waiter = mutex.withLock {
            if (queue.isEmpty() && used + need <= total) {
                used += need
                return need
            }
            Waiter(need).also { queue.addLast(it) }
        }
        try {
            waiter.granted.await()
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                mutex.withLock {
                    if (waiter.granted.isCompleted) {
                        used -= need
                    } else {
                        queue.remove(waiter)
                    }
                    admitWaiting()
                }
            }
            throw error
        }
        return need
    }

    suspend fun release(units: Int) {
        mutex.withLock {
            used -= units
            admitWaiting()
        }
    }

    internal suspend fun waiting(): Int = mutex.withLock { queue.size }

    private fun admitWaiting() {
        while (true) {
            val head = queue.firstOrNull() ?: return
            if (used + head.units > total) return
            queue.removeFirst()
            used += head.units
            head.granted.complete(Unit)
        }
    }
}
