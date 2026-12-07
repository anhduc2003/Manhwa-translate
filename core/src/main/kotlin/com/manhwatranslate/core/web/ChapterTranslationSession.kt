package com.manhwatranslate.core.web

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.core.translate.RegionTranslator
import com.manhwatranslate.core.translate.TranslationBatchResult
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.VietnameseRegisterNormalizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Translates a whole chapter instead of one page at a time.
 *
 * The reader keeps three strips in flight, so three pages ask for a translation within the same
 * few milliseconds. Asked one at a time, every strip pays its own round trip to the backend and
 * every repeated line — a shout, a title, the "..." between two panels — is sent again. This
 * session answers them together:
 *
 * - lines that arrive together are sent in one call, whatever strip they came from;
 * - a line the chapter already translated is answered from memory, never sent twice;
 * - every call carries the lines already translated as context, so a model keeps the same
 *   pronouns and names from the first strip to the last instead of re-deciding per page.
 *
 * A chapter with three strips in flight therefore waits on one round trip instead of three, and a
 * zero-latency backend sees the same speed as before because the join window is a few
 * milliseconds. [close] ends the chapter: pending callers are answered with the original text
 * rather than left waiting.
 */
class ChapterTranslationSession(
    private val service: RegionTranslator,
    /** Lines joined into one backend call before the window is cut short. */
    private val batchLines: Int = 24,
    /** How long a line waits for its siblings before the batch is sent anyway. */
    private val joinMillis: Long = 30L,
    /** Chapter lines carried into the next call as context. */
    private val historyLines: Int = 40,
    /**
     * The register the reader asked for. A backend that follows the prompt already writes this
     * way; a plain machine-translation endpoint does not, and the session brings the chapter's
     * odd rough lines back to the register the rest of it speaks.
     */
    style: com.manhwatranslate.core.model.ComicTranslationStyle =
        com.manhwatranslate.core.model.ComicTranslationStyle.NATURAL_CASUAL,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : RegionTranslator {

    private val register = VietnameseRegisterNormalizer(style)

    private data class Waiter(
        val text: String,
        val script: SourceScript,
        val deferred: CompletableDeferred<RegionTranslation>,
    )

    private data class BatchSettings(
        val script: SourceScript,
        val target: TranslationLanguage,
        val context: TranslationContext,
    )

    private val lock = Any()
    private val memo = HashMap<String, RegionTranslation>()
    private val waiting = LinkedHashMap<String, Waiter>()
    private val history = ArrayDeque<String>()
    private val warnings = ArrayList<String>()
    private var settings: BatchSettings? = null
    private var flushJob: Job? = null
    private var closed = false

    /** Backend calls this session has made; the reader reports it in the session summary. */
    @Volatile
    var callCount: Int = 0
        private set

    /** Lines answered from memory instead of being sent again. */
    @Volatile
    var reusedCount: Int = 0
        private set

    override suspend fun translateRegions(
        regions: List<TextRegion>,
        script: SourceScript,
        target: TranslationLanguage,
        minLetterCount: Int,
        context: TranslationContext?,
        onProgress: (Float) -> Unit,
    ): TranslationBatchResult {
        if (regions.isEmpty()) {
            onProgress(1f)
            return TranslationBatchResult(emptyList())
        }
        if (synchronized(lock) { closed }) {
            return service.translateRegions(regions, script, target, minLetterCount, context, onProgress)
        }
        val keys = arrayOfNulls<String>(regions.size)
        val direct = HashMap<String, RegionTranslation>()
        val skipped = HashMap<Int, RegionTranslation>()
        val pending = LinkedHashMap<String, CompletableDeferred<RegionTranslation>>()
        val batchSettings = BatchSettings(script, target, context ?: TranslationContext())
        var fromWarning = 0

        synchronized(lock) {
            fromWarning = warnings.size
            regions.forEachIndexed { index, region ->
                if (region.letterCount < minLetterCount.coerceAtLeast(1)) {
                    skipped[index] = RegionTranslation(
                        regionId = region.id,
                        sourceText = region.text,
                        translatedText = region.text,
                        status = TranslationStatus.SKIPPED,
                        note = "Không đủ ký tự để dịch",
                    )
                    return@forEachIndexed
                }
                val key = keyOf(region.text)
                if (key.isEmpty()) {
                    skipped[index] = RegionTranslation(
                        regionId = region.id,
                        sourceText = region.text,
                        translatedText = region.text,
                        status = TranslationStatus.SKIPPED,
                        note = "Không có chữ để dịch",
                    )
                    return@forEachIndexed
                }
                keys[index] = key
                val known = memo[key]
                if (known != null) {
                    direct[key] = known
                    reusedCount += 1
                    return@forEachIndexed
                }
                pending.getOrPut(key) {
                    val waiter = Waiter(
                        text = region.text.trim(),
                        script = if (region.script == SourceScript.AUTO) script else region.script,
                        deferred = CompletableDeferred(),
                    )
                    waiting[key] = waiter
                    waiter.deferred
                }
            }
            if (pending.isNotEmpty()) scheduleLocked(batchSettings)
        }

        val answered = HashMap<String, RegionTranslation>(pending.size)
        pending.forEach { (key, deferred) -> answered[key] = deferred.await() }

        val batchWarnings = synchronized(lock) {
            if (fromWarning >= warnings.size) emptyList() else warnings.subList(fromWarning, warnings.size).toList()
        }
        val translations = ArrayList<RegionTranslation>(regions.size)
        regions.forEachIndexed { index, region ->
            skipped[index]?.let {
                translations += it
                return@forEachIndexed
            }
            val key = keys[index] ?: return@forEachIndexed
            val translation = direct[key] ?: answered[key]
            translations += if (translation == null) {
                RegionTranslation(
                    regionId = region.id,
                    sourceText = region.text,
                    translatedText = region.text,
                    status = TranslationStatus.FAILED,
                    note = "Chương đã đóng trước khi dịch xong",
                )
            } else {
                translation.copy(regionId = region.id, sourceText = region.text)
            }
        }
        onProgress(1f)
        return TranslationBatchResult(translations, batchWarnings)
    }

    /** Ends the chapter: cancels the join window and answers anyone still waiting. */
    fun close() {
        val pending: List<Waiter>
        synchronized(lock) {
            if (closed) return
            closed = true
            pending = waiting.values.toList()
            waiting.clear()
            flushJob?.cancel()
            flushJob = null
        }
        pending.forEach { waiter ->
            waiter.deferred.complete(
                RegionTranslation(
                    regionId = 0,
                    sourceText = waiter.text,
                    translatedText = waiter.text,
                    status = TranslationStatus.FAILED,
                    note = "Chương đã đóng",
                ),
            )
        }
        scope.cancel()
    }

    private fun scheduleLocked(batch: BatchSettings) {
        if (settings == null) settings = batch
        if (flushJob?.isActive == true) return
        val immediate = waiting.size >= batchLines
        flushJob = scope.launch {
            if (!immediate) delay(joinMillis)
            flush()
        }
    }

    /**
     * Sends every waiting line in one call and hands each caller its own answer. A caller that
     * arrives while the call is in flight joins the next batch instead of queueing behind it.
     */
    private suspend fun flush() {
        val waiters: List<Waiter>
        val batch: BatchSettings
        val previous: List<String>
        synchronized(lock) {
            if (waiting.isEmpty()) {
                flushJob = null
                return
            }
            waiters = waiting.values.toList()
            waiting.clear()
            batch = settings ?: BatchSettings(SourceScript.AUTO, TranslationLanguage.VIETNAMESE, TranslationContext())
            previous = history.toList()
            flushJob = null
        }
        val regions = waiters.mapIndexed { index, waiter ->
            TextRegion(
                id = index,
                box = RectI(0, 0, 1, 1),
                text = waiter.text,
                script = waiter.script,
            )
        }
        val context = batch.context.copy(previousLines = previous)
        callCount += 1
        val attempt = runCatching {
            service.translateRegions(
                regions = regions,
                script = batch.script,
                target = batch.target,
                minLetterCount = 1,
                context = context,
                onProgress = {},
            )
        }
        val byText = HashMap<String, RegionTranslation>(waiters.size)
        attempt.getOrNull()?.translations?.forEach { translation ->
            byText[keyOf(translation.sourceText)] = translation
        }
        synchronized(lock) {
            warnings += attempt.getOrNull()?.warnings.orEmpty()
            if (attempt.isFailure) {
                warnings += "Dịch cả loạt thất bại: ${attempt.exceptionOrNull()?.message.orEmpty().take(120)}"
            }
            waiters.forEach { waiter ->
                val key = keyOf(waiter.text)
                val result = byText[key]
                val resolved = when {
                    result == null -> RegionTranslation(
                        regionId = 0,
                        sourceText = waiter.text,
                        translatedText = waiter.text,
                        status = TranslationStatus.FAILED,
                        note = attempt.exceptionOrNull()?.message?.take(120) ?: "Máy dịch không trả về dòng này",
                    )
                    else -> result.copy(regionId = 0, sourceText = waiter.text)
                }
                val translated = if (resolved.status == TranslationStatus.DONE) {
                    register.observe(resolved.translatedText)
                    resolved.copy(translatedText = register.normalize(resolved.translatedText))
                } else {
                    resolved
                }
                if (translated.status == TranslationStatus.DONE) memo[key] = translated
                waiter.deferred.complete(translated)
            }
            if (attempt.isSuccess) {
                waiters.forEach { waiter ->
                    val translated = byText[keyOf(waiter.text)]?.translatedText ?: waiter.text
                    history.addLast("${waiter.text} -> $translated")
                }
                while (history.size > historyLines) history.removeFirst()
            }
        }
    }

    private fun keyOf(text: String): String = text.trim().replace(WHITESPACE, " ").lowercase()

    private companion object {
        val WHITESPACE = Regex("""\s+""")
    }
}
