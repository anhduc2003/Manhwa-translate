package com.manhwatranslate.core.translate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModelMemoryGuardTest {

    @Test
    fun `a model that fits the phone is allowed`() {
        assertNull(ModelMemoryGuard.rejection(modelBytes = 4_700_000_000, totalRamBytes = 12_000_000_000))
    }

    @Test
    fun `a model bigger than the phone is refused with the numbers`() {
        val message = ModelMemoryGuard.rejection(modelBytes = 7_300_000_000, totalRamBytes = 8_000_000_000)
            ?: error("expected a rejection")
        assertTrue(message.contains("7.3 GB"), message)
        assertTrue(message.contains("8 GB"), message)
        assertTrue(message.contains("3B") || message.contains("7B"), message)
    }

    @Test
    fun `an unreadable size is not a verdict`() {
        assertNull(ModelMemoryGuard.rejection(modelBytes = 0, totalRamBytes = 8_000_000_000))
        assertNull(ModelMemoryGuard.rejection(modelBytes = 4_000_000_000, totalRamBytes = 0))
    }

    @Test
    fun `the same model is refused on an eight gigabyte phone and allowed on a sixteen`() {
        assertEquals(
            true,
            ModelMemoryGuard.rejection(6_800_000_000, 8_000_000_000) != null,
        )
        assertEquals(
            false,
            ModelMemoryGuard.rejection(6_800_000_000, 16_000_000_000) != null,
        )
    }
}
