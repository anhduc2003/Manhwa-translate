package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class TranslationBatchResult(
    val translations: List<RegionTranslation>,
    val warnings: List<String> = emptyList(),
) {
    fun asMap(): Map<Int, RegionTranslation> = translations.associateBy { it.regionId }
}

/**
 * Batches region texts into provider calls, deduplicates repeated lines (webtoons repeat a
 * lot), retries a failed batch once, and degrades to the original text instead of failing the
 * whole page.
 *
 * A cloud backend can refuse a batch outright, whether on quota or because its own moderation
 * dislikes the dialogue, so each [backups] provider is tried in turn — the free sources first,
 * then the on-device model — instead of leaving the page in the original language.
 *
 * A transient failure waits before the retry: an endpoint that just answered 429 fails again
 * immediately, while a moment's pause usually gets the next call through.
 */
class TranslationService(
    private val provider: TranslationProvider,
    private val backups: List<TranslationProvider> = emptyList(),
    private val maxRetries: Int = 2,
    /**
     * Cloud batches run in parallel up to this many at once. 1 keeps the old fully-sequential
     * behaviour; a higher value overlaps the per-batch network waits.
     */
    private val maxParallelBatches: Int = 4,
) : RegionTranslator {

    suspend fun translate(
        regions: List<TextRegion>,
        script: SourceScript,
        target: TranslationLanguage,
        minLetterCount: Int = 1,
        context: TranslationContext? = null,
        onProgress: (Float) -> Unit = {},
    ): TranslationBatchResult {
        val warnings = ArrayList<String>()
        val skipped = ArrayList<RegionTranslation>()
        val workable = ArrayList<TextRegion>()
        for (region in regions) {
            if (region.letterCount < minLetterCount) {
                skipped += RegionTranslation(
                    regionId = region.id,
                    sourceText = region.text,
                    translatedText = region.text,
                    status = TranslationStatus.SKIPPED,
                    note = "Không đủ ký tự để dịch",
                )
            } else {
                workable += region
            }
        }

        if (workable.isEmpty()) {
            onProgress(1f)
            return TranslationBatchResult(skipped, warnings)
        }

        val groups = workable.groupBy { region ->
            if (region.script == SourceScript.AUTO) script else region.script
        }
        // The page context is built here, once, so every batch of a long page sees the same
        // characters and the same reading order instead of only its own chunk.
        val pageLines = workable.map { it.text.trim() }.filter { it.isNotEmpty() }
        val dominantScript = groups.maxByOrNull { (_, group) -> group.size }?.key ?: script
        val pageContext = (context ?: TranslationContext()).copy(
            sourceLines = pageLines,
            // The address terms a Korean/Japanese/Chinese page actually uses are the only hard
            // evidence of who is talking to whom; they are read here so every batch and every
            // provider sees them, whether or not the caller looked for them.
            addressSignals = context?.addressSignals?.takeIf { it.isNotEmpty() }
                ?: AddressTerms.signals(pageLines, dominantScript),
        )
        val batchSize = provider.recommendedBatchSize.coerceAtLeast(1)
        val totalBatches = groups.values.sumOf { group ->
            (group.map { it.text.trim() }.filter { it.isNotEmpty() }.distinct().size + batchSize - 1) / batchSize
        }.coerceAtLeast(1)
        var completedBatches = 0

        val resultMap = HashMap<Pair<SourceScript, String>, String>()
        val failedTexts = HashSet<String>()
        // A cloud API answers each batch with its own round trip, so running the batches in
        // parallel overlaps those waits instead of stacking them. The gate keeps a self-hosted or
        // free endpoint from being hammered: at most [maxParallelBatches] calls are in flight.
        val gate = Semaphore(maxParallelBatches)
        val results = coroutineScope {
            groups.flatMap { (groupScript, group) ->
                val pending = group.map { it.text.trim() }.filter { it.isNotEmpty() }.distinct()
                pending.chunked(batchSize).map { batch ->
                    async {
                        gate.withPermit {
                            val attempt = translateBatchWithRetry(batch, groupScript, target, pageContext)
                            Triple(groupScript, batch, attempt)
                        }
                    }
                }
            }.awaitAll()
        }
        results.forEach { (groupScript, batch, attempt) ->
            warnings += attempt.warnings
            if (!attempt.succeeded) failedTexts += batch
            batch.forEachIndexed { offset, source ->
                resultMap[groupScript to source] =
                    attempt.texts.getOrNull(offset)?.takeIf { it.isNotBlank() } ?: source
            }
            completedBatches++
            onProgress(completedBatches.toFloat() / totalBatches.toFloat())
        }

        val translations = workable.map { region ->
            val source = region.text.trim()
            val regionScript = if (region.script == SourceScript.AUTO) script else region.script
            val translated = resultMap[regionScript to source] ?: source
            // A short "OH!" that a model leaves alone is still a translation, not a failure;
            // only a batch that never reached the backend leaves the original in place.
            val failed = source in failedTexts
            RegionTranslation(
                regionId = region.id,
                sourceText = region.text,
                translatedText = translated,
                status = if (failed) TranslationStatus.FAILED else TranslationStatus.DONE,
                note = if (failed) "Giữ nguyên văn bản gốc" else null,
            )
        }
        return TranslationBatchResult(skipped + translations, warnings)
    }

    private data class BatchAttempt(
        val texts: List<String>,
        val succeeded: Boolean,
        val warnings: List<String> = emptyList(),
    )

    override suspend fun translateRegions(
        regions: List<TextRegion>,
        script: SourceScript,
        target: TranslationLanguage,
        minLetterCount: Int,
        context: TranslationContext?,
        onProgress: (Float) -> Unit,
    ): TranslationBatchResult = translate(regions, script, target, minLetterCount, context, onProgress)

    private suspend fun translateBatchWithRetry(
        batch: List<String>,
        script: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
    ): BatchAttempt {
        val warnings = ArrayList<String>()
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt <= maxRetries) {
            try {
                val result = if (provider is ContextualTranslationProvider) {
                    provider.translateWithContext(batch, script, target, context)
                } else {
                    provider.translate(batch, script, target)
                }
                if (result.size == batch.size && !isEchoResult(batch, result)) {
                    return BatchAttempt(result, true)
                }
                lastError = if (result.size != batch.size) {
                    IllegalStateException("Provider ${provider.id} trả về ${result.size}/${batch.size} dòng")
                } else {
                    IllegalStateException("${provider.displayName} trả lại nguyên văn bản gốc")
                }
            } catch (error: Throwable) {
                lastError = error
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (error is TranslationFailure && !error.transient) break
            }
            attempt++
            if (attempt <= maxRetries) {
                kotlinx.coroutines.delay(retryDelayMillis(attempt))
            }
        }

        val reason = lastError?.message ?: "lỗi không xác định"
        val rejected = ArrayList<String>()
        for (fallback in backups) {
            if (fallback === provider) continue
            val recovered = try {
                if (fallback is ContextualTranslationProvider) {
                    fallback.translateWithContext(batch, script, target, context)
                } else {
                    fallback.translate(batch, script, target)
                }
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                rejected += "${fallback.displayName}: ${error.message ?: error.javaClass.simpleName}"
                continue
            }
            if (recovered.size == batch.size && !isEchoResult(batch, recovered)) {
                warnings += "${provider.displayName} không dịch được ($reason), " +
                    "đã chuyển sang ${fallback.displayName}"
                return BatchAttempt(recovered, true, warnings)
            }
            rejected += "${fallback.displayName}: trả về ${recovered.size}/${batch.size} dòng"
        }
        val suffix = if (rejected.isEmpty()) "" else " (${rejected.joinToString("; ")})"
        warnings += "Dịch thất bại (${provider.displayName}): $reason$suffix"
        return BatchAttempt(batch, false, warnings)
    }

    /** 600 ms, then 1 200 — gives rate-limited endpoints time to recover between retries. */
    private fun retryDelayMillis(attempt: Int): Long = (600L * attempt).coerceIn(600L, 2_400L)
}
