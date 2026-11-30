package com.manhwatranslate.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.manhwatranslate.core.edit.CanvasRetouch
import com.manhwatranslate.core.edit.EditorHistory
import com.manhwatranslate.core.edit.EditorStep
import com.manhwatranslate.core.edit.EditorTool
import com.manhwatranslate.core.edit.ImagePatch
import com.manhwatranslate.core.edit.PointF2
import com.manhwatranslate.core.edit.TextEditOperations
import com.manhwatranslate.core.edit.ToolCategory
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.ManhwaFonts
import com.manhwatranslate.core.layout.TextAlignment
import com.manhwatranslate.core.model.RegionStyleOverride
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.data.PageImage
import com.manhwatranslate.data.SavedPage
import com.manhwatranslate.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class EyedropperTarget(val label: String) {
    TEXT_COLOR("Màu chữ"),
    STROKE_COLOR("Màu viền"),
    BRUSH_COLOR("Màu cọ vẽ"),
    BUBBLE_BG("Màu nền chữ"),
}

data class EditorUiState(
    val loading: Boolean = true,
    val page: SavedPage? = null,
    val groupPages: List<SavedPage> = emptyList(),
    val image: ImageBitmap? = null,
    val imageVersion: Int = 0,
    val showOriginal: Boolean = false,
    val showBoxes: Boolean = true,
    val showGrid: Boolean = false,
    val selectedRegionId: Int? = null,
    val editingText: String = "",
    val busy: Boolean = false,
    val busyLabel: String = "",
    val message: String? = null,
    /** The face the current settings put on the page, named in the header. */
    val faceLabel: String = "",
    val activeCategory: ToolCategory = ToolCategory.TEXT,
    val activeTool: EditorTool = EditorTool.SELECT_MOVE,
    val showAllToolsSheet: Boolean = false,
    val showFindReplaceDialog: Boolean = false,
    val findQuery: String = "",
    val replaceQuery: String = "",
    val findIgnoreCase: Boolean = true,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val hasCopiedStyle: Boolean = false,
    val pendingMergeSourceId: Int? = null,
    val eyedropperTarget: EyedropperTarget = EyedropperTarget.TEXT_COLOR,
    val sampledColorArgb: Int = 0xFF101010.toInt(),
    val brushColorArgb: Int = 0xFFFFFFFF.toInt(),
    val brushSizePx: Float = 22f,
    val brushHardness: Float = 0.85f,
    val fillRectUseSampledPaper: Boolean = true,
    val cloneAnchor: PointF2? = null,
    val fitZoomNonce: Int = 0,
) {
    val selectedRegion: TextRegion?
        get() = page?.regions?.firstOrNull { it.id == selectedRegionId }

    val selectedOverride: RegionStyleOverride
        get() = selectedRegion?.styleOverride ?: RegionStyleOverride.Empty
}

sealed interface EditorEvent {
    data class Share(val intent: Intent) : EditorEvent
    data class Message(val text: String) : EditorEvent
    data object Closed : EditorEvent
}

