package com.manhwatranslate.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.manhwatranslate.core.model.PipelineProgress
import com.manhwatranslate.core.pipeline.PipelineStageTimer
import com.manhwatranslate.core.model.PipelineStage
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.data.PageGroup
import com.manhwatranslate.data.SavedPage
import com.manhwatranslate.data.WebChapterRecord
import com.manhwatranslate.data.WebChapterStore
import com.manhwatranslate.di.AppContainer
import com.manhwatranslate.pipeline.TranslationWarnings
import com.manhwatranslate.translate.TranslationException
import com.manhwatranslate.web.WebCoverFetcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class ProcessingState(
    val title: String,
    val pageIndex: Int,
    val pageCount: Int,
    val stage: String,
    val progress: Float,
)

data class HomeUiState(
    val settings: AppSettings = AppSettings(),
    val pages: List<SavedPage> = emptyList(),
    val groups: List<PageGroup> = emptyList(),
    /** Web chapters the reader translated, newest first. */
    val webHistory: List<WebChapterRecord> = emptyList(),
    val processing: ProcessingState? = null,
)

sealed interface HomeEvent {
    data class OpenPage(val pageId: String) : HomeEvent
    data class Message(val text: String) : HomeEvent
}

/**
 * Hands each import a token and takes it back when the user cancels.
 *
 * Cancelling a coroutine is not enough on its own: the save that is already running keeps going
 * until it returns, and the old code let it report "lỗi xử lý ảnh" for every remaining image and
 * then open the page it had saved. A run only touches the dialog and the navigation while its
 * token is still the current one.
 */
internal class ImportRuns {
    private var current = 0

    fun begin(): Int = ++current

    fun cancel() {
        current++
    }

    fun owns(token: Int): Boolean = token == current
}

