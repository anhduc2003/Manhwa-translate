package com.manhwatranslate.web

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.os.Build
import android.webkit.CookieManager
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.ImagePlan
import com.manhwatranslate.core.image.ImageResampler
import com.manhwatranslate.core.image.planImage
import com.manhwatranslate.core.model.PageProcessingResult
import com.manhwatranslate.core.model.PipelineProgress
import com.manhwatranslate.core.model.PipelineStage
import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.translate.DuplicateTranslationNotes
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.isRealTranslation
import com.manhwatranslate.core.web.PageMemory
import com.manhwatranslate.core.web.PageSlicer
import com.manhwatranslate.core.web.WebAutoExecutionPolicy
import com.manhwatranslate.core.web.WebAutoSkill
import com.manhwatranslate.core.web.WebAutoTools
import com.manhwatranslate.core.web.WebChapterIndex
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.data.WebChapterPage
import com.manhwatranslate.data.WebChapterStore
import com.manhwatranslate.data.ImageStore
import com.manhwatranslate.pipeline.TranslationEngine
import com.manhwatranslate.pipeline.TranslationWarnings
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
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/** What a finished batch did, so the reader can show where the time and the misses went. */
data class PageTranslationReport(
    val summary: String,
    val seconds: Int,
    val warnings: List<String>,
    val details: List<String>,
)

/** One page image the reader found and asked to translate. */
data class PageImage(
    val index: Int,
    val src: String,
    val width: Int,
    val height: Int,
    /** The strip's top in CSS pixels; [visible] wins over it when the reader orders the batch. */
    val top: Int = 0,
    val visible: Boolean = false,
    /**
     * Device pixels per CSS pixel on the reader's screen. The strip's [width] is a layout width,
     * so the WebView paints it at `width * dpr` real pixels; a translated page narrower than that
     * is stretched by the browser and reads as blur.
     */
    val dpr: Float = 1f,
) {
    /** The width the WebView will paint this strip at, in device pixels (0 when unknown). */
    fun displayWidthPx(): Int =
        if (width > 0) (width * dpr.coerceIn(1f, 4f)).roundToInt() else 0
}

/**
 * Downloads the chapter images the reader page points at, translates them and serves the
 * results back to the WebView through a local host the request interceptor owns.
 *
 * The images are fetched natively instead of read from the page's canvas: a canvas holding a
 * cross-origin image is tainted, so `toDataURL` throws and nothing would ever be translated.
 * Fetching here also keeps the site's cookies and the page's Referer, which the hotlink
 * protection most manhwa sites use depends on.
 */
