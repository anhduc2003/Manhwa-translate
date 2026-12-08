package com.manhwatranslate.demo

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.translate.TranslationProvider

/**
 * Google's free endpoint, called the way the app's FREE_AUTO provider calls it, so the web
 * harnesses render real Vietnamese instead of fixture text.
 */
fun googleFreeProvider(): TranslationProvider = object : TranslationProvider {
    override val id = "google_free"
    override val displayName = "Google Dịch (miễn phí)"
    override val recommendedBatchSize = 24

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> {
        val fields = texts.joinToString("&") { "q=" + java.net.URLEncoder.encode(it, "UTF-8") }
        val code = when (sourceLanguage) {
            SourceScript.KOREAN -> "ko"
            SourceScript.JAPANESE -> "ja"
            SourceScript.CHINESE -> "zh-CN"
            else -> "en"
        }
        val connection = java.net.URI(
            "https://translate.googleapis.com/translate_a/t?client=gtx&sl=$code&tl=vi&ie=UTF-8&oe=UTF-8",
        ).toURL().openConnection()
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.outputStream.use { it.write(fields.toByteArray()) }
        val raw = connection.inputStream.bufferedReader().readText()
        val element = kotlinx.serialization.json.Json.parseToJsonElement(raw)
        val values = (element as kotlinx.serialization.json.JsonArray).map { entry ->
            when (entry) {
                is kotlinx.serialization.json.JsonArray ->
                    (entry.firstOrNull() as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
                is kotlinx.serialization.json.JsonPrimitive -> entry.content
                else -> ""
            }
        }
        return if (values.size != texts.size) texts else values
    }
}

/** Counts the backend round trips a run makes, so a chapter can be compared by call count. */
class CountingProvider(private val delegate: TranslationProvider) : TranslationProvider {
    @Volatile
    var calls: Int = 0
        private set

    @Volatile
    var lines: Int = 0
        private set

    override val id: String get() = delegate.id
    override val displayName: String get() = delegate.displayName
    override val recommendedBatchSize: Int get() = delegate.recommendedBatchSize

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> {
        calls += 1
        lines += texts.size
        return delegate.translate(texts, sourceLanguage, target)
    }
}
