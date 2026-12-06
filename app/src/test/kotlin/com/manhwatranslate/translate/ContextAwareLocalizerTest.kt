package com.manhwatranslate.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.ComicStyleLocalizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContextAwareLocalizerTest {

    @Test
    fun `an LLM pronoun choice is not rewritten by the blind style pass`() {
        val output = ComicStyleLocalizer.localize(
            translated = "Tôi sẽ xử lý cậu, đồ ngốc!",
            source = "I'll take care of you, bastard!",
            target = TranslationLanguage.VIETNAMESE,
            tuning = TranslationTuning(comicStyle = ComicTranslationStyle.ACTION_RAW),
            applyComicStyle = false,
        )
        assertEquals("Tôi sẽ xử lý cậu, đồ ngốc!", output)
    }

    @Test
    fun `an LLM that chose the raw pair keeps it`() {
        val output = ComicStyleLocalizer.localize(
            translated = "Tao sẽ xử lý mày, đồ ngốc!",
            source = "I'll take care of you, bastard!",
            target = TranslationLanguage.VIETNAMESE,
            tuning = TranslationTuning(comicStyle = ComicTranslationStyle.NATURAL_CASUAL),
            applyComicStyle = false,
        )
        assertEquals("Tao sẽ xử lý mày, đồ ngốc!", output)
    }
}
