package com.manhwatranslate.translate

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.vision.awaitTask
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Google's on-device model. Free and offline once the ~30 MB language pack is downloaded,
 * which makes it the default so the app works without any API key.
 */
class MlKitTranslationProvider(
    private val source: SourceLanguage = SourceLanguage.AUTO,
) : TranslationProvider {

    override val id: String = "mlkit"
    override val displayName: String = "ML Kit (trên máy)"
    override val recommendedBatchSize: Int = 4

    private val clients = HashMap<String, Translator>()
    private val mutex = Mutex()

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> {
        val sourceCode = sniffSource(texts, sourceLanguage)
        val targetCode = target.mlkitCode
        if (sourceCode == targetCode) return texts
        if (!target.mlkitSupported) {
            throw TranslationException(
                "ML Kit không hỗ trợ ${target.label}. Hãy chọn nhà cung cấp khác như Google Cloud hoặc OpenAI.",
            )
        }
        // ML Kit's Translator is a single native client, so concurrent batches must not call it
        // at once; cloud backends answer in parallel, the on-device model runs one batch at a time.
        return mutex.withLock {
            val translator = clientFor(sourceCode, targetCode)
            try {
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
            } catch (error: Exception) {
                throw TranslationException(
                    "Không tải được gói ngôn ngữ ${target.label}. Kiểm tra kết nối mạng rồi thử lại.",
                    error,
                )
            }
            val results = ArrayList<String>(texts.size)
            for (text in texts) {
                val translated = runCatching { translator.translate(text).awaitTask() }.getOrElse { error ->
                    throw TranslationException("ML Kit không dịch được đoạn văn bản này", error)
                }
                results += translated
            }
            results
        }
    }

    private fun clientFor(sourceCode: String, targetCode: String): Translator =
        clients.getOrPut("$sourceCode->$targetCode") {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(sourceCode)
                    .setTargetLanguage(targetCode)
                    .build(),
            )
        }

    /**
     * Auto mode reads the page itself — script first, then the Latin words — so a Spanish or
     * Indonesian page opens the right ML Kit pack instead of the English one.
     */
    private fun sniffSource(texts: List<String>, script: SourceScript): String {
        val language = if (source != SourceLanguage.AUTO) source else SourceLanguage.forPage(script, texts)
        return language.mlkitSourceCode()
    }

    /** A picked language goes straight to ML Kit; Spanish and Indonesian are supported there. */
    private fun SourceLanguage.mlkitSourceCode(): String = when (this) {
        SourceLanguage.ENGLISH -> TranslateLanguage.ENGLISH
        SourceLanguage.SPANISH -> TranslateLanguage.SPANISH
        SourceLanguage.INDONESIAN -> TranslateLanguage.INDONESIAN
        SourceLanguage.PORTUGUESE -> TranslateLanguage.PORTUGUESE
        SourceLanguage.FRENCH -> TranslateLanguage.FRENCH
        SourceLanguage.KOREAN -> TranslateLanguage.KOREAN
        SourceLanguage.CHINESE_SIMPLIFIED, SourceLanguage.CHINESE_TRADITIONAL -> TranslateLanguage.CHINESE
        SourceLanguage.JAPANESE -> TranslateLanguage.JAPANESE
        SourceLanguage.THAI -> TranslateLanguage.THAI
        SourceLanguage.AUTO -> TranslateLanguage.ENGLISH
    }

    fun close() {
        clients.values.forEach { runCatching { it.close() } }
        clients.clear()
    }
}
