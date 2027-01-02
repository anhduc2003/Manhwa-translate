package com.manhwatranslate.live

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LiveScreenTextTest {

    @Test
    fun `noise blocks are not worth translating`() {
        assertFalse(LiveScreenText.isTranslatable("E"))
        assertFalse(LiveScreenText.isTranslatable("×"))
        assertFalse(LiveScreenText.isTranslatable("12"))
        assertFalse(LiveScreenText.isTranslatable("  "))
        assertTrue(LiveScreenText.isTranslatable("HP"))
        assertTrue(LiveScreenText.isTranslatable("Bắt đầu"))
        assertTrue(LiveScreenText.isTranslatable("시작"))
    }

    @Test
    fun `whitespace is collapsed before filtering and display`() {
        assertEquals("Start game", LiveScreenText.clean("  Start \n game  "))
        assertEquals("Bắt đầu trò chơi", LiveScreenText.clean("Bắt   đầu\t trò chơi"))
    }

    @Test
    fun `already Vietnamese text is skipped when the target is Vietnamese`() {
        assertTrue(LiveScreenText.looksLikeTarget("Bắt đầu trò chơi", TranslationLanguage.VIETNAMESE))
        assertFalse(LiveScreenText.looksLikeTarget("Start game", TranslationLanguage.VIETNAMESE))
        assertFalse(LiveScreenText.looksLikeTarget("Bắt đầu", TranslationLanguage.ENGLISH))
    }

    @Test
    fun `a concrete source pick wins over the app script hint`() {
        assertEquals(
            SourceScript.KOREAN,
            LiveScreenText.scriptFor(SourceLanguage.KOREAN, SourceScript.JAPANESE),
        )
        assertEquals(
            SourceScript.JAPANESE,
            LiveScreenText.scriptFor(SourceLanguage.AUTO, SourceScript.JAPANESE),
        )
        assertEquals(
            SourceScript.LATIN,
            LiveScreenText.scriptFor(SourceLanguage.AUTO, SourceScript.AUTO),
        )
    }

    @Test
    fun `filtering clamps boxes and drops key prompts`() {
        val blocks = listOf(
            LiveOcrBlock("Start", RectI(10, 20, 110, 60)),
            LiveOcrBlock("E", RectI(200, 200, 220, 220)),
            LiveOcrBlock("Bắt đầu", RectI(30, 100, 150, 140)),
            LiveOcrBlock("Clamped", RectI(-20, -10, 900, 1800)),
            LiveOcrBlock("Too small", RectI(0, 0, 2, 2)),
        )
        val filtered = LiveScreenText.filterBlocks(
            blocks = blocks,
            captureWidth = 720,
            captureHeight = 1600,
            target = TranslationLanguage.VIETNAMESE,
        )
        assertEquals(listOf("Start", "Clamped"), filtered.map { it.text })
        assertEquals(RectI(0, 0, 720, 1600), filtered.last().box)
    }

    @Test
    fun `wrapped lines of one sentence are merged`() {
        val blocks = listOf(
            LiveOcrBlock("Anti-Harassment and Interactive Groups", RectI(40, 100, 400, 140)),
            LiveOcrBlock("Settings", RectI(40, 138, 130, 178)),
        )
        val merged = LiveScreenText.mergeWrappedBlocks(blocks, 720, 1600)
        assertEquals(1, merged.size)
        assertEquals("Anti-Harassment and Interactive Groups Settings", merged.single().text)
        assertEquals(RectI(40, 100, 400, 178), merged.single().box)
    }

    @Test
    fun `a title and its smaller subtitle stay separate`() {
        val blocks = listOf(
            LiveOcrBlock("Homepage For You", RectI(40, 100, 300, 144)),
            LiveOcrBlock("Language/Auto-Play only on Wi-Fi", RectI(40, 148, 420, 176)),
        )
        val merged = LiveScreenText.mergeWrappedBlocks(blocks, 720, 1600)
        assertEquals(2, merged.size)
        assertEquals("Homepage For You", merged[0].text)
        assertEquals("Language/Auto-Play only on Wi-Fi", merged[1].text)
    }

    @Test
    fun `side-by-side columns and separate rows are not merged`() {
        val columns = listOf(
            LiveOcrBlock("Left", RectI(20, 100, 120, 140)),
            LiveOcrBlock("Right", RectI(200, 100, 320, 140)),
        )
        assertEquals(2, LiveScreenText.mergeWrappedBlocks(columns, 720, 1600).size)

        val rows = listOf(
            LiveOcrBlock("Timer", RectI(40, 100, 130, 140)),
            LiveOcrBlock("Sleep Reminder", RectI(40, 200, 300, 240)),
        )
        assertEquals(2, LiveScreenText.mergeWrappedBlocks(rows, 720, 1600).size)
    }

    @Test
    fun `capture resolution keeps the aspect ratio and caps the long side`() {
        assertEquals(864 to 1920, LiveScreenText.captureSize(1080, 2400, 1920))
        assertEquals(1920 to 864, LiveScreenText.captureSize(2400, 1080, 1920))
        assertEquals(720 to 1600, LiveScreenText.captureSize(720, 1600, 1920))
        assertEquals(1 to 1, LiveScreenText.captureSize(0, 1600, 1600))
    }

    @Test
    fun `capture boxes scale to the overlay`() {
        val scaled = LiveScreenText.scaleBox(
            box = RectI(72, 160, 360, 320),
            captureWidth = 720,
            captureHeight = 1600,
            viewWidth = 1080,
            viewHeight = 2400,
        )
        assertEquals(RectI(108, 240, 540, 480), scaled)

        val edge = LiveScreenText.scaleBox(
            box = RectI(720, 1600, 720, 1600),
            captureWidth = 720,
            captureHeight = 1600,
            viewWidth = 1080,
            viewHeight = 2400,
        )
        assertTrue(edge.right <= 1080 && edge.bottom <= 2400)
        assertTrue(edge.left < 1080 && edge.top < 2400)
    }

    @Test
    fun `fingerprint follows words, not tiny box or punctuation changes`() {
        val box = RectI(0, 0, 100, 40)
        val moved = RectI(3, 2, 104, 43)
        val a = LiveScreenText.fingerprint(listOf(LiveOcrBlock("Start", box)))
        val sameWordsMoved = LiveScreenText.fingerprint(listOf(LiveOcrBlock("Start", moved)))
        val sameWordsPunctuation = LiveScreenText.fingerprint(listOf(LiveOcrBlock("start.", box)))
        val changed = LiveScreenText.fingerprint(listOf(LiveOcrBlock("Continue", box)))
        assertEquals(a, sameWordsMoved)
        assertEquals(a, sameWordsPunctuation)
        assertNotEquals(a, changed)
    }

    @Test
    fun `cache key ignores case and trailing punctuation`() {
        assertEquals(
            LiveScreenText.cacheKey("Playback Settings"),
            LiveScreenText.cacheKey("  playback settings. "),
        )
        assertEquals("playback settings", LiveScreenText.cacheKey("Playback Settings"))
    }
}
