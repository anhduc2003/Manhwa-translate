package com.manhwatranslate.web.auto

import android.webkit.CookieManager
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.ImagePlan
import com.manhwatranslate.core.model.PipelineProgress
import com.manhwatranslate.core.model.PipelineStage
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.translate.DuplicateTranslationNotes
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.isRealTranslation
import com.manhwatranslate.core.web.PageMemory
import com.manhwatranslate.core.web.WebChapterIndex
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.data.ImageStore
import com.manhwatranslate.data.WebChapterPage
import com.manhwatranslate.data.WebChapterStore
import com.manhwatranslate.pipeline.TranslationEngine
import com.manhwatranslate.pipeline.TranslationWarnings
import com.manhwatranslate.web.PageJpegCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

data class AutoPrefetchReport(val stored: Int, val failed: Int, val total: Int)

/**
 * Rewritten web auto-translate engine.
 *
 * It owns its own session, queue, memory budget, decoder and cache. The old bridge/session classes
 * are left untouched for their existing tests, but the reader screen no longer calls them.
 */
class AutoTranslateCoordinator(
    private val scope: CoroutineScope,
    private val imageStore: ImageStore,
    private val engine: TranslationEngine,
    private val settingsProvider: () -> AppSettings,
    private val onActivity: (String) -> Unit = {},
    private val onTranslated: (index: Int, token: String, session: Long, bytes: ByteArray) -> Unit,
    private val onFailed: (index: Int, reason: String) -> Unit,
    private val onProgress: (succeeded: Int, failed: Int, total: Int, phase: AutoPhase) -> Unit,
    private val onFinished: (AutoTranslationReport) -> Unit = {},
    private val chapterStore: WebChapterStore,
    cacheDir: File,
) {

    companion object {
        const val LOCAL_HOST = "manhwa-translate.local"
        private const val MAX_IMAGE_PIXELS = 8_500_000
        private const val MAX_CONCURRENT_PAGES = 2
        private const val MAX_DOWNLOADS = 6
        private const val PAGE_CACHE_MB = 128L
        private const val POLICY_BUDGET_MB = 160
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }

    private val client = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(10, 2, TimeUnit.MINUTES))
        .dispatcher(Dispatcher().apply {
            maxRequests = 16
            maxRequestsPerHost = 8
        })
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    private val cache = PageJpegCache(cacheDir, PAGE_CACHE_MB * 1024L * 1024L)
    private val heapBytes: Long = Runtime.getRuntime().maxMemory()
    private val decoder = AutoPageDecoder(imageStore)
    private val session = AutoTranslateSession()
    private val pageGate = AutoPriorityGate(MAX_CONCURRENT_PAGES)
    private val downloadGate = Semaphore(MAX_DOWNLOADS)
    private val memoryBudget = AutoMemoryBudget(
        PageMemory.budgetMb(POLICY_BUDGET_MB, heapBytes),
    )
    private val scriptBootstrapLock = Any()
    private val startedAt = AtomicLong(0)
    private val detectNanos = AtomicLong(0)
    private val translateNanos = AtomicLong(0)
    private val rateLimitUntil = AtomicLong(0)
    private val storedPages = ConcurrentHashMap<String, WebChapterPage>()
    private val events = ConcurrentLinkedDeque<String>()

    @Volatile
    private var scriptBootstrapDeferred: CompletableDeferred<Unit>? = null

    @Volatile
    private var scriptBootstrapDone = false

    @Volatile
    private var chapterScript: com.manhwatranslate.core.model.SourceScript? = null

    @Volatile
    private var pageUrl: String = ""

    @Volatile
    private var prefetchEnabled: Boolean = true

    private fun event(level: String, message: String) {
        events.addLast("$level: $message")
        while (events.size > 300) events.pollFirst()
    }

    fun setPageUrl(url: String) {
        if (url != pageUrl) {
            chapterScript = null
            scriptBootstrapDone = false
        }
        pageUrl = url
        val normalized = WebChapterIndex.normalizeUrl(url).orEmpty()
        val previous = session.state().chapterUrl
        if (normalized != previous) {
            session.open(normalized)
            storedPages.clear()
            pageGate.abandonWaiting()
            synchronized(scriptBootstrapLock) {
                scriptBootstrapDeferred?.complete(Unit)
                scriptBootstrapDeferred = null
            }
            if (normalized.isNotEmpty()) {
                event("chapter", "mở $normalized")
                runCatching { chapterStore.allPages(normalized) }
                    .getOrDefault(emptyList())
                    .forEach { page ->
                        storedPages[page.src] = page
                        storedPages[autoSourceKey(page.src)] = page
                    }
            }
        }
    }

    fun focusImages(sources: List<String>) {
        val before = session.state().focused.toSet()
        val after = session.focus(sources).focused.toSet()
        val dropped = before - after
        if (dropped.isNotEmpty()) pageGate.reprioritize(dropped, 1)
        if (after.isNotEmpty()) pageGate.reprioritize(after, 0)
    }

    fun prioritize(sources: Collection<String>) {
        val usable = sources.filter { it.isNotBlank() }
        if (usable.isEmpty()) return
        session.addFocus(usable)
        pageGate.reprioritize(usable.map { autoSourceKey(it) }.toSet(), 0)
    }

    fun setChapterInfo(title: String, series: String, chapter: String) {
        session.setChapterInfo(title, series, chapter)
    }

    fun pageLoaded(autoTranslate: Boolean) {
        session.pageLoaded(autoTranslate)
    }

    fun setPrefetchEnabled(enabled: Boolean) {
        prefetchEnabled = enabled
    }

    fun elapsedSeconds(): Int {
        val start = startedAt.get()
        if (start == 0L) return 0
        return ((System.currentTimeMillis() - start) / 1000L).toInt()
    }

    fun summary(): String {
        val device = detectNanos.get() / 1_000_000L
        val translate = translateNanos.get() / 1_000_000L
        val rest = (startedAt.get().takeIf { it > 0 }?.let {
            System.currentTimeMillis() - it
        } ?: 0L) - device - translate
        return "xử lý ảnh ${seconds(device)} · dịch ${seconds(translate)} · " +
            "còn lại ${seconds(rest.coerceAtLeast(0))}"
    }

    private fun seconds(millis: Long): String =
        if (millis < 1_000L) "${millis}ms" else
            String.format(Locale.US, "%.1fs", millis / 1000f)

    private fun emitProgress(state: AutoSessionState = session.state()) {
        onProgress(state.succeeded, state.failed, state.total, state.phase)
    }

    private fun stage(image: AutoPageImage, state: AutoTaskState) {
        val before = session.state().phase
        val transition = session.update(image.src, state)
        if (transition.changed && transition.state.phase != before) emitProgress(transition.state)
    }

    private fun retryTask(image: AutoPageImage, reason: String) {
        val before = session.state().phase
        val transition = session.retry(image.src, reason)
        if (transition.changed && transition.state.phase != before) emitProgress(transition.state)
    }

    private fun settle(image: AutoPageImage, state: AutoTaskState, reason: String? = null): AutoTransition {
        val transition = session.update(image.src, state, reason)
        if (transition.changed) emitProgress(transition.state)
        if (transition.completedNow) onFinished(report())
        return transition
    }

    fun translate(images: List<AutoPageImage>) {
        if (images.isEmpty()) return
        val before = session.state()
        val accepted = session.discover(images)
        if (accepted.isEmpty()) return
        val freshChapter = before.total == 0 || before.complete
        if (freshChapter) {
            startedAt.set(System.currentTimeMillis())
            detectNanos.set(0)
            translateNanos.set(0)
        }
        val state = session.state()
        val gen = state.generation
        emitProgress(state)
        event(
            "scan",
            "thấy ${images.size}, nhận ${accepted.size}, xong ${state.succeeded}, lỗi ${state.failed}, chờ ${state.pending}",
        )
        val ordered = accepted.sortedWith(
            compareBy<AutoPageImage> { priorityOf(it) }
                .thenBy { it.top }
                .thenBy { it.index },
        )
        val firstPage = if (freshChapter && ordered.size > 1) {
            ordered.firstOrNull { it.index == 0 && it.top >= 0 }
        } else {
            null
        }
        val firstPageDone = firstPage?.let { CompletableDeferred<Unit>() }
        val bootstrapGate = synchronized(scriptBootstrapLock) {
            if (settingsProvider().sourceScript.isAuto && chapterScript == null &&
                !scriptBootstrapDone && scriptBootstrapDeferred == null
            ) {
                CompletableDeferred<Unit>().also { scriptBootstrapDeferred = it }
            } else {
                scriptBootstrapDeferred
            }
        }
        ordered.forEachIndexed { pos, image ->
            val isFirst = image === firstPage
            val isLeader = (isFirst || (firstPage == null && pos == 0)) &&
                bootstrapGate != null && !scriptBootstrapDone && chapterScript == null
            queue(
                image = image,
                generation = gen,
                isScriptLeader = isLeader,
                scriptGate = bootstrapGate,
                waitFor = if (isFirst) null else firstPageDone,
                releaseGate = if (isFirst) firstPageDone else null,
            )
        }
    }

    private fun priorityOf(image: AutoPageImage): Int = when {
        session.state().isFocused(image.src) || image.visible -> 0
        image.top >= 0 -> 1
        else -> 2
    }

    private fun queue(
        image: AutoPageImage,
        generation: Long,
        isScriptLeader: Boolean = false,
        scriptGate: CompletableDeferred<Unit>? = null,
        budgetOverrideMb: Int? = null,
        allowBudgetRetry: Boolean = true,
        waitFor: CompletableDeferred<Unit>? = null,
        releaseGate: CompletableDeferred<Unit>? = null,
        retryAttempt: Int = 0,
    ) {
        scope.launch(Dispatchers.Default) {
            if (!session.isCurrent(generation)) {
                releaseGate?.complete(Unit)
                return@launch
            }
            if (serveStored(image, generation)) {
                if (isScriptLeader) {
                    scriptBootstrapDone = true
                    scriptGate?.complete(Unit)
                }
                releaseGate?.complete(Unit)
                return@launch
            }
            var retryBudgetMb: Int? = null
            var delayedRetryMs: Long? = null
            try {
                waitFor?.await()
                if (!session.isCurrent(generation)) return@launch
                val rateWait = rateLimitUntil.get() - System.currentTimeMillis()
                if (rateWait > 0) delay(rateWait)
                stage(image, AutoTaskState.QUEUED)
                var held = 0
                pageGate.acquire(image.key, priorityOf(image))
                try {
                    stage(image, AutoTaskState.DOWNLOADING)
                    onActivity("Đang tải ảnh ${image.index + 1}")
                    val fetched = download(image.src)
                    if (!session.isCurrent(generation)) return@launch
                    val bytes = fetched.bytes ?: throw IOException(fetched.reason ?: "Máy chủ ảnh từ chối tải")
                    stage(image, AutoTaskState.READING)
                    onActivity("Đang đọc ảnh ${image.index + 1}")
                    val pageBudgetMb = minOf(
                        PageMemory.budgetMb(POLICY_BUDGET_MB, heapBytes),
                        budgetOverrideMb ?: Int.MAX_VALUE,
                    ).coerceAtLeast(1)
                    val speed = settingsProvider().translationSpeed
                    val speedCap = when (speed) {
                        TranslationSpeedPreset.FAST -> 5_000_000
                        else -> MAX_IMAGE_PIXELS
                    }
                    val budget = PageMemory.pagePixels(
                        caps = minOf(settingsProvider().maxPagePixels, speedCap),
                        budgetMb = pageBudgetMb,
                    )
                    val plan = decoder.plan(bytes, budget)
                        ?: throw IOException("ảnh không đọc được (${bytes.size / 1024} KB)")
                    if (!isScriptLeader && scriptGate != null && !scriptGate.isCompleted &&
                        settingsProvider().sourceScript.isAuto && chapterScript == null
                    ) {
                        withTimeoutOrNull(2_500L) { scriptGate.await() }
                    }
                    val slicePlan = AutoPageSlicer.plan(
                        sourceWidth = plan.sourceWidth,
                        sourceHeight = plan.sourceHeight,
                        downscaledWidth = plan.width,
                        pageBudgetMb = pageBudgetMb,
                        requiredWidth = image.displayWidthPx(),
                        speed = speed,
                    )
                    var readingMb = (PageMemory.readingMb(
                        if (slicePlan != null) slicePlan.slicePixels else plan.pixels,
                    ) + if (slicePlan != null) slicePlan.stitchMb else 0).coerceAtMost(pageBudgetMb)
                    var waitingMb = (PageMemory.waitingMb(
                        if (slicePlan != null) slicePlan.slicePixels else plan.pixels,
                    ) + if (slicePlan != null) slicePlan.stitchMb else 0).coerceAtMost(pageBudgetMb)
                    memoryBudget.resize(pageBudgetMb)
                    held = memoryBudget.acquire(readingMb)
                    try {
                        if (!session.isCurrent(generation)) return@launch
                        stage(image, AutoTaskState.TRANSLATING)
                        val translationContext = TranslationContext(
                            pageUrl = pageUrl,
                            pageIndex = image.index + 1,
                            pageCount = session.state().total,
                        )
                        if (slicePlan != null) {
                            val sliced = processSlices(
                                image = image,
                                bytes = bytes,
                                plan = plan,
                                slicePlan = slicePlan,
                                translationContext = translationContext,
                                generation = generation,
                                isScriptLeader = isScriptLeader,
                                scriptGate = scriptGate,
                                onReleaseReading = {
                                    val keep = minOf(held, waitingMb)
                                    memoryBudget.release(held - keep)
                                    held = keep
                                },
                            )
                            if (sliced) {
                                if (session.isCurrent(generation)) settle(image, AutoTaskState.DONE)
                                return@launch
                            }
                            memoryBudget.release(held)
                            held = 0
                            readingMb = PageMemory.readingMb(plan.pixels).coerceAtMost(pageBudgetMb)
                            waitingMb = PageMemory.waitingMb(plan.pixels).coerceAtMost(pageBudgetMb)
                            held = memoryBudget.acquire(readingMb)
                            if (!session.isCurrent(generation)) return@launch
                        }
                        val page = decoder.decode(bytes, plan)
                            ?: throw IOException("ảnh không đọc được (${bytes.size / 1024} KB)")
                        val rawSettings = settingsProvider()
                        val locked = if (rawSettings.sourceScript.isAuto) chapterScript else null
                        val effectiveSettings = if (locked != null) rawSettings.copy(sourceScript = locked) else rawSettings
                        val webOptions = AutoPipelineProfile.options(
                            effectiveSettings.toPipelineOptions(),
                            effectiveSettings.translationSpeed,
                            page.height,
                        )
                        val clock = StageClock()
                        val releaseReadingBuffers: suspend () -> Unit = {
                            onActivity("Đang dịch ảnh ${image.index + 1}")
                            val keep = minOf(held, waitingMb)
                            memoryBudget.release(held - keep)
                            held = keep
                            if (isScriptLeader) {
                                scriptBootstrapDone = true
                                scriptGate?.complete(Unit)
                            }
                        }
                        val result = engine.processPage(
                            page,
                            effectiveSettings,
                            options = webOptions,
                            onTranslating = releaseReadingBuffers,
                            onDetected = { regions ->
                                tryLockChapterScriptFromRegions(rawSettings, regions)
                                if (isScriptLeader || chapterScript != null) {
                                    scriptBootstrapDone = true
                                    scriptGate?.complete(Unit)
                                }
                            },
                            onProgress = { progress -> clock.onProgress(progress) },
                            translationContext = translationContext,
                        )
                        if (!session.isCurrent(generation)) return@launch
                        clock.finish()
                        TranslationWarnings.userFacing(result.warnings).forEach { session.warn(it) }
                        detectNanos.addAndGet(clock.deviceNanos)
                        translateNanos.addAndGet(clock.translateNanos)
                        tryLockChapterScriptFromRegions(rawSettings, result.regions)
                        val translated = result.translations.count { it.isRealTranslation() }
                        describe(image, result.regions, result.translations, result.skipped, result.unerased)
                        noteResolution(image, page, plan)
                        if (translated > 0) {
                            stage(image, AutoTaskState.PUBLISHING)
                            onActivity("Đang áp dụng ảnh ${image.index + 1}")
                            publish(image, result.image, 92, generation)
                        }
                        if (session.isCurrent(generation)) {
                            settle(image, AutoTaskState.DONE)
                        }
                    } finally {
                        if (isScriptLeader) {
                            scriptBootstrapDone = true
                            scriptGate?.complete(Unit)
                        }
                        memoryBudget.release(held)
                    }
                } finally {
                    pageGate.release()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: AutoMemoryBudget.BudgetTooSmallException) {
                if (!session.isCurrent(generation)) return@launch
                if (allowBudgetRetry) {
                    retryBudgetMb = error.available
                } else {
                    session.note(image.index, "không đủ bộ nhớ cho ảnh")
                    settle(image, AutoTaskState.FAILED, "Không đủ bộ nhớ cho ảnh")
                    onFailed(image.index, "Không đủ bộ nhớ cho ảnh")
                }
            } catch (error: OutOfMemoryError) {
                if (!session.isCurrent(generation)) return@launch
                val shrunk = (memoryBudget.capacity() / 2).coerceAtLeast(1)
                memoryBudget.resize(shrunk)
                if (allowBudgetRetry) {
                    retryBudgetMb = shrunk
                    retryTask(image, "thử lại với ít RAM hơn")
                } else {
                    session.note(image.index, "ảnh quá lớn so với bộ nhớ máy")
                    settle(image, AutoTaskState.FAILED, "Ảnh quá lớn so với bộ nhớ máy")
                    onFailed(image.index, "Ảnh quá lớn so với bộ nhớ máy")
                }
            } catch (error: Throwable) {
                if (!session.isCurrent(generation)) return@launch
                val reason = error.message ?: error.javaClass.simpleName
                val throttled = reason.contains("429") || reason.contains("403")
                val delayMs = if (throttled) 5_000L else 2_000L * (1L shl retryAttempt.coerceIn(0, 3))
                if (throttled) {
                    rateLimitUntil.set(maxOf(rateLimitUntil.get(), System.currentTimeMillis() + delayMs))
                }
                event("fail", "ảnh ${image.index + 1}: $reason")
                if (isRetryable(error, retryAttempt)) {
                    retryTask(image, "thử lại: $reason")
                    delayedRetryMs = delayMs
                } else {
                    session.note(image.index, "không dịch được: $reason (${image.src.takeLast(48)})")
                    settle(image, AutoTaskState.FAILED, reason)
                    onFailed(image.index, reason)
                }
            } finally {
                val retry = retryBudgetMb
                val delayedRetry = delayedRetryMs
                if (retry != null && session.isCurrent(generation)) {
                    queue(
                        image = image,
                        generation = generation,
                        isScriptLeader = isScriptLeader,
                        scriptGate = scriptGate,
                        budgetOverrideMb = retry,
                        allowBudgetRetry = false,
                        releaseGate = releaseGate,
                        retryAttempt = retryAttempt,
                    )
                } else if (delayedRetry != null && session.isCurrent(generation)) {
                    scope.launch {
                        delay(delayedRetry)
                        if (session.isCurrent(generation)) {
                            queue(
                                image = image,
                                generation = generation,
                                isScriptLeader = isScriptLeader,
                                scriptGate = scriptGate,
                                releaseGate = releaseGate,
                                retryAttempt = retryAttempt + 1,
                            )
                        } else {
                            releaseGate?.complete(Unit)
                        }
                    }
                } else {
                    releaseGate?.complete(Unit)
                }
            }
        }
    }

    private suspend fun processSlices(
        image: AutoPageImage,
        bytes: ByteArray,
        plan: ImagePlan,
        slicePlan: AutoSlicePlan,
        translationContext: TranslationContext,
        generation: Long,
        isScriptLeader: Boolean,
        scriptGate: CompletableDeferred<Unit>?,
        onReleaseReading: suspend () -> Unit,
    ): Boolean {
        val preview = decoder.decodePreview(bytes, plan.sourceWidth, plan.sourceHeight) ?: return false
        val cuts = AutoPageSlicer.cutRows(preview, plan.sourceHeight, slicePlan)
        if (cuts.size != slicePlan.slices - 1) return false
        val bounds = AutoPageSlicer.bounds(cuts, plan.sourceHeight)
        if (bounds.any { range ->
                range.isEmpty() || range.last - range.first + 1 > slicePlan.maxSliceHeight
            }
        ) {
            return false
        }
        val full = ArgbImage(
            plan.sourceWidth,
            plan.sourceHeight,
            IntArray(plan.sourceWidth * plan.sourceHeight),
        )
        val allRegions = ArrayList<TextRegion>()
        val allTranslations = ArrayList<RegionTranslation>()
        val allSkipped = ArrayList<TextRegion>()
        val allUnerased = ArrayList<TextRegion>()
        var released = false
        for ((part, range) in bounds.withIndex()) {
            if (!session.isCurrent(generation)) return false
            val top = range.first
            val bottom = range.last + 1
            val segment = decoder.decodeSegment(bytes, plan.sourceWidth, top, bottom) ?: return false
            val rawSettings = settingsProvider()
            val locked = if (rawSettings.sourceScript.isAuto) chapterScript else null
            val effectiveSettings = if (locked != null) rawSettings.copy(sourceScript = locked) else rawSettings
            val webOptions = AutoPipelineProfile.options(
                effectiveSettings.toPipelineOptions(),
                effectiveSettings.translationSpeed,
                segment.height,
            )
            val clock = StageClock()
            onActivity("Đang xử lý ảnh ${image.index + 1} · phần ${part + 1}/${slicePlan.slices}")
            val result = engine.processPage(
                segment,
                effectiveSettings,
                options = webOptions,
                onTranslating = {
                    if (!released) {
                        released = true
                        onReleaseReading()
                    }
                },
                onDetected = { regions ->
                    tryLockChapterScriptFromRegions(rawSettings, regions)
                    if (isScriptLeader || chapterScript != null) {
                        scriptBootstrapDone = true
                        scriptGate?.complete(Unit)
                    }
                },
                onProgress = { progress -> clock.onProgress(progress) },
                translationContext = translationContext,
            )
            if (!session.isCurrent(generation)) return false
            clock.finish()
            TranslationWarnings.userFacing(result.warnings).forEach { session.warn(it) }
            detectNanos.addAndGet(clock.deviceNanos)
            translateNanos.addAndGet(clock.translateNanos)
            tryLockChapterScriptFromRegions(rawSettings, result.regions)
            var nextId = allRegions.size
            val idMap = result.regions.associate { it.id to nextId++ }
            allRegions += result.regions.map { region ->
                region.copy(id = idMap[region.id] ?: region.id)
            }
            allTranslations += result.translations.map { translation ->
                translation.copy(regionId = idMap[translation.regionId] ?: translation.regionId)
            }
            allSkipped += result.skipped
            allUnerased += result.unerased
            if (result.image.width != plan.sourceWidth || result.image.height != segment.height) {
                return false
            }
            System.arraycopy(
                result.image.pixels,
                0,
                full.pixels,
                top * plan.sourceWidth,
                result.image.width * result.image.height,
            )
        }
        val translated = allTranslations.count { it.isRealTranslation() }
        describe(image, allRegions, allTranslations, allSkipped, allUnerased)
        if (translated > 0) {
            stage(image, AutoTaskState.PUBLISHING)
            onActivity("Đang áp dụng ảnh ${image.index + 1}")
            publish(image, full, 92, generation)
        }
        return true
    }

    private fun isRetryable(error: Throwable, attempt: Int): Boolean {
        if (attempt >= 2) return false
        if (error is OutOfMemoryError) return false
        val message = error.message.orEmpty().lowercase(Locale.US)
        if (message.contains("không đọc được") || message.contains("không mã hoá")) return false
        if (message.contains("429") || message.contains("403") || message.contains("timeout")) return true
        if (message.contains("http 5") || message.contains("máy chủ trả http 5")) return true
        return error is IOException && message.isNotBlank()
    }

    private fun report(): AutoTranslationReport {
        val state = session.state()
        return AutoTranslationReport(
            summary = summary(),
            seconds = elapsedSeconds(),
            warnings = TranslationWarnings.userFacing(state.warnings).sorted(),
            details = state.reports.entries.sortedBy { it.key }
                .map { (index, text) -> "Ảnh ${index + 1}: $text" },
        )
    }

    private suspend fun publish(image: AutoPageImage, page: ArgbImage, jpegQuality: Int, generation: Long) {
        stage(image, AutoTaskState.PUBLISHING)
        val jpeg = decoder.encodeJpeg(page, jpegQuality) ?: throw IOException("Không mã hoá được ảnh")
        if (!session.isCurrent(generation)) return
        val stored = withContext(Dispatchers.IO) { persist(image.index, image.src, jpeg) }
        val token = stored?.token ?: "${image.index}-${System.currentTimeMillis()}.jpg"
        withContext(Dispatchers.IO) { cache.put(token, jpeg) }
        withContext(Dispatchers.Main) {
            if (session.isCurrent(generation)) onTranslated(image.index, token, generation, jpeg)
        }
    }

    private fun persist(index: Int, src: String, jpeg: ByteArray): WebChapterPage? {
        val state = session.state()
        val chapter = state.chapterUrl
        if (chapter.isBlank()) return null
        val page = chapterStore.putPage(
            url = chapter,
            index = index,
            src = src,
            jpeg = jpeg,
            total = state.total,
            title = state.title,
            series = state.series,
            chapter = state.chapterNumber,
            variant = settingsProvider().translationVariant(),
        ) ?: return null
        storedPages[src] = page
        storedPages[autoSourceKey(src)] = page
        return page
    }

    private suspend fun serveStored(image: AutoPageImage, generation: Long): Boolean {
        val stored = storedPages[image.src] ?: storedPages[image.key] ?: return false
        val bytes = withContext(Dispatchers.IO) { chapterStore.pageBytes(stored.token) }
        if (bytes == null) {
            storedPages.remove(image.src)
            storedPages.remove(image.key)
            return false
        }
        if (!session.isCurrent(generation)) return false
        withContext(Dispatchers.Main) {
            if (session.isCurrent(generation)) {
                onTranslated(image.index, stored.token, generation, bytes)
            }
        }
        if (session.isCurrent(generation)) settle(image, AutoTaskState.STORED)
        return true
    }

    private fun noteResolution(image: AutoPageImage, page: ArgbImage, plan: com.manhwatranslate.core.image.ImagePlan) {
        val display = image.displayWidthPx()
        if (display > 0) {
            if (plan.width >= display) return
            val kept = plan.width * 100 / display
            if (kept >= 95) return
            session.appendNote(
                image.index,
                "ảnh dịch ${plan.width}px, màn hình vẽ ${display}px ($kept%, giới hạn RAM)",
            )
            return
        }
        if (plan.sourceWidth <= 0 || plan.width >= plan.sourceWidth) return
        val keptPercent = plan.width * 100 / plan.sourceWidth
        if (keptPercent >= 90) return
        session.appendNote(
            image.index,
            "xử lý ở $keptPercent% chiều rộng gốc (${plan.sourceWidth}px → ${plan.width}px, giới hạn RAM)",
        )
    }

    private fun describe(
        image: AutoPageImage,
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        skipped: List<TextRegion>,
        unerased: List<TextRegion>,
    ) {
        DuplicateTranslationNotes.find(regions, translations)
            .forEach { session.appendNote(image.index, it) }
        val regionCount = regions.size
        val translated = translations.count { it.isRealTranslation() }
        val skippedCount = skipped.size
        val unerasedCount = unerased.size
        if (regionCount == 0) {
            session.note(
                image.index,
                when {
                    unerasedCount > 0 -> "giữ nguyên $unerasedCount vùng chưa xoá được chữ"
                    skippedCount == 0 -> "không thấy vùng chữ"
                    else -> "chỉ thấy $skippedCount vùng hiệu ứng âm thanh"
                },
            )
            return
        }
        val kept = ArrayList<String>(2)
        if (translated == 0) {
            kept += "không dịch được vùng nào, giữ ảnh gốc của trang"
        } else if (translated < regionCount) {
            kept += "${regionCount - translated}/$regionCount vùng giữ chữ gốc"
        }
        if (unerasedCount > 0) kept += "giữ nguyên $unerasedCount vùng chưa xoá được chữ"
        if (skippedCount > 0) kept += "bỏ qua $skippedCount vùng hiệu ứng âm thanh"
        if (kept.isEmpty()) session.removeNote(image.index) else session.note(image.index, kept.joinToString(", "))
    }

    fun serve(token: String): ByteArray? = cache.get(token) ?: chapterStore.pageBytes(token)

    fun isCurrentSession(generation: Long): Boolean = session.isCurrent(generation)

    fun clear() {
        session.open("")
        chapterScript = null
        scriptBootstrapDone = false
        synchronized(scriptBootstrapLock) {
            scriptBootstrapDeferred?.complete(Unit)
            scriptBootstrapDeferred = null
        }
        pageGate.abandonWaiting()
        storedPages.clear()
        events.clear()
        rateLimitUntil.set(0)
        cache.clear()
        startedAt.set(0)
        detectNanos.set(0)
        translateNanos.set(0)
        event("session", "bắt đầu phiên mới")
    }

    fun cachedCount(): Int = cache.count()

    private fun tryLockChapterScriptFromRegions(
        settings: AppSettings,
        regions: List<com.manhwatranslate.core.model.TextRegion>,
    ) {
        if (!settings.sourceScript.isAuto || chapterScript != null || regions.isEmpty()) return
        val scripts = regions.map { it.script }.filter { !it.isAuto }
        if (scripts.isEmpty()) return
        val dominant = scripts.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return
        val dominantLetters = regions.filter { it.script == dominant }.sumOf { it.letterCount }
        if (scripts.distinct().size == 1 && (scripts.size >= 3 || dominantLetters >= 10)) {
            chapterScript = dominant
        }
    }

    fun diagnosticsText(): String {
        val state = session.state()
        return buildString {
            appendLine("Web reader mới · ${state.total} ảnh, xong ${state.succeeded}, lỗi ${state.failed}, đang chạy ${state.active}")
            appendLine("Giai đoạn: ${state.phase}")
            appendLine("Chương: ${state.chapterUrl.ifBlank { "(chưa có)" }}")
            appendLine("RAM cho trang: ${memoryBudget.capacity()} MB")
            if (state.focused.isNotEmpty()) appendLine("Ảnh đang xem: ${state.focused.joinToString()}")
            state.tasks.forEach { task ->
                append("- ảnh ${task.index + 1}: ${task.state} lần ${task.attempt}")
                task.reason?.let { append(" · $it") }
                appendLine(" · ${task.src.takeLast(48)}")
            }
            appendLine()
            val format = SimpleDateFormat("HH:mm:ss", Locale.US)
            append(events.joinToString("\n") { "${format.format(Date())} $it" })
        }
    }

    suspend fun prefetchChapter(
        chapterUrl: String,
        title: String = "",
        series: String = "",
        chapter: String = "",
        variant: String = "",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): AutoPrefetchReport {
        if (!prefetchEnabled) return AutoPrefetchReport(0, 0, 0)
        val normalized = WebChapterIndex.normalizeUrl(chapterUrl) ?: return AutoPrefetchReport(0, 0, 0)
        val images = fetchChapterImages(normalized).mapIndexed { index, src -> AutoPageImage(index, src, 0, 0) }
        if (images.isEmpty()) return AutoPrefetchReport(0, 0, 0)
        val reused = runCatching { chapterStore.allPages(normalized) }.getOrDefault(emptyList())
        val existing = reused.flatMap { setOf(it.src, autoSourceKey(it.src)) }.toHashSet()
        var done = 0
        var stored = 0
        var failed = 0
        onProgress(done, images.size)
        for (image in images) {
            coroutineContext.ensureActive()
            if (image.src in existing || image.key in existing) {
                stored++
                done++
                onProgress(done, images.size)
                continue
            }
            val ok = runCatching {
                prefetchOne(normalized, image, images.size, title, series, chapter, variant)
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                false
            }
            if (ok) stored++ else failed++
            done = (done + 1).coerceAtMost(images.size)
            onProgress(done, images.size)
        }
        return AutoPrefetchReport(stored = stored, failed = failed, total = images.size)
    }

    private suspend fun prefetchOne(
        chapter: String,
        image: AutoPageImage,
        total: Int,
        title: String,
        series: String,
        chapterNumber: String,
        variant: String,
    ): Boolean {
        val fetched = download(image.src, referer = chapter)
        val bytes = fetched.bytes ?: return false
        coroutineContext.ensureActive()
        val budgetMb = PageMemory.budgetMb(POLICY_BUDGET_MB, heapBytes).coerceAtLeast(1)
        val budget = PageMemory.pagePixels(
            caps = minOf(settingsProvider().maxPagePixels, MAX_IMAGE_PIXELS),
            budgetMb = budgetMb,
        )
        val plan = decoder.plan(bytes, budget) ?: return false
        val readingMb = PageMemory.readingMb(plan.pixels).coerceAtMost(budgetMb)
        memoryBudget.resize(budgetMb)
        val held = memoryBudget.acquire(readingMb)
        try {
            val page = decoder.decode(bytes, plan) ?: return false
            val rawSettings = settingsProvider()
            val locked = if (rawSettings.sourceScript.isAuto) chapterScript else null
            val effectiveSettings = if (locked != null) rawSettings.copy(sourceScript = locked) else rawSettings
            val result = engine.processPage(
                page,
                effectiveSettings,
                options = AutoPipelineProfile.options(
                    effectiveSettings.toPipelineOptions(),
                    effectiveSettings.translationSpeed,
                    page.height,
                ),
                translationContext = TranslationContext(
                    pageUrl = chapter,
                    pageIndex = image.index + 1,
                    pageCount = total,
                ),
            )
            coroutineContext.ensureActive()
            val jpeg = decoder.encodeJpeg(result.image, 92) ?: return false
            return withContext(Dispatchers.IO) {
                chapterStore.putPage(
                    url = chapter,
                    index = image.index,
                    src = image.src,
                    jpeg = jpeg,
                    total = total,
                    title = title,
                    series = series,
                    chapter = chapterNumber,
                    variant = variant,
                ) != null
            }
        } finally {
            memoryBudget.release(held)
        }
    }

    suspend fun fetchChapterImages(chapterUrl: String): List<String> {
        val html = fetchHtml(chapterUrl) ?: return emptyList()
        return WebChapterIndex.imageUrls(html, chapterUrl)
    }

    private suspend fun fetchHtml(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml")
            if (pageUrl.isNotBlank()) builder.header("Referer", pageUrl)
            cookie?.let { builder.header("Cookie", it) }
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.string()
            }
        }.getOrNull()
    }

    private suspend fun download(url: String, referer: String? = null): Fetched {
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        return downloadGate.withPermit {
            var lastFailure: Fetched? = null
            val attempts = listOf(
                Triple(true, USER_AGENT, 0L),
                Triple(false, USER_AGENT, 400L),
                Triple(true, DESKTOP_USER_AGENT, 800L),
            )
            for ((includeReferer, agent, delayMs) in attempts) {
                if (delayMs > 0L) delay(delayMs)
                val result = withContext(Dispatchers.IO) {
                    fetch(url, cookie, includeReferer, agent, referer)
                }
                if (result.bytes != null) return@withPermit result
                lastFailure = result
            }
            lastFailure ?: Fetched(null, "máy chủ ảnh từ chối tải (hotlink hoặc cần đăng nhập)")
        }
    }

    private data class Fetched(val bytes: ByteArray?, val reason: String?)

    private fun fetch(
        url: String,
        cookie: String?,
        referer: Boolean,
        agent: String,
        refererUrl: String? = null,
    ): Fetched = runCatching {
        val builder = Request.Builder().url(url).header("User-Agent", agent)
        val page = refererUrl ?: pageUrl
        if (referer && page.isNotBlank()) builder.header("Referer", page)
        cookie?.let { builder.header("Cookie", it) }
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                return@use Fetched(null, "máy chủ trả HTTP ${response.code}")
            }
            val type = response.header("Content-Type").orEmpty().lowercase()
            if (type.isNotEmpty() && !type.startsWith("image/")) {
                return@use Fetched(null, "máy chủ trả $type thay vì ảnh")
            }
            val body = response.body?.bytes()
            if (body == null || body.isEmpty()) {
                Fetched(null, "máy chủ trả ảnh rỗng")
            } else {
                Fetched(body, null)
            }
        }
    }.getOrElse { error ->
        Fetched(null, "không tải được ảnh: ${error.message ?: error.javaClass.simpleName}")
    }

    private class StageClock {
        var deviceNanos = 0L
        var translateNanos = 0L
        private var stage: PipelineStage? = null
        private var since = System.nanoTime()

        fun onProgress(progress: PipelineProgress) {
            if (progress.stage == stage) return
            val now = System.nanoTime()
            val elapsed = now - since
            when (stage) {
                PipelineStage.TRANSLATING -> translateNanos += elapsed
                null -> Unit
                else -> deviceNanos += elapsed
            }
            stage = progress.stage
            since = now
        }

        fun finish() {
            onProgress(PipelineProgress.of(PipelineStage.DONE, 1f, ""))
        }
    }
}
