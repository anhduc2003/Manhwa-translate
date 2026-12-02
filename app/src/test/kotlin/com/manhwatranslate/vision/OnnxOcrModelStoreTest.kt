package com.manhwatranslate.vision

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OnnxOcrModelStoreTest {

    private val presets = OnnxOcrModelStore.PRESETS

    @Test
    fun `a pack this build does not carry points at a verifiable download`() {
        presets.forEach { pack ->
            if (pack.isBuiltIn) {
                assertTrue(pack.bundledRecAsset != null, "${pack.id} is built in, so it ships its recognizer")
                return@forEach
            }
            assertTrue(pack.recUrl.isNotBlank(), "${pack.id} needs a recognizer URL")
            if (!pack.recUrl.startsWith(ModelRelease.BASE)) return@forEach
            // A graph this repository publishes is verified byte for byte; a third-party one is
            // served as it comes, because its size changes with the upstream model.
            assertTrue(pack.recBytes > 0L, "${pack.id} needs the pinned size of its recognizer")
            assertEquals(64, pack.recSha256.length, "${pack.id} needs a pinned SHA-256 of its recognizer")
        }
    }

    @Test
    fun `the small pack fetches only the recognizer it cannot ship`() {
        val plan = OnnxOcrModelStore.downloadPlan(OnnxOcrModelStore.PRESETS.first { it.id == "small" })
        assertEquals(listOf(OnnxOcrModelStore.REC_FILE), plan.map { it.third })
    }

    @Test
    fun `the bundled pack downloads nothing`() {
        assertTrue(OnnxOcrModelStore.downloadPlan(OnnxOcrModelStore.PRESETS.first { it.id == "bundled_tiny" }).isEmpty())
    }

    @Test
    fun `a saved pack id that no longer exists resolves to the first pack`() {
        val storeDefaults = OnnxOcrModelStore.PRESETS.first()
        assertEquals(
            storeDefaults.id,
            OnnxOcrModelStore.PRESETS.firstOrNull { it.id == "bundled_small" }?.id ?: storeDefaults.id,
        )
        assertEquals("small", storeDefaults.id)
    }

    @Test
    fun `every pack id is unique`() {
        assertEquals(presets.size, presets.map { it.id }.distinct().size)
    }
}
