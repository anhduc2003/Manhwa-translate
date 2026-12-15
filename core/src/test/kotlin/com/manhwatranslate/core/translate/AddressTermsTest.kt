package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AddressTermsTest {

    @Test
    fun `a Korean noona and oppa imply an age-and-gender-aware pair`() {
        val signals = AddressTerms.signals(
            listOf("오빠, 이거 봐!", "누나가 왜 그래?", "오빠 정말 몰라?"),
            SourceScript.KOREAN,
        )
        val oppa = signals.first { it.term == "오빠" }
        assertEquals("em–anh", oppa.suggestion)
        assertEquals(2, oppa.hits)
        assertTrue(signals.any { it.term == "누나" && it.suggestion == "em–chị" })
    }

    @Test
    fun `a profanity is not read as the honorific suffix`() {
        val signals = AddressTerms.signals(
            listOf("씨발 뭐야 이게", "민준 씨, 안녕하세요"),
            SourceScript.KOREAN,
        )
        val sui = signals.first { it.term == "씨" }
        // One honorific in the second line, none from the swear in the first.
        assertEquals(1, sui.hits)
    }

    @Test
    fun `Japanese honorifics map to the same kind of relationship`() {
        val signals = AddressTerms.signals(
            listOf("田中さん、先輩に聞いてみよう", "お前、何言ってんだ"),
            SourceScript.JAPANESE,
        )
        assertTrue(signals.any { it.term == "さん" && it.suggestion == "tôi–cậu/anh/chị" })
        assertTrue(signals.any { it.term == "先輩" && it.meaning.contains("tiền bối") })
        assertTrue(signals.any { it.term == "お前" && it.suggestion == "tao–mày" })
    }

    @Test
    fun `Chinese palace honorifics keep the castes`() {
        val signals = AddressTerms.signals(
            listOf("陛下，臣有要事禀报", "师兄，师父在找你"),
            SourceScript.CHINESE,
        )
        assertTrue(signals.any { it.term == "陛下" && it.suggestion == "thần–bệ hạ" })
        assertTrue(signals.any { it.term == "师兄" })
        assertTrue(signals.any { it.term == "师父" })
    }

    @Test
    fun `ordinary Korean words that start like a title are not address terms`() {
        val signals = AddressTerms.signals(
            listOf("날씨가 형편없어", "왕따 당했어", "형편없는 놈"),
            SourceScript.KOREAN,
        )
        assertTrue(signals.none { it.term in setOf("형", "왕", "씨") }, signals.toString())
    }

    @Test
    fun `a Korean title is still read when a particle follows it`() {
        val signals = AddressTerms.signals(
            listOf("형이 왔어", "왕께서 오셨다"),
            SourceScript.KOREAN,
        )
        assertTrue(signals.any { it.term == "형" })
        assertTrue(signals.any { it.term == "왕" })
    }

    @Test
    fun `Japanese honorifics inside ordinary words are not address terms`() {
        val signals = AddressTerms.signals(
            listOf("たくさん食べたね", "ちゃんとやってよ"),
            SourceScript.JAPANESE,
        )
        assertTrue(signals.none { it.term == "さん" || it.term == "ちゃん" }, signals.toString())
    }

    @Test
    fun `a private matter is not the pronoun watashi`() {
        val signals = AddressTerms.signals(listOf("私立の学校に行く"), SourceScript.JAPANESE)
        assertTrue(signals.none { it.term == "私" }, signals.toString())
    }

    @Test
    fun `an adult is not a lord`() {
        val signals = AddressTerms.signals(listOf("成年大人は責任を負う"), SourceScript.CHINESE)
        assertTrue(signals.none { it.term == "大人" }, signals.toString())
    }

    @Test
    fun `a page with no address term produces no signal`() {
        assertTrue(AddressTerms.signals(listOf("...", "!!"), SourceScript.KOREAN).isEmpty())
    }

    @Test
    fun `a known script does not report another script's terms`() {
        val signals = AddressTerms.signals(
            listOf("오빠, さん, 陛下"),
            SourceScript.KOREAN,
        )
        assertTrue(signals.all { it.script == SourceScript.KOREAN })
        assertFalse(signals.any { it.term == "さん" || it.term == "陛下" })
    }

    @Test
    fun `the strongest signals come first and the list stays short`() {
        val lines = List(5) { "오빠" } + listOf("누나", "아저씨", "선배", "후배", "동생", "왕")
        val signals = AddressTerms.signals(lines, SourceScript.KOREAN, limit = 3)
        assertEquals(3, signals.size)
        assertEquals("오빠", signals.first().term)
        assertEquals(5, signals.first().hits)
    }

    @Test
    fun `a note reads as one prompt line`() {
        val note = AddressTerms.signals(listOf("오빠"), SourceScript.KOREAN).first().note()
        assertTrue(note.contains("오빠"))
        assertTrue(note.contains("em–anh"))
    }
}
