package com.manhwatranslate.ai

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Which engine answers a chat message, and which key it is answered with. */
class AiAssistantRoutingTest {

    private fun service(saved: Map<String, String> = emptyMap()) = AiAssistantService(
        localLlmResolver = { throw UnsupportedOperationException("no local model in this test") },
        savedKeyFor = { preset -> saved[preset.id].orEmpty() },
    )

    @Test
    fun `a connected cloud model answers instead of the offline planner`() {
        val ai = service()
        listOf(
            AiProviderPreset.KILO_FREE,
            AiProviderPreset.GEMINI,
            AiProviderPreset.OPENAI,
            AiProviderPreset.DEEPSEEK,
        ).forEach { preset ->
            assertFalse(
                ai.usesOfflinePlanner(preset, hybridInstantOffline = true),
                "${preset.id} must call its own model even with hybrid instant on",
            )
        }
    }

    @Test
    fun `the offline engine keeps the instant planner`() {
        val ai = service()
        assertTrue(ai.usesOfflinePlanner(AiProviderPreset.LOCAL_INSTANT, hybridInstantOffline = true))
        assertTrue(ai.usesOfflinePlanner(AiProviderPreset.LOCAL_INSTANT, hybridInstantOffline = false))
        // A downloaded GGUF model still lets the instant planner answer clear commands first.
        assertTrue(ai.usesOfflinePlanner(AiProviderPreset.LOCAL_GGUF, hybridInstantOffline = true))
        assertFalse(ai.usesOfflinePlanner(AiProviderPreset.LOCAL_GGUF, hybridInstantOffline = false))
    }

    @Test
    fun `a blank field uses the key saved for the preset`() {
        val ai = service(mapOf("gemini" to "AIza-saved"))
        assertEquals("AIza-saved", ai.resolveKey(AiProviderPreset.GEMINI, ""))
        assertEquals("AIza-saved", ai.resolveKey(AiProviderPreset.GEMINI, "   "))
        assertEquals("AIza-typed", ai.resolveKey(AiProviderPreset.GEMINI, "AIza-typed"))
        assertEquals("", ai.resolveKey(AiProviderPreset.OPENAI, ""))
    }
}
