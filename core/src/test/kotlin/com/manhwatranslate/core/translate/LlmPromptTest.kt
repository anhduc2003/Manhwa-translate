package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LlmPromptTest {

    @Test
    fun `the Vietnamese prompt makes one pronoun pair per relationship explicit`() {
        val prompt = LlmPrompt.system(TranslationLanguage.VIETNAMESE, TranslationTuning())
        assertTrue(prompt.contains("Mỗi cặp quan hệ dùng MỘT cặp đại từ"))
        assertTrue(prompt.contains("tôi – cậu"))
        assertTrue(prompt.contains("em – anh"))
        assertTrue(prompt.contains("Chỉ dùng tao – mày"))
        assertTrue(prompt.contains("TỰ KIỂM TRA"))
    }

    @Test
    fun `a batch sees the rest of the page as read-only context`() {
        val user = LlmPrompt.user(
            texts = listOf("You forgot me.", "I am your companion."),
            context = TranslationContext(
                pageUrl = "https://example.test/series/chapter-1",
                pageIndex = 2,
                pageCount = 7,
                sourceLines = listOf("You forgot me.", "I am your companion.", "Of course."),
            ),
        )
        assertTrue(user.contains("BỐI CẢNH TRANG"))
        assertTrue(user.contains("3. Of course."))
        assertTrue(user.contains("[[1]] You forgot me."))
        assertTrue(user.contains("[[2]] I am your companion."))
        assertTrue(user.contains("Trang 2/7"))
    }

    @Test
    fun `a single-batch page does not repeat its own lines as context`() {
        val lines = listOf("You forgot me.", "I am your companion.")
        val user = LlmPrompt.user(
            texts = lines,
            context = TranslationContext(sourceLines = lines),
        )
        assertFalse(user.contains("BỐI CẢNH TRANG"))
        assertTrue(user.contains("toàn bộ thoại của trang"))
    }

    @Test
    fun `ordinary think blocks are stripped before parsing`() {
        assertEquals(
            listOf("Xin chào"),
            LlmPrompt.parse("<think>internal reasoning</think>\nXin chào", 1),
        )
    }

    @Test
    fun `an English page is not introduced as a Korean one`() {
        val latin = LlmPrompt.system(
            TranslationLanguage.VIETNAMESE,
            TranslationTuning(),
            compact = true,
            source = SourceScript.LATIN,
        )
        assertTrue(latin.contains("đọc bản tiếng Anh"))
        assertFalse(latin.contains("dịch giả truyện tranh Hàn Quốc/Nhật Bản"))

        val korean = LlmPrompt.system(
            TranslationLanguage.VIETNAMESE,
            TranslationTuning(),
            compact = true,
            source = SourceScript.KOREAN,
        )
        assertTrue(korean.contains("dịch giả truyện tranh Hàn Quốc/Nhật Bản"))
    }

    @Test
    fun `the compact prompt still carries the core pronoun rules`() {
        val prompt = LlmPrompt.system(
            TranslationLanguage.VIETNAMESE,
            TranslationTuning(comicStyle = ComicTranslationStyle.ACTION_RAW),
            compact = true,
        )
        assertTrue(prompt.contains("tôi–cậu"))
        assertTrue(prompt.contains("Không trộn đại từ"))
        assertTrue(prompt.contains("tao–mày"))
    }
}

class LlmPromptHelpersTest {

    @Test
    fun `the repair sentence names the defect and the language`() {
        val sentence = LlmPrompt.repairUser(
            source = "뭐?",
            draft = "뭐?",
            issues = listOf(DialogueIssue(DialogueIssueKind.UNTRANSLATED_SCRIPT)),
        )
        assertTrue(sentence.contains("còn chữ gốc"))
        assertTrue(sentence.contains("Tiếng Việt"))
        assertTrue(sentence.contains("Câu gốc: \"뭐?\""))
    }

    @Test
    fun `a model preamble does not shift every translation by one line`() {
        val raw = """
            Dưới đây là bản dịch:
            Chào cậu.
            Đi thôi.
        """.trimIndent()
        assertEquals(listOf("Chào cậu.", "Đi thôi."), LlmPrompt.parse(raw, 2))
    }

    @Test
    fun `a preamble with a numbered list is still aligned`() {
        val raw = """
            Here is the translation:
            1. Chào cậu.
            2. Đi thôi.
        """.trimIndent()
        assertEquals(listOf("Chào cậu.", "Đi thôi."), LlmPrompt.parse(raw, 2))
    }

    @Test
    fun `the context block can be reused by a rewrite pass`() {
        val block = LlmPrompt.contextBlock(
            TranslationContext(
                chapterTitle = "Chương 145",
                sourceLines = listOf("야, 너 또 지각이지?", "시끄러워."),
            ),
        )
        assertTrue(block.contains("Truyện/chương: Chương 145"))
        assertTrue(block.contains("2. 시끄러워."))
    }

