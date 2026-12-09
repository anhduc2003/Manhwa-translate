package com.manhwatranslate.core.translate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TranslationMemoryTest {

    @Test
    fun `answers are keyed by variant and script`() {
        val memory = TranslationMemory()
        memory.put("v1", "KOREAN", "안녕", "Chào")
        assertEquals("Chào", memory.get("v1", "KOREAN", "안녕"))
        assertNull(memory.get("v1", "JAPANESE", "안녕"))
        assertNull(memory.get("v2", "KOREAN", "안녕"))
    }

    @Test
    fun `blank translations are not remembered`() {
        val memory = TranslationMemory()
        memory.put("v1", "KOREAN", "안녕", "   ")
        assertEquals(0, memory.size())
    }

    @Test
    fun `the least recently used line is dropped past capacity`() {
        val memory = TranslationMemory(capacity = 2)
        memory.put("v1", "KOREAN", "a", "1")
        memory.put("v1", "KOREAN", "b", "2")
        assertEquals("1", memory.get("v1", "KOREAN", "a"))
        memory.put("v1", "KOREAN", "c", "3")
        assertEquals(2, memory.size())
        assertEquals("1", memory.get("v1", "KOREAN", "a"))
        assertEquals("3", memory.get("v1", "KOREAN", "c"))
        assertEquals(3, memory.stats().saved)
    }

    @Test
    fun `clearing forgets both lines and counters`() {
        val memory = TranslationMemory()
        memory.put("v1", "KOREAN", "a", "1")
        memory.get("v1", "KOREAN", "a")
        memory.get("v1", "KOREAN", "missing")
        assertEquals(TranslationMemory.Stats(hits = 1, misses = 1), memory.stats())
        memory.clear()
        assertEquals(0, memory.size())
        assertEquals(TranslationMemory.Stats(0, 0), memory.stats())
    }
}
