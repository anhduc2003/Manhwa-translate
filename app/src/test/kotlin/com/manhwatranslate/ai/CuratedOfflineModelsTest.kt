package com.manhwatranslate.ai

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CuratedOfflineModelsTest {

    @Test
    fun `every preset downloads one gguf file over https`() {
        CuratedOfflineModels.presets.forEach { preset ->
            assertTrue(preset.url.startsWith("https://"), preset.title)
            assertTrue(preset.url.endsWith(".gguf"), preset.title)
            assertTrue(preset.title.isNotBlank() && preset.speedBadge.isNotBlank(), preset.title)
        }
    }

    @Test
    fun `the list offers a high-quality tier above three billion parameters`() {
        val titles = CuratedOfflineModels.presets.map { it.title }
        assertTrue(titles.any { "7B" in it }, "7B option")
        assertTrue(titles.any { "12B" in it }, "12B option")
        assertTrue(titles.any { "14B" in it }, "14B option")
        assertEquals(titles.size, titles.distinct().size)
    }
}