class HomeViewModel(
    application: Application,
    private val container: AppContainer,
) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<HomeEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<HomeEvent> = _events.asSharedFlow()

    private var job: Job? = null
    private val coverFetcher = WebCoverFetcher(container.webChapterStore)
    private val coverAttempts = ConcurrentHashMap.newKeySet<String>()

    /**
     * Which import is allowed to write the dialog state.
     *
     * A cancelled job can still be inside a save that does not answer cancellation until it
     * returns, so it must not close the dialog of the run that replaced it or open a page nobody
     * asked for any more.
     */
    private val runs = ImportRuns()

    init {
        viewModelScope.launch {
            container.settingsRepository.settings.collectLatest { settings ->
                _state.value = _state.value.copy(settings = settings)
            }
        }
        viewModelScope.launch {
            container.projectStore.pages.collectLatest { pages ->
                _state.value = _state.value.copy(pages = pages)
            }
        }
        viewModelScope.launch {
            container.projectStore.groups.collectLatest { groups ->
                _state.value = _state.value.copy(groups = groups)
            }
        }
        viewModelScope.launch {
            container.webChapterStore.historyFlow.collectLatest { history ->
                _state.value = _state.value.copy(webHistory = history)
                history.forEach { record ->
                    val hasCover = record.cover.isNotBlank() &&
                        WebChapterStore.coverFile(getApplication<Application>(), record) != null
                    if (!hasCover && record.pages.isNotEmpty() && coverAttempts.add(record.key)) {
                        viewModelScope.launch(Dispatchers.IO) {
                            val saved = runCatching { coverFetcher.fetch(record.url) }.getOrDefault(false)
                            if (!saved) coverAttempts.remove(record.key)
                        }
                    }
                }
            }
        }
    }

    fun deleteWebChapter(url: String) {
        viewModelScope.launch(Dispatchers.IO) { container.webChapterStore.delete(url) }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { container.settingsRepository.update(transform) }
    }

    fun translate(uris: List<Uri>, intoGroupId: String? = null) {
        if (uris.isEmpty()) return
        if (job?.isActive == true) {
            _events.tryEmit(HomeEvent.Message("Đang dịch trang khác, vui lòng đợi"))
            return
        }
        val token = runs.begin()
        job = viewModelScope.launch {
            var firstPageId: String? = null
            try {
                val settings = container.settingsRepository.current()
                if (settings.provider.requiresApiKey && container.secretsStore.apiKey(settings.provider).isBlank()) {
                    _events.tryEmit(
                        HomeEvent.Message("Chưa nhập API key cho ${settings.provider.label}. Vào Cài đặt để thêm hoặc chọn dịch trên máy."),
                    )
                    return@launch
                }
                // One image is a loose page the library shows on its own; a batch is a group with a
                // name. Adding images to an open group keeps its name and appends after its last page.
                val loose = intoGroupId == null && uris.size == 1
                val groupId = intoGroupId ?: if (loose) "" else UUID.randomUUID().toString()
                val alreadyInGroup = intoGroupId?.let { id ->
                    container.projectStore.pages.value.count { it.groupId == id }
                } ?: 0
                // Every save can prune, and only the last save's summary reaches the user, so the
                // count has to be carried across the whole import.
                var prunedTotal = 0
                val total = uris.size
                for ((index, uri) in uris.withIndex()) {
                    val title = displayName(uri)
                    updateProgress(
                        ProcessingState(title, index + 1, total, "Đang đọc ảnh", 0f + index.toFloat() / total),
                    )
                    try {
                        val source = container.imageStore.import(uri, settings.maxPagePixels)
                        val stageTimer = PipelineStageTimer()
                        val result = withContext(Dispatchers.Default) {
                            container.engine.processPage(source, settings) { progress ->
                                stageTimer.onProgress(progress.stage)
                                updateProgress(progress.toProcessing(title, index, total))
                            }
                        }
                        stageTimer.finish()
                        val page = container.projectStore.save(
                            source = source,
                            cleaned = result.cleanedImage,
                            regions = result.regions,
                            translations = result.translations,
                            settings = settings,
                            title = title,
                            groupId = groupId,
                            pageIndex = if (loose) 0 else alreadyInGroup + index,
                            pageCount = if (loose) 1 else alreadyInGroup + total,
                            durationMs = result.elapsedMillis,
                            warnings = result.warnings,
                            skippedCount = result.skipped.size,
                        )
                        if (firstPageId == null) firstPageId = page.id
                        prunedTotal += container.projectStore.lastPrunedCount
                        val summary = buildSummary(result.regions.size, result.translations, result.warnings, result.skipped.size)
                            .let { line -> stageTimer.summaryLine().takeIf { it.isNotBlank() }?.let { "$line\n⏱ $it" } ?: line }
                            .let { line ->
                                // Say it: the library drops its oldest pages past its limit, and a page
                                // that vanished overnight is indistinguishable from one that broke.
                                if (prunedTotal > 0) {
                                    "$line\nĐã dọn $prunedTotal trang cũ nhất để giữ thư viện trong 120 trang"
                                } else {
                                    line
                                }
                            }
                        if (index == total - 1) _events.tryEmit(HomeEvent.Message(summary))
                    } catch (error: CancellationException) {
                        // Cancelling the dialog must not be reported as a page that failed.
                        throw error
                    } catch (error: OutOfMemoryError) {
                        _events.tryEmit(
                            HomeEvent.Message("Ảnh quá lớn cho bộ nhớ máy. Hãy giảm chất lượng ảnh trong Cài đặt."),
                        )
                        break
                    } catch (error: TranslationException) {
                        _events.tryEmit(HomeEvent.Message(error.message ?: "Dịch thất bại"))
                    } catch (error: Exception) {
                        _events.tryEmit(HomeEvent.Message("Lỗi xử lý ảnh: ${error.message ?: error.javaClass.simpleName}"))
                    }
                }
                if (intoGroupId != null) container.projectStore.reindexGroups()
            } finally {
                // A cancel already cleared the dialog and pinned its own token; only the run that
                // still owns the state may close it and open the page it saved.
                if (runs.owns(token)) {
                    _state.value = _state.value.copy(processing = null)
                    if (intoGroupId == null) firstPageId?.let { _events.tryEmit(HomeEvent.OpenPage(it)) }
                }
            }
        }
    }

    fun cancel() {
        // Move the token first: the cancelled coroutine resumes inside try/finally and must see
        // that it no longer owns the dialog before it can report or navigate anything.
        runs.cancel()
        job?.cancel()
        job = null
        _state.value = _state.value.copy(processing = null)
    }

    fun deletePage(pageId: String) {
        viewModelScope.launch {
            container.projectStore.delete(pageId)
            _events.tryEmit(HomeEvent.Message("Đã xoá trang"))
        }
    }

    fun deleteGroup(groupId: String) {
        viewModelScope.launch { container.projectStore.deleteGroup(groupId) }
    }

    fun deletePages(pageIds: Collection<String>) {
        if (pageIds.isEmpty()) return
        viewModelScope.launch {
            container.projectStore.deletePages(pageIds)
            _events.tryEmit(HomeEvent.Message("Đã xoá ${pageIds.size} ảnh"))
        }
    }

    fun deleteGroups(groupIds: Collection<String>) {
        if (groupIds.isEmpty()) return
        viewModelScope.launch {
            groupIds.forEach { container.projectStore.deleteGroup(it) }
            _events.tryEmit(HomeEvent.Message("Đã xoá ${groupIds.size} nhóm"))
        }
    }

    fun renameGroup(groupId: String, title: String) {
        viewModelScope.launch { container.projectStore.renameGroup(groupId, title) }
    }

    fun mergeGroups(sourceGroupId: String, targetGroupId: String) {
        if (sourceGroupId == targetGroupId) return
        viewModelScope.launch {
            container.projectStore.mergeGroups(sourceGroupId, targetGroupId)
            _events.tryEmit(HomeEvent.Message("Đã gộp nhóm"))
        }
    }

    fun movePagesToGroup(pageIds: Collection<String>, targetGroupId: String) {
        if (pageIds.isEmpty()) return
        viewModelScope.launch {
            container.projectStore.movePages(pageIds, targetGroupId)
            _events.tryEmit(HomeEvent.Message("Đã chuyển ${pageIds.size} ảnh"))
        }
    }

    /** Puts the chosen loose images (or pages) into one new named group. */
    fun groupPages(pageIds: Collection<String>, title: String) {
        if (pageIds.isEmpty()) return
        viewModelScope.launch {
            val groupId = UUID.randomUUID().toString()
            container.projectStore.movePages(pageIds, groupId)
            container.projectStore.renameGroup(groupId, title)
            _events.tryEmit(HomeEvent.Message("Đã tạo nhóm ${pageIds.size} ảnh"))
        }
    }

    fun detachPages(pageIds: Collection<String>) {
        if (pageIds.isEmpty()) return
        viewModelScope.launch {
            container.projectStore.detachPages(pageIds)
            _events.tryEmit(HomeEvent.Message("Đã tách ${pageIds.size} ảnh ra khỏi nhóm"))
        }
    }

    fun movePagesToNewGroup(pageIds: Collection<String>, title: String) {
        if (pageIds.isEmpty()) return
        viewModelScope.launch {
            val groupId = UUID.randomUUID().toString()
            container.projectStore.movePages(pageIds, groupId)
            container.projectStore.renameGroup(groupId, title)
            _events.tryEmit(HomeEvent.Message("Đã tạo nhóm mới"))
        }
    }

    private fun updateProgress(processing: ProcessingState) {
        _state.value = _state.value.copy(processing = processing)
    }

    private fun PipelineProgress.toProcessing(title: String, index: Int, total: Int) = ProcessingState(
        title = title,
        pageIndex = index + 1,
        pageCount = total,
        stage = message.ifBlank { stageLabel(stage) },
        progress = (index + fraction) / total.toFloat(),
    )

    private fun stageLabel(stage: PipelineStage): String = when (stage) {
        PipelineStage.PREPARING -> "Chuẩn bị"
        PipelineStage.DETECTING -> "Nhận diện chữ"
        PipelineStage.ERASING -> "Xoá chữ gốc"
        PipelineStage.TRANSLATING -> "Đang dịch"
        PipelineStage.RENDERING -> "Vẽ bản dịch"
        PipelineStage.DONE -> "Hoàn tất"
        PipelineStage.FAILED -> "Lỗi"
    }

    private fun buildSummary(
        regionCount: Int,
        translations: List<com.manhwatranslate.core.model.RegionTranslation>,
        warnings: List<String>,
        skippedCount: Int,
    ): String {
        val failed = translations.count { it.status == com.manhwatranslate.core.model.TranslationStatus.FAILED }
        val suffix = if (skippedCount > 0) " · bỏ qua $skippedCount vùng SFX" else ""
        val recognizerFailure = warnings.firstOrNull {
            it.startsWith("Nhận diện chữ thất bại") || it.startsWith("Máy đọc chữ bên ngoài lỗi")
        }
        // Per-region erase diagnostics are kept in the page record for later inspection, but a page
        // that translated fine should still say so instead of headlining a mask measurement.
        val headline = warnings.firstOrNull { !TranslationWarnings.isQualityDiagnostic(it) }
        return when {
            regionCount == 0 && recognizerFailure != null -> recognizerFailure
            regionCount == 0 -> "Không tìm thấy lời thoại trên ảnh$suffix"
            failed > 0 -> "Đã dịch $regionCount vùng, $failed vùng giữ nguyên do lỗi dịch$suffix"
            headline != null && headline.startsWith("Bỏ qua") -> "Đã dịch $regionCount vùng$suffix"
            headline != null -> headline
            else -> "Đã dịch $regionCount vùng chữ$suffix"
        }
    }

    private suspend fun displayName(uri: Uri): String = withContext(Dispatchers.IO) {
        runCatching {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: "Manhwa"
    }
}
