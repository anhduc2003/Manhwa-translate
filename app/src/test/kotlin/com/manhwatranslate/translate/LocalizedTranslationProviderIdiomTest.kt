package com.manhwatranslate.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.TranslationProvider
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LocalizedTranslationProviderIdiomTest {

    private class FixedProvider(private val answer: String) : TranslationProvider {
        override val id: String = "fixed"
        override val displayName: String = "Fixed"
        override val recommendedBatchSize: Int = 1
        override suspend fun translate(
            texts: List<String>,
            sourceLanguage: SourceScript,
            target: TranslationLanguage,
        ): List<String> = texts.map { answer }
    }

    @Test
    fun `the free-provider literal is repaired before it reaches the page`() = runBlocking {
        val provider = LocalizedTranslationProvider(
            FixedProvider("Tôi rồi. Chưa giải được câu nào cả."),
            TranslationTuning(comicStyle = ComicTranslationStyle.NATURAL_CASUAL),
        )

        val result = provider.translate(
            listOf("I'M SCREWED. I HAVEN'T SOLVED ANY PROBLEMS YET."),
            SourceScript.LATIN,
            TranslationLanguage.VIETNAMESE,
        )

        assertEquals(
            listOf("Tôi tiêu rồi. Tôi vẫn chưa giải quyết được vấn đề nào cả."),
            result,
        )
    }
}
