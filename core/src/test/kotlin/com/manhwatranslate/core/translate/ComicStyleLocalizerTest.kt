package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A Spanish raw is lettered in all caps; the Vietnamese that reaches the bubble must not be.
 */
class ComicStyleLocalizerTest {

    private fun localize(source: String, translated: String): String = ComicStyleLocalizer.localize(
        translated = translated,
        source = source,
        target = TranslationLanguage.VIETNAMESE,
        tuning = TranslationTuning(comicStyle = ComicTranslationStyle.NATURAL_CASUAL),
        applyComicStyle = false,
    )

    @Test
    fun `a model that mirrors the all-caps source is cased back to Vietnamese`() {
        assertEquals(
            "Vẫn chưa quyết định đâu~",
            localize("AÚN NO ESTÁ DECIDIDO~", "VẪN CHƯA QUYẾT ĐỊNH ĐÂU~"),
        )
        assertEquals(
            "Cô ấy là ngôi sao đang lên. Thật sao?",
            localize(
                "ERA LA ESTRELLA EN ASCENSO. ¿DE VERDAD?",
                "CÔ ẤY LÀ NGÔI SAO ĐANG LÊN. THẬT SAO?",
            ),
        )
    }

    @Test
    fun `a normally cased translation is left alone`() {
        assertEquals(
            "Vẫn chưa quyết định đâu~",
            localize("AÚN NO ESTÁ DECIDIDO~", "Vẫn chưa quyết định đâu~"),
        )
    }

    @Test
    fun `a name that came back untouched keeps its capitals`() {
        assertEquals("HAN NA-YOUNG.", localize("HAN NA-YOUNG.", "HAN NA-YOUNG."))
    }

    @Test
    fun `short shouts and acronyms keep their capitals`() {
        assertEquals("HỪM~", localize("HMM~", "HỪM~"))
        assertEquals("OK!", localize("OK!", "OK!"))
    }

    @Test
    fun `a mixed-case source keeps the backend's casing`() {
        assertEquals(
            "ĐÂY LÀ HAN NA-YOUNG.",
            localize("Este es Han Na-young.", "ĐÂY LÀ HAN NA-YOUNG."),
        )
    }
}
