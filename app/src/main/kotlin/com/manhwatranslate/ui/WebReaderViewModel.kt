package com.manhwatranslate.ui

import android.app.Application
import android.content.ClipData
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.manhwatranslate.core.export.ChapterNaming
import com.manhwatranslate.core.model.TranslationProviderType
import com.manhwatranslate.core.web.WebAutoExecutionPolicy
import com.manhwatranslate.core.web.WebAutoSkill
import com.manhwatranslate.core.web.WebAutoSkillSummary
import com.manhwatranslate.core.web.WebAutoTools
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.di.AppContainer
import com.manhwatranslate.export.ChapterExportOptions
import com.manhwatranslate.export.ChapterDraftStore
import com.manhwatranslate.export.DraftSnapshot
import com.manhwatranslate.export.ChapterZipExporter
import com.manhwatranslate.web.PageImage
import com.manhwatranslate.web.WebImageBridge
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

data class WebReaderUiState(
    val url: String = "",
    val loading: Boolean = false,
    val progress: Int = 0,
    val adBlockEnabled: Boolean = true,
    val blockerSources: Set<String> = emptySet(),
    val blockerCounts: Map<String, Int> = emptyMap(),
    val blockerReady: Boolean = false,
    val autoTranslate: Boolean = true,
    /** Reader-only backend; null means it follows the app-wide setting. */
    val webProvider: TranslationProviderType? = null,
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
    val enabledAutoSkills: Set<WebAutoSkill> = WebAutoSkill.entries.toSet(),
    val memoryPressureActive: Boolean = false,
    val rateLimitShieldActive: Boolean = false,
    val autoPolicy: WebAutoExecutionPolicy = WebAutoTools.buildPolicy(),
    val skillSummaries: List<WebAutoSkillSummary> = WebAutoTools.summarizeSkills(autoPolicy),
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

    /**
     * The settings the image bridge runs with: the reader's own backend on top of the app-wide
     * ones, so a chapter can be translated by the AI model while the editor keeps the free source.
     */
    private var bridgeSettings: AppSettings = AppSettings()

    /** Set by the screen so the bridge can push a translated page back into the WebView. */
    var onApplyImage: ((index: Int, url: String) -> Unit)? = null

    /** Set by the screen so a page that failed to translate is offered again on the next press. */
    var onApplyFailed: ((index: Int) -> Unit)? = null

    val bridge: WebImageBridge = WebImageBridge(
        scope = viewModelScope,
        imageStore = container.imageStore,
        engine = container.engine,
        settingsProvider = { bridgeSettings },
        policyProvider = { processingPolicy(_state.value) },
        onFeedback = { oom, rateLimited -> recordSkillFeedback(oom, rateLimited) },
        onActivity = { text -> _state.update { it.copy(activity = text) } },
        onTranslated = { index, token, session, bytes ->
            val url = "https://${WebImageBridge.LOCAL_HOST}/page/$token"
            if (this@WebReaderViewModel.bridge.isCurrentSession(session)) {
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
                // A navigation can clear the cache between the bridge's main-thread hop and this
                // callback. Applying a token that no longer resolves would put a broken image
                // over the next chapter; only apply results still in this session.
                onApplyImage?.invoke(index, url)
            }
        },
        onFailed = { index, reason ->
            if (index < 0) {
                _state.update { it.copy(message = reason) }
            } else {
                // The bridge fails a page on a worker thread, and the WebView only accepts a
                // script call on the main one.
                viewModelScope.launch { onApplyFailed?.invoke(index) }
                _state.update { current ->
                    current.copy(failedCount = current.failedCount + 1)
                }
            }
        },
        onProgress = { done, total ->
            _state.update { current ->
                val finished = total > 0 && done >= total
                current.copy(
                    translatedCount = done,
                    totalImages = maxOf(total, current.totalImages).coerceAtLeast(done),
                    translating = total > 0 && !finished,
                )
            }
        },
        cacheDir = File(application.cacheDir, "web-page-cache"),
        onFinished = { report ->
            val jobs = synchronized(draftLock) { draftJobs.toList() }
            viewModelScope.launch {
                jobs.joinAll()
                val pages = draftStore.pages().size
                val draftFailures = draftWriteFailures.get()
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
                        details = report.details,
                        draftPageCount = pages,
                        exportReady = pages > 0,
                        message = buildString {
                            append(base)
                            if (pages > 0) append(" · sẵn sàng xuất ZIP")
                            if (draftFailures > 0) append(" · $draftFailures trang không lưu được")
                            if (report.warnings.isNotBlank()) append(" — ").append(report.warnings)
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
                bridgeSettings = value.withWebProvider()
                // Warm the OCR clients and start any optional graph fetch while the WebView is
                // still loading the page, instead of making the first strip pay for both.
                viewModelScope.launch(Dispatchers.Default) { container.engine.prepare(value) }
                container.adBlocker.setEnabledSources(value.webBlockerSources)
                _state.update { current ->
                    rebuildPolicy(
                        current.copy(
                            autoTranslate = value.webAutoTranslate,
                            webProvider = value.webProvider,
                            adBlockEnabled = value.webBlockAds,
                            blockerSources = value.webBlockerSources,
                            enabledAutoSkills = value.webAutoSkills
                                .mapNotNull { name -> WebAutoSkill.entries.firstOrNull { it.name == name } }
                                .toSet(),
                            readerMode = value.webReaderMode,
                            desktopMode = value.webDesktopMode,
                            keepAwake = value.webKeepAwake,
                        ),
                    )
                }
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
        bridge.clear()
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
        _state.value = _state.value.copy(loading = false)
    }

    fun onPageUrl(url: String) {
        bridge.setPageUrl(url)
    }

    fun onPageTitle(title: String) {
        _state.value = _state.value.copy(pageTitle = title)
        // The chapter's title names the series for the prompt, so a model weighs a fantasy
        // isekai's honorifics differently from a modern office romance.
        bridge.setChapterTitle(title)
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
     * Queues the images the reader found on the page; the bridge reports back as they finish.
     * A scan that runs while the chapter is still being translated only adds to the batch — the
     * counters come from the bridge, so the bar keeps moving instead of restarting.
     */
    fun translatePageImages(images: List<PageImage>, pageUrl: String) {
        if (images.isEmpty()) {
            if (!_state.value.translating && _state.value.totalImages == 0) {
                _state.value = _state.value.copy(
                    message = "Không tìm thấy ảnh truyện nào trên trang này",
                )
            }
            return
        }
        bridge.setPageUrl(pageUrl)
        _state.value = _state.value.copy(translating = true)
        bridge.translate(images)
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
        bridge.clear()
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
        val skills = if (enabled && WebAutoSkill.DOM_HARVEST_SYNC !in current.enabledAutoSkills) {
            current.enabledAutoSkills + WebAutoSkill.DOM_HARVEST_SYNC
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

    fun toggleAutoSkill(skill: WebAutoSkill) {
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
                    enabledAutoSkills = WebAutoSkill.entries.toSet(),
                ),
            )
        }
        viewModelScope.launch {
            container.settingsRepository.update {
                it.copy(
                    webAutoTranslate = true,
                    webAutoSkills = WebAutoSkill.entries.map { skill -> skill.name }.toSet(),
                )
            }
        }
    }

    private fun recordSkillFeedback(oom: Boolean, rateLimited: Boolean) {
        if (!oom && !rateLimited) return
        _state.update { current ->
            rebuildPolicy(
                current.copy(
                    memoryPressureActive = current.memoryPressureActive || oom,
                    rateLimitShieldActive = current.rateLimitShieldActive || rateLimited,
                ),
            )
        }
    }

    /** The DOM flags the image bridge should run with, including when auto scan is off. */
    fun domConfigJson(): String = processingPolicy(_state.value).toDomConfigJson()

    /**
     * The policy the image bridge runs with. It keeps every enabled processing skill even when the
     * automatic scanner is off, so pressing "Dịch ảnh" still gets native slicing, hotlink retries
     * and the chapter-script lock instead of degrading to the manual minimum.
     */
    private fun processingPolicy(state: WebReaderUiState): WebAutoExecutionPolicy =
        WebAutoTools.buildPolicy(
            autoTranslateEnabled = true,
            adBlockEnabled = state.adBlockEnabled,
            readerModeEnabled = state.readerMode,
            enabledSkills = state.enabledAutoSkills,
            memoryPressureMode = state.memoryPressureActive,
            rateLimitDetected = state.rateLimitShieldActive,
            preferredMaxPixels = settings.maxPagePixels,
        )

    private fun rebuildPolicy(state: WebReaderUiState): WebReaderUiState {
        val policy = WebAutoTools.buildPolicy(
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
            skillSummaries = WebAutoTools.summarizeSkills(policy),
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

    /** Picks the backend the reader translates with; null follows the app-wide setting. */
    fun setWebProvider(provider: TranslationProviderType?) {
        _state.update { it.copy(webProvider = provider) }
        bridgeSettings = settings.copy(webProvider = provider).withWebProvider()
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(webProvider = provider) }
        }
    }

    private fun AppSettings.withWebProvider(): AppSettings =
        webProvider?.let { copy(provider = it) } ?: this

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
