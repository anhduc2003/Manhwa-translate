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

    @Test
    fun `lowering the budget makes the next page wait until the running one hands its share back`() =
        runBlocking {
            val budget = PixelBudget(200)
            assertEquals(179, budget.acquire(179))
            assertEquals(200, budget.capacity())
            assertEquals(179, budget.used())

            // The reader ran out of memory and the session now spends half of what it did.
            budget.resize(96)
            assertEquals(96, budget.capacity())

            launch { budget.acquire(90) }
            awaitWaiting(budget, 1)

            budget.release(179)
            awaitWaiting(budget, 0)
            assertEquals(90, budget.used())
        }

    @Test
    fun `shrinking rejects a queued reservation so its page can be replanned`() = runBlocking {
        val budget = PixelBudget(200)
        budget.acquire(179)
        var rejected: BudgetTooSmallException? = null
        val queued = launch {
            try {
                budget.acquire(179)
            } catch (error: BudgetTooSmallException) {
                rejected = error
            }
        }
        awaitWaiting(budget, 1)

        budget.resize(96)
        withTimeout(2_000) { queued.join() }
        assertEquals(96, budget.capacity())
        assertEquals(96, rejected?.available)
        assertEquals(0, budget.waiting())

        budget.release(179)
        assertEquals(90, withTimeout(2_000) { budget.acquire(90) })
        budget.release(90)
    }

    @Test
    fun `raising the budget admits the pages already waiting, in order`() = runBlocking {
        val budget = PixelBudget(50)
        budget.acquire(50)
        val admitted = ArrayList<String>()
        val first = launch { budget.acquire(60); admitted += "first" }
        awaitWaiting(budget, 1)
        val second = launch { budget.acquire(10); admitted += "second" }
        awaitWaiting(budget, 2)

        budget.resize(130)
        withTimeout(2_000) { first.join() }
        withTimeout(2_000) { second.join() }

        assertEquals(listOf("first", "second"), admitted)
        // The first waiter asked for 60 while the budget was 50, so it was clamped to 50 when it
        // queued; both are admitted once the budget grows to 130.
        assertEquals(110, budget.used())
        budget.release(110)
        assertEquals(0, budget.waiting())
    }

    private suspend fun awaitWaiting(budget: PixelBudget, expected: Int) {
        withTimeout(2_000) {
            while (budget.waiting() != expected) delay(1)
        }
    }
}
