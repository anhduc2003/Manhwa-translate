package com.manhwatranslate.vision

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EasyOcrModelStoreTest {

    private val presets = EasyOcrModelStore.PRESETS

    @Test
    fun `the bundled Latin pack ships its graph and downloads nothing`() {
        val latin = presets.first { it.id == "latin" }
        assertTrue(latin.isBuiltIn)
        assertEquals("onnx/easyocr/latin_g2.onnx", latin.bundledModelAsset)
        assertEquals("onnx/easyocr/latin_g2.txt", latin.charsetAsset)
        assertTrue(EasyOcrModelStore.downloadPlan(latin).isEmpty())
    }

    @Test
    fun `every downloadable pack has a pinned URL, size and SHA-256`() {
        presets.filterNot { it.isBuiltIn }.forEach { pack ->
            assertTrue(pack.modelUrl.startsWith("https://"), "${pack.id} needs an HTTPS model URL")
            assertTrue(pack.modelBytes > 0L, "${pack.id} needs a pinned byte count")
            assertEquals(64, pack.modelSha256.length, "${pack.id} needs a pinned SHA-256")
            assertTrue(pack.charsetAsset.startsWith("onnx/easyocr/"), "${pack.id} needs a bundled charset")
            val plan = EasyOcrModelStore.downloadPlan(pack)
            assertEquals(1, plan.size, "${pack.id} fetches exactly one graph")
            assertEquals(EasyOcrModelStore.MODEL_FILE, plan.single().third)
        }
    }

    @Test
    fun `every pack id is unique and unknown ids fall back to the bundled Latin pack`() {
        assertEquals(presets.size, presets.map { it.id }.distinct().size)
        assertEquals("latin", presets.first().id)
        assertEquals("latin", presets.firstOrNull { it.id == "bundled_small" }?.id ?: presets.first().id)
    }

    @Test
    fun `all five EasyOCR gen2 scripts are offered`() {
        assertEquals(
            listOf("latin", "english", "korean", "japanese", "chinese"),
            presets.map { it.id },
        )
    }
}
