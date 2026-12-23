package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SourceIdiomRepairTest {

    private fun localize(source: String, translated: String): String = ComicStyleLocalizer.localize(
        translated = translated,
        source = source,
        target = TranslationLanguage.VIETNAMESE,
        tuning = TranslationTuning(comicStyle = ComicTranslationStyle.NATURAL_CASUAL),
    )

    @Test
    fun `the broken literal for I'm screwed is repaired`() {
        assertEquals("Tôi tiêu rồi.", localize("I'M SCREWED.", "Tôi rồi."))
        assertEquals("Tôi tiêu rồi.", localize("I'm screwed.", "Tôi bị hỏng rồi."))
    }

    @Test
    fun `a natural translation of I'm screwed is left alone`() {
        assertEquals("Tôi tiêu rồi.", localize("I'M SCREWED.", "Tôi tiêu rồi."))
        assertEquals("Tôi xong đời rồi.", localize("I'M SCREWED.", "Tôi xong đời rồi."))
    }

    @Test
    fun `the combined bubble keeps both sentences`() {
        assertEquals(
            "Tôi tiêu rồi. Tôi vẫn chưa giải quyết được vấn đề nào cả.",
            localize(
                "I'M SCREWED. I HAVEN'T SOLVED ANY PROBLEMS YET.",
                "Tôi rồi. Chưa giải được câu nào cả.",
            ),
        )
    }

    @Test
    fun `a natural translation of the second sentence is left alone`() {
        assertEquals(
            "Tôi vẫn chưa giải quyết được vấn đề gì.",
            localize(
                "I haven't solved any problems yet.",
                "Tôi vẫn chưa giải quyết được vấn đề gì.",
            ),
        )
    }
}