    @Test
    fun `the page context can be capped for a small on-device window`() {
        val lines = (1..40).map { "line $it" }
        val block = LlmPrompt.contextBlock(
            TranslationContext(sourceLines = lines),
            texts = emptyList(),
            maxLines = 5,
        )
        assertTrue(block.contains("5. line 5"))
        assertFalse(block.contains("6. line 6"))
    }

    @Test
    fun `the context also stops at a character budget`() {
        val lines = listOf("a".repeat(80), "b".repeat(80), "c".repeat(80))
        val block = LlmPrompt.contextBlock(
            TranslationContext(sourceLines = lines),
            texts = emptyList(),
            maxLines = 10,
            maxChars = 100,
        )
        assertTrue(block.contains("1. ${"a".repeat(80)}"))
        assertFalse(block.contains("2. "))
    }

    @Test
    fun `a Latin page is named as the source`() {
        val latin = LlmPrompt.system(
            TranslationLanguage.VIETNAMESE,
            TranslationTuning(),
            compact = true,
            source = SourceScript.LATIN,
        )
        assertTrue(latin.contains("Ngôn ngữ nguồn: tiếng Anh"))

        val auto = LlmPrompt.system(TranslationLanguage.VIETNAMESE, TranslationTuning(), compact = true)
        assertFalse(auto.contains("Ngôn ngữ nguồn:"))
    }

    @Test
    fun `a Spanish page is told the Spanish register rules`() {
        val prompt = LlmPrompt.system(
            target = TranslationLanguage.VIETNAMESE,
            language = SourceLanguage.SPANISH,
        )
        assertTrue(prompt.contains("tiếng Tây Ban Nha"), prompt)
        assertTrue(prompt.contains("usted"), prompt)
        assertTrue(prompt.contains("tú"), prompt)
    }

    @Test
    fun `an Indonesian page is told how its politeness works`() {
        val prompt = LlmPrompt.system(
            target = TranslationLanguage.VIETNAMESE,
            language = SourceLanguage.INDONESIAN,
        )
        assertTrue(prompt.contains("tiếng Indonesia"), prompt)
        assertTrue(prompt.contains("aku/kamu"), prompt)
        assertTrue(prompt.contains("saya/Anda"), prompt)
    }

    @Test
    fun `a user glossary reaches the prompt`() {
        val prompt = LlmPrompt.system(
            TranslationLanguage.VIETNAMESE,
            TranslationTuning(glossaryRules = "마수 = Ma thú"),
            compact = true,
        )
        assertTrue(prompt.contains("마수 = Ma thú"))
    }

    @Test
    fun `a later page sees the chapter's previous lines so the dialogue continues`() {
        val user = LlmPrompt.user(
            texts = listOf("I told you to wait."),
            context = TranslationContext(
                pageIndex = 4,
                pageCount = 12,
                recentPairs = listOf(
                    TranslationPair("Get out of here.", "Cút khỏi đây đi."),
                    TranslationPair("Not without you.", "Không có cậu thì tôi không đi."),
                ),
            ),
        )
        assertTrue(user.contains("MẠCH CHUYỆN TỪ CÁC TRANG TRƯỚC"))
        assertTrue(user.contains("Cút khỏi đây đi."))
        assertTrue(user.contains("Không có cậu thì tôi không đi."))
        assertTrue(user.contains("KHÔNG dịch lại"), "the previous page must be context, not work")
    }

    @Test
    fun `the settled pronoun pair and address terms are spelled out for the next page`() {
        val user = LlmPrompt.user(
            texts = listOf("오빠, 가지 마"),
            context = TranslationContext(
                pageIndex = 2,
                pageCount = 5,
                continuityNotes = listOf("Cặp xưng hô đã dùng từ các trang trước của chương: em–anh"),
                settledPronounPair = "em–anh",
                addressSignals = listOf(
                    AddressSignal(
                        term = "오빠",
                        meaning = "nữ gọi nam lớn tuổi hơn, thân hoặc người yêu",
                        suggestion = "em–anh",
                        script = SourceScript.KOREAN,
                    ),
                ),
            ),
        )
        assertTrue(user.contains("ĐÃ CHỐT TRONG CHƯƠNG"))
        assertTrue(user.contains("em–anh"))
        assertTrue(user.contains("TÍN HIỆU XƯNG HÔ"))
        assertTrue(user.contains("오빠"))
    }

    @Test
    fun `the system prompt asks for a chapter that reads as one script`() {
        val prompt = LlmPrompt.system(TranslationLanguage.VIETNAMESE, TranslationTuning())
        assertTrue(prompt.contains("MỘT CHƯƠNG"))
        assertTrue(prompt.contains("NỐI MẠCH CHƯƠNG"))
        assertTrue(prompt.contains("오빠"))
    }

    @Test
    fun `the compact local prompt keeps the continuity rule too`() {
        val prompt = LlmPrompt.system(TranslationLanguage.VIETNAMESE, TranslationTuning(), compact = true)
        assertTrue(prompt.contains("Nối mạch chương"))
    }
}
