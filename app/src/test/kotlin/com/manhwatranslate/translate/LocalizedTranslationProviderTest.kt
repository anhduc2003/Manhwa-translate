package com.manhwatranslate.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.TranslationProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocalizedTranslationProviderTest {

    private class EchoProvider : TranslationProvider {
        override val id: String = "echo"
        override val displayName: String = "Echo"
        override suspend fun translate(
            texts: List<String>,
            sourceLanguage: SourceScript,
            target: TranslationLanguage,
        ): List<String> = texts
    }

    @Test
    fun `glossary rules are applied to the backend output`() {
        val tuning = TranslationTuning(
            glossaryRules = "Luffy = Luffy\nKing = Vua",
        )
        val provider = LocalizedTranslationProvider(EchoProvider(), tuning)
        val result = runBlockingTranslate(
            provider,
            listOf("Luffy defeated the King"),
            SourceScript.LATIN,
            TranslationLanguage.VIETNAMESE,
        )
        assertEquals(listOf("Luffy defeated the Vua"), result)
    }

    @Test
    fun `comic style pronouns are applied for Vietnamese`() {
        val tuning = TranslationTuning(comicStyle = ComicTranslationStyle.ACTION_RAW)
        val provider = LocalizedTranslationProvider(EchoProvider(), tuning)
        val result = runBlockingTranslate(
            provider,
            listOf("Tôi sẽ xử lý bạn, đồ ngốc!"),
            SourceScript.LATIN,
            TranslationLanguage.VIETNAMESE,
        )
        val line = result.first()
        assertTrue(line.contains("mày", ignoreCase = true), "expected mày pronoun in $line")
        assertTrue(line.contains("tao", ignoreCase = true), "expected tao pronoun in $line")
    }

    @Test
    fun `non-vietnamese output is left for the glossary only`() {
        val tuning = TranslationTuning(comicStyle = ComicTranslationStyle.ACTION_RAW)
        val provider = LocalizedTranslationProvider(EchoProvider(), tuning)
        val result = runBlockingTranslate(
            provider,
            listOf("bạn có ổn không?"),
            SourceScript.LATIN,
            TranslationLanguage.ENGLISH,
        )
        // No pronoun rewriting outside Vietnamese, but glossary (if any) still applies.
        assertEquals(listOf("bạn có ổn không?"), result)
    }

    @Test
    fun `a mismatched result size is passed through unchanged`() {
        val provider = LocalizedTranslationProvider(
            object : TranslationProvider {
                override val id: String = "bad"
                override val displayName: String = "Bad"
                override suspend fun translate(
                    texts: List<String>,
                    sourceLanguage: SourceScript,
                    target: TranslationLanguage,
                ): List<String> = listOf("only one")
            },
            TranslationTuning(glossaryRules = "A = B"),
        )
        val result = runBlockingTranslate(
            provider,
            listOf("one", "two"),
            SourceScript.LATIN,
            TranslationLanguage.VIETNAMESE,
        )
        assertEquals(listOf("only one"), result)
    }

    private fun runBlockingTranslate(
        provider: TranslationProvider,
        texts: List<String>,
        source: SourceScript,
        target: TranslationLanguage,
    ): List<String> = kotlinx.coroutines.runBlocking {
        provider.translate(texts, source, target)
    }
}
