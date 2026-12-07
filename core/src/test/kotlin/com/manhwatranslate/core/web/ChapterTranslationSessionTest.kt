package com.manhwatranslate.core.web

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.core.translate.ContextualTranslationProvider
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChapterTranslationSessionTest {

    private fun region(id: Int, text: String) = TextRegion(
        id = id,
        box = RectI(0, id * 100, 300, id * 100 + 60),
        text = text,
        script = SourceScript.LATIN,
    )

    private class RecordingProvider : ContextualTranslationProvider {
        val batches = ArrayList<List<String>>()
        val contexts = ArrayList<TranslationContext>()
        override val id = "fake"
        override val displayName = "Fake"
        override val recommendedBatchSize = 8

        override suspend fun translateWithContext(
            texts: List<String>,
            sourceLanguage: SourceScript,
            target: TranslationLanguage,
            context: TranslationContext,
        ): List<String> {
            batches += texts
            contexts += context
            return texts.map { "vi:$it" }
        }
    }

    private suspend fun ChapterTranslationSession.translate(
        regions: List<TextRegion>,
        minLetterCount: Int = 1,
    ) = translateRegions(
        regions = regions,
        script = SourceScript.LATIN,
        target = TranslationLanguage.VIETNAMESE,
        minLetterCount = minLetterCount,
        context = null,
        onProgress = {},
    )

    private fun session(provider: RecordingProvider, joinMillis: Long = 40L) =
        ChapterTranslationSession(
            service = TranslationService(provider, maxRetries = 0),
            joinMillis = joinMillis,
        )

    @Test
    fun `strips in flight share one backend call`() = runBlocking {
        val provider = RecordingProvider()
        val session = session(provider, joinMillis = 60L)
        try {
            val first = async {
                session.translate(listOf(region(0, "AHJUMMA!")))
            }
            delay(10)
            val second = async {
                session.translate(listOf(region(0, "ARE YOU HURT?")))
            }
            val results = listOf(first, second).awaitAll()
            assertEquals(1, session.callCount)
            assertEquals(1, provider.batches.size)
            assertEquals(setOf("AHJUMMA!", "ARE YOU HURT?"), provider.batches.single().toSet())
            assertEquals("vi:AHJUMMA!", results[0].translations.single().translatedText)
            assertEquals("vi:ARE YOU HURT?", results[1].translations.single().translatedText)
        } finally {
            session.close()
        }
    }

    @Test
    fun `a line the chapter already translated is not sent again`() = runBlocking {
        val provider = RecordingProvider()
        val session = session(provider)
        try {
            session.translate(listOf(region(0, "AHJUMMA!")))
            val second = session.translate(
                listOf(region(7, "ahjumma!")),
            )
            assertEquals(1, session.callCount)
            assertEquals(1, session.reusedCount)
            assertEquals(7, second.translations.single().regionId)
            assertEquals("vi:AHJUMMA!", second.translations.single().translatedText)
        } finally {
            session.close()
        }
    }

    @Test
    fun `the next batch carries the lines already translated`() = runBlocking {
        val provider = RecordingProvider()
        val session = session(provider)
        try {
            session.translate(listOf(region(0, "I AM FINE.")))
            session.translate(listOf(region(0, "LET US GO.")))
            assertEquals(2, provider.batches.size)
            assertTrue(provider.contexts[0].previousLines.isEmpty())
            assertEquals(listOf("I AM FINE."), provider.contexts[1].previousLines)
        } finally {
            session.close()
        }
    }

    @Test
    fun `short regions are skipped without a backend call`() = runBlocking {
        val provider = RecordingProvider()
        val session = session(provider)
        try {
            val result = session.translate(
                listOf(region(0, ".."), region(1, "FULL LINE OF DIALOGUE")),
                minLetterCount = 3,
            )
            assertEquals(1, session.callCount)
            assertEquals(TranslationStatus.SKIPPED, result.translations.first().status)
            assertEquals(TranslationStatus.DONE, result.translations.last().status)
        } finally {
            session.close()
        }
    }

    @Test
    fun `a closed chapter answers the original text instead of waiting`() = runBlocking {
        val provider = RecordingProvider()
        val session = session(provider, joinMillis = 5_000L)
        val pending = async {
            session.translate(listOf(region(0, "WAIT FOR ME")))
        }
        delay(20)
        session.close()
        val result = pending.await()
        assertEquals(TranslationStatus.FAILED, result.translations.single().status)
        assertEquals("WAIT FOR ME", result.translations.single().translatedText)
    }
}
