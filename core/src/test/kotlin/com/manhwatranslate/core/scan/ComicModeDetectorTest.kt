package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.ComicModePreference
import com.manhwatranslate.core.model.ComicModeSource
import com.manhwatranslate.core.model.SourceScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ComicModeDetectorTest {

    private val white = Colors.opaque(252, 252, 252)
    private val ink = Colors.opaque(20, 20, 20)

    private fun grayPage(width: Int = 600, height: Int = 900): ArgbImage {
        val page = ArgbImage.filled(width, height, white)
        for (y in 80 until height - 80) {
            for (x in 60 until width - 60) {
                if ((x / 7 + y / 11) % 5 == 0) page.set(x, y, Colors.opaque(120, 120, 120))
            }
        }
        return page
    }

    private fun colorPage(width: Int = 600, height: Int = 900): ArgbImage {
        val page = ArgbImage(width, height, IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            Colors.opaque(
                30 + (x * 160 / width),
                80 + (y * 100 / height),
                150 + ((x + y) % 80),
            )
        })
        return page
    }

    private fun colorStrip(): ArgbImage = colorPage(400, 2400)

    @Test
    fun `a black and white paged page resolves to manga`() {
        val plan = ComicModeDetector.resolve(
            page = grayPage(),
            preference = ComicModePreference.AUTO,
        )
        assertEquals(ComicMode.MANGA, plan.mode)
        assertEquals(ComicModeSource.AUTO, plan.source)
        assertTrue(plan.confidence >= ComicModeDetector.CONFIDENCE_FLOOR, plan.reasons.joinToString())
    }

    @Test
    fun `a tall colored strip resolves to manhwa`() {
        val plan = ComicModeDetector.resolve(
            page = colorStrip(),
            preference = ComicModePreference.AUTO,
        )
        assertEquals(ComicMode.MANHWA, plan.mode)
        assertTrue(plan.confidence >= ComicModeDetector.CONFIDENCE_FLOOR)
    }

    @Test
    fun `japanese lettering on a colored paged page still resolves to manga`() {
        val plan = ComicModeDetector.resolve(
            page = colorPage(),
            preference = ComicModePreference.AUTO,
            scriptHint = SourceScript.JAPANESE,
        )
        assertEquals(ComicMode.MANGA, plan.mode)
    }

    @Test
    fun `a grey korean page resolves to manhwa, not manga`() {
        val plan = ComicModeDetector.resolve(
            page = grayPage(),
            preference = ComicModePreference.AUTO,
            scriptHint = SourceScript.KOREAN,
        )
        assertEquals(ComicMode.MANHWA, plan.mode)
    }

    @Test
    fun `an explicit preference wins over the page measurement`() {
        val plan = ComicModeDetector.resolve(
            page = colorStrip(),
            preference = ComicModePreference.MANGA,
        )
        assertEquals(ComicMode.MANGA, plan.mode)
        assertEquals(ComicModeSource.USER, plan.source)
    }

    @Test
    fun `no preference keeps the caller's concrete mode`() {
        val plan = ComicModeDetector.resolve(
            page = colorStrip(),
            preference = null,
            fallback = ComicMode.MANGA,
        )
        assertEquals(ComicMode.MANGA, plan.mode)
        assertEquals(ComicModeSource.USER, plan.source)
    }
}
