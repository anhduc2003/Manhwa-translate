package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * How the four ML Kit models' readings of one tile are compared. The engine reports a confidence
 * per element, and the reading that model was surest of, in the script it was asked to read, is the
 * one that wins the bubble.
 */
class OcrReadingsTest {

    private fun region(
        text: String,
        script: SourceScript,
        box: RectI = RectI(10, 10, 210, 60),
        confidence: Float? = null,
    ): TextRegion = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box, text)),
        text = text,
        script = script,
        confidence = confidence,
    )

    @Test
    fun `the model that was sure of its reading wins the bubble`() {
        val sure = region("안녕하세요", SourceScript.KOREAN, confidence = 0.93f)
        val unsure = region("인녕하사요", SourceScript.KOREAN, confidence = 0.31f)
        val merged = OcrReadings.merge(listOf(listOf(unsure), listOf(sure)))
        assertEquals(1, merged.size)
        assertEquals("안녕하세요", merged.single().text)
    }

    @Test
    fun `confidence does not let a model win with the wrong alphabet`() {
        // The Latin model read the Korean strokes as digits, which it is very sure about; there is
        // no Latin letter in that reading at all, so it is not a reading of this bubble.
        val latin = region("210", SourceScript.LATIN, confidence = 0.99f)
        val korean = region("김밥", SourceScript.KOREAN, confidence = 0.55f)
        val merged = OcrReadings.merge(listOf(listOf(latin), listOf(korean)))
        assertEquals(1, merged.size)
        assertEquals("김밥", merged.single().text)
    }

    @Test
    fun `a tied score goes to the reading that explained more of the bubble`() {
        val shorter = region("GO", SourceScript.LATIN, confidence = 0.8f)
        val longer = region("GOODBYE", SourceScript.LATIN, confidence = 0.8f)
        val merged = OcrReadings.merge(listOf(listOf(shorter), listOf(longer)))
        assertEquals("GOODBYE", merged.single().text)
    }

    @Test
    fun `readings of different bubbles are all kept`() {
        val first = region("HELLO", SourceScript.LATIN, RectI(10, 10, 120, 40), confidence = 0.8f)
        val second = region("GOODBYE", SourceScript.LATIN, RectI(10, 200, 140, 240), confidence = 0.8f)
        val merged = OcrReadings.merge(listOf(listOf(first), listOf(second)))
        assertEquals(setOf("HELLO", "GOODBYE"), merged.map { it.text }.toSet())
    }

    @Test
    fun `a backend that reports no confidence is compared on its script alone`() {
        val noConfidence = region("HELLO", SourceScript.LATIN, confidence = null)
        val weak = region("HELL0", SourceScript.LATIN, confidence = 0.2f)
        val merged = OcrReadings.merge(listOf(listOf(weak), listOf(noConfidence)))
        assertEquals("HELLO", merged.single().text)
    }

    @Test
    fun `a weak but correct reading is still kept when it is the only one`() {
        val weak = region("히읗", SourceScript.KOREAN, confidence = 0.2f)
        assertEquals(1, OcrReadings.merge(listOf(listOf(weak))).size)
    }

    @Test
    fun `a box with no letters in it is not a reading`() {
        val noise = region(">>> ---", SourceScript.LATIN, confidence = 0.9f)
        assertTrue(OcrReadings.merge(listOf(listOf(noise))).isEmpty())
    }

    @Test
    fun `the score weighs both the confidence and the script`() {
        val certain = OcrReadings.score(region("안녕", SourceScript.KOREAN, confidence = 1f))
        val halfSure = OcrReadings.score(region("안녕", SourceScript.KOREAN, confidence = 0.5f))
        assertTrue(certain > halfSure)
        assertEquals(1f, certain, 0.001f)
        val foreign = OcrReadings.score(region("HELLO", SourceScript.KOREAN, confidence = 1f))
        assertEquals(0f, foreign, 0.001f)
    }

    @Test
    fun `an unpinned reading is judged on its confidence alone`() {
        val auto = OcrReadings.score(region("HELLO", SourceScript.AUTO, confidence = 0.8f))
        assertEquals(0.8f, auto, 0.001f)
    }
}
