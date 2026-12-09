package com.manhwatranslate.translate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ModelCatalogTest {

    @Test
    fun `an OpenAI compatible list is read and sorted`() {
        val raw = """
            {"object":"list","data":[
              {"id":"deepseek-chat","object":"model","owned_by":"deepseek"},
              {"id":"gpt-4o-mini","object":"model","owned_by":"openai"}
            ]}
        """.trimIndent()
        assertEquals(listOf("deepseek-chat", "gpt-4o-mini"), ModelCatalog.parseOpenAiModels(raw))
    }

    @Test
    fun `a gateway that answers with a bare array still works`() {
        val raw = """["grok-4-fast-non-reasoning","grok-4","grok-4"]"""
        assertEquals(listOf("grok-4", "grok-4-fast-non-reasoning"), ModelCatalog.parseOpenAiModels(raw))
    }

    @Test
    fun `a models wrapper is accepted too`() {
        val raw = """{"models":[{"name":"glm-4.5-flash"}]}"""
        assertEquals(listOf("glm-4.5-flash"), ModelCatalog.parseOpenAiModels(raw))
    }

    @Test
    fun `junk answers offer nothing instead of crashing`() {
        assertEquals(emptyList<String>(), ModelCatalog.parseOpenAiModels("<html>not json</html>"))
        assertEquals(emptyList<String>(), ModelCatalog.parseOpenAiModels("""{"data":[]}"""))
    }

    @Test
    fun `Gemini lists only models that can answer a prompt`() {
        val raw = """
            {"models":[
              {"name":"models/gemini-2.0-flash","supportedGenerationMethods":["generateContent","countTokens"]},
              {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
              {"name":"models/gemini-1.5-pro","supportedGenerationMethods":["generateContent"]}
            ]}
        """.trimIndent()
        assertEquals(listOf("gemini-1.5-pro", "gemini-2.0-flash"), ModelCatalog.parseGeminiModels(raw))
    }
}
