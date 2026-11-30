package com.manhwatranslate.translate

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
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
class MlKitTranslationProvider : TranslationProvider {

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
     * Auto mode has no idea what the page is written in, and treating every page as Korean
     * garbles English lettering. The text itself says which model to use.
     */
    private fun sniffSource(texts: List<String>, script: SourceScript): String {
        if (script != SourceScript.AUTO) return mlkitSourceCode(script)
        val sample = texts.joinToString(" ")
        return when {
            sample.any { it in '\uAC00'..'\uD7A3' || it in '\u1100'..'\u11FF' } -> TranslateLanguage.KOREAN
            sample.any { it in '\u3040'..'\u30FF' } -> TranslateLanguage.JAPANESE
            sample.any { it in '\u4E00'..'\u9FFF' } -> TranslateLanguage.CHINESE
            else -> TranslateLanguage.ENGLISH
        }
    }

    private fun mlkitSourceCode(script: SourceScript): String = when (script) {
        SourceScript.KOREAN -> TranslateLanguage.KOREAN
        SourceScript.JAPANESE -> TranslateLanguage.JAPANESE
        SourceScript.CHINESE -> TranslateLanguage.CHINESE
        SourceScript.LATIN -> TranslateLanguage.ENGLISH
        SourceScript.AUTO -> TranslateLanguage.KOREAN
    }

    fun close() {
        clients.values.forEach { runCatching { it.close() } }
        clients.clear()
    }
}
