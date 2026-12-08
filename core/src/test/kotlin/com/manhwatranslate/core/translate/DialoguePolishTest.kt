package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DialoguePolishTest {

    private fun polish(source: String, translated: String, terms: List<GlossaryTerm> = emptyList()) =
        DialoguePolish.polish(source, translated, TranslationLanguage.VIETNAMESE, terms)

    @Test
    fun `a label and the batch marker never reach the bubble`() {
        assertEquals("Cậu đang làm gì đấy?", polish("뭐 해?", "Bản dịch: [[1]] Cậu đang làm gì đấy?"))
        assertEquals("Cậu đang làm gì đấy?", polish("뭐 해?", "\\[1\\] Cậu đang làm gì đấy?"))
    }

    @Test
    fun `quotes added by the model are dropped but the source's own quotes are kept`() {
        assertEquals("Cậu đi đâu đấy?", polish("어디 가?", "\"Cậu đi đâu đấy?\""))
        assertEquals("\"Cậu đi đâu đấy?\"", polish("\"어디 가?\"", "\"Cậu đi đâu đấy?\""))
    }

    @Test
    fun `a lost question mark comes back from the source`() {
        assertEquals("Cậu nói thật đấy?", polish("정말이야?", "Cậu nói thật đấy."))
        assertEquals("Chạy đi!", polish("도망쳐!", "Chạy đi"))
    }

    @Test
    fun `a statement never gains an exclamation mark`() {
        assertEquals("Tôi sẽ về.", polish("돌아올게.", "Tôi sẽ về."))
    }

    @Test
    fun `the first letter of a bubble is capitalised`() {
        assertEquals("Xin chào.", polish("안녕.", "xin chào."))
    }

    @Test
    fun `a term the model left in the source script gets the chapter's rendering`() {
        val terms = listOf(GlossaryTerm("마수", "Ma thú"))
        assertEquals("Ma thú đang tới!", polish("마수가 온다!", "마수 đang tới!", terms))
    }

    @Test
    fun `stretched ellipses collapse and spaces before punctuation go away`() {
        assertEquals("Tôi… không biết.", polish("몰라...", "Tôi…  không biết ."))
    }

    @Test
    fun `a term whose translation starts with its source is rewritten once`() {
        val tuning = TranslationTuning(glossaryRules = "Em = Em gái")
        val terms = GlossarySheet.parse(tuning.glossaryRules)
        val localized = ComicStyleLocalizer.localize(
            translated = "Em ơi.",
            source = "Em ơi.",
            target = TranslationLanguage.VIETNAMESE,
            tuning = tuning,
            applyComicStyle = false,
            applyGlossary = false,
        )
        assertEquals("Em gái ơi.", DialoguePolish.polish("Em ơi.", localized, TranslationLanguage.VIETNAMESE, terms))
    }

    @Test
    fun `a reasoning block never leaves its opening tag in the bubble`() {
        assertEquals("Gì cơ?", DialoguePolish.firstDialogueBlock("<think>so sánh hai cách dịch</think>\nGì cơ?"))
        assertEquals("Gì cơ?", polish("뭐?", "<think>so sánh hai cách dịch</think>\nGì cơ?"))
    }

    @Test
    fun `uppercase lettering from an English page comes back as sentence case`() {
        assertEquals("Cô ấy thật sự rất đẹp!", polish("SHE IS REALLY NICE!", "CÔ ẤY THẬT SỰ RẤT ĐẸP!"))
    }

    @Test
    fun `a sentence that is already mixed case is left alone`() {
        assertEquals("Cô ấy thật sự rất đẹp!", polish("SHE IS REALLY NICE!", "Cô ấy thật sự rất đẹp!"))
    }

    @Test
    fun `the first complete answer is the one used`() {
        val raw = "Here is the translation:\n\nCậu đang làm gì đấy?\n\nCậu đang làm gì đấy?"
        assertEquals("Cậu đang làm gì đấy?", DialoguePolish.firstDialogueBlock(raw))
    }
}
