package com.manhwatranslate.ui

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The guard behind "Huỷ": a cancelled import may finish the save it was already inside, but it must
 * not touch the dialog any more, and it must not open the page it saved.
 */
class ImportRunsTest {

    @Test
    fun `a run owns the dialog until it is cancelled`() {
        val runs = ImportRuns()
        val token = runs.begin()
        assertTrue(runs.owns(token))
    }

    @Test
    fun `a cancelled run stops owning the dialog`() {
        val runs = ImportRuns()
        val token = runs.begin()
        runs.cancel()
        assertFalse(runs.owns(token))
    }

    @Test
    fun `the import that replaced a cancelled one owns the dialog`() {
        val runs = ImportRuns()
        val cancelled = runs.begin()
        runs.cancel()
        val replacement = runs.begin()
        assertFalse(runs.owns(cancelled))
        assertTrue(runs.owns(replacement))

        // Cancelling the replacement must not let the first run report anything either.
        runs.cancel()
        assertFalse(runs.owns(cancelled))
        assertFalse(runs.owns(replacement))
    }

    @Test
    fun `cancelling a finished import leaves the next import alone`() {
        val runs = ImportRuns()
        runs.begin()
        runs.cancel()
        val next = runs.begin()
        assertTrue(runs.owns(next))
    }
}
