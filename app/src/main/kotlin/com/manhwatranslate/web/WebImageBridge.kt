package com.manhwatranslate.web

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.webkit.CookieManager
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.ImagePlan
import com.manhwatranslate.core.image.planImage
import com.manhwatranslate.core.model.PageProcessingResult
import com.manhwatranslate.core.model.PipelineProgress
import com.manhwatranslate.core.model.PipelineStage
import com.manhwatranslate.core.translate.isRealTranslation
import com.manhwatranslate.core.web.PageMemory
import com.manhwatranslate.core.web.WebAutoExecutionPolicy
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
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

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
)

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
    private val onTranslated: (index: Int, token: String) -> Unit,
    private val onFailed: (index: Int, reason: String) -> Unit,
    private val onProgress: (done: Int, total: Int) -> Unit,
    private val onFinished: (PageTranslationReport) -> Unit = {},
) {

    companion object {
        const val LOCAL_HOST = "manhwa-translate.local"
        /**
         * Cap strips cleanly at 8.5 MP: keeps native 720-820px width razor-sharp up to ~11,800px
         * strips while bounding huge stitched pages for 2x faster decode/OCR/erase/JPEG encode.
         * A device whose heap cannot hold a strip that size is capped lower by [PageMemory].
         */
        private const val MAX_IMAGE_PIXELS = 8_500_000

        /**
         * Ceiling on how many pages may be read at once, whatever the budget allows. The reader
         * runs OCR per tile and render per band in parallel inside a page, so pages only need to
         * overlap enough to keep the translation API and the disk busy.
         */
        private const val MAX_CONCURRENT_PAGES = 3
        private const val MAX_DOWNLOADS = 6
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

    private val cache = ConcurrentHashMap<String, ByteArray>()
    private val order = ArrayDeque<String>()
    private val orderLock = Any()
    private var cachedBytes = 0L
    private val pending = AtomicInteger(0)
    private val completed = AtomicInteger(0)
    private val heapBytes: Long = Runtime.getRuntime().maxMemory()
    private val cachedBytesLimit: Long = PageMemory.cacheMb(heapBytes) * 1024L * 1024L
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

    @Volatile
    private var scriptBootstrapDone = false

    @Volatile
    private var pageUrl: String = ""

    /** The page the images belong to; its URL becomes the Referer the sites check. */
    fun setPageUrl(url: String) {
        if (url != pageUrl) {
            chapterScript = null
            scriptBootstrapDone = false
        }
        pageUrl = url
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
        val ordered = images.sortedBy { it.index }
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
    ) {
        scope.launch(Dispatchers.Default) {
            try {
                if (sessionGeneration.get() != generation) return@launch
                val policy = policyProvider()
                var held = 0
                // The permit is taken before the download so the pages that are still waiting their
                // turn hold nothing: a chapter queues every strip at once, and holding each strip's
                // bytes while it waits would keep the whole chapter in memory for no gain.
                pageGate.withPermit {
                    val fetched = download(image.src, policy)
                    if (sessionGeneration.get() != generation) return@withPermit
                    val bytes = fetched.bytes ?: throw IOException(fetched.reason ?: "Máy chủ ảnh từ chối tải")
                    val pageBudgetMb = PageMemory.budgetMb(policy.pixelBudgetUnits, heapBytes)
                    val budget = PageMemory.pagePixels(
                        caps = minOf(settingsProvider().maxPagePixels, policy.maxPagePixels, MAX_IMAGE_PIXELS),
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
                    val readingMb = PageMemory.readingMb(plan.pixels)
                    val waitingMb = PageMemory.waitingMb(plan.pixels)
                    pixelBudget.resize(pageBudgetMb)
                    held = pixelBudget.acquire(readingMb)
                    try {
                        if (sessionGeneration.get() != generation) return@withPermit
                        val page = decode(bytes, plan)
                            ?: throw IOException("ảnh không đọc được (${bytes.size / 1024} KB)")
                        val rawSettings = settingsProvider()
                        val locked = if (rawSettings.sourceScript.isAuto) chapterScript else null
                        val effectiveSettings = if (locked != null) rawSettings.copy(sourceScript = locked) else rawSettings
                        val webOptions = engine.webOptions(effectiveSettings, page.height)
                        val clock = StageClock()
                        val releaseReadingBuffers: suspend () -> Unit = {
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
                        )
                        if (sessionGeneration.get() != generation) return@withPermit
                        clock.finish()
                        result.warnings.forEach { warnings.add(it) }
                        android.util.Log.d(
                            "WebImageBridge",
                            "ảnh ${image.index}: ${plan.pixels / 1000}K px, " +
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
                        if (!policy.enableSafeOriginalPreserve || translated > 0) {
                            publish(image.index, result.image, policy.jpegQuality)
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
                if (sessionGeneration.get() == generation) {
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
    private suspend fun publish(index: Int, image: ArgbImage, jpegQuality: Int) {
        val token = "$index-${System.currentTimeMillis()}.jpg"
        val jpeg = encodeJpeg(image, jpegQuality) ?: throw IOException("Không mã hoá được ảnh")
        cache[token] = jpeg
        remember(token)
        withContext(Dispatchers.Main) { onTranslated(index, token) }
    }

    /** Notes what happened to an image, so a page that comes back untranslated says why. */
    private fun describe(image: PageImage, result: PageProcessingResult) {
        val unerased = result.unerased.size
        if (result.regions.isEmpty()) {
            reports[image.index] = when {
                unerased > 0 -> "giữ nguyên $unerased vùng chưa xoá được chữ"
                result.skipped.isEmpty() -> "không thấy vùng chữ"
                else -> "chỉ thấy ${result.skipped.size} vùng hiệu ứng âm thanh"
            }
            return
        }
        val translated = result.translations.count { it.isRealTranslation() }
        val kept = ArrayList<String>(2)
        if (translated == 0) {
            kept += "không dịch được vùng nào, giữ ảnh gốc của trang"
        } else if (translated < result.regions.size) {
            kept += "${result.regions.size - translated}/${result.regions.size} vùng giữ chữ gốc"
        }
        if (unerased > 0) kept += "giữ nguyên $unerased vùng chưa xoá được chữ"
        if (result.skipped.isNotEmpty()) kept += "bỏ qua ${result.skipped.size} vùng hiệu ứng âm thanh"
        if (kept.isEmpty()) reports.remove(image.index) else reports[image.index] = kept.joinToString(", ")
    }

    fun serve(token: String): ByteArray? = cache[token]

    /** Clears cached results and invalidates any in-flight jobs from the previous page/session. */
    fun clear() {
        sessionGeneration.incrementAndGet()
        chapterScript = null
        scriptBootstrapDone = false
        synchronized(scriptBootstrapLock) {
            scriptBootstrapDeferred?.complete(Unit)
            scriptBootstrapDeferred = null
        }
        cache.clear()
        synchronized(orderLock) {
            order.clear()
            cachedBytes = 0L
        }
        pending.set(0)
        completed.set(0)
        startedAt.set(0)
        detectNanos.set(0)
        translateNanos.set(0)
    }

    fun cachedCount(): Int = cache.size

    private fun remember(token: String) {
        synchronized(orderLock) {
            order.addLast(token)
            cachedBytes += cache[token]?.size ?: 0
            while (cachedBytes > cachedBytesLimit && order.size > 1) {
                val oldest = order.removeFirst()
                cachedBytes -= cache.remove(oldest)?.size ?: 0
            }
        }
    }

    private fun tryLockChapterScriptFromRegions(
        settings: AppSettings,
        regions: List<com.manhwatranslate.core.model.TextRegion>,
        policy: WebAutoExecutionPolicy,
    ) {
        if (!settings.sourceScript.isAuto || chapterScript != null || regions.isEmpty()) return
        val scripts = regions.map { it.script }.filter { !it.isAuto }
        if (scripts.isEmpty()) return
        val dominant = scripts.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return
        val dominantLetters = regions.filter { it.script == dominant }.sumOf { it.letterCount }
        if (scripts.distinct().size == 1 && (scripts.size >= policy.lockChapterScriptThreshold || dominantLetters >= 10)) {
            chapterScript = dominant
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
            val bitmap = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = plan.sample },
            ) ?: return@withContext null
            val scaled = scaleToBudget(bitmap, plan.pixels)
            imageStore.fromBitmap(scaled).also { scaled.recycle() }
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

    private fun scaleToBudget(bitmap: Bitmap, maxPixels: Int): Bitmap {
        val pixels = bitmap.width.toLong() * bitmap.height.toLong()
        if (pixels <= maxPixels) return bitmap
        val factor = kotlin.math.sqrt(maxPixels.toDouble() / pixels.toDouble()).toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * factor).toInt().coerceAtLeast(1),
            (bitmap.height * factor).toInt().coerceAtLeast(1),
            true,
        ).also { bitmap.recycle() }
    }

    /**
     * JPEG rather than PNG: a lossless encode of a 6-megapixel page costs a second or more on a
     * phone and holds the bytes for a whole chapter in memory, while text at quality 98 stays
     * crisp. The reader shows the result in a WebView, so nothing needs the lossless form.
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
