package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.TranslationLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DialogueQualityTest {

    private val target = TranslationLanguage.VIETNAMESE

    private fun kinds(source: String, translated: String) =
        DialogueQuality.inspect(source, translated, target).map { it.kind }

    @Test
    fun `a clean line raises nothing`() {
        assertTrue(kinds("이 검을 내려놓으면 살려주겠다.", "Bỏ kiếm xuống, ta tha cho ngươi sống.").isEmpty())
    }

    @Test
    fun `korean left in a Vietnamese line is blocking`() {
        val issues = DialogueQuality.inspect("뭐 하고 있어?", "뭐 하고 있어? Cậu đang làm gì đấy?", target)
        assertTrue(issues.any { it.kind == DialogueIssueKind.UNTRANSLATED_SCRIPT })
        assertTrue(DialogueQuality.blocking(issues).isNotEmpty())
    }

    @Test
    fun `an untranslated sentence is an echo but a lone name is not`() {
        assertTrue(
            DialogueQuality.inspect("이 검을 내려놓아.", "이 검을 내려놓아.", target)
                .any { it.kind == DialogueIssueKind.SOURCE_ECHO },
        )
        assertTrue(kinds("Luffy", "Luffy").isEmpty())
    }

    @Test
    fun `a paragraph for a shout is a length blowup`() {
        val source = "뭐?"
        val translated = "Cậu đang nói cái gì thế, tôi không hiểu cậu muốn gì cả, hãy nói lại xem nào?"
        assertTrue(kinds(source, translated).contains(DialogueIssueKind.LENGTH_BLOWUP))
    }

    @Test
    fun `a model loop is caught`() {
        val translated = "Tôi không biết. Tôi không biết. Tôi không biết. Tôi không biết."
        assertTrue(kinds("몰라.", translated).contains(DialogueIssueKind.REPETITION))
    }

    @Test
    fun `lost punctuation is reported but does not need another generation`() {
        val issues = DialogueQuality.inspect("정말이야?", "Cậu nói thật đấy.", target)
        assertTrue(issues.any { it.kind == DialogueIssueKind.LOST_ENDING })
        assertTrue(DialogueQuality.blocking(issues).isEmpty())
    }

    @Test
    fun `ordinary dialogue is not mistaken for the gate's own wording`() {
        assertTrue(kinds("빈칸을 남기지 마.", "Đừng bỏ trống chỗ đó.").isEmpty())
    }

    @Test
    fun `an answer that repeats the complaint is blocking`() {
        val issues = DialogueQuality.inspect("뭐?", "Sai: còn chữ gốc; trả lại nguyên văn", target)
        assertTrue(issues.any { it.kind == DialogueIssueKind.MARKUP_LEAK })
    }

    @Test
    fun `prompt markup in a reply is blocking`() {
        val issues = DialogueQuality.inspect("안녕.", "[[1]] Xin chào.", target)
        assertTrue(issues.any { it.kind == DialogueIssueKind.MARKUP_LEAK })
    }

    @Test
    fun `a Korean target is not asked to remove its own script`() {
        val issues = DialogueQuality.inspect(
            "무슨 일이야?",
            "무슨 일이야?",
            TranslationLanguage.KOREAN,
        )
        assertFalse(issues.any { it.kind == DialogueIssueKind.UNTRANSLATED_SCRIPT })
    }

    @Test
    fun `the repair sentence names every failing rule`() {
        val issues = DialogueQuality.inspect("뭐?", "뭐? Tôi không hiểu gì hết, cậu nói lại đi.", target)
        val sentence = DialogueQuality.describe(issues)
        assertTrue(sentence.contains(DialogueIssueKind.UNTRANSLATED_SCRIPT.label))
    }

    @Test
    fun `an English word left in a Vietnamese line is blocking`() {
        val issues = DialogueQuality.inspect(
            "IT FEELS COMPLETELY DIFFERENT...",
            "Feels hoàn toàn khác…",
            target,
        )
        assertTrue(issues.any { it.kind == DialogueIssueKind.UNTRANSLATED_WORD })
        assertTrue(DialogueQuality.blocking(issues).isNotEmpty())
    }

    @Test
    fun `a name the English source capitalises is not an English leftover`() {
        val issues = DialogueQuality.inspect(
            "Rose, hand me the sword.",
            "Rose, đưa thanh kiếm cho tôi.",
            target,
        )
        assertFalse(issues.any { it.kind == DialogueIssueKind.UNTRANSLATED_WORD })
    }

    @Test
    fun `a name kept mid-sentence from an all-caps source is not an English leftover`() {
        val issues = DialogueQuality.inspect(
            "HAND ME THE SWORD, ROSE.",
            "Đưa thanh kiếm cho tôi, Rose.",
            target,
        )
        assertFalse(issues.any { it.kind == DialogueIssueKind.UNTRANSLATED_WORD })
    }

    @Test
    fun `a loanword Vietnamese already uses is not an English leftover`() {
        val issues = DialogueQuality.inspect(
            "Turn on the TV, the show is starting.",
            "Bật TV lên, show sắp bắt đầu rồi.",
            target,
        )
        assertFalse(issues.any { it.kind == DialogueIssueKind.UNTRANSLATED_WORD })
    }

    @Test
    fun `a Korean source is not checked for English leftovers`() {
        val issues = DialogueQuality.inspect(
            "루피, 이리 와.",
            "Luffy, lại đây.",
            target,
        )
        assertFalse(issues.any { it.kind == DialogueIssueKind.UNTRANSLATED_WORD })
    }

    @Test
    fun `blank translations are blocking`() {
        val issues = DialogueQuality.inspect("안녕.", "   ", target)
        assertEquals(listOf(DialogueIssueKind.EMPTY), issues.map { it.kind })
        assertTrue(DialogueQuality.blocking(issues).isNotEmpty())
    }
}

class PageRetryPolicyTest {

    private val target = TranslationLanguage.VIETNAMESE

    @Test
    fun `a page mostly in the source language asks for one plain retry`() {
        val sources = listOf("뭐 해?", "어디 가?", "기다려.", "빨리 와.")
        val translated = listOf("뭐 해?", "어디 가?", "Chờ đã.", "Đến nhanh lên.")
        assertTrue(DialogueQuality.needsPageRetry(sources, translated, target))
    }

    @Test
    fun `one bad line on a good page is repaired line by line instead`() {
        val sources = listOf("뭐 해?", "어디 가?", "기다려.", "빨리 와.")
        val translated = listOf("Đang làm gì đấy?", "Đi đâu đấy?", "Chờ đã.", "뭐 해?")
        assertFalse(DialogueQuality.needsPageRetry(sources, translated, target))
    }

    @Test
    fun `a short page never pays for a whole-page retry`() {
        assertFalse(DialogueQuality.needsPageRetry(listOf("뭐?"), listOf("뭐?"), target))
    }

    @Test
    fun `a short answer list is treated as broken`() {
        assertTrue(DialogueQuality.needsPageRetry(listOf("가.", "나."), listOf("Đi."), target))
    }

    @Test
    fun `blocking counts compare two attempts`() {
        val sources = listOf("뭐 해?", "어디 가?")
        val good = listOf("Đang làm gì đấy?", "Đi đâu đấy?")
        val bad = listOf("뭐 해?", "Đi đâu đấy?")
        assertEquals(0, DialogueQuality.blockingCount(sources, good, target))
        assertTrue(DialogueQuality.blockingCount(sources, bad, target) > 0)
    }
}
