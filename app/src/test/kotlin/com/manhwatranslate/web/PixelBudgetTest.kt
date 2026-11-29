package com.manhwatranslate.web

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PixelBudgetTest {

    @Test
    fun `requests that fit are granted at once and clamped to the budget`() = runBlocking {
        val budget = PixelBudget(10)

        assertEquals(1, budget.acquire(0))
        budget.release(1)
        assertEquals(10, budget.acquire(50))
        budget.release(10)
        assertEquals(0, budget.waiting())
    }

    @Test
    fun `a request waits in line even when it would fit beside a waiting one`() = runBlocking {
        val budget = PixelBudget(10)
        budget.acquire(8)
        val big = CompletableDeferred<Unit>()
        val bigJob = launch { budget.acquire(5); big.complete(Unit) }
        awaitWaiting(budget, 1)

        val small = launch { budget.acquire(1) }
        awaitWaiting(budget, 2)

        budget.release(8)
        withTimeout(2_000) { big.await() }
        small.join()
        bigJob.join()
        assertEquals(0, budget.waiting())
    }

    @Test
    fun `cancelling a waiting request does not leak its units`() = runBlocking {
        val budget = PixelBudget(4)
        budget.acquire(4)
        val waiter: Job = launch { budget.acquire(4) }
        awaitWaiting(budget, 1)

        waiter.cancelAndJoin()
        budget.release(4)

        assertEquals(4, withTimeout(2_000) { budget.acquire(4) })
    }

    private suspend fun awaitWaiting(budget: PixelBudget, expected: Int) {
        withTimeout(2_000) {
            while (budget.waiting() != expected) delay(1)
        }
    }
}
