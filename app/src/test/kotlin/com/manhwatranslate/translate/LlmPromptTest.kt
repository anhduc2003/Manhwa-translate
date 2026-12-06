package com.manhwatranslate.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.TranslationContext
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
}