class WebImageBridge(
    private val scope: CoroutineScope,
    private val imageStore: ImageStore,
    private val engine: TranslationEngine,
    private val settingsProvider: () -> AppSettings,
    private val policyProvider: () -> WebAutoExecutionPolicy = { WebAutoTools.buildPolicy() },
    private val onFeedback: (oom: Boolean, rateLimited: Boolean) -> Unit = { _, _ -> },
    /**
     * A page finished cleanly. The rate-limit shield raised by an earlier 429 is lifted on this
     * signal instead of staying on for the rest of the chapter, which kept every later page at
     * three downloads and a lower JPEG quality long after the server had recovered.
     */
    private val onRecovered: () -> Unit = {},
    private val onActivity: (String) -> Unit = {},
    private val onTranslated: (index: Int, token: String, session: Long, bytes: ByteArray) -> Unit,
    private val onFailed: (index: Int, reason: String) -> Unit,
    private val onProgress: (succeeded: Int, failed: Int, total: Int, phase: WebReaderPhase) -> Unit,
    private val onFinished: (PageTranslationReport) -> Unit = {},
    private val chapterStore: WebChapterStore,
    cacheDir: File,
) {

    companion object {
        const val LOCAL_HOST = "manhwa-translate.local"
        /**
         * The most pixels one page may carry through OCR, erase and encode. A taller source is not
         * sampled in half any more: it is read in native-resolution row bands and scaled to this
         * budget, so the output stays as wide as the heap allows. [PageMemory] caps it lower on a
         * phone whose heap cannot hold a page this size.
         */
        private const val MAX_IMAGE_PIXELS = 8_500_000

        /**
         * Ceiling on how many pages may be read at once, whatever the budget allows. The reader
         * runs OCR per tile and render per band in parallel inside a page, so pages only need to
         * overlap enough to keep the translation API and the disk busy.
         */
        private const val MAX_CONCURRENT_PAGES = 3
        private const val MAX_DOWNLOADS = 6
        /** Device storage the translated JPEGs may use before the oldest page is dropped. */
        private const val PAGE_CACHE_MB = 128L

        /** Decoded pixels one region-decode tile may hold; keeps a band around 24 MB. */
        private const val REGION_TILE_PIXELS = 6_000_000L
        /** A tile above this is not worth trying: the whole-image fallback is safer. */
        private const val REGION_HARD_TILE_PIXELS = 12_000_000L
        private const val REGION_MIN_TILE_ROWS = 512
        private const val REGION_MAX_TILE_ROWS = 4096

        /** A cheap page preview for choosing slice cuts; only the row profile is needed. */
        private const val PREVIEW_PIXELS = 400_000L
        /** Stitching the slices needs a native bitmap; a bigger page stays on the downscaled path. */
        private const val MAX_NATIVE_SLICE_PIXELS = 20_000_000L
        private const val MB = 1024L * 1024L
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
    /**
     * What page buffers may hold, in megabytes. The policy's budget is assumed until the first
     * page arrives with the session's own limit, and it is [PageMemory.budgetMb] that decides how
     * much of it this device's heap can actually give.
     */
    private val pixelBudget = PixelBudget(
        PageMemory.budgetMb(WebAutoTools.buildPolicy().pixelBudgetUnits, heapBytes),
    )
    private val pageGate = PagePriorityGate(MAX_CONCURRENT_PAGES)
    private val downloadGate = Semaphore(MAX_DOWNLOADS)
    private val rateLimitedGate = Semaphore(3)
    private val scriptBootstrapLock = Any()

    @Volatile
    private var scriptBootstrapDeferred: CompletableDeferred<Unit>? = null

    private val startedAt = AtomicLong(0)
    private val detectNanos = AtomicLong(0)
    private val translateNanos = AtomicLong(0)

    @Volatile
    private var chapterScript: com.manhwatranslate.core.model.SourceScript? = null

    @Volatile
    private var scriptBootstrapDone = false

    @Volatile
    private var pageUrl: String = ""

    /** Pages already translated for the current chapter, by source URL, ready to be served again. */
    private val storedPages = ConcurrentHashMap<String, WebChapterPage>()

    private val coverRequests = ConcurrentHashMap.newKeySet<String>()

    private val coverFetcher = WebCoverFetcher(chapterStore)
    private val session = WebChapterSession()
    private val diagnostics = WebDiagnostics()
    private val rateLimitUntil = AtomicLong(0)

    /** The page the images belong to; its URL becomes the Referer the sites check. */
    fun setPageUrl(url: String) {
        if (url != pageUrl) {
            chapterScript = null
            scriptBootstrapDone = false
        }
        pageUrl = url
        val normalized = WebChapterIndex.normalizeUrl(url)
        val chapter = normalized.orEmpty()
        val previousChapter = session.state().chapterUrl
        if (chapter != previousChapter) {
            session.open(chapter)
            storedPages.clear()
            pageGate.abandonWaiting()
            synchronized(scriptBootstrapLock) {
                scriptBootstrapDeferred?.complete(Unit)
                scriptBootstrapDeferred = null
            }
            if (chapter.isNotEmpty()) {
                diagnostics.event("chapter", "mở $chapter")
                runCatching { chapterStore.allPages(chapter) }
                    .getOrDefault(emptyList())
                    .forEach { page ->
                        storedPages[page.src] = page
                        storedPages[sourceKey(page.src)] = page
                    }
                scheduleCover(chapter)
            }
        }
    }

    /**
     * The strip(s) currently in the viewport. Called on scroll: a waiting page whose source is
     * here moves to the front of the gate, and a page found later is queued with top priority.
     */
    fun focusImages(sources: List<String>) {
        val change = session.focus(sources)
        if (change.dropped.isNotEmpty()) pageGate.reprioritize(change.dropped.toSet(), 1)
        if (change.focused.isNotEmpty()) pageGate.reprioritize(change.focused.toSet(), 0)
    }

    /** Adds viewport strips without dropping the last focus, for a scan that just found them. */
    fun prioritize(sources: Collection<String>) {
        val usable = sources.filter { it.isNotBlank() }
        if (usable.isEmpty()) return
        session.addFocus(usable)
        pageGate.reprioritize(usable.toSet(), 0)
    }

    private fun priorityOf(image: PageImage): Int = when {
        session.state().isFocused(image.src) || image.visible -> 0
        image.top >= 0 -> 1
        else -> 2
    }

    /** Identity the chapter is filed under in the history; the reader knows it after load. */
    fun setChapterInfo(title: String, series: String, chapter: String) {
        session.setChapterInfo(title, series, chapter)
    }

    /** Mirrors WebView load completion into the session so the diagnostics phase stays honest. */
    fun pageLoaded(autoTranslate: Boolean) {
        session.pageLoaded(autoTranslate)
    }

    fun setPrefetchEnabled(enabled: Boolean) {
        session.setPrefetchEnabled(enabled)
    }

    /** Whole seconds the current batch has been running, for the reader's status line. */
    fun elapsedSeconds(): Int {
        val start = startedAt.get()
        if (start == 0L) return 0
        return ((System.currentTimeMillis() - start) / 1000L).toInt()
    }

    /**
     * Where a finished batch spent its time. Reading a page costs far more in on-device OCR than
     * in the translation round trips, so the reader shows the split instead of guessing.
     */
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
            String.format(java.util.Locale.US, "%.1fs", millis / 1000f)

    private fun emitProgress(state: WebSessionState = session.state()) {
        onProgress(state.succeeded, state.failed, state.total, state.phase)
    }

    /** Moves a strip to a non-terminal stage; counts only change when a strip settles. */
    private fun stage(image: PageImage, state: WebTaskState) {
        val before = session.state().phase
        val transition = session.stage(image.src, state)
        if (transition.changed && transition.state.phase != before) emitProgress(transition.state)
    }

    private fun retryTask(image: PageImage, reason: String) {
        val before = session.state().phase
        val transition = session.retry(image.src, reason)
        if (transition.changed && transition.state.phase != before) emitProgress(transition.state)
    }

    /** Settles a strip once and notifies progress/completion from the derived session state. */
    private fun settle(image: PageImage, state: WebTaskState, reason: String? = null): WebTransition {
        val transition = session.update(image.src, state, reason)
        if (transition.changed) emitProgress(transition.state)
        if (transition.completedNow) onFinished(report())
        return transition
    }

    /**
     * Queues every image for translation; progress arrives through [onProgress]. A scan that runs
     * while the chapter is still being translated only adds to the batch: the clock, the warnings
     * and the per-page notes belong to the whole chapter, not to the newest scan.
     */
    fun translate(images: List<PageImage>) {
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
        diagnostics.event(
            "scan",
            "thấy ${images.size}, nhận ${accepted.size}, xong ${state.succeeded}, lỗi ${state.failed}, chờ ${state.pending}",
        )
        val ordered = PageQueue.order(accepted)
        // The first strip of a fresh chapter runs alone: it is usually the tallest, and starting
        // three pages at once made it lose the memory race to the shorter strip below it, so the
        // reader saw page 2 translated while page 1 stayed in the original language. The rest
        // start as soon as it is published (or has failed and been retried).
        val firstPage = if (freshChapter && ordered.size > 1) {
            ordered.firstOrNull { it.index == 0 && it.top >= 0 }
        } else {
            null
        }
        val firstPageDone = firstPage?.let { CompletableDeferred<Unit>() }
        val bootstrapGate = synchronized(scriptBootstrapLock) {
            if (settingsProvider().sourceScript.isAuto && chapterScript == null && !scriptBootstrapDone && scriptBootstrapDeferred == null) {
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

    private fun queue(
        image: PageImage,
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
                val policy = policyProvider()
                stage(image, WebTaskState.QUEUED)
                var held = 0
                // The permit is taken before the download so the pages that are still waiting their
                // turn hold nothing: a chapter queues every strip at once, and holding each strip's
                // bytes while it waits would keep the whole chapter in memory for no gain.
                pageGate.acquire(image.src, priorityOf(image))
                try {
                    stage(image, WebTaskState.DOWNLOADING)
                    onActivity("Đang tải ảnh ${image.index + 1}")
                    val fetched = download(image.src, policy)
                    if (!session.isCurrent(generation)) return@launch
                    val bytes = fetched.bytes ?: throw IOException(fetched.reason ?: "Máy chủ ảnh từ chối tải")
                    stage(image, WebTaskState.READING)
                    onActivity("Đang đọc ảnh ${image.index + 1}")
                    val pageBudgetMb = minOf(
                        PageMemory.budgetMb(policy.pixelBudgetUnits, heapBytes),
                        budgetOverrideMb ?: Int.MAX_VALUE,
                    ).coerceAtLeast(1)
                    val speed = settingsProvider().translationSpeed
                    // The OCR pass has its own pixel budget, so a bigger page buffer no longer
                    // means more reading work; it means the rendered strip keeps its width. Fast
                    // stays small because that preset is about throughput, everything else takes
                    // the whole policy cap.
                    val speedCap = when (speed) {
                        TranslationSpeedPreset.FAST -> 5_000_000
                        else -> MAX_IMAGE_PIXELS
                    }
                    val budget = PageMemory.pagePixels(
                        caps = minOf(settingsProvider().maxPagePixels, policy.maxPagePixels, speedCap),
                        budgetMb = pageBudgetMb,
                    )
                    val plan = plan(bytes, budget)
                        ?: throw IOException(
                            "ảnh không đọc được (${bytes.size / 1024} KB, ${if (policy.enableMagicSniffer) sniff(bytes) else "raw"})",
                        )
                    // Wait briefly for the leader image to finish ONLY its OCR step so chapterScript
                    // is locked and all sibling pages skip multi-script overhead without waiting for API calls.
                    if (!isScriptLeader && scriptGate != null && !scriptGate.isCompleted &&
                        settingsProvider().sourceScript.isAuto && chapterScript == null
                    ) {
                        withTimeoutOrNull(2_500L) { scriptGate.await() }
                    }
                    // The stitched page stays alive while the slices are processed, so it has to
                    // come out of the same reservation as their working buffers. Without this,
                    // a four-slice strip could reserve the whole page budget and still allocate
                    // another native-sized bitmap on top of it.
                    val stitchMb = ((plan.sourceWidth.toLong() * plan.sourceHeight *
                        PageMemory.BYTES_PER_PIXEL + MB - 1) / MB).toInt()
                    val sliceBudgetMb = pageBudgetMb - stitchMb
                    val slicePixels = if (sliceBudgetMb > 0) {
                        (sliceBudgetMb.toLong() * MB /
                            (PageMemory.BYTES_PER_PIXEL * PageMemory.READING_COPIES))
                            .toInt()
                            .coerceAtMost(MAX_IMAGE_PIXELS)
                    } else {
                        0
                    }
                    val slices = if (
                        sliceBudgetMb > 0 &&
                        WebAutoSkill.BAND_MEMORY_GUARD in policy.enabledSkills &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                        speed != TranslationSpeedPreset.FAST &&
                        plan.sourceWidth.toLong() * plan.sourceHeight <= MAX_NATIVE_SLICE_PIXELS
                    ) {
                        PageSlicer.sliceCount(
                            sourceWidth = plan.sourceWidth,
                            sourceHeight = plan.sourceHeight,
                            maxSlicePixels = slicePixels,
                            downscaledWidth = plan.width,
                            // The page is shown at `width * dpr` device pixels, so that is the
                            // width the output has to keep. Cutting at quiet rows costs one OCR
                            // pass and one translation call per slice, which is what the reader
                            // asked for when it chose a quality preset over a blurry page.
                            requiredWidth = image.displayWidthPx(),
                            maxSlices = if (speed == TranslationSpeedPreset.QUALITY) 8 else 6,
                        )
                    } else {
                        null
                    }
                    var readingMb = (PageMemory.readingMb(if (slices != null) slicePixels else plan.pixels) +
                        if (slices != null) stitchMb else 0).coerceAtMost(pageBudgetMb)
                    var waitingMb = (PageMemory.waitingMb(if (slices != null) slicePixels else plan.pixels) +
                        if (slices != null) stitchMb else 0).coerceAtMost(pageBudgetMb)
                    pixelBudget.resize(pageBudgetMb)
                    held = pixelBudget.acquire(readingMb)
                    try {
                        if (!session.isCurrent(generation)) return@launch
                        stage(image, WebTaskState.TRANSLATING)
                        val translationContext = TranslationContext(
                            pageUrl = pageUrl,
                            pageIndex = image.index + 1,
                            pageCount = session.state().total,
                        )
                        if (slices != null) {
                            val sliced = translateSlices(
                                index = image.index,
                                bytes = bytes,
                                plan = plan,
                                slices = slices,
                                slicePixels = slicePixels,
                                stitchMb = stitchMb,
                                translationContext = translationContext,
                                generation = generation,
                                policy = policy,
                                isScriptLeader = isScriptLeader,
                                scriptGate = scriptGate,
                                publish = { bitmap, quality ->
                                    publishBitmap(image.index, image.src, bitmap, quality, generation)
                                },
                            )
                            if (sliced) {
                                if (session.isCurrent(generation)) {
                                    settle(image, WebTaskState.DONE)
                                    onRecovered()
                                }
                                return@launch
                            }
                            // The native-width slices could not be built on this image; fall
                            // back to the one-page path with its smaller reservation.
                            pixelBudget.release(held)
                            held = 0
                            readingMb = PageMemory.readingMb(plan.pixels)
                            waitingMb = PageMemory.waitingMb(plan.pixels)
                            held = pixelBudget.acquire(readingMb)
                            if (!session.isCurrent(generation)) return@launch
                        }
                        val page = decode(bytes, plan)
                            ?: throw IOException("ảnh không đọc được (${bytes.size / 1024} KB)")
                        val rawSettings = settingsProvider()
                        val locked = if (rawSettings.sourceScript.isAuto) chapterScript else null
                        val effectiveSettings = if (locked != null) rawSettings.copy(sourceScript = locked) else rawSettings
                        val webOptions = engine.webOptions(effectiveSettings, page.height)
                        val clock = StageClock()
                        val releaseReadingBuffers: suspend () -> Unit = {
                            onActivity("Đang dịch ảnh ${image.index + 1}")
                            val keep = minOf(held, waitingMb)
                            pixelBudget.release(held - keep)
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
                                tryLockChapterScriptFromRegions(rawSettings, regions, policy)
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
                        android.util.Log.d(
                            "WebImageBridge",
                            "ảnh ${image.index}: ${plan.sourceWidth}x${plan.sourceHeight}→" +
                                "${plan.width}x${plan.height} (${plan.pixels / 1000}K px, " +
                                "${if (plan.regionDecode) "band" else "whole"}), " +
                                "xử lý ${clock.deviceNanos / 1_000_000}ms, " +
                                "dịch ${clock.translateNanos / 1_000_000}ms, " +
                                "script=${chapterScript ?: rawSettings.sourceScript}, " +
                                "ram=${readingMb}MB→${waitingMb}MB/${pixelBudget.capacity()}MB, " +
                                "skills=${policy.activeSkillCount}, tools=${policy.activeToolCount}",
                        )
                        detectNanos.addAndGet(clock.deviceNanos)
                        translateNanos.addAndGet(clock.translateNanos)
                        tryLockChapterScriptFromRegions(rawSettings, result.regions, policy)
                        val translated = result.translations.count { it.isRealTranslation() }
                        describe(image, result)
                        noteResolution(image, page, plan)
                        if (!policy.enableSafeOriginalPreserve || translated > 0) {
                            stage(image, WebTaskState.PUBLISHING)
                            onActivity("Đang áp dụng ảnh ${image.index + 1}")
                            publish(image, result.image, policy.jpegQuality, generation)
                        }
                        if (session.isCurrent(generation)) {
                            settle(image, WebTaskState.DONE)
                            onRecovered()
                        }
                    } finally {
                        if (isScriptLeader) {
                            scriptBootstrapDone = true
                            scriptGate?.complete(Unit)
                        }
                        pixelBudget.release(held)
                    }
                } finally {
                    pageGate.release()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: BudgetTooSmallException) {
                if (!session.isCurrent(generation)) return@launch
                if (allowBudgetRetry) {
                    // The shared budget shrank beneath this page's reservation. Plan it again
                    // against the new total instead of running past the limit or waiting forever.
                    retryBudgetMb = error.available
                } else {
                    session.note(image.index, "không đủ bộ nhớ cho ảnh")
                    settle(image, WebTaskState.FAILED, "Không đủ bộ nhớ cho ảnh")
                    onFailed(image.index, "Không đủ bộ nhớ cho ảnh")
                }
            } catch (error: OutOfMemoryError) {
                if (!session.isCurrent(generation)) return@launch
                // Shrink the shared budget and try this page once more at half of it. A failed
                // first strip used to stay in the original language for the rest of the chapter.
                onFeedback(true, false)
                val shrunk = PageMemory.budgetMb(policyProvider().pixelBudgetUnits, heapBytes)
                pixelBudget.resize(shrunk)
                if (allowBudgetRetry) {
                    retryBudgetMb = (shrunk / 2).coerceAtLeast(1)
                    retryTask(image, "thử lại với ít RAM hơn")
                } else {
                    session.note(image.index, "ảnh quá lớn so với bộ nhớ máy")
                    settle(image, WebTaskState.FAILED, "Ảnh quá lớn so với bộ nhớ máy")
                    onFailed(image.index, "Ảnh quá lớn so với bộ nhớ máy")
                }
            } catch (error: Throwable) {
                // A page that fails must never take the process with it: a decoder or an OCR
                // backend can throw an Error (a missing native library, a stack overflow) and an
                // uncaught one on this worker would close the app mid-chapter.
                if (!session.isCurrent(generation)) return@launch
                val reason = error.message ?: error.javaClass.simpleName
                val throttled = reason.contains("429") || reason.contains("403")
                val delayMs = if (throttled) 5_000L else WebRetryPolicy.delayMs(retryAttempt)
                if (throttled) {
                    onFeedback(false, true)
                    // Every queued page waits out the same window as this page's own retry: a
                    // shorter pause let the next page walk straight into the same rate limit.
                    rateLimitUntil.set(maxOf(rateLimitUntil.get(), System.currentTimeMillis() + delayMs))
                }
                android.util.Log.d("WebImageBridge", "lỗi ảnh ${image.index}: ${image.src} — $reason")
                if (WebRetryPolicy.isRetryable(error, retryAttempt)) {
                    retryTask(image, "thử lại: $reason")
                    diagnostics.event("retry", "ảnh ${image.index + 1} sau ${delayMs}ms: $reason")
                    delayedRetryMs = delayMs
                } else {
                    diagnostics.event("fail", "ảnh ${image.index + 1}: $reason")
                    session.note(image.index, "không dịch được: $reason (${image.src.takeLast(48)})")
                    settle(image, WebTaskState.FAILED, reason)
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

    /** What the reader shows about this batch: the summary line plus one row per image. */
    private fun report(): PageTranslationReport {
        val state = session.state()
        return PageTranslationReport(
            summary = summary(),
            seconds = elapsedSeconds(),
            warnings = TranslationWarnings.userFacing(state.warnings).sorted(),
            details = state.reports.entries.sortedBy { it.key }
                .map { (index, text) -> "Ảnh ${index + 1}: $text" },
        )
    }

    /** Hands one rendered page to the WebView under a stable token. */
    private suspend fun publish(image: PageImage, page: ArgbImage, jpegQuality: Int, generation: Long) {
        stage(image, WebTaskState.PUBLISHING)
        val jpeg = encodeJpeg(page, jpegQuality) ?: throw IOException("Không mã hoá được ảnh")
        if (!session.isCurrent(generation)) return
        val stored = withContext(Dispatchers.IO) { persist(image.index, image.src, jpeg) }
        val token = stored?.token ?: "${image.index}-${System.currentTimeMillis()}.jpg"
        withContext(Dispatchers.IO) { cache.put(token, jpeg) }
        withContext(Dispatchers.Main) {
            if (session.isCurrent(generation)) onTranslated(image.index, token, generation, jpeg)
        }
    }

    /**
     * Writes a finished JPEG into the chapter history. The token only depends on the chapter,
     * the strip's index and its source URL, so reopening the chapter resolves the same file even
     * after the process was killed.
     */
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
        storedPages[sourceKey(src)] = page
        return page
    }

    /** Serves a page from the history without downloading or translating it again. */
    private suspend fun serveStored(image: PageImage, generation: Long): Boolean {
        val stored = storedPages[image.src] ?: storedPages[sourceKey(image.src)] ?: return false
        val bytes = withContext(Dispatchers.IO) { chapterStore.pageBytes(stored.token) }
        if (bytes == null) {
            storedPages.remove(image.src)
            storedPages.remove(sourceKey(image.src))
            return false
        }
        if (!session.isCurrent(generation)) return false
        withContext(Dispatchers.Main) {
            if (session.isCurrent(generation)) {
                onTranslated(image.index, stored.token, generation, bytes)
            }
        }
        if (session.isCurrent(generation)) settle(image, WebTaskState.DONE)
        return true
    }

    /**
     * Translates a tall page in native-width slices and stitches them back into one bitmap.
     *
     * A 720x16196 strip does not fit the page budget, so the one-page path scales it to ~537 px
     * wide and the WebView stretches the result. Cutting it at quiet rows keeps every glyph at the
     * source's own resolution; the pieces are copied into one native bitmap and encoded once, so
     * the WebView still receives a single image and none of the page's layout changes.
     *
     * Returns true when the page was published or deliberately left original; false means the
     * caller should run the normal one-page path.
     */
    @Suppress("DEPRECATION")
    private suspend fun translateSlices(
        index: Int,
        bytes: ByteArray,
        plan: ImagePlan,
        slices: Int,
        slicePixels: Int,
        stitchMb: Int,
        translationContext: TranslationContext,
        generation: Long,
        policy: WebAutoExecutionPolicy,
        isScriptLeader: Boolean,
        scriptGate: CompletableDeferred<Unit>?,
        publish: suspend (Bitmap, Int) -> Unit,
    ): Boolean {
        val maxSliceHeight = slicePixels / plan.sourceWidth
        if (maxSliceHeight < PageSlicer.MIN_SLICE_HEIGHT) return false
        val preview = decodePreview(bytes, plan.sourceWidth, plan.sourceHeight) ?: return false
        val cuts = PageSlicer.cutRows(preview, plan.sourceHeight, slices, maxSliceHeight)
        if (cuts.size != slices - 1) return false
        val bounds = ArrayList<Int>(slices + 1)
        bounds += 0
        bounds += cuts
        bounds += plan.sourceHeight
        if (bounds.zipWithNext().any { (top, bottom) -> bottom <= top || bottom - top > maxSliceHeight }) {
            return false
        }
        val full = try {
            Bitmap.createBitmap(plan.sourceWidth, plan.sourceHeight, Bitmap.Config.ARGB_8888)
        } catch (error: OutOfMemoryError) {
            return false
        }
        val decoder = runCatching {
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        }.getOrNull()
        if (decoder == null) {
            full.recycle()
            return false
        }
        var translated = 0
        var regions = 0
        var skipped = 0
        var unerased = 0
        var sumDeviceNanos = 0L
        var sumTranslateNanos = 0L
        return try {
            for (part in 0 until slices) {
                if (!session.isCurrent(generation)) return true
                val top = bounds[part]
                val bottom = bounds[part + 1]
                val segment = decodeSegment(decoder, plan.sourceWidth, top, bottom) ?: return false
                val rawSettings = settingsProvider()
                val locked = if (rawSettings.sourceScript.isAuto) chapterScript else null
                val effectiveSettings = if (locked != null) rawSettings.copy(sourceScript = locked) else rawSettings
                val clock = StageClock()
                onActivity("Đang xử lý ảnh ${index + 1} · phần ${part + 1}/$slices")
                val result = engine.processPage(
                    segment,
                    effectiveSettings,
                    options = engine.webOptions(effectiveSettings, segment.height),
                    translationContext = translationContext,
                    // The whole page's reservation is held until every slice is copied; releasing
                    // it on one slice's network wait would let another page take the same memory.
                    onTranslating = {},
                    onDetected = { found ->
                        tryLockChapterScriptFromRegions(rawSettings, found, policy)
                        if (isScriptLeader || chapterScript != null) {
                            scriptBootstrapDone = true
                            scriptGate?.complete(Unit)
                        }
                    },
                    onProgress = { progress -> clock.onProgress(progress) },
                )
                if (!session.isCurrent(generation)) return true
                clock.finish()
                TranslationWarnings.userFacing(result.warnings).forEach { session.warn(it) }
                sumDeviceNanos += clock.deviceNanos
                sumTranslateNanos += clock.translateNanos
                translated += result.translations.count { it.isRealTranslation() }
                regions += result.regions.size
                skipped += result.skipped.size
                unerased += result.unerased.size
                tryLockChapterScriptFromRegions(rawSettings, result.regions, policy)
                if (result.image.width != plan.sourceWidth || result.image.height != segment.height) {
                    return false
                }
                full.setPixels(
                    result.image.pixels,
                    0,
                    plan.sourceWidth,
                    0,
                    top,
                    plan.sourceWidth,
                    result.image.height,
                )
            }
            detectNanos.addAndGet(sumDeviceNanos)
            translateNanos.addAndGet(sumTranslateNanos)
            android.util.Log.d(
                "WebImageBridge",
                "ảnh $index: ${plan.sourceWidth}x${plan.sourceHeight} native, $slices phần, " +
                    "xử lý ${sumDeviceNanos / 1_000_000}ms, dịch ${sumTranslateNanos / 1_000_000}ms, " +
                    "ram=${PageMemory.readingMb(slicePixels) + stitchMb}MB/${pixelBudget.capacity()}MB",
            )
            describeCounts(index, regions, translated, skipped, unerased)
            if (!policy.enableSafeOriginalPreserve || translated > 0) {
                onActivity("Đang áp dụng ảnh ${index + 1}")
                publish(full, policy.jpegQuality)
            }
            return true
        } catch (error: OutOfMemoryError) {
            // The stitched bitmap is an extra allocation the one-page path does not make. Falling
            // back there is slower but keeps a tight heap from losing the page altogether.
            false
        } finally {
            runCatching { full.recycle() }
            runCatching { decoder.recycle() }
        }
    }

    /** A downsample only used to find the quietest rows for the slice cuts. */
    private fun decodePreview(bytes: ByteArray, sourceWidth: Int, sourceHeight: Int): ArgbImage? {
        if (sourceWidth <= 0 || sourceHeight <= 0) return null
        var sample = 1
        while ((sourceWidth / sample).toLong() * (sourceHeight / sample) > PREVIEW_PIXELS) {
            sample *= 2
        }
        val bitmap = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        return try {
            imageStore.fromBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeSegment(
        decoder: BitmapRegionDecoder,
        width: Int,
        top: Int,
        bottom: Int,
    ): ArgbImage? {
        if (bottom <= top) return null
        val bitmap = runCatching {
            decoder.decodeRegion(
                android.graphics.Rect(0, top, width, bottom),
                BitmapFactory.Options().apply { inSampleSize = 1 },
            )
        }.getOrNull() ?: return null
        return try {
            imageStore.fromBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    /** Encodes one stitched native bitmap and hands it to the WebView under a stable token. */
    private suspend fun publishBitmap(index: Int, src: String, bitmap: Bitmap, jpegQuality: Int, generation: Long) {
        session.stage(src, WebTaskState.PUBLISHING)
        val jpeg = withContext(Dispatchers.Default) {
            try {
                ByteArrayOutputStream().use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(70, 98), out)) {
                        throw IOException("Không mã hoá được ảnh")
                    }
                    out.toByteArray()
                }
            } finally {
                bitmap.recycle()
            }
        }
        if (!session.isCurrent(generation)) return
        val stored = withContext(Dispatchers.IO) { persist(index, src, jpeg) }
        val token = stored?.token ?: "$index-${System.currentTimeMillis()}.jpg"
        withContext(Dispatchers.IO) { cache.put(token, jpeg) }
        withContext(Dispatchers.Main) {
            if (session.isCurrent(generation)) onTranslated(index, token, generation, jpeg)
        }
    }

    /**
     * Records when the heap forced the page below its source width. A page that comes back soft
     * now says why instead of leaving the reader to guess between a low-resolution source and a
     * decode that had to shrink.
     */
    private fun noteResolution(image: PageImage, page: ArgbImage, plan: ImagePlan) {
        // The page is stretched to the screen width, so the source width alone does not say
        // whether the result looks soft: what matters is how the rendered page compares to the
        // device pixels the WebView paints it at.
        val display = image.displayWidthPx()
        if (display > 0) {
            if (plan.width >= display) return
            val kept = plan.width * 100 / display
            if (kept >= 95) return
            val note = "ảnh dịch ${plan.width}px, màn hình vẽ ${display}px " +
                "($kept%, giới hạn RAM) — chọn chất lượng cao để nét hơn"
            session.appendNote(image.index, note)
            return
        }
        if (plan.sourceWidth <= 0 || plan.width >= plan.sourceWidth) return
        val keptPercent = plan.width * 100 / plan.sourceWidth
        if (keptPercent >= 90) return
        val note = "xử lý ở $keptPercent% chiều rộng gốc (${plan.sourceWidth}px → ${plan.width}px, giới hạn RAM)"
        session.appendNote(image.index, note)
    }

    /** Notes what happened to an image, so a page that comes back untranslated says why. */
    private fun describe(image: PageImage, result: PageProcessingResult) {
        DuplicateTranslationNotes.find(result.regions, result.translations)
            .forEach { session.note(image.index, it) }
        describeCounts(
            index = image.index,
            regions = result.regions.size,
            translated = result.translations.count { it.isRealTranslation() },
            skipped = result.skipped.size,
            unerased = result.unerased.size,
        )
    }

    private fun describeCounts(index: Int, regions: Int, translated: Int, skipped: Int, unerased: Int) {
        if (regions == 0) {
            session.note(
                index,
                when {
                    unerased > 0 -> "giữ nguyên $unerased vùng chưa xoá được chữ"
                    skipped == 0 -> "không thấy vùng chữ"
                    else -> "chỉ thấy $skipped vùng hiệu ứng âm thanh"
                },
            )
            return
        }
        val kept = ArrayList<String>(2)
        if (translated == 0) {
            kept += "không dịch được vùng nào, giữ ảnh gốc của trang"
        } else if (translated < regions) {
            kept += "${regions - translated}/$regions vùng giữ chữ gốc"
        }
        if (unerased > 0) kept += "giữ nguyên $unerased vùng chưa xoá được chữ"
        if (skipped > 0) kept += "bỏ qua $skipped vùng hiệu ứng âm thanh"
        if (kept.isEmpty()) session.removeNote(index) else session.note(index, kept.joinToString(", "))
    }

    fun serve(token: String): ByteArray? = cache.get(token) ?: chapterStore.pageBytes(token)

    fun isCurrentSession(generation: Long): Boolean = session.isCurrent(generation)

    /** Clears cached results and invalidates any in-flight jobs from the previous page/session. */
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
        diagnostics.clear()
        rateLimitUntil.set(0)
        diagnostics.event("session", "bắt đầu phiên mới")
        cache.clear()
        startedAt.set(0)
        detectNanos.set(0)
        translateNanos.set(0)
    }

    fun cachedCount(): Int = cache.count()

    private fun tryLockChapterScriptFromRegions(
        settings: AppSettings,
        regions: List<com.manhwatranslate.core.model.TextRegion>,
        policy: WebAutoExecutionPolicy,
    ) {
        if (!settings.sourceScript.isAuto || chapterScript != null || regions.isEmpty()) return
        if (WebAutoSkill.OCR_SCRIPT_SYNERGY !in policy.enabledSkills) return
        val scripts = regions.map { it.script }.filter { !it.isAuto }
        if (scripts.isEmpty()) return
        val dominant = scripts.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return
        val dominantLetters = regions.filter { it.script == dominant }.sumOf { it.letterCount }
        if (scripts.distinct().size == 1 && (scripts.size >= policy.lockChapterScriptThreshold || dominantLetters >= 10)) {
            chapterScript = dominant
        }
    }

    /** The state the diagnostics sheet shows: per-strip lifecycle plus recent events. */
    fun diagnosticsSnapshot(): WebDiagnosticsSnapshot {
        val state = session.state()
        return WebDiagnosticsSnapshot(
            capturedAt = System.currentTimeMillis(),
            chapterUrl = state.chapterUrl,
            chapterKey = state.chapterKey,
            phase = state.phase,
            total = state.total,
            done = state.succeeded,
            failed = state.failed,
            active = state.active,
            memoryBudgetMb = PageMemory.budgetMb(policyProvider().pixelBudgetUnits, heapBytes),
            focused = state.focused,
            tasks = state.tasks.map { task ->
                WebTaskSnapshot(
                    index = task.index,
                    src = task.src,
                    state = task.state,
                    attempt = task.attempt,
                    updatedAt = task.updatedAt,
                    reason = task.reason,
                )
            },
            events = diagnostics.events(),
        )
    }

    /** Clipboard-friendly diagnostics text; no API keys or page bitmaps. */
    fun diagnosticsText(): String {
        val snapshot = diagnosticsSnapshot()
        return buildString {
            appendLine("Web reader · ${snapshot.total} ảnh, xong ${snapshot.done}, lỗi ${snapshot.failed}, đang chạy ${snapshot.active}")
            appendLine("Giai đoạn: ${snapshot.phase}")
            appendLine("Chương: ${snapshot.chapterUrl.ifBlank { "(chưa có)" }}")
            appendLine("Khoá: ${snapshot.chapterKey.ifBlank { "(chưa có)" }}")
            appendLine("RAM cho trang: ${snapshot.memoryBudgetMb} MB")
            if (snapshot.focused.isNotEmpty()) appendLine("Ảnh đang xem: ${snapshot.focused.joinToString()}")
            snapshot.tasks.forEach { task ->
                append("- ảnh ${task.index + 1}: ${task.state} lần ${task.attempt}")
                task.reason?.let { append(" · $it") }
                appendLine(" · ${task.src.takeLast(48)}")
            }
            appendLine()
            append(snapshot.events.joinToString("\n") { event ->
                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                    .format(java.util.Date(event.at)) + " " + event.level + ": " + event.message
            })
        }
    }

    /** What one background prefetch produced: pages kept, pages that failed and the total. */
    data class PrefetchReport(val stored: Int, val failed: Int, val total: Int)

    /**
     * Translates the next chapter while the reader is still on this one and files every page in
     * the history, so opening it later swaps the finished strips in without a queue.
     *
     * The pages are fetched from their own chapter URL rather than scraped from a hidden WebView:
     * the sites only serve the referer they expect, and a background tab would cost a second
     * browser process for the whole session. A page that fails is skipped and translated again
     * when the reader actually opens the chapter.
     */
    suspend fun prefetchChapter(
        chapterUrl: String,
        title: String = "",
        series: String = "",
        chapter: String = "",
        variant: String = "",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): PrefetchReport {
        val normalized = WebChapterIndex.normalizeUrl(chapterUrl) ?: return PrefetchReport(0, 0, 0)
        val images = fetchChapterImages(normalized).mapIndexed { index, src -> PageImage(index, src, 0, 0) }
        if (images.isEmpty()) return PrefetchReport(0, 0, 0)
        val policy = policyProvider()
        val reused = runCatching { chapterStore.allPages(normalized) }
            .getOrDefault(emptyList())
        val existing = reused.flatMap { setOf(it.src, sourceKey(it.src)) }.toHashSet()
        var done = 0
        var stored = 0
        var failed = 0
        onProgress(done, images.size)
        for (image in images) {
            coroutineContext.ensureActive()
            if (image.src in existing || sourceKey(image.src) in existing) {
                stored++
                done++
                onProgress(done, images.size)
                continue
            }
            val ok = runCatching { prefetchOne(normalized, image, images.size, title, series, chapter, variant, policy) }
                .getOrElse { error ->
                    if (error is CancellationException) throw error
                    false
                }
            if (ok) stored++ else failed++
            done = (done + 1).coerceAtMost(images.size)
            onProgress(done, images.size)
        }
        return PrefetchReport(stored = stored, failed = failed, total = images.size)
    }

    private suspend fun prefetchOne(
        chapter: String,
        image: PageImage,
        total: Int,
        title: String,
        series: String,
        chapterNumber: String,
        variant: String,
        policy: WebAutoExecutionPolicy,
    ): Boolean {
        val fetched = download(image.src, policy, referer = chapter)
        val bytes = fetched.bytes ?: return false
        coroutineContext.ensureActive()
        val budgetMb = PageMemory.budgetMb(policy.pixelBudgetUnits, heapBytes).coerceAtLeast(1)
        val budget = PageMemory.pagePixels(
            caps = minOf(settingsProvider().maxPagePixels, policy.maxPagePixels, MAX_IMAGE_PIXELS),
            budgetMb = budgetMb,
        )
        val plan = plan(bytes, budget) ?: return false
        val page = decode(bytes, plan) ?: return false
        val rawSettings = settingsProvider()
        val locked = if (rawSettings.sourceScript.isAuto) chapterScript else null
        val effectiveSettings = if (locked != null) rawSettings.copy(sourceScript = locked) else rawSettings
        val result = engine.processPage(
            page,
            effectiveSettings,
            options = engine.webOptions(effectiveSettings, page.height),
            translationContext = TranslationContext(
                pageUrl = chapter,
                pageIndex = image.index + 1,
                pageCount = total,
            ),
        )
        coroutineContext.ensureActive()
        val jpeg = encodeJpeg(result.image, policy.jpegQuality) ?: return false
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
    }

    /** An image URL without its query or fragment, so re-signed links still find their page. */
    private fun sourceKey(url: String): String = url.substringBefore('#').substringBefore('?')

    /** The images a chapter page carries, read natively with the site's cookies. */
    suspend fun fetchChapterImages(chapterUrl: String): List<String> {
        val html = fetchHtml(chapterUrl) ?: return emptyList()
        return WebChapterIndex.imageUrls(html, chapterUrl)
    }

    /**
     * Caches the series cover for the history in the background. The series page has the true
     * portrait cover; the chapter page is the fallback when that page does not load.
     */
    private fun scheduleCover(chapter: String) {
        if (chapter.isBlank() || !coverRequests.add(chapter)) return
        scope.launch(Dispatchers.IO) {
            try {
                val saved = coverFetcher.fetch(chapter)
                diagnostics.event("cover", if (saved) "đã có bìa chương" else "không lấy được bìa chương")
            } finally {
                coverRequests.remove(chapter)
            }
        }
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

    private suspend fun download(
        url: String,
        policy: WebAutoExecutionPolicy,
        referer: String? = null,
    ): Fetched {
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        val gate = if (policy.maxConcurrentDownloads <= 3) rateLimitedGate else downloadGate
        return gate.withPermit {
            var lastFailure: Fetched? = null
            for (step in policy.retryAttempts) {
                if (step.delayMs > 0L) delay(step.delayMs)
                val agent = if (step.useDesktopAgent) DESKTOP_USER_AGENT else USER_AGENT
                val result = withContext(Dispatchers.IO) { fetch(url, cookie, step.includeReferer, agent, referer) }
                if (result.bytes != null) return@withPermit result
                lastFailure = result
            }
            lastFailure ?: Fetched(null, "máy chủ ảnh từ chối tải (hotlink hoặc cần đăng nhập)")
        }
    }

    private data class Fetched(val bytes: ByteArray?, val reason: String?)

    /**
     * One attempt at the bytes. Some sites reject a hotlinked image and answer only when the
     * referer is gone, or only for a desktop user agent, so the caller tries again those ways
     * rather than leaving the page untranslated. An HTML answer is reported as such: a listing
     * page served in place of the image used to fail later as "unreadable image".
     */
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

    private suspend fun decode(bytes: ByteArray, plan: ImagePlan): ArgbImage? =
        withContext(Dispatchers.Default) {
            if (plan.regionDecode) {
                // Row bands at native resolution: a 17 MP strip that the budget wants at 8 MP
                // used to be halved by inSampleSize and then stretched by the WebView. Reading
                // it in bands keeps the width the budget allows without ever holding the whole
                // source bitmap.
                decodeRegions(bytes, plan) ?: decodeWhole(bytes, plan)
            } else {
                decodeWhole(bytes, plan)
            }
        }

    private fun decodeWhole(bytes: ByteArray, plan: ImagePlan): ArgbImage? {
        val bitmap = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = plan.sample },
        ) ?: return null
        return try {
            if (bitmap.width == plan.width && bitmap.height == plan.height) {
                imageStore.fromBitmap(bitmap)
            } else {
                // The page has to come out narrower than the source. A box filter keeps the
                // lettering's strokes and the bubble outlines solid, where createScaledBitmap's
                // bilinear sample thins them and the WebView stretch magnifies the loss.
                val source = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(source, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val target = IntArray(plan.width * plan.height)
                ImageResampler.resizeInto(
                    src = source,
                    srcWidth = bitmap.width,
                    srcHeight = bitmap.height,
                    dst = target,
                    dstWidth = plan.width,
                    dstHeight = plan.height,
                )
                ArgbImage(plan.width, plan.height, target)
            }
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Reads the source once per row band and copies each band, already scaled to the plan's target
     * width, into one target buffer. Memory follows the band height instead of the page height, so
     * the output keeps the widest bitmap the pixel budget allows.
     */
    @Suppress("DEPRECATION")
    private fun decodeRegions(bytes: ByteArray, plan: ImagePlan): ArgbImage? {
        val decoder = runCatching {
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        }.getOrNull() ?: return null
        try {
            val tileRows = (REGION_TILE_PIXELS / plan.sourceWidth.coerceAtLeast(1))
                .toInt()
                .coerceIn(REGION_MIN_TILE_ROWS, REGION_MAX_TILE_ROWS)
            val sample = regionSample(plan, tileRows)
            val sampledWidth = (plan.sourceWidth - 1) / sample + 1
            if (sampledWidth.toLong() * tileRows > REGION_HARD_TILE_PIXELS) return null
            val target = IntArray(plan.pixels)
            val rowScale = plan.height.toDouble() / plan.sourceHeight.toDouble()
            var sourceTop = 0
            var targetTop = 0
            while (sourceTop < plan.sourceHeight && targetTop < plan.height) {
                val sourceBottom = minOf(sourceTop + tileRows * sample, plan.sourceHeight)
                val tile = runCatching {
                    decoder.decodeRegion(
                        android.graphics.Rect(0, sourceTop, plan.sourceWidth, sourceBottom),
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                }.getOrNull() ?: return null
                val targetBottom = if (sourceBottom >= plan.sourceHeight) {
                    plan.height
                } else {
                    (sourceBottom * rowScale).roundToInt().coerceIn(targetTop + 1, plan.height)
                }
                val rows = targetBottom - targetTop
                if (tile.width == plan.width && tile.height == rows) {
                    tile.getPixels(target, targetTop * plan.width, plan.width, 0, 0, plan.width, rows)
                } else {
                    // Same box filter as the whole-page path: each band is scaled straight into
                    // the page buffer, so no scaled copy of the band is allocated on top of it.
                    val source = IntArray(tile.width * tile.height)
                    tile.getPixels(source, 0, tile.width, 0, 0, tile.width, tile.height)
                    ImageResampler.resizeInto(
                        src = source,
                        srcWidth = tile.width,
                        srcHeight = tile.height,
                        dst = target,
                        dstWidth = plan.width,
                        dstHeight = rows,
                        dstOffset = targetTop * plan.width,
                    )
                }
                tile.recycle()
                sourceTop = sourceBottom
                targetTop = targetBottom
            }
            if (targetTop != plan.height || sourceTop < plan.sourceHeight) return null
            return ArgbImage(plan.width, plan.height, target)
        } catch (error: OutOfMemoryError) {
            throw error
        } catch (error: Exception) {
            return null
        } finally {
            runCatching { decoder.recycle() }
        }
    }

    /**
     * How much the region decoder may subsample while still keeping at least the plan's target
     * width. Only absurdly wide sources need any subsampling at all; the common 720-820 px strip
     * reads at native resolution.
     */
    private fun regionSample(plan: ImagePlan, tileRows: Int): Int {
        var sample = 1
        while (true) {
            val width = (plan.sourceWidth - 1) / sample + 1
            if (width.toLong() * tileRows <= REGION_TILE_PIXELS) break
            val nextWidth = (plan.sourceWidth - 1) / (sample * 2) + 1
            if (nextWidth < plan.width) break
            sample *= 2
        }
        return sample
    }

    /** Names what the server actually sent, so an unreadable image is diagnosable. */
    private fun sniff(bytes: ByteArray): String {
        fun at(index: Int): Int = if (index < bytes.size) bytes[index].toInt() and 0xFF else -1
        return when {
            at(0) == 0xFF && at(1) == 0xD8 -> "jpeg"
            at(0) == 0x89 && at(1) == 0x50 -> "png"
            at(0) == 0x47 && at(1) == 0x49 -> "gif"
            at(0) == 0x52 && at(1) == 0x49 && at(8) == 0x57 -> "webp"
            at(4) == 0x66 && at(5) == 0x74 && at(6) == 0x79 -> "avif/heif"
            at(0) == 0x3C -> "html/xml"
            else -> "không rõ"
        }
    }

    /** Reads the image size without decoding it, so a page can be admitted to the pixel budget. */
    private fun plan(bytes: ByteArray, maxPixels: Int): ImagePlan? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return planImage(bounds.outWidth, bounds.outHeight, maxPixels)
    }

    /** Splits one image's processing time into on-device work and the translation round trips. */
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

    /**
     * JPEG rather than PNG: a lossless encode of a 6-megapixel page costs a second or more on a
     * phone and holds the bytes for a whole chapter in memory. The policy's quality (92 normally)
     * keeps glyph edges crisp; the reader shows the result in a WebView, so nothing needs the
     * lossless form.
     */
    private suspend fun encodeJpeg(image: ArgbImage, quality: Int = 88): ByteArray? = withContext(Dispatchers.Default) {
        runCatching {
            val bitmap = imageStore.toBitmap(image)
            try {
                ByteArrayOutputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(70, 98), out)
                    out.toByteArray()
                }
            } finally {
                bitmap.recycle()
            }
        }.getOrNull()
    }
}
