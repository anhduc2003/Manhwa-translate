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
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.isRealTranslation
import com.manhwatranslate.core.web.PageMemory
import com.manhwatranslate.core.web.PageSlicer
import com.manhwatranslate.core.web.WebAutoExecutionPolicy
import com.manhwatranslate.core.web.WebAutoSkill
import com.manhwatranslate.core.web.WebAutoTools
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.data.ImageStore
import com.manhwatranslate.pipeline.TranslationEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/** What a finished batch did, so the reader can show where the time and the misses went. */
data class PageTranslationReport(
    val summary: String,
    val seconds: Int,
    val warnings: String,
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
    private val onActivity: (String) -> Unit = {},
    private val onTranslated: (index: Int, token: String, session: Long, bytes: ByteArray) -> Unit,
    private val onFailed: (index: Int, reason: String) -> Unit,
    private val onProgress: (done: Int, total: Int) -> Unit,
    private val onFinished: (PageTranslationReport) -> Unit = {},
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
    private val pending = AtomicInteger(0)
    private val completed = AtomicInteger(0)
    private val heapBytes: Long = Runtime.getRuntime().maxMemory()
    /**
     * What page buffers may hold, in megabytes. The policy's budget is assumed until the first
     * page arrives with the session's own limit, and it is [PageMemory.budgetMb] that decides how
     * much of it this device's heap can actually give.
     */
    private val pixelBudget = PixelBudget(
        PageMemory.budgetMb(WebAutoTools.buildPolicy().pixelBudgetUnits, heapBytes),
    )
    private val pageGate = Semaphore(MAX_CONCURRENT_PAGES)
    private val downloadGate = Semaphore(MAX_DOWNLOADS)
    private val rateLimitedGate = Semaphore(3)
    private val scriptBootstrapLock = Any()

    @Volatile
    private var scriptBootstrapDeferred: CompletableDeferred<Unit>? = null

    private val warnings = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val reports = ConcurrentHashMap<Int, String>()
    private val startedAt = AtomicLong(0)
    private val detectNanos = AtomicLong(0)
    private val translateNanos = AtomicLong(0)
    private val sessionGeneration = AtomicLong(0)

    @Volatile
    private var chapterScript: com.manhwatranslate.core.model.SourceScript? = null

    /**
     * The chapter's shared translator. Every strip of the chapter asks it, so lines that repeat
     * are sent once and the strips in flight are joined into one backend call instead of one
     * each. Rebuilt when the chapter or the URL changes.
     */
    @Volatile
    private var chapterTranslator: com.manhwatranslate.core.web.ChapterTranslationSession? = null

    /** What the session was built for; a settings change ends it instead of mixing backends. */
    @Volatile
    private var chapterTranslatorKey: String = ""

    @Volatile
    private var scriptBootstrapDone = false

    @Volatile
    private var pageUrl: String = ""

    @Volatile
    private var chapterTitle: String = ""

    /** The page the images belong to; its URL becomes the Referer the sites check. */
    fun setPageUrl(url: String) {
        if (url != pageUrl) {
            chapterScript = null
            scriptBootstrapDone = false
            closeChapterTranslator()
        }
        pageUrl = url
    }

    private fun closeChapterTranslator() {
        val previous = chapterTranslator
        chapterTranslator = null
        chapterTranslatorKey = ""
        previous?.close()
    }

    /**
     * The translator every strip of this chapter shares. Created on the first page so a chapter
     * whose settings changed after the previous one is translated with the new backend.
     */
    private fun translator(): com.manhwatranslate.core.web.ChapterTranslationSession {
        val settings = settingsProvider()
        val key = "${settings.provider}/${settings.sourceScript}/${settings.target}"
        chapterTranslator?.let { if (chapterTranslatorKey == key) return it }
        return synchronized(scriptBootstrapLock) {
            val current = chapterTranslator
            if (current != null && chapterTranslatorKey == key) {
                current
            } else {
                current?.close()
                com.manhwatranslate.core.web.ChapterTranslationSession(
                    service = engine.translator(settings),
                    style = settings.comicStyle,
                    // A cloud model answers a whole page of dialogue in one call, and a chapter is
                    // where that pays: the strips in flight are joined into a few large batches
                    // instead of one round trip per strip. A free endpoint keeps the smaller
                    // batch it was tuned for.
                    batchLines = if (settings.provider.requiresApiKey) 32 else 24,
                ).also {
                    chapterTranslator = it
                    chapterTranslatorKey = key
                }
            }
        }
    /** The site's own title, so the prompt can name the series instead of guessing from the URL. */
    fun setChapterTitle(title: String) {
        chapterTitle = title.trim()

    /** The site's own title, so the prompt can name the series instead of guessing from the URL. */
    fun setChapterTitle(title: String) {
        chapterTitle = title.trim()
    }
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
        val calls = chapterTranslator?.callCount ?: 0
        val reused = chapterTranslator?.reusedCount ?: 0
        val session = buildString {
            if (calls > 0) {
                append(" · ").append(calls).append(" lượt gọi dịch")
                if (reused > 0) append(" (").append(reused).append(" dòng dùng lại)")
            }
        }
        return "xử lý ảnh ${seconds(device)} · dịch ${seconds(translate)} · " +
            "còn lại ${seconds(rest.coerceAtLeast(0))}" + session
    }

    private fun seconds(millis: Long): String =
        if (millis < 1_000L) "${millis}ms" else
            String.format(java.util.Locale.US, "%.1fs", millis / 1000f)

    /**
     * Queues every image for translation; progress arrives through [onProgress]. A scan that runs
     * while the chapter is still being translated only adds to the batch: the clock, the warnings
     * and the per-page notes belong to the whole chapter, not to the newest scan.
     */
    fun translate(images: List<PageImage>) {
        if (images.isEmpty()) return
        if (completed.get() >= pending.get()) {
            pending.set(0)
            completed.set(0)
            startedAt.set(System.currentTimeMillis())
            detectNanos.set(0)
            translateNanos.set(0)
            warnings.clear()
            reports.clear()
        }
        val gen = sessionGeneration.get()
        pending.addAndGet(images.size)
        onProgress(completed.get(), pending.get())
        val ordered = PageQueue.order(images)
        val bootstrapGate = synchronized(scriptBootstrapLock) {
            if (settingsProvider().sourceScript.isAuto && chapterScript == null && !scriptBootstrapDone && scriptBootstrapDeferred == null) {
                CompletableDeferred<Unit>().also { scriptBootstrapDeferred = it }
            } else {
                scriptBootstrapDeferred
            }
        }
        ordered.forEachIndexed { pos, image ->
            val isLeader = pos == 0 && bootstrapGate != null && !scriptBootstrapDone && chapterScript == null
            queue(image, gen, isScriptLeader = isLeader, scriptGate = bootstrapGate)
        }
    }

    private fun queue(
        image: PageImage,
        generation: Long,
        isScriptLeader: Boolean = false,
        scriptGate: CompletableDeferred<Unit>? = null,
        budgetOverrideMb: Int? = null,
        allowBudgetRetry: Boolean = true,
    ) {
        scope.launch(Dispatchers.Default) {
            var retryBudgetMb: Int? = null
            try {
                if (sessionGeneration.get() != generation) return@launch
                val policy = policyProvider()
                var held = 0
                // The permit is taken before the download so the pages that are still waiting their
                // turn hold nothing: a chapter queues every strip at once, and holding each strip's
                // bytes while it waits would keep the whole chapter in memory for no gain.
                pageGate.withPermit {
                    onActivity("Đang tải ảnh ${image.index + 1}")
                    val fetched = download(image.src, policy)
                    if (sessionGeneration.get() != generation) return@withPermit
                    val bytes = fetched.bytes ?: throw IOException(fetched.reason ?: "Máy chủ ảnh từ chối tải")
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
                        if (sessionGeneration.get() != generation) return@withPermit
                        // The shared chapter session adds the lines already translated ahead of
                        // this page; the title and the page number go with them so the model knows
                        // which series and where in it it is translating.
                        val translationContext = TranslationContext(
                            pageUrl = pageUrl,
                            pageIndex = image.index + 1,
                            pageCount = pending.get(),
                            chapterTitle = chapterTitle,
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
                                chapter = translator(),
                            )
                            if (sliced) return@withPermit
                            // The native-width slices could not be built on this image; fall
                            // back to the one-page path with its smaller reservation.
                            pixelBudget.release(held)
                            held = 0
                            readingMb = PageMemory.readingMb(plan.pixels)
                            waitingMb = PageMemory.waitingMb(plan.pixels)
                            held = pixelBudget.acquire(readingMb)
                            if (sessionGeneration.get() != generation) return@withPermit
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
                            chapter = translator(),
                        )
                        if (sessionGeneration.get() != generation) return@withPermit
                        clock.finish()
                        result.warnings.forEach { warnings.add(it) }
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
                            onActivity("Đang áp dụng ảnh ${image.index + 1}")
                            publish(image.index, result.image, policy.jpegQuality, generation)
                        }
                    } finally {
                        if (isScriptLeader) {
                            scriptBootstrapDone = true
                            scriptGate?.complete(Unit)
                        }
                        pixelBudget.release(held)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: BudgetTooSmallException) {
                if (sessionGeneration.get() != generation) return@launch
                if (allowBudgetRetry) {
                    // The shared budget shrank beneath this page's reservation. Plan it again
                    // against the new total instead of running past the limit or waiting forever.
                    retryBudgetMb = error.available
                } else {
                    reports[image.index] = "không đủ bộ nhớ cho ảnh"
                    onFailed(image.index, "Không đủ bộ nhớ cho ảnh")
                }
            } catch (error: OutOfMemoryError) {
                if (sessionGeneration.get() != generation) return@launch
                // The rest of the chapter runs under the smaller budget the reader's memory
                // pressure applies, and the image is offered again on the next scan.
                onFeedback(true, false)
                pixelBudget.resize(PageMemory.budgetMb(policyProvider().pixelBudgetUnits, heapBytes))
                reports[image.index] = "ảnh quá lớn so với bộ nhớ máy"
                onFailed(image.index, "Ảnh quá lớn so với bộ nhớ máy")
            } catch (error: Throwable) {
                // A page that fails must never take the process with it: a decoder or an OCR
                // backend can throw an Error (a missing native library, a stack overflow) and an
                // uncaught one on this worker would close the app mid-chapter.
                if (sessionGeneration.get() != generation) return@launch
                val reason = error.message ?: error.javaClass.simpleName
                if (reason.contains("429") || reason.contains("403")) {
                    onFeedback(false, true)
                }
                android.util.Log.d("WebImageBridge", "lỗi ảnh ${image.index}: ${image.src} — $reason")
                reports[image.index] = "không dịch được: $reason (${image.src.takeLast(48)})"
                onFailed(image.index, reason)
            } finally {
                val retry = retryBudgetMb
                if (retry != null && sessionGeneration.get() == generation) {
                    queue(
                        image = image,
                        generation = generation,
                        isScriptLeader = isScriptLeader,
                        scriptGate = scriptGate,
                        budgetOverrideMb = retry,
                        allowBudgetRetry = false,
                    )
                } else if (sessionGeneration.get() == generation) {
                    val done = completed.incrementAndGet()
                    onProgress(done, pending.get())
                    if (done >= pending.get()) onFinished(report())
                }
            }
        }
    }

    /** What the reader shows about this batch: the summary line plus one row per image. */
    private fun report(): PageTranslationReport = PageTranslationReport(
        summary = summary(),
        seconds = elapsedSeconds(),
        warnings = warnings.joinToString("; "),
        details = reports.entries.sortedBy { it.key }
            .map { (index, text) -> "Ảnh ${index + 1}: $text" },
    )

    /** Hands one rendered page to the WebView under a fresh token. */
    private suspend fun publish(index: Int, image: ArgbImage, jpegQuality: Int, session: Long) {
        val token = "$index-${System.currentTimeMillis()}.jpg"
        val jpeg = encodeJpeg(image, jpegQuality) ?: throw IOException("Không mã hoá được ảnh")
        if (sessionGeneration.get() != session) return
        withContext(Dispatchers.IO) { cache.put(token, jpeg) }
        withContext(Dispatchers.Main) {
            if (sessionGeneration.get() == session) onTranslated(index, token, session, jpeg)
        }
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
        chapter: com.manhwatranslate.core.web.ChapterTranslationSession,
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
                if (sessionGeneration.get() != generation) return true
                val top = bounds[part]
                val bottom = bounds[part + 1]
                val segment = decodeSegment(decoder, plan.sourceWidth, top, bottom) ?: return false
                val rawSettings = settingsProvider()
                val locked = if (rawSettings.sourceScript.isAuto) chapterScript else null
                val effectiveSettings = if (locked != null) rawSettings.copy(sourceScript = locked) else rawSettings
                val clock = StageClock()
                onActivity("Đang xử lý ảnh ${index + 1} · phần ${part + 1}/$slices")
                // The slice is one page as far as the pipeline is concerned, but the reader waits
                // for the whole strip: each piece gets its share of the strip's fill budget so a
                // four-piece page does not spend four pages' worth of search.
                val sliceOptions = engine.webOptions(effectiveSettings, segment.height).let { options ->
                    options.copy(
                        erasePatchBudgetMillis = options.erasePatchBudgetMillis / slices,
                        eraseModelBudgetMillis = options.eraseModelBudgetMillis / slices,
                    )
                }
                val result = engine.processPage(
                    segment,
                    effectiveSettings,
                    options = sliceOptions,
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
                    chapter = chapter,
                )
                if (sessionGeneration.get() != generation) return true
                clock.finish()
                result.warnings.forEach { warnings.add(it) }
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
                publishBitmap(index, full, policy.jpegQuality, generation)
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

    /** Encodes one stitched native bitmap and hands it to the WebView under a fresh token. */
    private suspend fun publishBitmap(index: Int, bitmap: Bitmap, jpegQuality: Int, session: Long) {
        val token = "$index-${System.currentTimeMillis()}.jpg"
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
        if (sessionGeneration.get() != session) return
        withContext(Dispatchers.IO) { cache.put(token, jpeg) }
        withContext(Dispatchers.Main) {
            if (sessionGeneration.get() == session) onTranslated(index, token, session, jpeg)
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
            reports[image.index] = reports[image.index]?.let { "$it, $note" } ?: note
            return
        }
        if (plan.sourceWidth <= 0 || plan.width >= plan.sourceWidth) return
        val keptPercent = plan.width * 100 / plan.sourceWidth
        if (keptPercent >= 90) return
        val note = "xử lý ở $keptPercent% chiều rộng gốc (${plan.sourceWidth}px → ${plan.width}px, giới hạn RAM)"
        reports[image.index] = reports[image.index]?.let { "$it, $note" } ?: note
    }

    /** Notes what happened to an image, so a page that comes back untranslated says why. */
    private fun describe(image: PageImage, result: PageProcessingResult) {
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
            reports[index] = when {
                unerased > 0 -> "giữ nguyên $unerased vùng chưa xoá được chữ"
                skipped == 0 -> "không thấy vùng chữ"
                else -> "chỉ thấy $skipped vùng hiệu ứng âm thanh"
            }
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
        if (kept.isEmpty()) reports.remove(index) else reports[index] = kept.joinToString(", ")
    }

    fun serve(token: String): ByteArray? = cache.get(token)

    fun isCurrentSession(session: Long): Boolean = sessionGeneration.get() == session

    /** Clears cached results and invalidates any in-flight jobs from the previous page/session. */
    fun clear() {
        sessionGeneration.incrementAndGet()
        chapterScript = null
        closeChapterTranslator()
        scriptBootstrapDone = false
        synchronized(scriptBootstrapLock) {
            scriptBootstrapDeferred?.complete(Unit)
            scriptBootstrapDeferred = null
        }
        cache.clear()
        pending.set(0)
        completed.set(0)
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
        // A page whose regions all agree locks immediately. A page that also carries a credit or
        // a watermark in another script locks by dominance instead of never locking: every strip
        // of the chapter otherwise keeps paying for all four OCR models, which is seconds apiece.
        if (scripts.distinct().size == 1 && (scripts.size >= policy.lockChapterScriptThreshold || dominantLetters >= 10)) {
            chapterScript = dominant
        } else {
            com.manhwatranslate.core.pipeline.ScriptLock.dominant(regions)?.let { chapterScript = it }
        }
    }

    private suspend fun download(url: String, policy: WebAutoExecutionPolicy): Fetched {
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        val gate = if (policy.maxConcurrentDownloads <= 3) rateLimitedGate else downloadGate
        return gate.withPermit {
            var lastFailure: Fetched? = null
            for (step in policy.retryAttempts) {
                if (step.delayMs > 0L) delay(step.delayMs)
                val agent = if (step.useDesktopAgent) DESKTOP_USER_AGENT else USER_AGENT
                val result = withContext(Dispatchers.IO) { fetch(url, cookie, step.includeReferer, agent) }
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
    ): Fetched = runCatching {
        val builder = Request.Builder().url(url).header("User-Agent", agent)
        if (referer && pageUrl.isNotBlank()) builder.header("Referer", pageUrl)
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
