package com.manhwatranslate.core.translate

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationStatus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What happens between a backend's answer and the page: an echo is not retried on the same
 * backend, a line the quality gate refuses gets exactly one repair, and the repair budget belongs
 * to the page instead of to each batch.
 */
class TranslationQualityPassTest {

    private fun region(id: Int, text: String) = TextRegion(
        id = id,
        box = RectI(0, id * 100, 300, id * 100 + 60),
        text = text,
        script = SourceScript.KOREAN,
    )

    private class EchoProvider : TranslationProvider {
        var calls = 0
        override val id = "echo"
        override val displayName = "Echo"
        override val recommendedBatchSize = 8
        override suspend fun translate(
            texts: List<String>,
            sourceLanguage: SourceScript,
            target: TranslationLanguage,
        ): List<String> {
            calls++
            return texts
        }
    }

    private class BackupProvider : TranslationProvider {
        val batches = ArrayList<List<String>>()
        override val id = "backup"
        override val displayName = "Backup"
        override val recommendedBatchSize = 8
        override suspend fun translate(
            texts: List<String>,
            sourceLanguage: SourceScript,
            target: TranslationLanguage,
        ): List<String> {
            batches += texts
            return texts.map { "vi:$it" }
        }
    }

    /**
     * Answers with [answers] and repairs whatever it is asked to with [repaired], counting both
     * kinds of call so a test can prove what the service did and did not send.
     */
    private class AnsweringProvider(
        private val answers: (List<String>) -> List<String>,
        private val repaired: (String) -> String? = { "Đã sửa: $it" },
    ) : ContextualTranslationProvider, DialogueRepairProvider {
        var translateCalls = 0
        var repairCalls = 0
        override val id = "answering"
        override val displayName = "Answering"
        override val recommendedBatchSize = 8

        override suspend fun translateWithContext(
            texts: List<String>,
            sourceLanguage: SourceScript,
            target: TranslationLanguage,
            context: TranslationContext,
        ): List<String> {
            translateCalls++
            return answers(texts)
        }

        override suspend fun repairDialogue(
            source: String,
            draft: String,
            issues: List<DialogueIssue>,
            script: SourceScript,
            target: TranslationLanguage,
            context: TranslationContext,
        ): String? {
            repairCalls++
            return repaired(source)
        }
    }

    @Test
    fun `a backend that echoes is asked once and the backup takes over`() = runBlocking {
        val echo = EchoProvider()
        val backup = BackupProvider()
        val service = TranslationService(echo, backups = listOf(backup), maxRetries = 2)
        val result = service.translate(
            listOf(region(0, "안녕")),
            SourceScript.KOREAN,
            TranslationLanguage.VIETNAMESE,
        )
        assertEquals(1, echo.calls, "an echo is this backend's answer to this input; a retry only repeats it")
        assertEquals(listOf("안녕"), backup.batches.single())
        assertEquals("vi:안녕", result.translations.single { it.regionId == 0 }.translatedText)
    }

    @Test
    fun `an echoed batch is split instead of asked again at full size`() = runBlocking {
        val echo = EchoProvider()
        val backup = BackupProvider()
        val service = TranslationService(echo, backups = listOf(backup), maxRetries = 2)
        service.translate(
            (0 until 4).map { region(it, "안녕 $it") },
            SourceScript.KOREAN,
            TranslationLanguage.VIETNAMESE,
        )
        // The whole batch once, then each half once; the halves that still echo go to the backup.
        assertEquals(3, echo.calls)
        assertEquals(2, backup.batches.size)
    }

    @Test
    fun `a refused line is repaired once and the repaired text is used`() = runBlocking {
        val provider = AnsweringProvider(
            answers = { listOf("뭐 하고 있어? Cậu đang làm gì?") },
            repaired = { "Cậu đang làm gì đấy?" },
        )
        val service = TranslationService(provider, repairer = provider)
        val result = service.translate(
            listOf(region(0, "뭐 하고 있어?")),
            SourceScript.KOREAN,
            TranslationLanguage.VIETNAMESE,
        )
        assertEquals(1, provider.repairCalls)
        val entry = result.translations.single { it.regionId == 0 }
        assertEquals("Cậu đang làm gì đấy?", entry.translatedText)
        assertEquals(TranslationStatus.DONE, entry.status)
        assertTrue(result.warnings.any { it.contains("Đã dịch lại 1 câu lỗi") }, result.warnings.toString())
    }

