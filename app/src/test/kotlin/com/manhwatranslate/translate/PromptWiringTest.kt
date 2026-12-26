package com.manhwatranslate.translate

import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.DialogueQuality
import com.manhwatranslate.core.translate.TranslationContext
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * What "Tuỳ chỉnh AI dịch & Văn phong" promises has to reach the model, not just the settings
 * file. These tests read the request body the providers build.
 */
class PromptWiringTest {

    private fun openAiBody(tuning: TranslationTuning): String = chatPayload(
        model = "gpt-4o-mini",
        texts = listOf("안녕"),
        target = TranslationLanguage.VIETNAMESE,
        context = TranslationContext(),
        tuning = tuning,
    ).toString()

    private fun geminiBody(tuning: TranslationTuning): String = geminiPayload(
        texts = listOf("안녕"),
        target = TranslationLanguage.VIETNAMESE,
        context = TranslationContext(),
        tuning = tuning,
    ).toString()

    @Test
    fun `custom prompt, glossary, style and temperature reach an OpenAI-compatible model`() {
        val tuning = TranslationTuning(
            comicStyle = ComicTranslationStyle.FANTASY_XIANXIA,
            customPrompt = "Dịch kiếm hiệp, gọi sư huynh là đại ca",
            glossaryRules = "Sung-Jin = Tấn Vũ",
            llmTemperature = 0.5f,
        )
        val body = openAiBody(tuning)
        assertTrue(body.contains("Dịch kiếm hiệp"), body)
        assertTrue(body.contains("Sung-Jin = Tấn Vũ"), body)
        assertTrue(body.contains("ta–ngươi"), body)
        assertTrue(body.contains("\"temperature\":0.5"), body)
        assertTrue(body.contains("\"model\":\"gpt-4o-mini\""), body)
    }

    @Test
    fun `the same customisation reaches Gemini`() {
        val tuning = TranslationTuning(
            comicStyle = ComicTranslationStyle.ACTION_RAW,
            customPrompt = "Chửi thề giữ nguyên độ gắt",
            glossaryRules = "Hunter = Thợ săn",
            uncensored = true,
            llmTemperature = 0.4f,
        )
        val body = geminiBody(tuning)
        assertTrue(body.contains("Chửi thề giữ nguyên độ gắt"), body)
        assertTrue(body.contains("Hunter = Thợ săn"), body)
        assertTrue(body.contains("tao–mày"), body)
        assertTrue(body.contains("BLOCK_NONE"), body)
        assertTrue(body.contains("\"temperature\":0.4"), body)
        assertTrue(body.contains("\"systemInstruction\""), body)
    }

    @Test
    fun `the page's resolved mode overrides the saved mode in the prompt`() {
        val payload = chatPayload(
            model = "m",
            texts = listOf("残った"),
            target = TranslationLanguage.VIETNAMESE,
            context = TranslationContext(comicMode = ComicMode.MANGA),
            tuning = TranslationTuning(comicMode = ComicMode.MANHWA),
            source = com.manhwatranslate.core.model.SourceLanguage.JAPANESE,
        ).toString()
        assertTrue(payload.contains("manga Nhật"), payload)
        assertFalse(payload.contains("Đây là manhwa/webtoon"), payload)
    }

    @Test
    fun `an empty prompt adds no stray instruction`() {
        val body = openAiBody(TranslationTuning())
        assertFalse(body.contains("Yêu cầu riêng của người đọc"), body)
        assertFalse(body.contains("Thuật ngữ & tên riêng bắt buộc"), body)
    }

    @Test
    fun `a repair request names the line, the draft and the defect`() {
        val issues = DialogueQuality.blocking(
            DialogueQuality.inspect(
                source = "뭐 하고 있어?",
                translated = "뭐 하고 있어? Cậu đang làm gì?",
                target = TranslationLanguage.VIETNAMESE,
            ),
        )
        assertTrue(issues.isNotEmpty(), "the mixed answer should be refused")
        val body = chatRepairPayload(
            model = "gpt-4o-mini",
            source = "뭐 하고 있어?",
            draft = "뭐 하고 있어? Cậu đang làm gì?",
            issues = issues,
            target = TranslationLanguage.VIETNAMESE,
            context = TranslationContext(),
            tuning = TranslationTuning(),
        ).toString()
        assertTrue(body.contains("뭐 하고 있어?"), body)
        assertTrue(body.contains("còn chữ gốc"), body)
        assertTrue(body.contains("\"temperature\":0.2"), body)
    }

    @Test
    fun `a Gemini repair carries the same instruction`() {
        val issues = DialogueQuality.blocking(
            DialogueQuality.inspect("뭐 하고 있어?", "", TranslationLanguage.VIETNAMESE),
        )
        val body = geminiRepairPayload(
            source = "뭐 하고 있어?",
            draft = "",
            issues = issues,
            target = TranslationLanguage.VIETNAMESE,
            context = TranslationContext(),
            tuning = TranslationTuning(),
        ).toString()
        assertTrue(body.contains("뭐 하고 있어?"), body)
        assertTrue(body.contains("bỏ trống"), body)
        assertTrue(body.contains("\"temperature\":0.2"), body)
    }

    @Test
    fun `the page lines travel with their markers`() {
        val payload = chatPayload(
            model = "m",
            texts = listOf("안녕", "잘 가"),
            target = TranslationLanguage.VIETNAMESE,
            context = TranslationContext(chapterTitle = "Chương 7", sourceLines = listOf("안녕", "잘 가")),
            tuning = TranslationTuning(),
        )
        val user = payload["messages"]!!.toString()
        assertTrue(user.contains("[[1]]"), user)
        assertTrue(user.contains("[[2]]"), user)
        assertTrue(user.contains("Chương 7"), user)
    }
}
