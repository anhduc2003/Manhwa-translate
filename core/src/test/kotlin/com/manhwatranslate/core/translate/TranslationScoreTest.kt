package com.manhwatranslate.core.translate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TranslationScoreTest {

    @Test
    fun `an identical line scores one`() {
        assertEquals(1.0, TranslationScore.chrF("Cậu đang làm gì đấy?", "Cậu đang làm gì đấy?"), 1e-9)
    }

    @Test
    fun `case and spacing do not change the score`() {
        assertEquals(
            TranslationScore.chrF("Cậu đang làm gì đấy?", "Cậu đang làm gì đấy?"),
            TranslationScore.chrF("cậu  đang làm gì đấy?", "Cậu đang làm gì đấy?"),
            1e-9,
        )
    }

    @Test
    fun `a closer translation scores higher than a paraphrase`() {
        val reference = "Bỏ kiếm xuống, ta tha cho ngươi sống."
        val close = "Bỏ kiếm xuống, ta để ngươi sống."
        val far = "Thanh kiếm này rất nặng và trời thì đang mưa to."
        assertTrue(TranslationScore.chrF(close, reference) > TranslationScore.chrF(far, reference))
    }

    @Test
    fun `an empty answer scores zero`() {
        assertEquals(0.0, TranslationScore.chrF("", "Xin chào"), 1e-9)
        assertEquals(0.0, TranslationScore.chrF("   ", "Xin chào"), 1e-9)
    }

    @Test
    fun `a page averages over every line`() {
        val score = TranslationScore.averageChrF(
            listOf("Cậu đang làm gì đấy?", "Chạy đi!"),
            listOf("Cậu đang làm gì đấy?", "Chạy đi!"),
        )
        assertEquals(1.0, score, 1e-9)
    }

    @Test
    fun `the length ratio reports a bubble that grew`() {
        assertEquals(2.0, TranslationScore.lengthRatio("abcd", "ab"), 1e-9)
        assertEquals(0.0, TranslationScore.lengthRatio("abcd", ""), 1e-9)
    }
}
