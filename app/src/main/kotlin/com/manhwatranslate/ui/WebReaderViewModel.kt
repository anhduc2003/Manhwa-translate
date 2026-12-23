package com.manhwatranslate.ui

import android.app.Application
import android.content.ClipData
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.manhwatranslate.core.export.ChapterNaming
import com.manhwatranslate.core.web.WebChapterIndex
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.di.AppContainer
import com.manhwatranslate.export.ChapterExportOptions
import com.manhwatranslate.export.ChapterDraftStore
import com.manhwatranslate.export.DraftPage
import com.manhwatranslate.export.DraftSnapshot
import com.manhwatranslate.export.ChapterZipExporter
import com.manhwatranslate.pipeline.TranslationWarnings
import com.manhwatranslate.web.WebReaderPhase
import com.manhwatranslate.web.auto.AutoCatalog
import com.manhwatranslate.web.auto.AutoPageImage
import com.manhwatranslate.web.auto.AutoPhase
import com.manhwatranslate.web.auto.AutoPolicy
import com.manhwatranslate.web.auto.AutoSkill
import com.manhwatranslate.web.auto.AutoSkillSummary
import com.manhwatranslate.web.auto.AutoTranslateConfig
import com.manhwatranslate.web.auto.AutoTranslateCoordinator
import com.manhwatranslate.web.auto.AutoTranslateScript
import com.manhwatranslate.web.auto.autoSourceKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject

/** A chapter the page linked after the current one, offered for a background translation. */
data class NextChapterSuggestion(
    val url: String,
    val title: String,
    val sameSeries: Boolean = true,
)

/** Progress of the background pass that translates the next chapter before it is opened. */
data class ChapterPrefetchState(
    val url: String,
    val title: String,
    val done: Int,
    val total: Int,
    val running: Boolean,
    val failed: Boolean = false,
)

/** Everything the reader screen shows; counters and phase mirror the chapter session. */
data class WebReaderUiState(
    val url: String = "",
    val loading: Boolean = false,
    val progress: Int = 0,
    val adBlockEnabled: Boolean = true,
    val blockerSources: Set<String> = emptySet(),
    val blockerCounts: Map<String, Int> = emptyMap(),
    val blockerReady: Boolean = false,
    val autoTranslate: Boolean = true,
    val readerMode: Boolean = true,
    val desktopMode: Boolean = false,
    val keepAwake: Boolean = true,
    val translating: Boolean = false,
    val translatedCount: Int = 0,
    val totalImages: Int = 0,
    val failedCount: Int = 0,
    val elapsedSeconds: Int = 0,
    val timing: String = "",
    val activity: String = "",
    val details: List<String> = emptyList(),
    val pageTitle: String = "",
    val draftPageCount: Int = 0,
    val exportReady: Boolean = false,
    val exporting: Boolean = false,
    val message: String? = null,
    val clearSignal: Int = 0,
    val enabledAutoSkills: Set<AutoSkill> = AutoSkill.entries.toSet(),
    val memoryPressureActive: Boolean = false,
    val rateLimitShieldActive: Boolean = false,
    val autoPolicy: AutoPolicy = AutoCatalog.buildPolicy(
        autoTranslateEnabled = true,
        adBlockEnabled = true,
        readerModeEnabled = true,
        enabledSkills = AutoSkill.entries.toSet(),
        memoryPressureMode = false,
        rateLimitDetected = false,
        preferredMaxPixels = 8_500_000,
    ),
    val skillSummaries: List<AutoSkillSummary> = AutoCatalog.summarizeSkills(autoPolicy),
    val nextChapter: NextChapterSuggestion? = null,
    val nextChapterBusy: Boolean = false,
    val prefetch: ChapterPrefetchState? = null,
    val prefetchEnabled: Boolean = true,
    val phase: WebReaderPhase = WebReaderPhase.IDLE,
)

sealed interface WebReaderEvent {
    data class Share(val intent: Intent) : WebReaderEvent
    data class OpenEditor(val pageId: String) : WebReaderEvent
}

