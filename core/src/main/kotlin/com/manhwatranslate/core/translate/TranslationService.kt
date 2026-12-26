package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationStatus
import kotlinx.coroutines.CancellationException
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
 *
 * The answer is not trusted as finished: [DialoguePolish] removes what a model wraps around a
 * line, and [DialogueQuality] names the defects a reader would notice. A line with a blocking
 * defect gets one more generation when [repairer] is available, within a page-wide budget, so a
 * page cannot turn into a storm of requests.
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
    /**
     * Translates one refused line again with the reason it was refused. Null keeps the draft:
     * the deterministic cleanup still runs, but nothing spends another generation on it.
     */
    private val repairer: DialogueRepairProvider? = null,
    /** Generations one page may spend repairing the lines the quality gate refused. */
    private val maxRepairsPerPage: Int = DEFAULT_REPAIRS_PER_PAGE,
) {

    private val repairBudget = RepairBudget()

    suspend fun translate(
        regions: List<TextRegion>,
        script: SourceScript,
        target: TranslationLanguage,
        minLetterCount: Int = 1,
        context: TranslationContext? = null,
        comicMode: ComicMode? = null,
        onProgress: (Float) -> Unit = {},
    ): TranslationBatchResult {
        val warnings = ArrayList<String>()
        val skipped = ArrayList<RegionTranslation>()
        val workable = ArrayList<TextRegion>()
        for (region in regions) {
            val tooShort = region.letterCount < minLetterCount
            val noLetters = region.text.none { it.isLetter() }
            if (tooShort || noLetters) {
                skipped += RegionTranslation(
                    regionId = region.id,
                    sourceText = region.text,
                    translatedText = region.text,
                    status = TranslationStatus.SKIPPED,
                    note = if (tooShort) "Không đủ ký tự để dịch" else "Không có chữ để dịch",
                )
            } else {
                workable += region
            }
        }

        if (workable.isEmpty()) {
            onProgress(1f)
            return TranslationBatchResult(skipped, warnings)
        }

        // OCR lettering arrives in the artist's caps with the odd glitch (`ThIS`, `ľ'm`, `HEREJ`).
        // Normalizing once here means every backend, the memory and the quality gate see the same
        // clean sentence, while the region keeps the original reading for the page record.
        val sourceTexts = workable.associate { region ->
            val raw = region.text.trim()
            val normalized = ComicTextNormalizer.normalize(
                raw,
                sentenceCase = !provider.preservesLettering,
            ).ifBlank { raw }
            region.id to normalized
        }
        val originalByNormalized = HashMap<String, String>()
        workable.forEach { region ->
            originalByNormalized.putIfAbsent(sourceTexts.getValue(region.id), region.text.trim())
        }
        val groups = workable.groupBy { region ->
            if (region.script == SourceScript.AUTO) script else region.script
        }
        // The page context is built here, once, so every batch of a long page sees the same
        // characters and the same reading order instead of only its own chunk. A caller that reads
        // one block again passes the whole page here on purpose; its lines are kept, so the retried
        // block still sees the rest of the page instead of only itself.
        val pageContext = (context ?: TranslationContext()).copy(
            sourceLines = context?.sourceLines?.takeIf { it.isNotEmpty() }
                ?: workable.map { sourceTexts.getValue(it.id) }.filter { it.isNotEmpty() },
            comicMode = comicMode ?: context?.comicMode,
        )
        // The repair budget belongs to the page, not to one batch: a caller that passes the same
        // context for a second block of the same page keeps spending from the same allowance.
        val budgetKey = context ?: pageContext
        val batchSize = provider.recommendedBatchSize.coerceAtLeast(1)
        val resultMap = HashMap<Pair<SourceScript, String>, String>()
        val failedTexts = HashSet<String>()
        // A repeated line is free the second time: the memory answers it without a round trip.
        val requests = LinkedHashMap<SourceScript, List<String>>()
        groups.forEach { (groupScript, group) ->
            val missing = ArrayList<String>()
            group.map { sourceTexts.getValue(it.id) }.filter { it.isNotEmpty() }.distinct().forEach { text ->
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
            texts.chunked(batchSize).map { batch ->
                Triple(groupScript, batch, batch.map { originalByNormalized[it] ?: it })
            }
        }
        val totalBatches = batches.size
        if (totalBatches == 0) onProgress(1f)
        var completedBatches = 0

        // A cloud API answers each batch with its own round trip, so running the batches in
        // parallel overlaps those waits instead of stacking them. The gate keeps a self-hosted or
        // free endpoint from being hammered: at most [maxParallelBatches] calls are in flight.
        // Zero would make [Semaphore] wait forever, so a caller that misreads the setting still
        // gets one call at a time instead of a page that never finishes.
        val gate = Semaphore(maxParallelBatches.coerceAtLeast(1))
        val results = coroutineScope {
            batches.map { (groupScript, batch, originals) ->
                async {
                    gate.withPermit {
                        val attempt = translateBatchWithRetry(batch, originals, groupScript, target, pageContext)
                        val refined = refineBatch(
                            batch = batch,
                            attempt = attempt,
                            script = groupScript,
                            target = target,
                            context = pageContext,
                            budgetKey = budgetKey,
                        )
                        Triple(groupScript, batch, refined)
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
            val source = sourceTexts.getValue(region.id)
            val regionScript = if (region.script == SourceScript.AUTO) script else region.script
            // A short "OH!" that a model leaves alone is still a translation, not a failure;
            // only a batch that never reached the backend leaves the original in place.
            val failed = source in failedTexts
            val translated = if (failed) region.text else resultMap[regionScript to source] ?: region.text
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
        originals: List<String>,
        script: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
        splitsLeft: Int = if (batch.size >= 8) 2 else 1,
    ): BatchAttempt {
        val direct = tryDirect(batch, originals, script, target, context)
        direct.texts?.let { return BatchAttempt(it) }
        // A model that answers nine of ten lines is not down: it is being asked too much at once.
        // Halving the batch keeps that half on the backend the user picked instead of sending it
        // to the free fallback, which is how half a page ended up natural and half wooden.
        if (direct.splittable && splitsLeft > 0 && batch.size > 1) {
            val mid = batch.size / 2
            val left = translateBatchWithRetry(
                batch.subList(0, mid),
                originals.subList(0, mid),
                script,
                target,
                context,
                splitsLeft - 1,
            )
            val right = translateBatchWithRetry(
                batch.subList(mid, batch.size),
                originals.subList(mid, originals.size),
                script,
                target,
                context,
                splitsLeft - 1,
            )
            return BatchAttempt(
                texts = left.texts + right.texts,
                failedLines = left.failedLines + right.failedLines,
                warnings = left.warnings + right.warnings,
            )
        }
        return tryFallbacks(batch, originals, script, target, context, direct.reason)
    }

    private suspend fun tryDirect(
        batch: List<String>,
        originals: List<String>,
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
                    provider.translateWithSources(batch, originals, script, target)
                }
                if (result.size == batch.size) {
                    if (!isEchoResult(batch, result)) return DirectAttempt(texts = result)
                    // An echo is this model's answer to this exact input. Asking it the same
                    // question again returns the same text, so the caller splits the batch or
                    // moves to the backup instead of spending two more round trips first.
                    return DirectAttempt(
                        reason = "${provider.displayName} trả lại nguyên văn bản gốc",
                        splittable = true,
                    )
                }
                splittable = true
                lastError = IllegalStateException("Provider ${provider.id} trả về ${result.size}/${batch.size} dòng")
            } catch (error: Throwable) {
                lastError = error
                if (error is CancellationException) throw error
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
        originals: List<String>,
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
                    fallback.translateWithSources(batch, originals, script, target)
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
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

    /**
     * Cleans up what the backend wrote and gives a refused line one more generation.
     *
     * A prompt-carrying model is the only backend that both decorates its answer and can read why
     * the answer was refused, so this pass is kept to those: a machine-translation API returns one
     * bare sentence per line and would only pay for an inspection that finds nothing. The repaired
     * line replaces the draft only when it clears a blocking defect, so a repair that comes back
     * worse is thrown away and the page keeps what it had.
     */
    private suspend fun refineBatch(
        batch: List<String>,
        attempt: BatchAttempt,
        script: SourceScript,
        target: TranslationLanguage,
        context: TranslationContext,
        budgetKey: TranslationContext,
    ): BatchAttempt {
        if (!attempt.succeeded) return attempt
        val contextual = provider is ContextualTranslationProvider
        val polished = contextual || provider.needsDialoguePolish
        if (!polished) return attempt
        val warnings = ArrayList<String>(attempt.warnings)
        var repaired = 0
        var unresolved = 0
        val texts = batch.mapIndexed { index, source ->
            val draft = DialoguePolish.polish(source, attempt.texts.getOrNull(index).orEmpty(), target)
            if (!contextual || target != TranslationLanguage.VIETNAMESE) return@mapIndexed draft
            val issues = DialogueQuality.blocking(DialogueQuality.inspect(source, draft, target))
            if (issues.isEmpty()) return@mapIndexed draft
            val fixer = repairer
            if (fixer == null || repairBudget.remaining(budgetKey, maxRepairsPerPage) <= 0) {
                unresolved++
                return@mapIndexed draft
            }
            repairBudget.record(budgetKey, 1)
            val answer = try {
                fixer.repairDialogue(source, draft, issues, script, target, context)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            val repairedText = answer?.let { DialoguePolish.polish(source, it, target) }.orEmpty()
            val left = if (repairedText.isBlank()) {
                issues
            } else {
                DialogueQuality.blocking(DialogueQuality.inspect(source, repairedText, target))
            }
            if (repairedText.isNotBlank() && left.size < issues.size) {
                repaired++
                repairedText
            } else {
                unresolved++
                draft
            }
        }
        if (repaired > 0) warnings += "Đã dịch lại $repaired câu lỗi"
        if (unresolved > 0) warnings += "Còn $unresolved câu dịch chưa đạt"
        return attempt.copy(texts = texts, warnings = warnings)
    }

    /** 600 ms, then 1 200 — gives rate-limited endpoints time to recover between retries. */
    private fun retryDelayMillis(attempt: Int): Long = (600L * attempt).coerceIn(600L, 2_400L)

    private companion object {
        /** Repairs one page may pay for; enough to fix a broken line or two, never a whole page. */
        const val DEFAULT_REPAIRS_PER_PAGE = 3
    }
}
