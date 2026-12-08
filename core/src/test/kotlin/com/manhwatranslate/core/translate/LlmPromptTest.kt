package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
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
    fun `hybrid rewriting uses the compact prompt for the small local context`() {
        val prompt = LlmPrompt.hybridPolishSystem(
            TranslationLanguage.VIETNAMESE,
            TranslationTuning(),
        )
        assertFalse(prompt.contains("TRƯỚC KHI DỊCH"))
        assertTrue(prompt.contains("tôi–cậu"))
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

    @Test
    fun `a later page sees the chapter's previous lines so the dialogue continues`() {
        val user = LlmPrompt.user(
            texts = listOf("I told you to wait."),
            context = TranslationContext(
                pageIndex = 4,
                pageCount = 12,
                previousLines = listOf(
                    "Get out of here. -> Cút khỏi đây đi.",
                    "Not without you. -> Không có cậu thì tôi không đi.",
                ),
            ),
        )
        assertTrue(user.contains("CÁC CÂU ĐÃ DỊCH TRƯỚC ĐÓ TRONG CHƯƠNG"))
        assertTrue(user.contains("Cút khỏi đây đi."))
        assertTrue(user.contains("Không có cậu thì tôi không đi."))
        assertTrue(user.contains("giữ đúng tên riêng"), "the previous page must be context, not work")
    }

    @Test
    fun `the address terms of the page are spelled out before the model picks a pronoun`() {
        val user = LlmPrompt.user(
            texts = listOf("오빠, 가지 마"),
            context = TranslationContext(
                pageIndex = 2,
                pageCount = 5,
                addressSignals = listOf(
                    AddressSignal(
                        term = "오빠",
                        meaning = "nữ gọi nam lớn tuổi hơn, thân hoặc người yêu",
                        suggestion = "em–anh",
                        script = com.manhwatranslate.core.model.SourceScript.KOREAN,
                    ),
                ),
            ),
        )
        assertTrue(user.contains("TÍN HIỆU XƯNG HÔ"))
        assertTrue(user.contains("오빠"))
        assertTrue(user.contains("em–anh"))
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