class EditorViewModel(
    application: Application,
    private val container: AppContainer,
    private val pageId: String,
) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<EditorEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<EditorEvent> = _events.asSharedFlow()

    private var settings: AppSettings = AppSettings()
    private var cleaned: ArgbImage? = null
    private var source: ArgbImage? = null
    private var composed: ArgbImage? = null
    private val history = EditorHistory(maxSteps = 40)
    private var copiedStyle: RegionStyleOverride? = null

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true)
            settings = container.settingsRepository.current()
            val page = withContext(Dispatchers.IO) { container.projectStore.load(pageId) }
            if (page == null) {
                _state.value = _state.value.copy(loading = false, message = "Không tìm thấy trang")
                return@launch
            }
            val loaded = withContext(Dispatchers.IO) {
                runCatching { container.projectStore.loadImage(page, PageImage.CLEANED) }
            }
            loaded.onSuccess { cleanedImage ->
                cleaned = cleanedImage
                history.clear()
                val result = withContext(Dispatchers.Default) { composeResult(page, cleanedImage) }
                composed = result.image
                _state.value = _state.value.copy(
                    loading = false,
                    page = page,
                    faceLabel = ManhwaFonts.faceTally(result.faces.values).ifBlank { faceLabelFor(settings) },
                    groupPages = container.projectStore.groupOf(page.groupId),
                    image = result.image.toImageBitmap(),
                    imageVersion = _state.value.imageVersion + 1,
                    showOriginal = false,
                    canUndo = false,
                    canRedo = false,
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    loading = false,
                    message = "Không mở được ảnh: ${error.message}",
                )
            }
        }
    }

    private fun composeResult(page: SavedPage, cleanedImage: ArgbImage): TranslationPipeline.PageRender =
        container.engine.render(
            cleaned = cleanedImage,
            regions = page.regions,
            translations = page.translations,
            settings = settings,
        )

    private suspend fun ArgbImage.toImageBitmap(): ImageBitmap = withContext(Dispatchers.Default) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.asImageBitmap()
    }

    // ---- Tool & Viewport Selection ----

    fun selectCategory(category: ToolCategory) {
        _state.value = _state.value.copy(activeCategory = category)
    }

    fun activateTool(tool: EditorTool) {
        when (tool) {
            EditorTool.UNDO -> {
                undo()
                return
            }
            EditorTool.REDO -> {
                redo()
                return
            }
            EditorTool.DUPLICATE_REGION -> {
                duplicateSelected()
                return
            }
            EditorTool.DELETE_REGION -> {
                deleteSelected()
                return
            }
            EditorTool.MERGE_REGIONS -> {
                startOrApplyMerge()
                return
            }
            EditorTool.SPLIT_REGION -> {
                splitSelected()
                return
            }
            EditorTool.CENTER_HORIZ -> {
                centerSelectedHorizontally()
                return
            }
            EditorTool.LOCK_REGION -> {
                toggleLockSelected()
                return
            }
            EditorTool.TOGGLE_VISIBILITY -> {
                toggleVisibilitySelected()
                return
            }
            EditorTool.RETRANSLATE_AI -> {
                retranslateSelected()
                return
            }
            EditorTool.RESTORE_SOURCE_TEXT -> {
                restoreSourceText()
                return
            }
            EditorTool.CASE_UPPER -> {
                transformSelectedText { TextEditOperations.toUpperCase(it) }
                return
            }
            EditorTool.CASE_LOWER -> {
                transformSelectedText { TextEditOperations.toLowerCase(it) }
                return
            }
            EditorTool.CASE_SENTENCE -> {
                transformSelectedText { TextEditOperations.toSentenceCase(it) }
                return
            }
            EditorTool.AUTO_WRAP -> {
                toggleAutoWrapSelected()
                return
            }
            EditorTool.CLEAN_PUNCTUATION -> {
                transformSelectedText { TextEditOperations.cleanManhwaPunctuation(it) }
                return
            }
            EditorTool.FIND_REPLACE -> {
                _state.value = _state.value.copy(
                    activeCategory = tool.category,
                    activeTool = tool,
                    showFindReplaceDialog = true,
                    showAllToolsSheet = false,
                )
                return
            }
            EditorTool.AUTO_FIT_SIZE -> {
                setSelectedFontSize(null)
                return
            }
            EditorTool.BOLD -> {
                toggleBoldSelected()
                return
            }
            EditorTool.ITALIC -> {
                toggleItalicSelected()
                return
            }
            EditorTool.ALIGN_LEFT -> {
                setSelectedAlignment(TextAlignment.LEFT)
                return
            }
            EditorTool.ALIGN_CENTER -> {
                setSelectedAlignment(TextAlignment.CENTER)
                return
            }
            EditorTool.ALIGN_RIGHT -> {
                setSelectedAlignment(TextAlignment.RIGHT)
                return
            }
            EditorTool.AUTO_CONTRAST -> {
                toggleSelectedAutoContrast()
                return
            }
            EditorTool.COPY_PASTE_STYLE -> {
                copyOrPasteStyle()
                return
            }
            EditorTool.APPLY_STYLE_ALL -> {
                applySelectedStyleToAll()
                return
            }
            EditorTool.CLONE_STAMP -> {
                _state.value = _state.value.copy(
                    activeCategory = tool.category,
                    activeTool = tool,
                    showAllToolsSheet = false,
                    message = if (_state.value.cloneAnchor == null) {
                        "Chạm vào điểm mẫu trên ảnh rồi kéo tô để nhân bản"
                    } else {
                        null
                    },
                )
                return
            }
            else -> {
                _state.value = _state.value.copy(
                    activeCategory = tool.category,
                    activeTool = tool,
                    showAllToolsSheet = false,
                    pendingMergeSourceId = null,
                )
            }
        }
    }

    fun setAllToolsSheetVisible(visible: Boolean) {
        _state.value = _state.value.copy(showAllToolsSheet = visible)
    }

    fun setFindReplaceVisible(visible: Boolean) {
        _state.value = _state.value.copy(showFindReplaceDialog = visible)
    }

    fun updateFindReplaceFields(query: String? = null, replace: String? = null, ignoreCase: Boolean? = null) {
        _state.value = _state.value.copy(
            findQuery = query ?: _state.value.findQuery,
            replaceQuery = replace ?: _state.value.replaceQuery,
            findIgnoreCase = ignoreCase ?: _state.value.findIgnoreCase,
        )
    }

    fun toggleOriginal() {
        val current = _state.value
        val page = current.page ?: return
        val next = !current.showOriginal
        _state.value = current.copy(
            showOriginal = next,
            imageVersion = current.imageVersion + 1,
        )
        viewModelScope.launch {
            val bitmap = if (next) sourceImage(page)?.toImageBitmap() else composed?.toImageBitmap()
            _state.value = _state.value.copy(image = bitmap)
        }
    }

    fun toggleBoxes() {
        _state.value = _state.value.copy(showBoxes = !_state.value.showBoxes)
    }

    fun toggleGrid() {
        _state.value = _state.value.copy(showGrid = !_state.value.showGrid)
    }

    fun requestFitZoom() {
        _state.value = _state.value.copy(fitZoomNonce = _state.value.fitZoomNonce + 1)
    }

    private suspend fun sourceImage(page: SavedPage): ArgbImage? {
        source?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { container.projectStore.loadImage(page, PageImage.SOURCE) }.getOrNull()
        }?.also { source = it }
    }

    fun selectRegion(regionId: Int?) {
        val page = _state.value.page ?: return
        val mergeSourceId = _state.value.pendingMergeSourceId
        if (mergeSourceId != null && regionId != null && regionId != mergeSourceId) {
            mergeRegions(mergeSourceId, regionId)
            return
        }
        val translation = page.translations.firstOrNull { it.regionId == regionId }
        _state.value = _state.value.copy(
            selectedRegionId = regionId,
            editingText = translation?.translatedText.orEmpty(),
            pendingMergeSourceId = null,
        )
    }

    // ---- Text Editing Tools (#11..#19) ----

    fun updateEditingText(text: String) {
        _state.value = _state.value.copy(editingText = text)
    }

    fun insertSymbol(symbol: String) {
        _state.value = _state.value.copy(editingText = _state.value.editingText + symbol)
    }

    fun applyEdit() {
        val page = _state.value.page ?: return
        val regionId = _state.value.selectedRegionId ?: return
        if (isSelectedLocked(page, regionId)) return
        val text = _state.value.editingText
        val updated = upsertTranslation(page, regionId, text)
        commitPageChange(page, page.copy(translations = updated, edited = true), label = "Đang vẽ lại")
    }

    private fun restoreSourceText() {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        _state.value = _state.value.copy(
            editingText = region.text,
            activeCategory = ToolCategory.TEXT,
            activeTool = EditorTool.EDIT_TEXT,
            message = "Đã đưa text gốc vào ô chỉnh sửa",
        )
    }

    private fun transformSelectedText(transform: (String) -> String) {
        val page = _state.value.page ?: return
        val regionId = _state.value.selectedRegionId ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, regionId)) return
        val currentText = _state.value.editingText.ifBlank {
            page.translations.firstOrNull { it.regionId == regionId }?.translatedText.orEmpty()
        }
        val nextText = transform(currentText)
        val updated = upsertTranslation(page, regionId, nextText)
        _state.value = _state.value.copy(editingText = nextText)
        commitPageChange(page, page.copy(translations = updated, edited = true), label = "Đang cập nhật chữ")
    }

    private fun toggleAutoWrapSelected() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val current = region.styleOverride ?: RegionStyleOverride.Empty
        val nextAutoWrap = !current.autoWrap
        updateSelectedOverride { it.copy(autoWrap = nextAutoWrap) }
        _state.value = _state.value.copy(
            message = if (nextAutoWrap) "Đã bật tự động ngắt dòng" else "Đã bật giữ nguyên xuống dòng thủ công",
        )
    }

    fun applyFindReplace() {
        val page = _state.value.page ?: return
        val query = _state.value.findQuery
        if (query.isBlank()) {
            _state.value = _state.value.copy(message = "Nhập từ cần tìm")
            return
        }
        val result = TextEditOperations.findAndReplaceAll(
            translations = page.translations,
            query = query,
            replacement = _state.value.replaceQuery,
            ignoreCase = _state.value.findIgnoreCase,
        )
        if (result.replacedOccurrences == 0) {
            _state.value = _state.value.copy(message = "Không tìm thấy \"$query\" trên trang")
            return
        }
        val updatedSelectedText = _state.value.selectedRegionId?.let { id ->
            result.translations.firstOrNull { it.regionId == id }?.translatedText
        }
        _state.value = _state.value.copy(
            showFindReplaceDialog = false,
            editingText = updatedSelectedText ?: _state.value.editingText,
            message = "Đã thay ${result.replacedOccurrences} chỗ ở ${result.replacedRegions} khung",
        )
        commitPageChange(page, page.copy(translations = result.translations, edited = true), label = "Đang thay thế")
    }

    fun retranslateSelected() {
        val page = _state.value.page ?: return
        val regionId = _state.value.selectedRegionId ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, regionId)) return
        val region = page.regions.firstOrNull { it.id == regionId } ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang dịch lại")
            try {
                val provider = container.providerFor(settings)
                val result = provider.translate(
                    texts = listOf(region.text),
                    sourceLanguage = if (region.script != SourceScript.AUTO) region.script else settings.sourceScript,
                    target = settings.target,
                ).firstOrNull().orEmpty()
                if (result.isBlank()) {
                    _state.value = _state.value.copy(busy = false, message = "Không nhận được bản dịch mới")
                    return@launch
                }
                val updated = upsertTranslation(page, regionId, result)
                _state.value = _state.value.copy(editingText = result)
                commitPageChange(page, page.copy(translations = updated, edited = true), label = "Đang vẽ lại")
            } catch (error: Exception) {
                _state.value = _state.value.copy(
                    busy = false,
                    message = error.message ?: "Dịch lại thất bại",
                )
            }
        }
    }

    // ---- Region Geometry Tools (#1..#10) ----

    fun moveSelectedRegionBy(dx: Int, dy: Int) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: return
        if (region.styleOverride?.locked == true || (dx == 0 && dy == 0)) return
        val moved = TextEditOperations.moveRegion(region, dx, dy, page.width, page.height)
        val updatedRegions = page.regions.map { if (it.id == region.id) moved else it }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang di chuyển")
    }

    fun resizeSelectedRegion(newBox: RectI) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: return
        if (region.styleOverride?.locked == true) return
        val resized = TextEditOperations.resizeRegion(region, newBox, page.width, page.height)
        val updatedRegions = page.regions.map { if (it.id == region.id) resized else it }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang đổi cỡ khung")
    }

    fun addManualTextBox(rect: RectI) {
        val page = _state.value.page ?: return
        val newId = (page.regions.maxOfOrNull { it.id } ?: -1) + 1
        val (newRegion, newTranslation) = TextEditOperations.addManualRegion(
            box = rect,
            initialText = "Thoại mới",
            newId = newId,
            pageWidth = page.width,
            pageHeight = page.height,
        )
        _state.value = _state.value.copy(
            selectedRegionId = newId,
            editingText = newTranslation.translatedText,
            activeCategory = ToolCategory.TEXT,
            activeTool = EditorTool.EDIT_TEXT,
        )
        commitPageChange(
            page,
            page.copy(
                regions = page.regions + newRegion,
                translations = page.translations + newTranslation,
                edited = true,
            ),
            label = "Đang thêm khung chữ",
        )
    }

    fun duplicateSelected() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val translation = page.translations.firstOrNull { it.regionId == region.id }
        val newId = (page.regions.maxOfOrNull { it.id } ?: -1) + 1
        val (dupRegion, dupTr) = TextEditOperations.duplicateRegion(
            region = region,
            translation = translation,
            newId = newId,
            pageWidth = page.width,
            pageHeight = page.height,
        )
        _state.value = _state.value.copy(
            selectedRegionId = newId,
            editingText = dupTr.translatedText,
        )
        commitPageChange(
            page,
            page.copy(
                regions = page.regions + dupRegion,
                translations = page.translations + dupTr,
                edited = true,
            ),
            label = "Đang nhân đôi",
        )
    }

    fun deleteSelected() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val updatedRegions = page.regions.filterNot { it.id == region.id }
        val updatedTranslations = page.translations.filterNot { it.regionId == region.id }
        _state.value = _state.value.copy(selectedRegionId = null, editingText = "")
        commitPageChange(
            page,
            page.copy(regions = updatedRegions, translations = updatedTranslations, edited = true),
            label = "Đang xóa khung",
        )
    }

    private fun startOrApplyMerge() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (page.regions.size < 2) {
            _state.value = _state.value.copy(message = "Cần ít nhất 2 khung để gộp")
            return
        }
        _state.value = _state.value.copy(
            pendingMergeSourceId = region.id,
            activeTool = EditorTool.SELECT_MOVE,
            message = "Chạm vào khung thứ 2 để gộp với #${region.id + 1}",
        )
    }

    private fun mergeRegions(firstId: Int, secondId: Int) {
        val page = _state.value.page ?: return
        val first = page.regions.firstOrNull { it.id == firstId } ?: return
        val second = page.regions.firstOrNull { it.id == secondId } ?: return
        if (first.styleOverride?.locked == true || second.styleOverride?.locked == true) {
            _state.value = _state.value.copy(pendingMergeSourceId = null, message = "Khung đang bị khóa")
            return
        }
        val firstTr = page.translations.firstOrNull { it.regionId == firstId }
        val secondTr = page.translations.firstOrNull { it.regionId == secondId }
        val (merged, mergedTr) = TextEditOperations.mergeRegions(first, second, firstTr, secondTr)
        val updatedRegions = page.regions
            .filterNot { it.id == secondId }
            .map { if (it.id == firstId) merged else it }
        val updatedTranslations = page.translations
            .filterNot { it.regionId == secondId }
            .map { if (it.regionId == firstId) mergedTr else it }
        _state.value = _state.value.copy(
            pendingMergeSourceId = null,
            selectedRegionId = merged.id,
            editingText = mergedTr.translatedText,
        )
        commitPageChange(
            page,
            page.copy(regions = updatedRegions, translations = updatedTranslations, edited = true),
            label = "Đang gộp khung",
        )
    }

    fun splitSelected() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val translation = page.translations.firstOrNull { it.regionId == region.id }
        val nextId = (page.regions.maxOfOrNull { it.id } ?: -1) + 1
        val split = TextEditOperations.splitRegion(region, translation, nextId)
        if (split == null) {
            _state.value = _state.value.copy(message = "Khung chỉ có 1 dòng, hãy xuống dòng để tách")
            return
        }
        val updatedRegions = page.regions.flatMap { if (it.id == region.id) split.first else listOf(it) }
        val updatedTranslations = page.translations.filterNot { it.regionId == region.id } + split.second
        _state.value = _state.value.copy(
            editingText = split.second.first().translatedText,
        )
        commitPageChange(
            page,
            page.copy(regions = updatedRegions, translations = updatedTranslations, edited = true),
            label = "Đang tách khung",
        )
    }

    fun centerSelectedHorizontally() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val centered = TextEditOperations.centerHorizontally(region, page.width)
        val updatedRegions = page.regions.map { if (it.id == region.id) centered else it }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang căn giữa")
    }

    fun toggleLockSelected() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val nextLocked = !(region.styleOverride?.locked ?: false)
        val updatedRegions = page.regions.map {
            if (it.id == region.id) {
                it.copy(styleOverride = (it.styleOverride ?: RegionStyleOverride.Empty).copy(locked = nextLocked))
            } else {
                it
            }
        }
        _state.value = _state.value.copy(
            message = if (nextLocked) "Đã khóa khung #${region.id + 1}" else "Đã mở khóa khung #${region.id + 1}",
        )
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang cập nhật")
    }

    fun toggleVisibilitySelected() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val nextHidden = !(region.styleOverride?.hidden ?: false)
        val updatedRegions = page.regions.map {
            if (it.id == region.id) {
                it.copy(styleOverride = (it.styleOverride ?: RegionStyleOverride.Empty).copy(hidden = nextHidden))
            } else {
                it
            }
        }
        _state.value = _state.value.copy(
            message = if (nextHidden) "Đã ẩn chữ khung #${region.id + 1}" else "Đã hiện chữ khung #${region.id + 1}",
        )
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang vẽ lại")
    }

    // ---- Typography & Layout Tools (#20..#30) ----

    fun setSelectedFont(family: FontFamilyKind?, customAssetPath: String? = null) {
        updateSelectedOverride { current ->
            current.copy(
                fontFamily = if (customAssetPath != null) FontFamilyKind.CUSTOM else family,
                customAssetPath = customAssetPath,
            )
        }
    }

    fun setSelectedFontSize(sizePx: Float?) {
        updateSelectedOverride { it.copy(fontSizePx = sizePx?.coerceIn(8f, 140f)) }
    }

    fun toggleBoldSelected() {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val currentWeight = region.styleOverride?.fontWeight ?: region.font.weight
        val nextWeight = if (currentWeight.androidWeight >= FontWeightLevel.BOLD.androidWeight) {
            FontWeightLevel.REGULAR
        } else {
            FontWeightLevel.BOLD
        }
        updateSelectedOverride { it.copy(fontWeight = nextWeight, customAssetPath = null) }
    }

    fun toggleItalicSelected() {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val currentItalic = region.styleOverride?.italic ?: region.font.italic
        updateSelectedOverride { it.copy(italic = !currentItalic, customAssetPath = null) }
    }

    fun setSelectedAlignment(alignment: TextAlignment) {
        updateSelectedOverride { it.copy(alignment = alignment) }
    }

    fun setSelectedLineSpacing(spacing: Float?) {
        updateSelectedOverride { it.copy(lineSpacing = spacing?.coerceIn(0.85f, 1.85f)) }
    }

    fun setSelectedLetterSpacing(em: Float?) {
        updateSelectedOverride { it.copy(letterSpacingEm = em?.coerceIn(-0.08f, 0.25f)) }
    }

    fun setSelectedRotation(degrees: Float) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val clamped = degrees.coerceIn(-45f, 45f)
        val updatedRegions = page.regions.map {
            if (it.id == region.id) {
                it.copy(
                    rotationDegrees = clamped,
                    uprightWidthPx = if (clamped == 0f) 0 else it.box.width,
                    uprightHeightPx = if (clamped == 0f) 0 else it.box.height,
                    lineAnglesDegrees = if (clamped == 0f) emptyList() else it.lineAnglesDegrees,
                )
            } else {
                it
            }
        }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang xoay chữ")
    }

    // ---- Color, Stroke, Shadow & Style Tools (#31..#39) ----

    fun setSelectedTextColor(colorArgb: Int?) {
        updateSelectedOverride {
            it.copy(
                textColorArgb = colorArgb,
                autoContrast = if (colorArgb != null) false else it.autoContrast,
            )
        }
    }

    fun setSelectedStrokeColor(colorArgb: Int?) {
        updateSelectedOverride { it.copy(strokeColorArgb = colorArgb) }
    }

    fun setSelectedStrokeWidth(factor: Float?) {
        updateSelectedOverride { it.copy(strokeWidthFactor = factor?.coerceIn(0f, 0.25f)) }
    }

    fun setSelectedShadow(enabled: Boolean, colorArgb: Int? = null) {
        updateSelectedOverride {
            it.copy(
                shadowEnabled = enabled,
                shadowColorArgb = colorArgb ?: it.shadowColorArgb,
            )
        }
    }

    fun setSelectedOpacity(opacity: Float?) {
        updateSelectedOverride { it.copy(opacity = opacity?.coerceIn(0.1f, 1f)) }
    }

    fun setSelectedPlateBackground(colorArgb: Int?) {
        updateSelectedOverride { it.copy(backgroundColorArgb = colorArgb ?: 0) }
    }

    private fun toggleSelectedAutoContrast() {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val current = region.styleOverride?.autoContrast ?: true
        val next = !current
        updateSelectedOverride { it.copy(autoContrast = next) }
        _state.value = _state.value.copy(
            message = if (next) "Đã bật tự động tương phản" else "Đã tắt tự động tương phản (dùng màu thủ công)",
        )
    }

    fun setEyedropperTarget(target: EyedropperTarget) {
        _state.value = _state.value.copy(
            eyedropperTarget = target,
            activeTool = EditorTool.EYEDROPPER,
        )
    }

    fun pickColorFromCanvas(imageX: Int, imageY: Int) {
        val page = _state.value.page ?: return
        val sourceImg = if (_state.value.showOriginal) source else (composed ?: cleaned)
        val img = sourceImg ?: return
        val sampled = CanvasRetouch.sampleColor(img, imageX, imageY, radius = 2)
        _state.value = _state.value.copy(sampledColorArgb = sampled)
        when (_state.value.eyedropperTarget) {
            EyedropperTarget.TEXT_COLOR -> {
                if (_state.value.selectedRegionId != null) {
                    setSelectedTextColor(sampled)
                } else {
                    _state.value = _state.value.copy(message = "Đã hút màu chữ #${Integer.toHexString(sampled).uppercase()}")
                }
            }
            EyedropperTarget.STROKE_COLOR -> {
                if (_state.value.selectedRegionId != null) setSelectedStrokeColor(sampled)
            }
            EyedropperTarget.BUBBLE_BG -> {
                if (_state.value.selectedRegionId != null) setSelectedPlateBackground(sampled)
            }
            EyedropperTarget.BRUSH_COLOR -> {
                _state.value = _state.value.copy(
                    brushColorArgb = sampled,
                    activeCategory = ToolCategory.RETOUCH,
                    activeTool = EditorTool.BRUSH_PAINT,
                    message = "Đã chọn màu cọ #${Integer.toHexString(sampled).uppercase()}",
                )
            }
        }
    }

    fun copySelectedStyle() {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        copiedStyle = (region.styleOverride ?: RegionStyleOverride.Empty).copy(
            fontFamily = region.styleOverride?.fontFamily ?: region.font.family,
            fontWeight = region.styleOverride?.fontWeight ?: region.font.weight,
            italic = region.styleOverride?.italic ?: region.font.italic,
        ).visualCopy()
        _state.value = _state.value.copy(
            hasCopiedStyle = true,
            message = "Đã sao chép kiểu dáng khung #${region.id + 1}",
        )
    }

    fun pasteStyleToSelected() {
        val style = copiedStyle ?: return
        updateSelectedOverride { style }
    }

    private fun copyOrPasteStyle() {
        if (copiedStyle == null) {
            copySelectedStyle()
        } else {
            _state.value = _state.value.copy(
                activeCategory = ToolCategory.STYLE,
                activeTool = EditorTool.COPY_PASTE_STYLE,
            )
            pasteStyleToSelected()
        }
    }

    fun applySelectedStyleToAll() {
        val page = _state.value.page ?: return
        val selected = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val style = (selected.styleOverride ?: RegionStyleOverride.Empty).visualCopy()
        val updatedRegions = page.regions.map { region ->
            if (region.styleOverride?.locked == true) region
            else region.copy(styleOverride = style)
        }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Áp dụng toàn trang")
        _state.value = _state.value.copy(message = "Đã áp dụng kiểu chữ cho ${updatedRegions.size} khung")
    }

    // ---- Canvas Retouching Tools (#40..#46) ----

    fun setBrushParams(colorArgb: Int? = null, sizePx: Float? = null, hardness: Float? = null, fillUseSampled: Boolean? = null) {
        _state.value = _state.value.copy(
            brushColorArgb = colorArgb ?: _state.value.brushColorArgb,
            brushSizePx = sizePx?.coerceIn(4f, 72f) ?: _state.value.brushSizePx,
            brushHardness = hardness?.coerceIn(0.1f, 1f) ?: _state.value.brushHardness,
            fillRectUseSampledPaper = fillUseSampled ?: _state.value.fillRectUseSampledPaper,
        )
    }

    fun setCloneAnchor(point: PointF2) {
        _state.value = _state.value.copy(
            cloneAnchor = point,
            message = "Đã đặt điểm mẫu tại (${point.x.toInt()}, ${point.y.toInt()})",
        )
    }

    fun clearCloneAnchor() {
        _state.value = _state.value.copy(cloneAnchor = null)
    }

    fun applyRetouchStroke(points: List<PointF2>) {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        if (points.isEmpty()) return
        val tool = _state.value.activeTool
        val radius = _state.value.brushSizePx / 2f
        val hardness = _state.value.brushHardness
        val color = _state.value.brushColorArgb
        val anchor = _state.value.cloneAnchor

        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang xử lý nét vẽ")
            val patch: ImagePatch? = withContext(Dispatchers.Default) {
                when (tool) {
                    EditorTool.BRUSH_PAINT ->
                        CanvasRetouch.paintBrushStroke(cleanedImage, points, radius, color, hardness)
                    EditorTool.RESTORE_ORIGINAL_BRUSH -> {
                        val src = sourceImage(page) ?: return@withContext null
                        CanvasRetouch.restoreFromSourceStroke(cleanedImage, src, points, radius, hardness)
                    }
                    EditorTool.CLONE_STAMP -> {
                        val a = anchor ?: return@withContext null
                        val first = points.first()
                        CanvasRetouch.cloneStampStroke(
                            cleanedImage,
                            points,
                            offsetX = a.x - first.x,
                            offsetY = a.y - first.y,
                            radiusPx = radius,
                            hardness = hardness,
                        )
                    }
                    EditorTool.SMART_INPAINT_BRUSH ->
                        CanvasRetouch.smartInpaintStroke(cleanedImage, points, radius, container.onnxBackgroundFiller)
                    EditorTool.BLUR_BRUSH ->
                        CanvasRetouch.blurStroke(cleanedImage, points, radius)
                    else -> null
                }
            }
            if (patch == null) {
                _state.value = _state.value.copy(
                    busy = false,
                    message = if (tool == EditorTool.CLONE_STAMP && anchor == null) {
                        "Hãy chạm chọn điểm lấy mẫu trước khi kéo tô"
                    } else {
                        null
                    },
                )
                return@launch
            }
            history.record(
                EditorStep(
                    regionsBefore = page.regions,
                    translationsBefore = page.translations,
                    regionsAfter = page.regions,
                    translationsAfter = page.translations,
                    imagePatch = patch,
                    label = tool.shortLabel,
                ),
            )
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại")
        }
    }

    fun applyRetouchRect(rect: RectI) {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val tool = _state.value.activeTool
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang vẽ lên nền")
            val patch = withContext(Dispatchers.Default) {
                when (tool) {
                    EditorTool.FILL_RECT -> CanvasRetouch.fillRect(
                        target = cleanedImage,
                        rect = rect,
                        explicitColorArgb = if (_state.value.fillRectUseSampledPaper) null else _state.value.brushColorArgb,
                    )
                    EditorTool.DRAW_BUBBLE_OVAL -> CanvasRetouch.drawSpeechBubble(
                        target = cleanedImage,
                        rect = rect,
                    )
                    else -> null
                }
            }
            if (patch == null) {
                _state.value = _state.value.copy(busy = false)
                return@launch
            }
            history.record(
                EditorStep(
                    regionsBefore = page.regions,
                    translationsBefore = page.translations,
                    regionsAfter = page.regions,
                    translationsAfter = page.translations,
                    imagePatch = patch,
                    label = tool.shortLabel,
                ),
            )
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại")
        }
    }

    // ---- Undo / Redo & OCR Area (#47..#49) ----

    fun undo() {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val restored = history.undo(cleanedImage) ?: return
        val updatedPage = page.copy(regions = restored.first, translations = restored.second, edited = true)
        val selectedId = _state.value.selectedRegionId?.takeIf { id -> restored.first.any { it.id == id } }
        _state.value = _state.value.copy(
            selectedRegionId = selectedId,
            editingText = selectedId?.let { id -> restored.second.firstOrNull { it.regionId == id }?.translatedText }.orEmpty(),
        )
        renderAndPersist(updatedPage, label = "Đang hoàn tác")
    }

    fun redo() {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val restored = history.redo(cleanedImage) ?: return
        val updatedPage = page.copy(regions = restored.first, translations = restored.second, edited = true)
        val selectedId = _state.value.selectedRegionId?.takeIf { id -> restored.first.any { it.id == id } }
        _state.value = _state.value.copy(
            selectedRegionId = selectedId,
            editingText = selectedId?.let { id -> restored.second.firstOrNull { it.regionId == id }?.translatedText }.orEmpty(),
        )
        renderAndPersist(updatedPage, label = "Đang làm lại")
    }

    fun readArea(area: RectI) {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        viewModelScope.launch {
            val original = sourceImage(page)
            if (original == null) {
                _state.value = _state.value.copy(message = "Không mở được ảnh gốc")
                return@launch
            }
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang đọc vùng")
            val reading = try {
                withContext(Dispatchers.Default) { container.engine.readArea(original, area, settings) }
            } catch (error: Exception) {
                _state.value = _state.value.copy(busy = false, message = error.message ?: "Đọc vùng thất bại")
                return@launch
            }
            val fresh = reading.regions.filterNot { region ->
                page.regions.any { existing -> overlapShare(region.box, existing.box) > 0.5f }
            }
            if (fresh.isEmpty()) {
                _state.value = _state.value.copy(busy = false, message = "Không thấy chữ mới trong vùng này")
                return@launch
            }
            val firstId = (page.regions.maxOfOrNull { it.id } ?: -1) + 1
            val idMap = fresh.mapIndexed { index, region -> region.id to firstId + index }.toMap()
            val patchRect = reading.rect
            val beforePixels = IntArray(patchRect.width * patchRect.height)
            val afterPixels = IntArray(patchRect.width * patchRect.height)
            for (y in 0 until reading.cleaned.height) {
                for (x in 0 until reading.cleaned.width) {
                    val idx = y * patchRect.width + x
                    beforePixels[idx] = cleanedImage.get(patchRect.left + x, patchRect.top + y)
                    val px = reading.cleaned.get(x, y)
                    afterPixels[idx] = px
                    cleanedImage.set(patchRect.left + x, patchRect.top + y, px)
                }
            }
            val updatedRegions = page.regions + fresh.map { it.copy(id = idMap.getValue(it.id)) }
            val updatedTranslations = page.translations + reading.translations
                .filter { it.regionId in idMap }
                .map { it.copy(regionId = idMap.getValue(it.regionId)) }
            history.record(
                EditorStep(
                    regionsBefore = page.regions,
                    translationsBefore = page.translations,
                    regionsAfter = updatedRegions,
                    translationsAfter = updatedTranslations,
                    imagePatch = ImagePatch(patchRect, beforePixels, afterPixels),
                    label = "Quét sót",
                ),
            )
            _state.value = _state.value.copy(
                activeTool = EditorTool.SELECT_MOVE,
                selectedRegionId = idMap.values.firstOrNull(),
                editingText = updatedTranslations.lastOrNull()?.translatedText.orEmpty(),
            )
            renderAndPersist(
                page.copy(regions = updatedRegions, translations = updatedTranslations, edited = true),
                label = "Đang vẽ lại",
            )
        }
    }

    // ---- Internal Helpers ----

    private fun updateSelectedOverride(transform: (RegionStyleOverride) -> RegionStyleOverride) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val nextOverride = transform(region.styleOverride ?: RegionStyleOverride.Empty)
        val updatedRegions = page.regions.map {
            if (it.id == region.id) it.copy(styleOverride = nextOverride) else it
        }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang vẽ lại")
    }

    private fun upsertTranslation(page: SavedPage, regionId: Int, text: String): List<RegionTranslation> {
        val exists = page.translations.any { it.regionId == regionId }
        return if (exists) {
            page.translations.map { translation ->
                if (translation.regionId == regionId) {
                    translation.copy(translatedText = text, status = TranslationStatus.EDITED)
                } else {
                    translation
                }
            }
        } else {
            val src = page.regions.firstOrNull { it.id == regionId }?.text.orEmpty()
            page.translations + RegionTranslation(regionId, src, text, TranslationStatus.EDITED)
        }
    }

    private fun commitPageChange(before: SavedPage, after: SavedPage, label: String) {
        history.record(
            EditorStep(
                regionsBefore = before.regions,
                translationsBefore = before.translations,
                regionsAfter = after.regions,
                translationsAfter = after.translations,
                label = label,
            ),
        )
        renderAndPersist(after, label = label)
    }

    private fun isSelectedLocked(page: SavedPage, regionId: Int): Boolean {
        val locked = page.regions.firstOrNull { it.id == regionId }?.styleOverride?.locked == true
        if (locked) {
            _state.value = _state.value.copy(message = "Khung #${regionId + 1} đang khóa — hãy mở khóa trước")
        }
        return locked
    }

    private fun notifySelectRegionFirst() {
        _state.value = _state.value.copy(message = "Hãy chạm chọn một khung chữ trước")
    }

    private fun overlapShare(region: RectI, existing: RectI): Float {
        val shared = region.intersection(existing)?.area ?: 0L
        return shared.toFloat() / region.area.coerceAtLeast(1L).toFloat()
    }

    private fun renderAndPersist(page: SavedPage, label: String) {
        val cleanedImage = cleaned ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = label)
            val result = withContext(Dispatchers.Default) {
                composeResult(page, cleanedImage)
            }
            val composedImage = result.image
            composed = composedImage
            withContext(Dispatchers.IO) {
                container.projectStore.updatePage(page, cleanedImage, preview = composedImage)
            }
            val display = if (_state.value.showOriginal) {
                sourceImage(page)?.toImageBitmap()
            } else {
                composedImage.toImageBitmap()
            }
            _state.value = _state.value.copy(
                busy = false,
                page = page,
                faceLabel = ManhwaFonts.faceTally(result.faces.values).ifBlank { faceLabelFor(settings) },
                image = display,
                imageVersion = _state.value.imageVersion + 1,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
            )
        }
    }

    fun saveToGallery() {
        val page = _state.value.page ?: return
        val image = composed ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang lưu ảnh")
            try {
                val name = "manhwa-${page.pageIndex + 1}-${System.currentTimeMillis()}.png"
                container.imageStore.exportToGallery(image, name)
                _state.value = _state.value.copy(busy = false, message = "Đã lưu vào thư viện ảnh")
            } catch (error: Exception) {
                _state.value = _state.value.copy(
                    busy = false,
                    message = "Không lưu được ảnh: ${error.message}",
                )
            }
        }
    }

    fun share() {
        val page = _state.value.page ?: return
        val image = composed ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang chuẩn bị chia sẻ")
            try {
                val uri = container.imageStore.exportToCache(image, "manhwa-${page.pageIndex + 1}.png")
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                _state.value = _state.value.copy(busy = false)
                _events.tryEmit(EditorEvent.Share(Intent.createChooser(intent, "Chia sẻ trang đã dịch")))
            } catch (error: Exception) {
                _state.value = _state.value.copy(
                    busy = false,
                    message = "Không chia sẻ được: ${error.message}",
                )
            }
        }
    }

    fun deletePage() {
        viewModelScope.launch {
            container.projectStore.delete(pageId)
            _events.tryEmit(EditorEvent.Closed)
        }
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }
}
