package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HeatmapRegionsTest {

    @Test
    fun `tiles cover non-empty image and stay inside bounds`() {
        val tiles = HeatmapRegions.tiles(800, 1000)
        assertTrue(tiles.isNotEmpty())
        assertEquals(0, tiles.first().left)
        assertEquals(0, tiles.first().top)
        assertEquals(800, tiles.maxOf { it.right })
        assertEquals(1000, tiles.maxOf { it.bottom })
    }

    @Test
    fun `writeInput packs normalised RGB channels into 3x192x192 buffer`() {
        val image = ArgbImage.filled(400, 400, Colors.opaque(255, 128, 0))
        val buffer = FloatArray(3 * HeatmapRegions.INPUT * HeatmapRegions.INPUT)
        HeatmapRegions.writeInput(image, RectI(0, 0, HeatmapRegions.TILE, HeatmapRegions.TILE), buffer)
        val plane = HeatmapRegions.INPUT * HeatmapRegions.INPUT
        assertEquals(1f, buffer[0], 0.01f)
        assertEquals(128f / 255f, buffer[plane], 0.02f)
        assertEquals(0f, buffer[2 * plane], 0.01f)
    }

    @Test
    fun `proposals extract connected regions above threshold and uncover skips known ones`() {
        val prob = FloatArray(HeatmapRegions.INPUT * HeatmapRegions.INPUT)
        // Paint a 30x20 patch in input space (= 60x40 in tile space, area 2400 >= MIN_AREA).
        for (y in 20 until 40) {
            for (x in 30 until 60) {
                prob[y * HeatmapRegions.INPUT + x] = 0.9f
            }
        }
        val found = HeatmapRegions.proposals(prob, threshold = 0.7f).map { TextProposal(it) }
        assertEquals(listOf(TextProposal(RectI(60, 40, 120, 80))), found)

        val missed = HeatmapRegions.uncovered(found, listOf(RectI(58, 38, 122, 82)))
        assertTrue(missed.isEmpty())

        val kept = HeatmapRegions.uncovered(found, listOf(RectI(200, 200, 260, 240)))
        assertEquals(found, kept)
    }

    @Test
    fun `mergeOverlapping keeps touching or slightly clipping boxes separate and merges true overlap`() {
        val left = RectI(10, 10, 110, 110)
        val touching = RectI(110, 10, 210, 110)
        val tinyCornerClip = RectI(106, 106, 206, 206) // intersection 4x4 = 16 / 10000 < 0.35
        val duplicate = RectI(20, 20, 100, 100) // completely inside left

        val merged = HeatmapRegions.mergeOverlapping(listOf(left, touching, tinyCornerClip, duplicate))
        assertEquals(3, merged.size, "expected 3 distinct boxes, got $merged")
        assertTrue(merged.contains(left))
        assertTrue(merged.contains(touching))
        assertTrue(merged.contains(tinyCornerClip))
    }
}
