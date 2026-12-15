package com.manhwatranslate.web

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PagePriorityGateTest {

    @Test
    fun `a page scrolled into view goes before pages already waiting`() = runBlocking {
        val gate = PagePriorityGate(1)
        gate.acquire("running", 2)
        val slow = CompletableDeferred<Unit>()
        val focused = CompletableDeferred<Unit>()
        launch(Dispatchers.Default) {
            gate.acquire("slow", 2)
            slow.complete(Unit)
        }
        delay(40)
        launch(Dispatchers.Default) {
            gate.acquire("focused", 2)
            focused.complete(Unit)
        }
        delay(40)

        gate.reprioritize(setOf("focused"), 0)
        gate.release()
        delay(60)

        assertTrue(focused.isCompleted, "the focused page should take the freed slot")
        assertFalse(slow.isCompleted, "the page queued earlier must wait")
        gate.release()
        delay(60)
        assertTrue(slow.isCompleted)
        gate.release()
    }

    @Test
    fun `equal priorities keep the order pages were queued in`() = runBlocking {
        val gate = PagePriorityGate(1)
        gate.acquire("running", 2)
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        launch(Dispatchers.Default) {
            gate.acquire("first", 1)
            order += "first"
            delay(20)
            gate.release()
        }
        delay(30)
        launch(Dispatchers.Default) {
            gate.acquire("second", 1)
            order += "second"
            gate.release()
        }
        delay(30)
        gate.release()
        delay(100)
        org.junit.jupiter.api.Assertions.assertEquals(listOf("first", "second"), order)
    }
}