class WebReaderViewModel(
    application: Application,
    private val container: AppContainer,
) : AndroidViewModel(application) {

    val adBlocker: com.manhwatranslate.web.AdBlocker get() = container.adBlocker

    private val _state = MutableStateFlow(WebReaderUiState())
    val state: StateFlow<WebReaderUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<WebReaderEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private val draftStore = ChapterDraftStore(application)
    private val draftJobs = ArrayList<Job>()
    private val draftWriteFailures = AtomicInteger(0)
    private val draftGeneration = AtomicInteger(0)
    private val draftLock = Any()
    private val exporter by lazy {
        ChapterZipExporter(application, container.imageStore, container.projectStore)
    }

    private var settings: AppSettings = AppSettings()
    private val chapterStore = container.webChapterStore
    private var activeUrl: String = ""
    private var lastScrollY: Int = 0
    private var prefetchJob: Job? = null

    /** Set by the screen so the bridge can push a translated page back into the WebView. */
    var onApplyImage: ((index: Int, url: String) -> Unit)? = null

    /** Set by the screen so a page that failed to translate is offered again on the next press. */
    var onApplyFailed: ((index: Int) -> Unit)? = null

    val auto: AutoTranslateCoordinator = AutoTranslateCoordinator(
        scope = viewModelScope,
        imageStore = container.imageStore,
        engine = container.engine,
        settingsProvider = { settings },
        onActivity = { text -> _state.update { it.copy(activity = text) } },
        onTranslated = { index, token, session, bytes ->
            val url = "https://${AutoTranslateCoordinator.LOCAL_HOST}/page/$token"
            if (this@WebReaderViewModel.auto.isCurrentSession(session)) {
                val generation = draftGeneration.get()
                val draftSession = draftStore.session()
                synchronized(draftLock) {
                    draftJobs += viewModelScope.launch(Dispatchers.IO) {
                        runCatching { draftStore.savePage(index, bytes, draftSession) }.onFailure { error ->
                            if (error is CancellationException) return@onFailure
                            if (draftGeneration.get() != generation) return@onFailure
                            draftWriteFailures.incrementAndGet()
                            _state.update { current ->
                                current.copy(
                                    message = "Không lưu được trang ${index + 1} để xuất ZIP: " +
                                        (error.message ?: error.javaClass.simpleName),
                                )
                            }
                        }
                    }
                }
                // A navigation can clear the cache between the engine's main-thread hop and this
                // callback. Applying a token that no longer resolves would put a broken image
                // over the next chapter; only apply results still in this session.
                onApplyImage?.invoke(index, url)
            }
        },
        onFailed = { index, reason ->
            if (index < 0) {
                _state.update { it.copy(message = reason) }
            } else {
                // The engine fails a page on a worker thread, and the WebView only accepts a
                // script call on the main one. The failure count already came from onProgress.
                viewModelScope.launch { onApplyFailed?.invoke(index) }
            }
        },
        onProgress = { succeeded, failed, total, phase ->
            _state.update { current ->
                val finished = total > 0 && succeeded + failed >= total
                current.copy(
                    translatedCount = succeeded,
                    failedCount = failed,
                    totalImages = maxOf(total, current.totalImages).coerceAtLeast(succeeded + failed),
                    translating = total > 0 && !finished,
                    phase = phase.toReaderPhase(),
                )
            }
        },
        cacheDir = File(application.cacheDir, "web-auto-cache"),
        chapterStore = container.webChapterStore,
        onFinished = { report ->
            val jobs = synchronized(draftLock) { draftJobs.toList() }
            viewModelScope.launch {
                jobs.joinAll()
                val pages = draftStore.pages().size
                val draftFailures = draftWriteFailures.get()
                val chapter = activeUrl
                var savedCount = 0
                if (chapter.isNotBlank()) {
                    val identity = ChapterNaming.from(chapter, _state.value.pageTitle)
                    chapterStore.touch(
                        url = chapter,
                        title = _state.value.pageTitle,
                        series = identity.series,
                        chapter = identity.chapter,
                        total = _state.value.totalImages,
                        variant = settings.translationVariant(),
                        read = true,
                    )
                    chapterStore.prune()
                    savedCount = chapterStore.allPages(chapter).size
                }
                val details = report.details + TranslationWarnings.userFacing(report.warnings)
                    .map { "Cảnh báo: $it" }
                _state.update { current ->
                    val base = if (current.failedCount > 0) {
                        "Đã dịch ${current.translatedCount} ảnh trong ${report.seconds}s, " +
                            "${current.failedCount} ảnh lỗi"
                    } else {
                        "Đã dịch xong ${current.translatedCount} ảnh trong ${report.seconds}s"
                    }
                    current.copy(
                        elapsedSeconds = report.seconds,
                        timing = report.summary,
                        activity = "",
                        details = details,
                        draftPageCount = pages,
                        exportReady = pages > 0,
                        phase = if (current.translatedCount > 0) WebReaderPhase.FINISHED else WebReaderPhase.FAILED,
                        message = buildString {
                            append(base)
                            if (pages > 0) append(" · sẵn sàng xuất ZIP")
                            if (draftFailures > 0) append(" · $draftFailures trang không lưu được")
                            if (savedCount > 0) append(" · đã lưu $savedCount ảnh vào lịch sử")
                        },
                    )
                }
            }
        },
    )

    init {
        viewModelScope.launch {
            container.settingsRepository.settings.collect { value ->
                settings = value
                // Warm the OCR clients and start any optional graph fetch while the WebView is
                // still loading the page, instead of making the first strip pay for both.
                viewModelScope.launch(Dispatchers.Default) { container.engine.prepare(value) }
                container.adBlocker.setEnabledSources(value.webBlockerSources)
                _state.update { current ->
                    rebuildPolicy(
                        current.copy(
                            autoTranslate = value.webAutoTranslate,
                            adBlockEnabled = value.webBlockAds,
                            blockerSources = value.webBlockerSources,
                            enabledAutoSkills = resolveAutoSkills(value.webAutoSkills),
                            readerMode = value.webReaderMode,
                            desktopMode = value.webDesktopMode,
                            keepAwake = value.webKeepAwake,
                            prefetchEnabled = value.webPrefetchNextChapter,
                        ),
                    )
                }
                auto.setPrefetchEnabled(value.webPrefetchNextChapter)
            }
        }
        viewModelScope.launch {
            container.adBlocker.prepare()
            _state.value = _state.value.copy(
                blockerReady = container.adBlocker.isReady,
                blockerCounts = container.adBlocker.sourceCounts(),
            )
        }
    }

    fun onUrlChanged(url: String) {
        _state.value = _state.value.copy(url = url)
    }

    fun onLoadStarted() {
        persistProgress(lastScrollY)
        _state.update { it.copy(nextChapter = null, nextChapterBusy = false) }
        auto.clear()
        draftStore.reset()
        draftWriteFailures.set(0)
        draftGeneration.incrementAndGet()
        synchronized(draftLock) {
            draftJobs.forEach { it.cancel() }
            draftJobs.clear()
        }
        _state.update { current ->
            rebuildPolicy(
                current.copy(
                    loading = true,
                    phase = WebReaderPhase.LOADING,
                    progress = 0,
                    translatedCount = 0,
                    totalImages = 0,
                    failedCount = 0,
                    elapsedSeconds = 0,
                    timing = "",
                    activity = "",
                    details = emptyList(),
                    pageTitle = "",
                    draftPageCount = 0,
                    exportReady = false,
                    exporting = false,
                    memoryPressureActive = false,
                    rateLimitShieldActive = false,
                ),
            )
        }
    }

    fun onProgress(progress: Int) {
        _state.value = _state.value.copy(progress = progress)
    }

    fun onLoadFinished() {
        auto.pageLoaded(_state.value.autoTranslate)
        _state.update { current ->
            current.copy(
                loading = false,
                phase = if (current.autoTranslate) WebReaderPhase.SCANNING else WebReaderPhase.IDLE,
            )
        }
    }

    fun onPageUrl(url: String) {
        activeUrl = WebChapterIndex.normalizeUrl(url) ?: url
        auto.setPageUrl(url)
        restoreChapter(url)
    }

    fun onPageTitle(title: String) {
        _state.value = _state.value.copy(pageTitle = title)
        val url = activeUrl
        if (url.isBlank()) return
        if (!WebChapterIndex.looksLikeChapter(url) && chapterStore.load(url) == null) return
        val identity = ChapterNaming.from(url, title)
        auto.setChapterInfo(
            title = identity.chapterTitle.ifBlank { identity.series },
            series = identity.series,
            chapter = identity.chapter,
        )
        chapterStore.touch(
            url = url,
            title = identity.chapterTitle.ifBlank { identity.series },
            series = identity.series,
            chapter = identity.chapter,
            total = _state.value.totalImages,
            variant = settings.translationVariant(),
            read = true,
        )
    }

    /** Where the reader should start when the screen was opened without a chapter. */
    fun lastSessionUrl(): String? = chapterStore.lastSessionUrl()

    /** Pixels to restore after a chapter that was read before is reloaded. */
    fun savedScroll(url: String): Int = chapterStore.load(url)?.scrollY ?: 0

    fun onScroll(position: Int) {
        lastScrollY = position.coerceAtLeast(0)
    }

    /** Promotes the strip under the viewport ahead of pages that were queued earlier. */
    fun focusImage(src: String?) {
        val usable = src?.trim().orEmpty()
        auto.focusImages(if (usable.startsWith("http")) listOf(usable) else emptyList())
    }

    /** Saves the reading position before the WebView navigates away or the reader closes. */
    fun persistProgress(scrollY: Int = lastScrollY) {
        val url = activeUrl
        if (url.isBlank()) return
        val record = chapterStore.load(url) ?: return
        if (record.pages.isEmpty()) return
        chapterStore.saveScroll(url, scrollY)
        val identity = ChapterNaming.from(url, _state.value.pageTitle)
        chapterStore.touch(
            url = url,
            title = _state.value.pageTitle,
            series = identity.series,
            chapter = identity.chapter,
            total = maxOf(record.total, _state.value.totalImages),
            variant = record.variant.ifBlank { settings.translationVariant() },
            read = true,
        )
    }

    /** Puts a chapter's saved translation back into the draft, so export keeps working. */
    private fun restoreChapter(url: String) {
        val record = chapterStore.load(url) ?: return
        val pages = chapterStore.allPages(url)
        if (pages.isEmpty()) return
        val files = pages.mapNotNull { page ->
            chapterStore.pageFile(page.token)?.let { DraftPage(page.index, it) }
        }
        if (files.isEmpty()) return
        draftStore.reset()
        draftStore.seed(files)
        draftWriteFailures.set(0)
        _state.update { current ->
            current.copy(
                translatedCount = files.size,
                totalImages = maxOf(current.totalImages, record.total, files.size),
                draftPageCount = files.size,
                exportReady = true,
                message = "Đã khôi phục ${files.size} ảnh đã dịch của chương này",
            )
        }
    }

    /**
     * The mapping the page's script needs so the strips it already has on disk are swapped in
     * while the document is still parsing, before the first translation round trip.
     */
    fun primeScript(url: String): String? {
        val pages = chapterStore.allPages(url)
        if (pages.isEmpty()) return null
        val map = LinkedHashMap<String, String>()
        pages.forEach { page ->
            val local = "https://${AutoTranslateCoordinator.LOCAL_HOST}/page/${page.token}"
            map[page.src] = local
            // A CDN may re-sign its links with a new query between visits; the path is the
            // image's identity, so priming it too keeps a restored chapter from reloading.
            val path = autoSourceKey(page.src)
            if (path != page.src) map[path] = local
        }
        return AutoTranslateScript.primeScript(map)
    }

    /** Chooses the next chapter from the links the page carries. */
    fun onPageLinks(raw: String, pageUrl: String) {
        if (!_state.value.prefetchEnabled) return
        val links = runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val url = item.optString("u")
                if (url.isBlank()) {
                    null
                } else {
                    WebChapterIndex.ChapterLink(
                        url = url,
                        text = item.optString("t"),
                        rel = item.optString("r"),
                        classes = item.optString("c"),
                        id = item.optString("i"),
                    )
                }
            }
        }.getOrDefault(emptyList())
        if (links.isEmpty()) return
        val next = WebChapterIndex.pickNextChapter(pageUrl, links) ?: return
        val normalized = WebChapterIndex.normalizeUrl(next.url) ?: return
        if (normalized == WebChapterIndex.normalizeUrl(pageUrl)) return
        val variant = settings.translationVariant()
        val existing = chapterStore.load(normalized)
        if (existing != null && existing.variant == variant && existing.pages.isNotEmpty() &&
            (existing.total <= 0 || existing.pages.size >= existing.total)
        ) {
            return
        }
        val sameSeries = WebChapterIndex.seriesKey(normalized) == WebChapterIndex.seriesKey(pageUrl)
        val title = next.text.trim().take(80)
            .ifBlank { ChapterNaming.from(normalized).displayName }
        _state.update { current ->
            if (current.nextChapter?.url == normalized) current
            else current.copy(nextChapter = NextChapterSuggestion(normalized, title, sameSeries))
        }
    }

    fun dismissNextChapter() {
        _state.update { it.copy(nextChapter = null) }
    }

    /** Translates the suggested chapter in the background; it opens from disk afterwards. */
    fun acceptNextChapter() {
        val suggestion = _state.value.nextChapter ?: return
        if (_state.value.nextChapterBusy) return
        prefetchJob?.cancel()
        _state.update {
            it.copy(
                nextChapter = null,
                nextChapterBusy = true,
                prefetch = ChapterPrefetchState(suggestion.url, suggestion.title, 0, 0, true),
            )
        }
        prefetchJob = viewModelScope.launch {
            val identity = ChapterNaming.from(suggestion.url, suggestion.title)
            try {
                val report = auto.prefetchChapter(
                    chapterUrl = suggestion.url,
                    title = suggestion.title,
                    series = identity.series,
                    chapter = identity.chapter,
                    variant = settings.translationVariant(),
                ) { done, total ->
                    _state.update { current ->
                        current.copy(
                            prefetch = ChapterPrefetchState(
                                suggestion.url,
                                suggestion.title,
                                done,
                                total,
                                running = true,
                            ),
                        )
                    }
                }
                _state.update { current ->
                    current.copy(
                        nextChapterBusy = false,
                        prefetch = ChapterPrefetchState(
                            suggestion.url,
                            suggestion.title,
                            report.stored + report.failed,
                            report.total,
                            running = false,
                            failed = report.failed > 0 || report.total == 0,
                        ),
                        message = when {
                            report.total == 0 -> "Không tìm thấy ảnh của chương tiếp theo"
                            report.failed > 0 ->
                                "Đã dịch trước ${report.stored}/${report.total} ảnh, " +
                                    "${report.failed} ảnh sẽ dịch lại khi mở chương"
                            else -> "Đã dịch trước chương tiếp theo, mở là đọc ngay"
                        },
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { current ->
                    current.copy(
                        nextChapterBusy = false,
                        prefetch = ChapterPrefetchState(
                            suggestion.url,
                            suggestion.title,
                            0,
                            0,
                            running = false,
                            failed = true,
                        ),
                        message = "Không dịch trước được: ${error.message ?: error.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    /** Clipboard-friendly state of the current chapter, for a bug report. */
    fun diagnosticsText(): String = auto.diagnosticsText()

    fun setPrefetchEnabled(enabled: Boolean) {
        _state.update { it.copy(prefetchEnabled = enabled, nextChapter = null) }
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(webPrefetchNextChapter = enabled) }
        }
    }

    override fun onCleared() {
        persistProgress(lastScrollY)
        super.onCleared()
    }

    /** The identity the export sheet starts with; the user can edit every field before writing. */
    fun suggestedIdentity(): com.manhwatranslate.core.export.ChapterIdentity =
        ChapterNaming.from(_state.value.url, _state.value.pageTitle)

    fun exportChapter(options: ChapterExportOptions) {
        if (_state.value.exporting) return
        _state.value = _state.value.copy(exporting = true, message = "Đang chuẩn bị ZIP…")
        viewModelScope.launch {
            var snapshot: DraftSnapshot? = null
            try {
                // Building the export's hard-linked snapshot belongs on IO, not on the main
                // thread that delivered the export tap.
                snapshot = withContext(Dispatchers.IO) { draftStore.snapshot() }
                val prepared = snapshot
                if (prepared.pages.isEmpty()) {
                    _state.value = _state.value.copy(
                        exporting = false,
                        message = if (prepared.failed > 0) {
                            "Không sao chép được trang nào để xuất ZIP"
                        } else {
                            "Chưa có trang dịch nào để xuất ZIP"
                        },
                    )
                    return@launch
                }
                _state.value = _state.value.copy(message = "Đang xuất ZIP…")
                val result = exporter.export(
                    pages = prepared.pages,
                    options = options.copy(saveProject = options.saveProject || options.openInEditor),
                    settings = settings,
                )
                val suffix = buildString {
                    val skipped = result.skipped + prepared.failed
                    if (skipped > 0) append(", bỏ qua $skipped trang lỗi")
                }
                val projectNote = when {
                    result.projectSaved > 0 && result.projectFailed == 0 ->
                        ", đã lưu ${result.projectSaved} trang vào dự án"
                    result.projectSaved > 0 ->
                        ", đã lưu ${result.projectSaved} trang dự án, ${result.projectFailed} trang lỗi dự án"
                    result.projectError != null ->
                        ", không lưu được dự án: ${result.projectError}"
                    else -> ""
                }
                _state.value = _state.value.copy(
                    exporting = false,
                    message = "Đã xuất ${result.pageCount} trang: ${result.file.name}$suffix$projectNote",
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, result.uri)
                    clipData = ClipData.newRawUri("chapter", result.uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                _events.emit(WebReaderEvent.Share(intent))
                if (options.openInEditor) {
                    result.firstProjectPageId?.let { _events.emit(WebReaderEvent.OpenEditor(it)) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.value = _state.value.copy(
                    exporting = false,
                    message = "Không xuất được ZIP: ${error.message}",
                )
            } finally {
                snapshot?.let { draftStore.discard(it) }
            }
        }
    }

    /**
     * Queues the images the reader found on the page; the new engine reports back as they finish.
     * A scan that runs while the chapter is still being translated only adds to the batch — the
     * counters come from the engine, so the bar keeps moving instead of restarting.
     */
    fun translatePageImages(images: List<AutoPageImage>, pageUrl: String, focus: Boolean = false) {
        if (images.isEmpty()) {
            if (!_state.value.translating && _state.value.totalImages == 0) {
                _state.value = _state.value.copy(
                    message = "Không tìm thấy ảnh truyện nào trên trang này",
                )
            }
            return
        }
        auto.setPageUrl(pageUrl)
        if (focus) auto.prioritize(images.filter { it.visible }.map { it.src })
        _state.value = _state.value.copy(
            translating = true,
            phase = WebReaderPhase.TRANSLATING,
        )
        auto.translate(images)
    }

    fun toggleAdBlock() {
        val enabled = !_state.value.adBlockEnabled
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(webBlockAds = enabled) }
        }
        _state.update { current ->
            rebuildPolicy(current.copy(adBlockEnabled = enabled, clearSignal = current.clearSignal + 1))
        }
    }

    fun clearTranslatedPages() {
        auto.clear()
        draftStore.reset()
        draftWriteFailures.set(0)
        draftGeneration.incrementAndGet()
        synchronized(draftLock) {
            draftJobs.forEach { it.cancel() }
            draftJobs.clear()
        }
        _state.value = _state.value.copy(
            translatedCount = 0,
            totalImages = 0,
            failedCount = 0,
            elapsedSeconds = 0,
            timing = "",
            activity = "",
            details = emptyList(),
            draftPageCount = 0,
            exportReady = false,
            exporting = false,
            translating = false,
            phase = WebReaderPhase.IDLE,
            clearSignal = _state.value.clearSignal + 1,
        )
    }

    fun toggleBlockerSource(id: String) {
        val current = _state.value.blockerSources
        val next = if (id in current) current - id else current + id
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(webBlockerSources = next) }
        }
        container.adBlocker.setEnabledSources(next)
        _state.value = _state.value.copy(blockerSources = next)
    }

    fun setAutoTranslate(enabled: Boolean) {
        val current = _state.value
        val skills = if (enabled && AutoSkill.PAGE_SCAN !in current.enabledAutoSkills) {
            current.enabledAutoSkills + AutoSkill.PAGE_SCAN
        } else {
            current.enabledAutoSkills
        }
        _state.update { rebuildPolicy(it.copy(autoTranslate = enabled, enabledAutoSkills = skills)) }
        viewModelScope.launch {
            container.settingsRepository.update {
                it.copy(
                    webAutoTranslate = enabled,
                    webAutoSkills = skills.map { skill -> skill.name }.toSet(),
                )
            }
        }
    }

    fun setReaderMode(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.update { it.copy(webReaderMode = enabled) } }
        _state.update { current -> rebuildPolicy(current.copy(readerMode = enabled)) }
    }

    fun toggleAutoSkill(skill: AutoSkill) {
        val current = _state.value
        val next = if (skill in current.enabledAutoSkills) {
            current.enabledAutoSkills - skill
        } else {
            current.enabledAutoSkills + skill
        }
        _state.value = rebuildPolicy(current.copy(enabledAutoSkills = next))
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(webAutoSkills = next.map { skill -> skill.name }.toSet()) }
        }
    }

    fun enableAllAutoSkills() {
        _state.update { current ->
            rebuildPolicy(
                current.copy(
                    autoTranslate = true,
                    enabledAutoSkills = AutoSkill.entries.toSet(),
                ),
            )
        }
        viewModelScope.launch {
            container.settingsRepository.update {
                it.copy(
                    webAutoTranslate = true,
                    webAutoSkills = AutoSkill.entries.map { skill -> skill.name }.toSet(),
                )
            }
        }
    }

    /** The page-side config the rewritten scanner runs with. */
    fun autoConfig(): AutoTranslateConfig = AutoTranslateConfig()

    private fun resolveAutoSkills(names: Set<String>): Set<AutoSkill> {
        val matched = names.mapNotNull { name -> AutoSkill.entries.firstOrNull { it.name == name } }.toSet()
        return if (matched.isEmpty() && names.isNotEmpty()) AutoSkill.entries.toSet() else matched
    }

    private fun AutoPhase.toReaderPhase(): WebReaderPhase = when (this) {
        AutoPhase.IDLE -> WebReaderPhase.IDLE
        AutoPhase.LOADING -> WebReaderPhase.LOADING
        AutoPhase.SCANNING -> WebReaderPhase.SCANNING
        AutoPhase.TRANSLATING -> WebReaderPhase.TRANSLATING
        AutoPhase.PAUSED -> WebReaderPhase.PAUSED
        AutoPhase.FINISHED -> WebReaderPhase.FINISHED
        AutoPhase.FAILED -> WebReaderPhase.FAILED
    }

    private fun rebuildPolicy(state: WebReaderUiState): WebReaderUiState {
        val policy = AutoCatalog.buildPolicy(
            autoTranslateEnabled = state.autoTranslate,
            adBlockEnabled = state.adBlockEnabled,
            readerModeEnabled = state.readerMode,
            enabledSkills = state.enabledAutoSkills,
            memoryPressureMode = state.memoryPressureActive,
            rateLimitDetected = state.rateLimitShieldActive,
            preferredMaxPixels = settings.maxPagePixels,
        )
        return state.copy(
            autoPolicy = policy,
            skillSummaries = AutoCatalog.summarizeSkills(policy),
        )
    }

    fun setDesktopMode(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.update { it.copy(webDesktopMode = enabled) } }
        _state.value = _state.value.copy(desktopMode = enabled)
    }

    fun setKeepAwake(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.update { it.copy(webKeepAwake = enabled) } }
        _state.value = _state.value.copy(keepAwake = enabled)
    }

    fun clearCookies() {
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
        android.webkit.CookieManager.getInstance().flush()
        showMessage("Đã xoá cookie của trang")
    }

    fun clearTranslated() {
        clearTranslatedPages()
        showMessage("Đã xoá bản dịch đã lưu trong phiên này")
    }

    fun showMessage(text: String) {
        _state.value = _state.value.copy(message = text)
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }
}
