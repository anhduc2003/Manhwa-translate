package com.manhwatranslate.translate

import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The page's language has to reach the endpoints, not just the settings screen. */
class SourceLanguageTest {

    @Test
    fun `a picked Spanish page is sent as Spanish, not English`() {
        assertEquals("es", FreeCodes.source(SourceScript.LATIN, listOf("Hola"), SourceLanguage.SPANISH))
        assertEquals("id", FreeCodes.source(SourceScript.LATIN, listOf("Halo"), SourceLanguage.INDONESIAN))
        assertEquals("ko", FreeCodes.source(SourceScript.KOREAN, listOf("안녕"), SourceLanguage.KOREAN))
        assertEquals("zh-CN", FreeCodes.source(SourceScript.CHINESE, listOf("你好"), SourceLanguage.CHINESE_SIMPLIFIED))
        assertEquals("zh-TW", FreeCodes.source(SourceScript.CHINESE, listOf("你好"), SourceLanguage.CHINESE_TRADITIONAL))
    }

    @Test
    fun `auto mode reads Spanish and Indonesian off the words`() {
        val spanish = listOf(
            "No sé qué hacer, pero el hombre de la tienda dijo que la puerta está abierta",
            "¡Espera! ¿Qué pasa aquí?",
        )
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(spanish))

        val indonesian = listOf(
            "Aku tidak tahu apa yang harus dilakukan, tapi kamu bisa pergi dengan dia",
            "Ini bukan untuk kamu",
        )
        assertEquals(SourceLanguage.INDONESIAN, SourceLanguage.sniffLatin(indonesian))
    }

    @Test
    fun `an English page stays English`() {
        val english = listOf("I don't know what to do, but you can go with him", "Wait, what is this?")
        assertEquals(SourceLanguage.ENGLISH, SourceLanguage.sniffLatin(english))
    }

    @Test
    fun `the script follows the picked language`() {
        assertEquals(SourceScript.LATIN, SourceLanguage.SPANISH.script)
        assertEquals(SourceScript.LATIN, SourceLanguage.INDONESIAN.script)
        assertEquals(SourceScript.KOREAN, SourceLanguage.KOREAN.script)
        assertEquals(SourceScript.CHINESE, SourceLanguage.CHINESE_TRADITIONAL.script)
        assertEquals(SourceScript.AUTO, SourceLanguage.AUTO.script)
    }

    @Test
    fun `auto detection names Korean and Chinese pages correctly`() {
        assertEquals(SourceLanguage.KOREAN, SourceLanguage.detect(listOf("안녕하세요")))
        assertEquals(SourceLanguage.JAPANESE, SourceLanguage.detect(listOf("こんにちは")))
        assertEquals(SourceLanguage.CHINESE_SIMPLIFIED, SourceLanguage.detect(listOf("你好吗")))
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.detect(listOf("¿Qué pasa? el hombre dijo que la puerta está abierta")))
    }

    @Test
    fun `the prompt tells the model the real source language`() {
        val prompt = com.manhwatranslate.core.translate.LlmPrompt.system(
            target = com.manhwatranslate.core.model.TranslationLanguage.VIETNAMESE,
            language = SourceLanguage.SPANISH,
        )
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("tiếng Tây Ban Nha"), prompt)
        org.junit.jupiter.api.Assertions.assertTrue(prompt.contains("không qua tiếng Anh"), prompt)
    }
}
