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
    /**
     * Lines this session already translated, shared across pages. Null disables the memory.
     */
    private val memory: TranslationMemory? = null,
    /**
     * Settings fingerprint stored beside each remembered line, so a changed backend or prompt
     * misses the old answers instead of reusing them.
     */
    private val memoryVariant: String = "",
) {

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
        // characters and the same reading order instead of only its own chunk. A caller that reads
        // one block again passes the whole page here on purpose; its lines are kept, so the retried
        // block still sees the rest of the page instead of only itself.
        val dominantScript = groups.maxByOrNull { (_, group) -> group.size }?.key ?: script
        val pageLines = context?.sourceLines?.takeIf { it.isNotEmpty() }
            ?: workable.map { it.text.trim() }.filter { it.isNotEmpty() }
        val pageContext = (context ?: TranslationContext()).copy(
            sourceLines = pageLines,
            // The address terms a Korean/Japanese/Chinese page actually uses are the only hard
            // evidence of who is talking to whom; they are read here so every batch and every
            // provider sees them, whether or not the caller looked for them.
            addressSignals = context?.addressSignals?.takeIf { it.isNotEmpty() }
                ?: AddressTerms.signals(pageLines, dominantScript),
        )
        val batchSize = provider.recommendedBatchSize.coerceAtLeast(1)
        val resultMap = HashMap<Pair<SourceScript, String>, String>()
        val failedTexts = HashSet<String>()
        // A repeated line is free the second time: the memory answers it without a round trip.
        val requests = LinkedHashMap<SourceScript, List<String>>()
        groups.forEach { (groupScript, group) ->
            val missing = ArrayList<String>()
            group.map { it.text.trim() }.filter { it.isNotEmpty() }.distinct().forEach { text ->
                val remembered = memory?.get(memoryVariant, groupScript.name, text)
                if (remembered != null) {
                    resultMap[groupScript to text] = remembered
                } else {
                    missing += text
                }
            }
            requests[groupScript] = missing
        }
        val batches = requests.flatMap { (groupScript, texts) ->
            texts.chunked(batchSize).map { groupScript to it }
        }
        val totalBatches = batches.size
        if (totalBatches == 0) onProgress(1f)
        var completedBatches = 0

        // A cloud API answers each batch with its own round trip, so running the batches in
        // parallel overlaps those waits instead of stacking them. The gate keeps a self-hosted or
        // free endpoint from being hammered: at most [maxParallelBatches] calls are in flight.
        val gate = Semaphore(maxParallelBatches)
        val results = coroutineScope {
            batches.map { (groupScript, batch) ->
                async {
                    gate.withPermit {
                        val attempt = translateBatchWithRetry(batch, groupScript, target, pageContext)
                        Triple(groupScript, batch, attempt)
                    }
                }
            }.awaitAll()
        }
        results.forEach { (groupScript, batch, attempt) ->
            warnings += attempt.warnings
            failedTexts += attempt.failedLines
            batch.forEachIndexed { offset, source ->
                val translated = attempt.texts.getOrNull(offset)?.takeIf { it.isNotBlank() } ?: source
                resultMap[groupScript to source] = translated
                if (attempt.succeeded && translated.isNotBlank()) {
                    memory?.put(memoryVariant, groupScript.name, source, translated)
                }
            }
            completedBatches++
            if (totalBatches > 0) onProgress(completedBatches.toFloat() / totalBatches.toFloat())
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
        /** The lines of this batch that no source could translate. */
        val failedLines: List<String> = emptyList(),
        val warnings: List<String> = emptyList(),
    ) {
        val succeeded: Boolean get() = failedLines.isEmpty()
    }

    private data class DirectAttempt(
        val texts: List<String>? = null,
        val reason: String = "",
        /** True when the backend answered but could not account for every line of the batch. */
        val splittable: Boolean = false,
    )

    private suspend fun translateBatchWithRetry(
        batch: List<String>,
        script: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
        splitsLeft: Int = if (batch.size >= 8) 2 else 1,
    ): BatchAttempt {
        val direct = tryDirect(batch, script, target, context)
        direct.texts?.let { return BatchAttempt(it) }
        // A model that answers nine of ten lines is not down: it is being asked too much at once.
        // Halving the batch keeps that half on the backend the user picked instead of sending it
        // to the free fallback, which is how half a page ended up natural and half wooden.
        if (direct.splittable && splitsLeft > 0 && batch.size > 1) {
            val mid = batch.size / 2
            val left = translateBatchWithRetry(batch.subList(0, mid), script, target, context, splitsLeft - 1)
            val right = translateBatchWithRetry(batch.subList(mid, batch.size), script, target, context, splitsLeft - 1)
            return BatchAttempt(
                texts = left.texts + right.texts,
                failedLines = left.failedLines + right.failedLines,
                warnings = left.warnings + right.warnings,
            )
        }
        return tryFallbacks(batch, script, target, context, direct.reason)
    }

    private suspend fun tryDirect(
        batch: List<String>,
        script: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
    ): DirectAttempt {
        var attempt = 0
        var lastError: Throwable? = null
        var splittable = false
        while (attempt <= maxRetries) {
            try {
                val result = if (provider is ContextualTranslationProvider) {
                    provider.translateWithContext(batch, script, target, context)
                } else {
                    provider.translate(batch, script, target)
                }
                if (result.size == batch.size && !isEchoResult(batch, result)) {
                    return DirectAttempt(texts = result)
                }
                splittable = true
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
        return DirectAttempt(
            reason = lastError?.message ?: "lỗi không xác định",
            splittable = splittable,
        )
    }

    private suspend fun tryFallbacks(
        batch: List<String>,
        script: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
        reason: String,
    ): BatchAttempt {
        val warnings = ArrayList<String>()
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
                return BatchAttempt(recovered, warnings = warnings)
            }
            rejected += "${fallback.displayName}: trả về ${recovered.size}/${batch.size} dòng"
        }
        val suffix = if (rejected.isEmpty()) "" else " (${rejected.joinToString("; ")})"
        warnings += "Dịch thất bại (${provider.displayName}): $reason$suffix"
        return BatchAttempt(batch, failedLines = batch, warnings = warnings)
    }

    /** 600 ms, then 1 200 — gives rate-limited endpoints time to recover between retries. */
    private fun retryDelayMillis(attempt: Int): Long = (600L * attempt).coerceIn(600L, 2_400L)
}
