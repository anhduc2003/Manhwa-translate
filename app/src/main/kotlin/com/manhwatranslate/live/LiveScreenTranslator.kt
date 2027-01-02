package com.manhwatranslate.live

import android.os.SystemClock
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.core.translate.TranslationBatchResult
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.TranslationService
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

data class LiveTranslationResult(
    val blocks: List<LiveBlock>,
    val complete: Boolean,
    val warning: String? = null,
)

/**
 * Translates live OCR blocks through the app's normal translation stack, with a small LRU cache
 * so repeated game menus and dialogue reuse previous answers instead of calling the backend on
 * every frame. A failed line is parked briefly to avoid hammering an API that just refused it.
 */
class LiveScreenTranslator(private val container: AppContainer) {

    private val lock = Any()
    private val cache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }
    private val failedUntil = HashMap<String, Long>()
    private var service: TranslationService? = null
    private var serviceVariant: String? = null
    private var globalRetryAfter = 0L

    /** Drops the LRU and provider instance when the user changes backend, target or prompt. */
    fun clearCache() {
        synchronized(lock) {
            cache.clear()
            failedUntil.clear()
            globalRetryAfter = 0L
            service = null
            serviceVariant = null
        }
    }

    /** Translations already in the LRU for these exact blocks, without any network call. */
    fun cachedBlocks(blocks: List<LiveOcrBlock>): List<LiveBlock> = synchronized(lock) {
        blocks.mapNotNull { block ->
            val translated = cache[LiveScreenText.cacheKey(block.text)] ?: return@mapNotNull null
            LiveBlock(block.text, translated, block.box)
        }
    }

    suspend fun translate(
        blocks: List<LiveOcrBlock>,
        sourceLanguage: SourceLanguage,
        script: SourceScript,
        settings: AppSettings,
    ): LiveTranslationResult {
        if (blocks.isEmpty()) return LiveTranslationResult(emptyList(), complete = true)

        // The live screen owns the source pick; every provider is rebuilt with that pick so a
        // Korean game is not announced as the manga source saved in Settings.
        val effective = settings.copy(
            sourceLanguage = sourceLanguage,
            sourceScript = script,
        )
        val variant = effective.translationVariant() + "|live|" + sourceLanguage.name + "|" + script.name
        val translationService = synchronized(lock) {
            if (variant != serviceVariant) {
                cache.clear()
                failedUntil.clear()
                globalRetryAfter = 0L
                serviceVariant = variant
                service = TranslationService(
                    provider = container.providerFor(effective),
                    backups = container.backupsFor(effective),
                    maxRetries = 0,
                    maxParallelBatches = 2,
                    memory = container.translationMemory,
                    memoryVariant = variant,
                    repairer = null,
                    maxRepairsPerPage = 0,
                )
            }
            service!!
        }

        val now = SystemClock.elapsedRealtime()
        val texts = blocks.map { it.text }.distinct()
        val missing = ArrayList<String>()
        synchronized(lock) {
            for (text in texts) {
                val key = LiveScreenText.cacheKey(text)
                if (cache[key] == null && now >= (failedUntil[key] ?: 0L) && now >= globalRetryAfter) {
                    missing += text
                }
            }
        }

        var warning: String? = null
        if (missing.isNotEmpty()) {
            val regions = missing.mapIndexed { index, text ->
                val box = RectI(index, 0, index + 1, 1)
                TextRegion(
                    id = index,
                    box = box,
                    lines = listOf(TextLine(box = box, text = text)),
                    text = text,
                    script = script,
                )
            }
            val outcome: Pair<TranslationBatchResult?, String?> = try {
                val result = withTimeoutOrNull(TRANSLATE_TIMEOUT_MS) {
                    translationService.translate(
                        regions = regions,
                        script = script,
                        target = effective.target,
                        minLetterCount = 1,
                        context = TranslationContext(sourceLines = texts, comicMode = effective.comicMode),
                        comicMode = effective.comicMode,
                        onProgress = {},
                    )
                }
                if (result == null) {
                    null to "Hết thời gian dịch, sẽ thử lại"
                } else {
                    result to null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                null to (error.message ?: "Không dịch được màn hình")
            }

            val batch = outcome.first
            if (batch == null) {
                warning = outcome.second
                val retryAt = now + RETRY_COOLDOWN_MS
                synchronized(lock) {
                    globalRetryAfter = retryAt
                    missing.forEach { failedUntil[LiveScreenText.cacheKey(it)] = retryAt }
                    pruneFailed(now)
                }
            } else {
                val byId = batch.translations.associateBy { it.regionId }
                var newlyTranslated = 0
                var failedCount = 0
                synchronized(lock) {
                    missing.forEachIndexed { index, text ->
                        val key = LiveScreenText.cacheKey(text)
                        val translation = byId[index]
                        val translated = translation?.translatedText?.trim().orEmpty()
                        if (translation != null && translation.status == TranslationStatus.DONE && translated.isNotEmpty()) {
                            cache[key] = translated
                            failedUntil.remove(key)
                            newlyTranslated++
                        } else {
                            failedUntil[key] = now + RETRY_COOLDOWN_MS
                            failedCount++
                        }
                    }
                    if (newlyTranslated == 0 && missing.isNotEmpty()) {
                        globalRetryAfter = now + RETRY_COOLDOWN_MS
                    }
                    pruneFailed(now)
                }
                warning = when {
                    newlyTranslated == 0 && missing.isNotEmpty() ->
                        batch.warnings.firstOrNull()?.take(140) ?: "Chưa dịch được chữ trên màn hình"
                    failedCount > 0 -> "Một số dòng chưa dịch được, sẽ thử lại"
                    else -> null
                }
            }
        }

        val translatedBlocks = ArrayList<LiveBlock>(blocks.size)
        var complete = true
        synchronized(lock) {
            for (block in blocks) {
                val translation = cache[LiveScreenText.cacheKey(block.text)]
                if (translation != null) {
                    translatedBlocks += LiveBlock(
                        sourceText = block.text,
                        translatedText = translation,
                        box = block.box,
                    )
                } else {
                    complete = false
                }
            }
        }
        return LiveTranslationResult(
            blocks = translatedBlocks,
            complete = complete,
            warning = warning,
        )
    }

    private fun pruneFailed(now: Long) {
        if (failedUntil.size <= MAX_FAILED_ENTRIES) return
        failedUntil.entries.removeAll { it.value <= now }
    }

    private companion object {
        const val MAX_CACHE_ENTRIES = 512
        const val MAX_FAILED_ENTRIES = 512
        const val RETRY_COOLDOWN_MS = 5_000L
        const val TRANSLATE_TIMEOUT_MS = 15_000L
    }
}