    @Test
    fun `a repair that is no better than the draft is refused`() = runBlocking {
        val provider = AnsweringProvider(
            answers = { listOf("뭐 하고 있어? Cậu đang làm gì?") },
            // Still carries the source script, so the blocking defect is not cleared.
            repaired = { "뭐 하고 있어?" },
        )
        val service = TranslationService(provider, repairer = provider)
        val result = service.translate(
            listOf(region(0, "뭐 하고 있어?")),
            SourceScript.KOREAN,
            TranslationLanguage.VIETNAMESE,
        )
        assertEquals("뭐 하고 있어? Cậu đang làm gì?", result.translations.single { it.regionId == 0 }.translatedText)
        assertTrue(result.warnings.any { it.contains("chưa đạt") }, result.warnings.toString())
    }

    @Test
    fun `the repair budget belongs to the page, not to every batch`() = runBlocking {
        val provider = AnsweringProvider(
            answers = { texts -> texts.map { "$it còn tiếng Hàn" } },
            repaired = { "Câu đã sửa" },
        )
        val service = TranslationService(provider, repairer = provider, maxRepairsPerPage = 3)
        val result = service.translate(
            (0 until 5).map { region(it, "안녕 $it") },
            SourceScript.KOREAN,
            TranslationLanguage.VIETNAMESE,
        )
        assertEquals(3, provider.repairCalls)
        assertTrue(result.warnings.any { it.contains("Còn 2 câu dịch chưa đạt") }, result.warnings.toString())
    }

    @Test
    fun `a line the model dropped is repaired instead of staying in the source language`() = runBlocking {
        val provider = AnsweringProvider(
            answers = { listOf("") },
            repaired = { "Cậu khỏe không?" },
        )
        val service = TranslationService(provider, repairer = provider)
        val result = service.translate(
            listOf(region(0, "잘 지냈어?")),
            SourceScript.KOREAN,
            TranslationLanguage.VIETNAMESE,
        )
        assertEquals("Cậu khỏe không?", result.translations.single { it.regionId == 0 }.translatedText)
    }

    @Test
    fun `a decorated answer is cleaned up even without a repair backend`() = runBlocking {
        val provider = AnsweringProvider(answers = { listOf("Bản dịch: Xin chào") })
        val service = TranslationService(provider)
        val result = service.translate(
            listOf(region(0, "Hello")),
            SourceScript.LATIN,
            TranslationLanguage.VIETNAMESE,
        )
        assertEquals("Xin chào", result.translations.single { it.regionId == 0 }.translatedText)
        assertEquals(0, provider.repairCalls)
    }

    @Test
    fun `a machine-translation backend is never sent a repair request`() = runBlocking {
        val plain = object : TranslationProvider {
            var calls = 0
            override val id = "plain"
            override val displayName = "Plain"
            override val recommendedBatchSize = 8
            override suspend fun translate(
                texts: List<String>,
                sourceLanguage: SourceScript,
                target: TranslationLanguage,
            ): List<String> {
                calls++
                return texts.map { "$it còn tiếng Hàn" }
            }
        }
        val repairer = AnsweringProvider(answers = { it })
        val service = TranslationService(plain, repairer = repairer)
        service.translate(
            listOf(region(0, "안녕")),
            SourceScript.KOREAN,
            TranslationLanguage.VIETNAMESE,
        )
        assertEquals(0, repairer.repairCalls)
    }

    @Test
    fun `a parallel gate of zero still finishes the page`() = runBlocking {
        val service = TranslationService(BackupProvider(), maxParallelBatches = 0)
        val result = withTimeout(5_000) {
            service.translate(
                (0 until 4).map { region(it, "안녕 $it") },
                SourceScript.KOREAN,
                TranslationLanguage.VIETNAMESE,
            )
        }
        assertEquals(4, result.translations.size)
    }
}
