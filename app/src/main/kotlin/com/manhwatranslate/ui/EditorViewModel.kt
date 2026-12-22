package com.manhwatranslate.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.manhwatranslate.ai.AiCanvasExecutor
import com.manhwatranslate.ai.AiProviderPreset
import com.manhwatranslate.core.edit.AiAssistantPlan
import com.manhwatranslate.core.edit.AiPageSnapshot
import com.manhwatranslate.core.edit.AiRegionSnapshot
import com.manhwatranslate.core.edit.CanvasPageInspector
import com.manhwatranslate.core.edit.CanvasPostVerifier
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
import com.manhwatranslate.core.model.PlateShape
import com.manhwatranslate.core.model.RegionStyleOverride
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.translate.DialogueRepairProvider
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.TranslationService
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.data.PageImage
import com.manhwatranslate.data.SavedPage
import com.manhwatranslate.di.AppContainer
import com.manhwatranslate.translate.DownloadProgress
import com.manhwatranslate.translate.OpenAiTranslationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.hypot

enum class EyedropperTarget(val label: String) {
    TEXT_COLOR("Màu chữ"),
    STROKE_COLOR("Màu viền"),
    BRUSH_COLOR("Màu cọ vẽ"),
    BUBBLE_BG("Màu nền chữ"),
}

enum class ZoomAction {
    ZOOM_IN,
    ZOOM_OUT,
    ZOOM_100,
    ZOOM_200,
    ZOOM_TO_SELECTED,
    FIT,
}

data class ZoomCommand(val action: ZoomAction, val nonce: Int)

data class AiChatMessageUi(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val thinking: String = "",
    val verificationReport: String = "",
    val badge: String = "",
    val latencyMs: Long? = null,
    val appliedTools: List<String> = emptyList(),
    val pendingPlan: AiAssistantPlan? = null,
    val canUndoBatch: Boolean = false,
    val isError: Boolean = false,
)

/** A small bitmap drawn over the committed page while a frame is being dragged. */
data class CanvasPreviewOverlay(
    val image: ImageBitmap,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val nonce: Long,
)

data class EditorUiState(
    val loading: Boolean = true,
    val page: SavedPage? = null,
    val groupPages: List<SavedPage> = emptyList(),
    val image: ImageBitmap? = null,
    val imageVersion: Int = 0,
    val showOriginal: Boolean = false,
    val peekCleanedOnly: Boolean = false,
    /** False once source.jpg is gone: the tools that read the original drawing cannot run. */
    val sourceAvailable: Boolean = true,
    val showBoxes: Boolean = true,
    val showGrid: Boolean = false,
    val lockSingleFingerPan: Boolean = false,
    val dockCollapsed: Boolean = false,
    val selectedRegionId: Int? = null,
    val editingText: String = "",
    val editingNote: String = "",
    val busy: Boolean = false,
    val busyLabel: String = "",
    val message: String? = null,
    val faceLabel: String = "",
    val activeCategory: ToolCategory = ToolCategory.REGION,
    val activeTool: EditorTool = EditorTool.SELECT_MOVE,
    val showAllToolsSheet: Boolean = false,
    val showFindReplaceDialog: Boolean = false,
    val showNoteDialog: Boolean = false,
    val findQuery: String = "",
    val replaceQuery: String = "",
    val findIgnoreCase: Boolean = true,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val hasCopiedStyle: Boolean = false,
    val renderedFontSizes: Map<Int, Float> = emptyMap(),
    val pendingMergeSourceId: Int? = null,
    val eyedropperTarget: EyedropperTarget = EyedropperTarget.TEXT_COLOR,
    val sampledColorArgb: Int = 0xFF101010.toInt(),
    val brushColorArgb: Int = 0xFFFFFFFF.toInt(),
    val brushSizePx: Float = 22f,
    val brushHardness: Float = 0.85f,
    val brushStrength: Float = 1f,
    val shapeBorderWidthPx: Float = 3f,
    val floodFillTolerance: Float = 28f,
    val mosaicBlockSize: Int = 10,
    val nudgeStepPx: Int = 2,
    val fontSizeStepPx: Float = 2f,
    val fxApplyWholePage: Boolean = false,
    val fillRectUseSampledPaper: Boolean = true,
    val cloneAnchor: PointF2? = null,
    val zoomCommand: ZoomCommand? = null,
    val showAiAssistantSheet: Boolean = false,
    val aiBusy: Boolean = false,
    val aiBusyStatus: String = "",
    /** The reply as it is still being written, shown under the spinner while the model streams. */
    val aiStreamingText: String = "",
    val aiPreset: AiProviderPreset = AiProviderPreset.KILO_FREE,
    val aiBaseUrl: String = AiProviderPreset.KILO_FREE.defaultBaseUrl,
    val aiModel: String = AiProviderPreset.KILO_FREE.defaultModel,
    val aiApiKeyInput: String = "",
    val aiHasSavedKey: Boolean = false,
    val aiHybridInstant: Boolean = true,
    val aiDeepThinking: Boolean = true,
    val aiAutoExecute: Boolean = true,
    val aiHardwareSummary: String = "",
    val aiLiveModels: List<String> = emptyList(),
    val aiFetchingModels: Boolean = false,
    val aiChatMessages: List<AiChatMessageUi> = emptyList(),
    val aiInputText: String = "",
) {
    val selectedRegion: TextRegion?
        get() = page?.regions?.firstOrNull { it.id == selectedRegionId }

    val selectedOverride: RegionStyleOverride
        get() = selectedRegion?.styleOverride ?: RegionStyleOverride.Empty
}

sealed interface EditorEvent {
    data class Share(val intent: Intent) : EditorEvent
    data class Message(val text: String) : EditorEvent
    data class NavigateToPage(val pageId: String) : EditorEvent
    data object Closed : EditorEvent
}

class EditorViewModel(
    application: Application,
    private val container: AppContainer,
    private val pageId: String,
) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    private val _previewOverlay = MutableStateFlow<CanvasPreviewOverlay?>(null)
    val previewOverlay: StateFlow<CanvasPreviewOverlay?> = _previewOverlay.asStateFlow()

    private val _events = MutableSharedFlow<EditorEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<EditorEvent> = _events.asSharedFlow()

    private var settings: AppSettings = AppSettings()
    private var cleaned: ArgbImage? = null
    private var initialCleanedBackup: ArgbImage? = null
    private var source: ArgbImage? = null
    private var composed: ArgbImage? = null
    private var cleanedRevision = 0
    private var savedCleanedRevision = 0
    private val history = EditorHistory(maxSteps = 40)
    private var copiedStyle: RegionStyleOverride? = null
    private var zoomNonce = 0
    private var aiMsgSeq = 0L
    private var aiChatJob: Job? = null
    private var renderJob: Job? = null
    private var renderVersion = 0L
    private var persistVersion = 0L
    private val persistMutex = Mutex()
    private var renderedPage: SavedPage? = null
    private var renderedSettings: AppSettings? = null
    private val previewBuffers = arrayOfNulls<Bitmap>(2)
    private var previewBufferIndex = 0
    private var previewNonce = 0L
    private var displayVersion = 0L

    init {
        load()
        observeSettingsAndDownloads()
    }

    private fun observeSettingsAndDownloads() {
        viewModelScope.launch {
            container.settingsRepository.settings.collect { latest ->
                settings = latest
                val preset = AiProviderPreset.fromId(latest.aiAssistantPresetId)
                val savedKey = container.secretsStore.apiKeyForPreset(preset.id, preset.legacyTranslationType)
                val cur = _state.value
                _state.value = cur.copy(
                    aiPreset = preset,
                    aiBaseUrl = latest.aiAssistantBaseUrl.ifBlank { preset.defaultBaseUrl },
                    aiModel = latest.aiAssistantModel.ifBlank { preset.defaultModel },
                    aiHasSavedKey = savedKey.isNotBlank(),
                    aiApiKeyInput = if (cur.aiApiKeyInput.isBlank()) savedKey else cur.aiApiKeyInput,
                    aiHybridInstant = latest.aiAssistantHybridInstant,
                    aiDeepThinking = latest.aiAssistantDeepThinking,
                    aiAutoExecute = latest.aiAssistantAutoExecute,
                    aiHardwareSummary = container.hardwareProfileSummary(),
                )
            }
        }
    }

    /** Re-reads the page from disk after a failed open, without leaving the screen. */
    fun retryLoad() {
        load()
    }

    private fun load() {
        renderJob?.cancel()
        renderVersion++
        displayVersion++
        clearPreviewOverlay()
        previewBuffers[0] = null
        previewBuffers[1] = null
        previewBufferIndex = 0
        renderedPage = null
        renderedSettings = null
        lastRender = null
        composed = null
        displayBitmap = null
        cleaned = null
        source = null
        initialCleanedBackup = null
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true)
            settings = container.settingsRepository.current()
            val page = withContext(Dispatchers.IO) { container.projectStore.load(pageId) }
            if (page == null) {
                _state.value = _state.value.copy(loading = false, message = "Không tìm thấy trang")
                return@launch
            }
            // What is actually on disk decides both how the page opens and what its tools can do
            // afterwards: every tool that restores or re-reads the original drawing needs source.jpg.
            val sourceUsable = withContext(Dispatchers.IO) { container.projectStore.hasImage(page, PageImage.SOURCE) }
            val plateUsable = withContext(Dispatchers.IO) { container.projectStore.hasImage(page, PageImage.CLEANED) }
            val loaded = withContext(Dispatchers.IO) {
                // The erased plate can be lost to an interrupted write or a cleanup on disk; the
                // original page is usually still there, and a page the user can open beats an
                // error. The plate is rebuilt from the original so the next open is normal again.
                runCatching {
                    if (plateUsable) {
                        container.projectStore.loadImage(page, PageImage.CLEANED)
                    } else {
                        container.projectStore.loadImage(page, PageImage.SOURCE).also { source ->
                            runCatching { container.projectStore.updatePage(page, source) }
                        }
                    }
                }
            }
            loaded.onSuccess { cleanedImage ->
                cleaned = cleanedImage
                // The only reader of this copy is "restore the original plate" when source.jpg is
                // missing; keeping 46 MB of it next to the page, the composed page and the display
                // bitmap is what pushed a 720x15917 page into the decoder's half-resolution
                // fallback on a mid-range heap.
                initialCleanedBackup = if (sourceUsable) null else cleanedImage.copy()
                history.clear()
                val loadSettings = settings
                // Frames saved by an older build may be shorter than the block now needs; grow
                // them before the first paint so the page never opens with text outside its frame.
                // The page metrics are computed from the regions directly, so the page is composed
                // once instead of once before and once after fitting the frames.
                val loadLettering = pageLetteringPxOf(page.regions)
                val loadStroke = pageStrokeRatioOf(page.regions)
                val displayPage = fitManualFrameRegions(
                    page = page,
                    previous = null,
                    plannedItems = null,
                    pageLetteringPx = loadLettering,
                    pageStrokeRatio = loadStroke,
                )
                val result = withContext(Dispatchers.Default) { composeResult(displayPage, cleanedImage, loadSettings) }
                composed = result.image
                lastRender = result
                renderedPage = displayPage
                renderedSettings = loadSettings
                clearPreviewOverlay()
                val display = withContext(Dispatchers.Default) { result.image.toDisplayBitmap() }
                displayBitmap = display
                _state.value = _state.value.copy(
                    loading = false,
                    page = displayPage,
                    faceLabel = ManhwaFonts.faceTally(result.faces.values).ifBlank { faceLabelFor(settings) },
                    renderedFontSizes = result.fontSizes,
                    groupPages = container.projectStore.groupOf(page.groupId),
                    image = display.asImageBitmap(),
                    imageVersion = _state.value.imageVersion + 1,
                    showOriginal = false,
                    peekCleanedOnly = false,
                    canUndo = false,
                    canRedo = false,
                    sourceAvailable = sourceUsable,
                    // Reopening from source.jpg keeps the page editable, but the words under the
                    // translation are the artist's again; saying so beats letting it look like a bug.
                    message = if (!plateUsable) {
                        "Nền đã tẩy của trang bị mất nên trang mở từ ảnh gốc — chữ gốc vẫn nằm dưới bản dịch"
                    } else {
                        _state.value.message
                    },
                )
            }.onFailure { error ->
                val plateUsable = withContext(Dispatchers.IO) { container.projectStore.hasImage(page, PageImage.CLEANED) }
                val detail = error.message?.takeIf { it.isNotBlank() && it != "Không đọc được ảnh" }
                _state.value = _state.value.copy(
                    loading = false,
                    message = unreadablePageMessage(
                        sourceThere = sourceUsable,
                        plateThere = plateUsable,
                        freeBytes = container.projectStore.freeSpaceBytes(),
                        detail = detail,
                    ),
                )
            }
        }
    }

    /** The bitmap behind the page on screen, so a single block can be redrawn onto it. */
    private var displayBitmap: android.graphics.Bitmap? = null

    /** The last full render, whose page-level lettering size and weight a single block reuses. */
    private var lastRender: TranslationPipeline.PageRender? = null

    private fun composeResult(
        page: SavedPage,
        cleanedImage: ArgbImage,
        renderSettings: AppSettings = settings,
    ): TranslationPipeline.PageRender =
        container.engine.render(
            cleaned = cleanedImage,
            regions = page.regions,
            translations = page.translations,
            settings = renderSettings,
            options = renderSettings.toPipelineOptions().copy(forceRegionBoxContainer = true),
        )

    private suspend fun ArgbImage.toImageBitmap(): ImageBitmap = withContext(Dispatchers.Default) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.asImageBitmap()
    }

    /** The same bitmap the display image wraps, kept so one block can be redrawn onto it. */
    private suspend fun ArgbImage.toDisplayBitmap(): Bitmap = withContext(Dispatchers.Default) {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    // ---- Tool & Viewport Dispatch (#1 .. #150) ----

    fun selectCategory(category: ToolCategory) {
        _state.value = _state.value.copy(activeCategory = category, dockCollapsed = false)
    }

    fun toggleDockCollapsed() {
        _state.value = _state.value.copy(dockCollapsed = !_state.value.dockCollapsed)
    }

    fun activateTool(tool: EditorTool) {
        if (tool == EditorTool.UNDO) {
            _state.value = _state.value.copy(showAllToolsSheet = false)
            undo()
            return
        }
        if (tool == EditorTool.REDO) {
            _state.value = _state.value.copy(showAllToolsSheet = false)
            redo()
            return
        }

        val cur = _state.value
        val keepDockCollapsed = tool == EditorTool.TOGGLE_CANVAS_MAX
        _state.value = cur.copy(
            showAllToolsSheet = false,
            activeCategory = tool.category,
            activeTool = tool,
            dockCollapsed = if (keepDockCollapsed) cur.dockCollapsed else false,
            lockSingleFingerPan = if (tool == EditorTool.SELECT_MOVE || tool == EditorTool.RESIZE_BOX) false else cur.lockSingleFingerPan,
            pendingMergeSourceId = if (tool == EditorTool.MERGE_REGIONS) cur.pendingMergeSourceId else null,
        )

        when (tool) {
            // Instant actions across categories
            EditorTool.DUPLICATE_REGION -> duplicateSelected()
            EditorTool.DELETE_REGION -> deleteSelected()
            EditorTool.MERGE_REGIONS -> startOrApplyMerge()
            EditorTool.SPLIT_REGION -> splitSelected()
            EditorTool.CENTER_HORIZ -> centerSelectedHorizontally()
            EditorTool.ALIGN_CANVAS_CENTER_V -> centerSelectedVertically()
            EditorTool.LOCK_REGION -> toggleLockSelected()
            EditorTool.TOGGLE_VISIBILITY -> toggleVisibilitySelected()
            EditorTool.RESTORE_REGION_ORIGINAL -> restoreSelectedRegionToOriginal()
            EditorTool.NUDGE_UP -> moveSelectedRegionBy(0, -_state.value.nudgeStepPx)
            EditorTool.NUDGE_DOWN -> moveSelectedRegionBy(0, _state.value.nudgeStepPx)
            EditorTool.NUDGE_LEFT -> moveSelectedRegionBy(-_state.value.nudgeStepPx, 0)
            EditorTool.NUDGE_RIGHT -> moveSelectedRegionBy(_state.value.nudgeStepPx, 0)
            EditorTool.EXPAND_BOX -> expandOrShrinkSelected(6)
            EditorTool.SHRINK_BOX -> expandOrShrinkSelected(-6)

            // Layout & order (#59..#70)
            EditorTool.ALIGN_BOX_LEFT_PAGE -> alignSelectedToMargin(alignLeft = true)
            EditorTool.ALIGN_BOX_RIGHT_PAGE -> alignSelectedToMargin(alignLeft = false)
            EditorTool.MATCH_PREV_SIZE -> matchPreviousRegionSize()
            EditorTool.SNAP_CENTER_TO_PREV -> snapCenterToPreviousRegion()
            EditorTool.BRING_TO_FRONT -> shiftZOrder(toFront = true)
            EditorTool.SEND_TO_BACK -> shiftZOrder(toFront = false)
            EditorTool.SELECT_PREV_REGION -> selectRelativeRegion(-1)
            EditorTool.SELECT_NEXT_REGION -> selectRelativeRegion(1)
            EditorTool.DELETE_EMPTY_REGIONS -> deleteEmptyRegions()
            EditorTool.UNLOCK_ALL_REGIONS -> unlockAllRegions()
            EditorTool.SHOW_ALL_REGIONS -> showAllRegions()
            EditorTool.SORT_READING_ORDER -> sortRegionsReadingOrder()

            // Text transforms (#12..#19, #71..#81)
            EditorTool.RETRANSLATE_AI -> retranslateSelected()
            EditorTool.RESTORE_SOURCE_TEXT -> restoreSourceText()
            EditorTool.CASE_UPPER -> transformSelectedText { TextEditOperations.toUpperCase(it) }
            EditorTool.CASE_LOWER -> transformSelectedText { TextEditOperations.toLowerCase(it) }
            EditorTool.CASE_SENTENCE -> transformSelectedText { TextEditOperations.toSentenceCase(it) }
            EditorTool.CASE_TITLE -> transformSelectedText { TextEditOperations.toTitleCase(it) }
            EditorTool.AUTO_WRAP -> toggleAutoWrapSelected()
            EditorTool.CLEAN_PUNCTUATION -> transformSelectedText { TextEditOperations.cleanManhwaPunctuation(it) }
            EditorTool.FIND_REPLACE -> _state.value = _state.value.copy(showFindReplaceDialog = true)
            EditorTool.INSERT_DASH_DIALOGUE -> transformSelectedText { TextEditOperations.insertDialogueDash(it) }
            EditorTool.SWAP_COMMA_DOT -> transformSelectedText { TextEditOperations.cycleEndingPunctuation(it) }
            EditorTool.WRAP_BALANCED_2_LINES -> wrapSelectedBalanced(2)
            EditorTool.WRAP_BALANCED_3_LINES -> wrapSelectedBalanced(3)
            EditorTool.JOIN_SINGLE_LINE -> {
                transformSelectedText { TextEditOperations.joinSingleLine(it) }
                updateSelectedOverrideIfSelected { it.copy(autoWrap = true) }
            }
            EditorTool.STRIP_EXTRA_SPACES -> transformSelectedText { TextEditOperations.stripExtraSpaces(it) }
            EditorTool.TRANSLATE_ALL_FAILED -> retranslateAllMissingOrFailed()

            // Typography quick actions (#22..#27, #82..#88)
            EditorTool.AUTO_FIT_SIZE -> setSelectedFontSize(null)
            EditorTool.FONT_SIZE_STEP_UP -> stepSelectedFontSize(_state.value.fontSizeStepPx)
            EditorTool.FONT_SIZE_STEP_DOWN -> stepSelectedFontSize(-_state.value.fontSizeStepPx)
            EditorTool.BOLD -> toggleBoldSelected()
            EditorTool.ITALIC -> toggleItalicSelected()
            EditorTool.ALIGN_LEFT -> setSelectedAlignment(TextAlignment.LEFT)
            EditorTool.ALIGN_CENTER -> setSelectedAlignment(TextAlignment.CENTER)
            EditorTool.ALIGN_RIGHT -> setSelectedAlignment(TextAlignment.RIGHT)
            EditorTool.PRESET_FONT_DIALOGUE -> applyPresetDialogue()
            EditorTool.PRESET_FONT_SHOUT -> applyPresetShout()
            EditorTool.PRESET_FONT_THOUGHT -> applyPresetThought()
            EditorTool.PRESET_FONT_NARRATION -> applyPresetNarration()

            // Style quick actions (#38..#39, #90..#96, #99)
            EditorTool.AUTO_CONTRAST -> toggleSelectedAutoContrast()
            EditorTool.COPY_PASTE_STYLE -> copyOrPasteStyle()
            EditorTool.PRESET_BLACK_ON_WHITE -> applyColorPair(0xFF101010.toInt(), 0xFFFFFFFF.toInt(), 0.09f)
            EditorTool.PRESET_WHITE_ON_BLACK -> applyColorPair(0xFFFFFFFF.toInt(), 0xFF101010.toInt(), 0.11f)
            EditorTool.PRESET_RED_SHOUT -> applyColorPair(0xFFDC2626.toInt(), 0xFFFFFFFF.toInt(), 0.13f, shadow = true)
            EditorTool.PRESET_GOLD_SYSTEM -> applyColorPair(0xFFFACC15.toInt(), 0xFF101010.toInt(), 0.11f, shadow = true)
            EditorTool.SWAP_TEXT_STROKE_COLOR -> swapTextAndStrokeColor()
            EditorTool.NO_STROKE_QUICK -> setSelectedStrokeWidth(0f)
            EditorTool.THICK_STROKE_QUICK -> setSelectedStrokeWidth(0.16f)
            EditorTool.RESET_REGION_STYLE -> resetSelectedStyle()

            // Image FX (#111..#120)
            EditorTool.BRIGHTNESS_UP -> applyImageFx(tool) { img, r -> CanvasRetouch.adjustBrightness(img, r, 14) }
            EditorTool.BRIGHTNESS_DOWN -> applyImageFx(tool) { img, r -> CanvasRetouch.adjustBrightness(img, r, -14) }
            EditorTool.CONTRAST_BOOST -> applyImageFx(tool) { img, r -> CanvasRetouch.adjustContrast(img, r, 1.22f) }
            EditorTool.SHARPEN_CLEAN -> applyImageFx(tool) { img, r -> CanvasRetouch.sharpen(img, r, 0.45f) }
            EditorTool.DENOISE_CLEAN -> applyImageFx(tool) { img, r -> CanvasRetouch.denoise(img, r) }
            EditorTool.WHITES_LEVEL_CLEAN -> applyImageFx(tool) { img, r -> CanvasRetouch.whitenPaper(img, r, 224) }
            EditorTool.GRAYSCALE_PAGE -> applyImageFx(tool) { img, r -> CanvasRetouch.toGrayscale(img, r) }
            EditorTool.SEPIA_FLASHBACK -> applyImageFx(tool) { img, r -> CanvasRetouch.toSepia(img, r) }
            EditorTool.INVERT_RECT_COLORS -> applyImageFx(tool) { img, r -> CanvasRetouch.invertColors(img, r) }
            EditorTool.REVERT_CLEANED_ALL -> revertCleanedAll()

            // Viewport (#121..#132)
            EditorTool.ZOOM_IN -> issueZoom(ZoomAction.ZOOM_IN)
            EditorTool.ZOOM_OUT -> issueZoom(ZoomAction.ZOOM_OUT)
            EditorTool.ZOOM_100_PIXEL -> issueZoom(ZoomAction.ZOOM_100)
            EditorTool.ZOOM_200 -> issueZoom(ZoomAction.ZOOM_200)
            EditorTool.ZOOM_TO_SELECTED -> {
                if (_state.value.selectedRegion == null) notifySelectRegionFirst()
                else issueZoom(ZoomAction.ZOOM_TO_SELECTED)
            }
            EditorTool.FIT_TO_SCREEN -> issueZoom(ZoomAction.FIT)
            EditorTool.TOGGLE_CANVAS_MAX -> toggleDockCollapsed()
            EditorTool.TOGGLE_GRID_OVERLAY -> toggleGrid()
            EditorTool.TOGGLE_BOXES_OVERLAY -> toggleBoxes()
            EditorTool.COMPARE_ORIGINAL_TOGGLE -> toggleOriginal()
            EditorTool.PEEK_CLEANED_ONLY -> togglePeekCleanedOnly()
            EditorTool.LOCK_PAN_SINGLE_FINGER -> {
                val next = !_state.value.lockSingleFingerPan
                _state.value = _state.value.copy(
                    lockSingleFingerPan = next,
                    message = if (next) "Đã khóa chọn: trượt 1 ngón để kéo trang" else "Đã bật chọn & chỉnh khung",
                )
            }

            // Presets (#133..#142)
            EditorTool.SFX_STYLE_PRESET -> applySfxPreset()
            EditorTool.WHISPER_STYLE_PRESET -> applyWhisperPreset()
            EditorTool.SYSTEM_WINDOW_PRESET -> applySystemWindowPreset()
            EditorTool.FLASHBACK_TEXT_PRESET -> applyFlashbackPreset()
            EditorTool.NARRATOR_BOX_PRESET -> applyPresetNarration()
            EditorTool.AUTO_CLEAN_PAGE_TEXT -> transformAllPageText("Dọn dấu toàn trang") { TextEditOperations.cleanManhwaPunctuation(it) }
            EditorTool.ALL_CAPS_PAGE -> transformAllPageText("IN HOA cả trang") { TextEditOperations.toUpperCase(it) }
            EditorTool.SENTENCE_CASE_PAGE -> transformAllPageText("Viết hoa đầu câu cả trang") { TextEditOperations.toSentenceCase(it) }
            EditorTool.RESET_ALL_ROTATIONS -> resetAllRotations()
            EditorTool.REFLOW_ALL_BOXES -> reflowAllBoxes()

            // Page & Export (#50, #143..#150)
            EditorTool.APPLY_STYLE_ALL -> applySelectedStyleToAll()
            EditorTool.RE_OCR_SELECTED -> reOcrSelectedRegion()
            EditorTool.RETRANSLATE_ALL_PAGE -> retranslateAllMissingOrFailed(onlyFailed = false)
            EditorTool.ADD_TRANSLATION_NOTE -> openNoteEditor()
            EditorTool.EXPORT_CLEAN_NO_TEXT -> saveToGallery(cleanedOnly = true)
            EditorTool.EXPORT_PNG_HQ -> saveToGallery(cleanedOnly = false)
            EditorTool.SHARE_PAGE -> share()
            EditorTool.PREV_PAGE -> navigateRelativePage(-1)
            EditorTool.NEXT_PAGE -> navigateRelativePage(1)

            // Interactive / Panel tools
            else -> {
                if (tool == EditorTool.CLONE_STAMP && _state.value.cloneAnchor == null) {
                    _state.value = _state.value.copy(message = "Chạm vào điểm mẫu trên ảnh rồi kéo tô để nhân bản")
                }
            }
        }
    }

    private fun issueZoom(action: ZoomAction) {
        _state.value = _state.value.copy(zoomCommand = ZoomCommand(action, ++zoomNonce))
    }

    fun setAllToolsSheetVisible(visible: Boolean) {
        _state.value = _state.value.copy(showAllToolsSheet = visible)
    }

    fun setFindReplaceVisible(visible: Boolean) {
        _state.value = _state.value.copy(showFindReplaceDialog = visible)
    }

    fun setNoteDialogVisible(visible: Boolean) {
        _state.value = _state.value.copy(showNoteDialog = visible)
    }

    fun updateEditingNote(note: String) {
        _state.value = _state.value.copy(editingNote = note)
    }

    fun saveSelectedNote() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: return
        val regionId = region.id
        val noteText = _state.value.editingNote.trim().ifBlank { null }
        val exists = page.translations.any { it.regionId == regionId }
        val updatedTranslations = if (exists) {
            page.translations.map { tr ->
                if (tr.regionId == regionId) tr.copy(note = noteText) else tr
            }
        } else {
            val fallbackText = _state.value.editingText.ifBlank { region.text }
            page.translations + RegionTranslation(
                regionId = regionId,
                sourceText = region.text,
                translatedText = fallbackText,
                status = TranslationStatus.DONE,
                note = noteText,
            )
        }
        _state.value = _state.value.copy(
            showNoteDialog = false,
            message = if (noteText != null) "Đã lưu ghi chú cho khung #${regionId + 1}" else "Đã xóa ghi chú khung #${regionId + 1}",
        )
        commitPageChange(page, page.copy(translations = updatedTranslations, edited = true), label = "Lưu ghi chú")
    }

    private fun openNoteEditor() {
        val page = _state.value.page ?: return
        val regionId = _state.value.selectedRegionId ?: run {
            notifySelectRegionFirst()
            return
        }
        val currentNote = page.translations.firstOrNull { it.regionId == regionId }?.note.orEmpty()
        _state.value = _state.value.copy(editingNote = currentNote, showNoteDialog = true)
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
        if (next && !current.sourceAvailable) {
            // Without source.jpg the peek used to swap in a null bitmap, which blanks the canvas
            // and looks like the page was lost. Say what is missing and stay on the translation.
            _state.value = current.copy(message = sourceMissingMessage("xem lại bản gốc"))
            return
        }
        clearPreviewOverlay()
        val version = ++displayVersion
        _state.value = current.copy(
            showOriginal = next,
            peekCleanedOnly = if (next) false else current.peekCleanedOnly,
            imageVersion = current.imageVersion + 1,
        )
        viewModelScope.launch {
            if (next) {
                val image = sourceImage(page)?.toImageBitmap()
                if (version != displayVersion) return@launch
                displayBitmap = null
                _state.value = _state.value.copy(image = image)
            } else {
                val display = composed?.toDisplayBitmap()
                if (version != displayVersion) return@launch
                displayBitmap = display
                _state.value = _state.value.copy(image = display?.asImageBitmap())
            }
        }
    }

    private fun togglePeekCleanedOnly() {
        val current = _state.value
        val next = !current.peekCleanedOnly
        clearPreviewOverlay()
        val version = ++displayVersion
        _state.value = current.copy(
            peekCleanedOnly = next,
            showOriginal = false,
            imageVersion = current.imageVersion + 1,
        )
        viewModelScope.launch {
            if (next) {
                val image = cleaned?.toImageBitmap()
                if (version != displayVersion) return@launch
                displayBitmap = null
                _state.value = _state.value.copy(image = image)
            } else {
                val display = composed?.toDisplayBitmap()
                if (version != displayVersion) return@launch
                displayBitmap = display
                _state.value = _state.value.copy(image = display?.asImageBitmap())
            }
        }
    }

    fun toggleBoxes() {
        _state.value = _state.value.copy(showBoxes = !_state.value.showBoxes)
    }

    fun toggleGrid() {
        _state.value = _state.value.copy(showGrid = !_state.value.showGrid)
    }

    fun requestFitZoom() {
        issueZoom(ZoomAction.FIT)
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
            editingNote = translation?.note.orEmpty(),
            pendingMergeSourceId = null,
        )
    }

    // ---- Restore Region to Original Artwork (#51) ----

    fun restoreSelectedRegionToOriginal() {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang khôi phục bản gốc")
            val src = sourceImage(page)
            if (src == null) {
                _state.value = _state.value.copy(busy = false, message = sourceMissingMessage("khôi phục vùng này"))
                return@launch
            }
            val patch = withContext(Dispatchers.Default) {
                CanvasRetouch.restoreRectFromSource(cleanedImage, src, region.box, paddingPx = 4)
            }
            if (patch == null) {
                // Nothing was restored, so hiding the block would leave an empty bubble instead of
                // the original drawing — the "khôi phục" that only made the translation vanish.
                _state.value = _state.value.copy(
                    busy = false,
                    message = "Không khôi phục được vùng #${region.id + 1}: ảnh gốc lệch kích thước " +
                        "hoặc không đọc được vùng này",
                )
                return@launch
            }
            val updatedRegions = page.regions.map {
                if (it.id == region.id) {
                    it.copy(styleOverride = (it.styleOverride ?: RegionStyleOverride.Empty).copy(hidden = true))
                } else {
                    it
                }
            }
            val nextPage = page.copy(regions = updatedRegions, edited = true)
            history.record(
                EditorStep(
                    regionsBefore = page.regions,
                    translationsBefore = page.translations,
                    regionsAfter = updatedRegions,
                    translationsAfter = page.translations,
                    imagePatch = patch,
                    label = "Khôi phục gốc #${region.id + 1}",
                ),
            )
            _state.value = _state.value.copy(message = "Đã khôi phục vùng #${region.id + 1} về bản gốc ban đầu")
            renderAndPersist(nextPage, label = "Đang vẽ lại", dirtyRect = patch.rect)
        }
    }

    // ---- Text Editing Tools (#11..#19, #71..#81) ----

    fun updateEditingText(text: String) {
        _state.value = _state.value.copy(editingText = text)
    }

    fun insertSymbol(symbol: String) {
        _state.value = _state.value.copy(editingText = _state.value.editingText + symbol)
    }

    fun applyEdit() {
        val page = _state.value.page ?: run {
            _state.value = _state.value.copy(message = "Chưa mở được trang nên chưa áp dụng được")
            return
        }
        val regionId = _state.value.selectedRegionId ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, regionId)) return
        val text = _state.value.editingText
        val region = page.regions.firstOrNull { it.id == regionId } ?: return
        val updated = upsertTranslation(page, regionId, text)
        // "Về gốc" hides the block; typing a translation into it and pressing Áp dụng is the user
        // asking for it back, so the hidden flag is cleared instead of writing text that never shows.
        val regions = if (text.isNotBlank() && region.styleOverride?.hidden == true) {
            page.regions.map {
                if (it.id == regionId) {
                    it.copy(styleOverride = (it.styleOverride ?: RegionStyleOverride.Empty).copy(hidden = false))
                } else {
                    it
                }
            }
        } else {
            page.regions
        }
        commitPageChange(page, page.copy(regions = regions, translations = updated, edited = true), label = "Đang vẽ lại")
    }

    private fun restoreSourceText() {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (region.text.isBlank()) {
            _state.value = _state.value.copy(message = "Khung này không còn văn bản gốc để khôi phục")
            return
        }
        _state.value = _state.value.copy(
            editingText = region.text,
            activeCategory = ToolCategory.TEXT,
            activeTool = EditorTool.EDIT_TEXT,
            dockCollapsed = false,
            message = "Đã đưa text gốc vào ô sửa — bấm Áp dụng để cập nhật ảnh",
        )
    }

    private fun transformSelectedText(transform: (String) -> String) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val regionId = region.id
        if (isSelectedLocked(page, regionId)) return
        val currentText = _state.value.editingText.ifBlank {
            page.translations.firstOrNull { it.regionId == regionId }?.translatedText.orEmpty()
        }.ifBlank { region.text }
        val nextText = transform(currentText)
        val updated = upsertTranslation(page, regionId, nextText)
        _state.value = _state.value.copy(editingText = nextText)
        commitPageChange(page, page.copy(translations = updated, edited = true), label = "Đang cập nhật chữ")
    }

    fun wrapSelectedWithBrackets(open: String, close: String) {
        transformSelectedText { TextEditOperations.wrapWithBrackets(it, open, close) }
    }

    fun applyPronounPairsToPageOrSelected(pairs: List<Pair<String, String>>, wholePage: Boolean) {
        if (!wholePage && _state.value.selectedRegionId != null) {
            transformSelectedText { TextEditOperations.applyPronounPairs(it, pairs) }
        } else {
            transformAllPageText("Đã cập nhật xưng hô") { TextEditOperations.applyPronounPairs(it, pairs) }
        }
    }

    private fun wrapSelectedBalanced(lineCount: Int) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val currentText = _state.value.editingText.ifBlank {
            page.translations.firstOrNull { it.regionId == region.id }?.translatedText.orEmpty()
        }
        val wrapped = TextEditOperations.wrapBalancedLines(currentText, lineCount)
        val updatedTranslations = upsertTranslation(page, region.id, wrapped)
        val updatedRegions = page.regions.map {
            if (it.id == region.id) {
                it.copy(styleOverride = (it.styleOverride ?: RegionStyleOverride.Empty).copy(autoWrap = false))
            } else {
                it
            }
        }
        _state.value = _state.value.copy(editingText = wrapped)
        commitPageChange(page, page.copy(regions = updatedRegions, translations = updatedTranslations, edited = true), label = "Chia $lineCount dòng")
    }

    private fun transformAllPageText(label: String, transform: (String) -> String) {
        val page = _state.value.page ?: return
        val updatedTranslations = page.translations.map { tr ->
            val regionLocked = page.regions.firstOrNull { it.id == tr.regionId }?.styleOverride?.locked == true
            if (regionLocked) tr else tr.copy(translatedText = transform(tr.translatedText), status = TranslationStatus.EDITED)
        }
        val selectedText = _state.value.selectedRegionId?.let { id ->
            updatedTranslations.firstOrNull { it.regionId == id }?.translatedText
        }
        _state.value = _state.value.copy(
            editingText = selectedText ?: _state.value.editingText,
            message = label,
        )
        commitPageChange(page, page.copy(translations = updatedTranslations, edited = true), label = label)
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
            message = if (nextAutoWrap) "Đã bật tự động ngắt dòng" else "Đã bật giữ xuống dòng thủ công",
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
        val queryText = region.text.ifBlank {
            _state.value.editingText.ifBlank {
                page.translations.firstOrNull { it.regionId == regionId }?.translatedText.orEmpty()
            }
        }
        if (queryText.isBlank()) {
            _state.value = _state.value.copy(message = "Khung chưa có văn bản để dịch lại")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang dịch lại")
            try {
                // The same service the page used, with the memory switched off: "dịch lại" asks the
                // backend again instead of receiving the line it already remembered, and the prompt,
                // dictionary, quality gate and backups still apply. The rest of the page travels as
                // context so pronouns and names stay consistent with the blocks around this one.
                val provider = container.providerFor(settings)
                val service = TranslationService(
                    provider,
                    backups = container.backupsFor(settings),
                    memory = null,
                    memoryVariant = settings.translationVariant(),
                    maxParallelBatches = settings.provider.parallelBatches,
                    repairer = provider as? DialogueRepairProvider,
                )
                val answer = service.translate(
                    regions = listOf(region),
                    script = if (region.script != SourceScript.AUTO) region.script else settings.sourceScript,
                    target = settings.target,
                    minLetterCount = 0,
                    context = TranslationContext(
                        pageIndex = page.pageIndex + 1,
                        pageCount = page.pageCount,
                        chapterTitle = page.title,
                        sourceLines = page.regions.map { it.text.trim() }.filter { it.isNotEmpty() },
                    ),
                ).asMap()[regionId]
                val fresh = answer?.translatedText?.trim().orEmpty()
                if (answer?.status == TranslationStatus.FAILED ||
                    fresh.isBlank() ||
                    fresh.equals(region.text.trim(), ignoreCase = true)
                ) {
                    _state.value = _state.value.copy(
                        busy = false,
                        message = "Không dịch lại được khung #${region.id + 1}: bộ dịch trả về nguyên văn. " +
                            "Thử lại hoặc đổi bộ dịch trong Cài đặt.",
                    )
                    return@launch
                }
                val updated = upsertTranslation(page, regionId, fresh)
                _state.value = _state.value.copy(editingText = fresh)
                commitPageChange(page, page.copy(translations = updated, edited = true), label = "Đang vẽ lại")
            } catch (error: Exception) {
                _state.value = _state.value.copy(busy = false, message = error.message ?: "Dịch lại thất bại")
            }
        }
    }

    private fun retranslateAllMissingOrFailed(onlyFailed: Boolean = true) {
        val page = _state.value.page ?: return
        val targets = page.regions.filter { region ->
            if (region.styleOverride?.locked == true || region.text.isBlank()) return@filter false
            if (!onlyFailed) return@filter true
            val tr = page.translations.firstOrNull { it.regionId == region.id }
            tr == null ||
                tr.translatedText.isBlank() ||
                tr.status == TranslationStatus.FAILED ||
                tr.status == TranslationStatus.SKIPPED ||
                tr.translatedText.trim().equals(region.text.trim(), ignoreCase = true)
        }
        if (targets.isEmpty()) {
            _state.value = _state.value.copy(message = "Không có khung nào cần dịch lại")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang dịch ${targets.size} khung")
            try {
                // The service batches, retries and remembers: one huge request loses lines and
                // shifts every answer by one when the backend returns fewer texts than asked.
                val provider = container.providerFor(settings)
                val service = TranslationService(
                    provider,
                    backups = container.backupsFor(settings),
                    memory = container.translationMemory,
                    memoryVariant = settings.translationVariant(),
                    maxParallelBatches = settings.provider.parallelBatches,
                    repairer = provider as? DialogueRepairProvider,
                )
                val results = service.translate(
                    regions = targets,
                    script = settings.sourceScript,
                    target = settings.target,
                    minLetterCount = 0,
                ).asMap()
                var updatedTranslations = page.translations
                targets.forEach { region ->
                    val ans = results[region.id]?.translatedText.orEmpty()
                    if (ans.isNotBlank() && !ans.trim().equals(region.text.trim(), ignoreCase = true)) {
                        val prevNote = updatedTranslations.firstOrNull { it.regionId == region.id }?.note
                        updatedTranslations = updatedTranslations.filterNot { it.regionId == region.id } +
                            RegionTranslation(region.id, region.text, ans, TranslationStatus.EDITED, note = prevNote)
                    }
                }
                val selText = _state.value.selectedRegionId?.let { id ->
                    updatedTranslations.firstOrNull { it.regionId == id }?.translatedText
                }
                _state.value = _state.value.copy(
                    editingText = selText ?: _state.value.editingText,
                    message = "Đã dịch xong ${targets.size} khung",
                )
                commitPageChange(page, page.copy(translations = updatedTranslations, edited = true), label = "Đang vẽ lại")
            } catch (error: Exception) {
                _state.value = _state.value.copy(busy = false, message = error.message ?: "Dịch hàng loạt thất bại")
            }
        }
    }

    // ---- Region Geometry & Order Tools (#1..#10, #52..#70) ----

    fun setNudgeStep(stepPx: Int) {
        _state.value = _state.value.copy(nudgeStepPx = stepPx.coerceIn(1, 24))
    }

    fun setFontSizeStep(stepPx: Float) {
        _state.value = _state.value.copy(fontSizeStepPx = stepPx.coerceIn(1f, 10f))
    }

    fun moveSelectedRegionBy(dx: Int, dy: Int) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            if (dx != 0 || dy != 0) notifySelectRegionFirst()
            return
        }
        if (region.styleOverride?.locked == true || (dx == 0 && dy == 0)) return
        val moved = TextEditOperations.moveRegion(region, dx, dy, page.width, page.height)
        val updatedRegions = page.regions.map { if (it.id == region.id) moved else it }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang di chuyển")
    }

    fun resizeSelectedRegion(newBox: RectI) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: return
        if (region.styleOverride?.locked == true) return
        val (resized, item) = resizeAndFit(page, region, newBox)
        val updatedRegions = page.regions.map { if (it.id == region.id) resized else it }
        commitPageChange(
            page,
            page.copy(regions = updatedRegions, edited = true),
            label = "Đang đổi cỡ khung",
            skipNormalize = true,
            precomputedItems = mapOf(resized.id to item),
        )
    }

    /**
     * Re-wraps the selected block for a frame the reader is still dragging.
     *
     * Returns the frame the block was drawn in, which is the one the reader dragged grown to the
     * height the text needs, so the outline on screen matches the text inside it.
     */
    fun previewResizeSelected(newBox: RectI): RectI? {
        val current = _state.value
        val page = current.page ?: return null
        val region = current.selectedRegion ?: return null
        if (region.styleOverride?.locked == true) return null
        if (current.showOriginal || current.peekCleanedOnly) return null
        val (resized, item) = resizeAndFit(page, region, newBox)
        renderPreviewOverlay(region, resized, item)
        return resized.box
    }

    /** Drops the live preview without touching the committed page. */
    fun cancelPreview() {
        clearPreviewOverlay()
    }

    private fun clearPreviewOverlay() {
        if (_previewOverlay.value != null) _previewOverlay.value = null
    }

    /**
     * Locks the size the block is currently drawn at before its frame becomes a hand-drawn one.
     *
     * A block whose translation was auto-fitted to its OCR box can be drawn smaller than the
     * source lettering was measured at. Without pinning that displayed size, the first drag of
     * the frame switched the block to the source size and the text jumped larger under the finger.
     */
    private fun lockFrameSize(region: TextRegion): TextRegion {
        val override = region.styleOverride ?: RegionStyleOverride.Empty
        val pinnedSize = override.fontSizePx
        if (pinnedSize != null && pinnedSize > 0f) return region
        val rendered = _state.value.renderedFontSizes[region.id]
            ?: lastRender?.fontSizes?.get(region.id)
            ?: region.originalTextSizePx.takeIf { it > 0f }
            ?: 24f
        return region.copy(styleOverride = override.copy(fontSizePx = rendered))
    }

    private fun resizeAndFit(
        page: SavedPage,
        before: TextRegion,
        newBox: RectI,
    ): Pair<TextRegion, RenderItem?> {
        val locked = lockFrameSize(before)
        val raw = TextEditOperations.resizeRegion(locked, newBox, page.width, page.height)
        val rawItem = planBlock(page, raw)
        val fitted = fitFrameToText(page, locked, raw, rawItem)
        val item = if (fitted != raw && rawItem != null) refitItem(rawItem, fitted) else rawItem
        return fitted to item
    }

    /**
     * Moves an already wrapped block into the frame it was fitted to.
     *
     * A hand-drawn frame wraps at a fixed size, so growing its height only changes where the block
     * is centred; re-running the whole layout for every pointer move was wasted work.
     */
    private fun refitItem(item: RenderItem, region: TextRegion): RenderItem {
        val layout = item.layout
        if (layout.lines.isEmpty()) return item
        val box = region.uprightBox()
        if (layout.box == box) return item
        return item.copy(layout = layout.reboxed(box))
    }

    private fun planBlock(
        page: SavedPage,
        region: TextRegion,
        pageLetteringPx: Float? = lastRender?.pageLetteringPx,
        pageStrokeRatio: Float? = lastRender?.pageStrokeRatio,
    ): RenderItem? {
        val cleanedImage = cleaned ?: return null
        val translation = page.translations.firstOrNull { it.regionId == region.id }
        return runCatching {
            container.engine.planItem(
                cleaned = cleanedImage,
                region = region,
                translation = translation,
                settings = settings,
                pageLetteringPx = pageLetteringPx,
                pageStrokeRatio = pageStrokeRatio,
                forceRegionBoxContainer = true,
            )
        }.getOrNull()
    }

    /**
     * Outer reach of a block beyond its frame: the outline, shadow and backdrop plate scale with
     * the lettering, not with the frame height. Using the frame height made a tall frame drag a
     * huge rectangle around it for no reason.
     */
    private fun renderMarginFor(region: TextRegion, item: RenderItem?): Int {
        val layout = item?.layout
        val textSize = layout?.textSizePx?.takeIf { it > 0f }
            ?: region.originalTextSizePx.takeIf { it > 0f }
            ?: 24f
        val platePad = item?.platePaddingPx?.takeIf { it > 0f } ?: ((layout?.padding ?: 0f) * 0.5f)
        val base = maxOf(24, ceil(textSize * 1.5f + 8f + platePad).toInt())
        val rotated = region.rotationDegrees != 0f ||
            (item?.rotationDegrees ?: 0f) != 0f ||
            item?.lineRotationsDegrees?.any { it != 0f } == true
        if (!rotated) return base
        val box = layout?.box ?: region.box.union(region.uprightBox())
        val reach = ceil(hypot(box.width.toDouble(), box.height.toDouble()) / 2.0).toInt()
        return maxOf(base, reach)
    }

    /**
     * Draws the block the reader is dragging into a small overlay bitmap.
     *
     * The committed page bitmap is left untouched while the finger moves, so Compose keeps its
     * texture and only the small dirty rectangle is uploaded per preview. The overlay is cleared
     * on release or cancellation, which also removes any ghost of an interrupted gesture.
     */
    private fun renderPreviewOverlay(before: TextRegion, after: TextRegion, item: RenderItem?) {
        val current = _state.value
        if (current.showOriginal || current.peekCleanedOnly) return
        val cleanedImage = cleaned ?: return
        val pageW = cleanedImage.width
        val pageH = cleanedImage.height
        val oldItem = lastRender?.items?.firstOrNull { it.regionId == before.id }
        var area = before.box.union(after.box)
        oldItem?.layout?.box?.let { area = area.union(it) }
        item?.layout?.box?.let { area = area.union(it) }
        val margin = maxOf(renderMarginFor(before, oldItem), renderMarginFor(after, item))
        val clear = area.expanded(margin).clamped(pageW, pageH) ?: return
        val buffer = previewBufferFor(clear.width, clear.height, pageW, pageH)
        buffer.setPixels(
            cleanedImage.pixels,
            clear.top * pageW + clear.left,
            pageW,
            0,
            0,
            clear.width,
            clear.height,
        )
        if (item != null) {
            container.engine.drawOnto(
                bitmap = buffer,
                page = cleanedImage,
                item = item,
                originX = clear.left,
                originY = clear.top,
                clipLeft = 0,
                clipTop = 0,
                clipWidth = clear.width,
                clipHeight = clear.height,
            )
        }
        _previewOverlay.value = CanvasPreviewOverlay(
            image = buffer.asImageBitmap(),
            left = clear.left,
            top = clear.top,
            width = clear.width,
            height = clear.height,
            nonce = ++previewNonce,
        )
    }

    private fun previewBufferFor(width: Int, height: Int, pageWidth: Int, pageHeight: Int): Bitmap {
        val slot = previewBufferIndex
        previewBufferIndex = 1 - slot
        val existing = previewBuffers[slot]
        if (existing != null && !existing.isRecycled && existing.width >= width && existing.height >= height) {
            return existing
        }
        val allocW = maxOf(width, existing?.width ?: 0, (width * 1.25f).toInt()).coerceAtMost(pageWidth)
        val allocH = maxOf(height, existing?.height ?: 0, (height * 1.25f).toInt()).coerceAtMost(pageHeight)
        val next = Bitmap.createBitmap(
            allocW.coerceAtLeast(width),
            allocH.coerceAtLeast(height),
            Bitmap.Config.ARGB_8888,
        )
        previewBuffers[slot] = next
        return next
    }

    /**
     * Grows a hand-drawn frame until it holds the block it wraps.
     *
     * The frame the reader drags is the width the text is set in, and a narrower frame takes more
     * lines at the same size. The layout is planned with the same cleaned page and page metrics
     * the renderer uses, so the frame grows to the height the block is really drawn at. The frame
     * only ever grows: a reader who dragged it taller than the text keeps the room they asked for.
     */
    private fun fitFrameToText(
        page: SavedPage,
        before: TextRegion,
        after: TextRegion,
        item: RenderItem?,
    ): TextRegion {
        val layout = item?.layout ?: return after
        if (layout.lines.isEmpty()) return after
        val growUp = before.box.top != after.box.top && before.box.bottom == after.box.bottom
        return TextEditOperations.fitFrameToLayout(after, layout, page.height, growUp)
    }

    /**
     * Fits hand-drawn frames whose text or style changed, so no edit can leave a block outside
     * the frame it belongs to. Frames that did not change are left untouched.
     */
    private fun fitManualFrameRegions(
        page: SavedPage,
        previous: SavedPage?,
        plannedItems: MutableMap<Int, RenderItem?>? = null,
        pageLetteringPx: Float? = lastRender?.pageLetteringPx,
        pageStrokeRatio: Float? = lastRender?.pageStrokeRatio,
    ): SavedPage {
        val prevRegions = previous?.regions?.associateBy { it.id }
        val prevTranslations = previous?.translations?.associateBy { it.regionId } ?: emptyMap()
        val translations = page.translations.associateBy { it.regionId }
        var changed = false
        val fittedRegions = page.regions.map { region ->
            if (region.styleOverride?.frameIsContainer != true) return@map region
            if (previous != null &&
                prevRegions?.get(region.id) == region &&
                prevTranslations[region.id] == translations[region.id]
            ) {
                return@map region
            }
            val item = planBlock(page, region, pageLetteringPx, pageStrokeRatio)
            if (item == null || item.layout.lines.isEmpty()) {
                plannedItems?.put(region.id, null)
                return@map region
            }
            val fitted = TextEditOperations.fitFrameToLayout(region, item.layout, page.height, growUp = false)
            if (fitted != region) changed = true
            plannedItems?.put(region.id, if (fitted != region) refitItem(item, fitted) else item)
            fitted
        }
        return if (changed) page.copy(regions = fittedRegions) else page
    }

    fun expandOrShrinkSelected(deltaPx: Int) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val b = region.box
        val target = RectI(b.left - deltaPx, b.top - deltaPx, b.right + deltaPx, b.bottom + deltaPx)
        val (updated, item) = resizeAndFit(page, region, target)
        val updatedRegions = page.regions.map { if (it.id == region.id) updated else it }
        commitPageChange(
            page,
            page.copy(regions = updatedRegions, edited = true),
            label = "Đổi cỡ khung",
            skipNormalize = true,
            precomputedItems = mapOf(updated.id to item),
        )
    }

    fun resizeSelectedRegionByDelta(dWidthPx: Int, dHeightPx: Int) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val b = region.box
        val dwHalf = dWidthPx / 2
        val dhHalf = dHeightPx / 2
        val target = RectI(
            left = b.left - dwHalf,
            top = b.top - dhHalf,
            right = b.right + (dWidthPx - dwHalf),
            bottom = b.bottom + (dHeightPx - dhHalf),
        )
        val (resized, item) = resizeAndFit(page, region, target)
        val updatedRegions = page.regions.map { if (it.id == region.id) resized else it }
        commitPageChange(
            page,
            page.copy(regions = updatedRegions, edited = true),
            label = "Đổi cỡ khung",
            skipNormalize = true,
            precomputedItems = mapOf(resized.id to item),
        )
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
            dockCollapsed = false,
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
        _state.value = _state.value.copy(selectedRegionId = newId, editingText = dupTr.translatedText)
        commitPageChange(
            page,
            page.copy(regions = page.regions + dupRegion, translations = page.translations + dupTr, edited = true),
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
        val existingSource = _state.value.pendingMergeSourceId
        if (existingSource != null) {
            mergeWithNextRegion()
            return
        }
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
            message = "Chạm vào khung thứ 2 trên ảnh để gộp với #${region.id + 1} (hoặc bấm Gộp lại để gộp khung kế tiếp)",
        )
    }

    fun mergeWithNextRegion() {
        val page = _state.value.page ?: return
        val sourceId = _state.value.pendingMergeSourceId ?: _state.value.selectedRegionId ?: return
        val idx = page.regions.indexOfFirst { it.id == sourceId }
        val next = page.regions.getOrNull(idx + 1) ?: page.regions.firstOrNull { it.id != sourceId }
        if (next == null) {
            _state.value = _state.value.copy(pendingMergeSourceId = null, message = "Không tìm thấy khung thứ 2 để gộp")
            return
        }
        mergeRegions(sourceId, next.id)
    }

    fun cancelMerge() {
        _state.value = _state.value.copy(pendingMergeSourceId = null, activeTool = EditorTool.SELECT_MOVE)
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
        val updatedRegions = page.regions.filterNot { it.id == secondId }.map { if (it.id == firstId) merged else it }
        val updatedTranslations = page.translations.filterNot { it.regionId == firstId || it.regionId == secondId } + mergedTr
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
        _state.value = _state.value.copy(editingText = split.second.first().translatedText)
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
        commitPageChange(
            page,
            page.copy(regions = page.regions.map { if (it.id == region.id) centered else it }, edited = true),
            label = "Căn giữa ngang",
        )
    }

    private fun centerSelectedVertically() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val centered = TextEditOperations.centerVertically(region, page.height)
        commitPageChange(
            page,
            page.copy(regions = page.regions.map { if (it.id == region.id) centered else it }, edited = true),
            label = "Căn giữa dọc",
        )
    }

    private fun alignSelectedToMargin(alignLeft: Boolean) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val aligned = TextEditOperations.alignToPageMargin(region, page.width, alignLeft)
        commitPageChange(
            page,
            page.copy(regions = page.regions.map { if (it.id == region.id) aligned else it }, edited = true),
            label = if (alignLeft) "Sát trái" else "Sát phải",
        )
    }

    private fun matchPreviousRegionSize() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val idx = page.regions.indexOfFirst { it.id == region.id }
        val prev = page.regions.getOrNull(idx - 1) ?: page.regions.firstOrNull { it.id != region.id } ?: run {
            _state.value = _state.value.copy(message = "Cần ít nhất 2 khung để đồng bộ kích thước")
            return
        }
        val updated = TextEditOperations.matchSizeOf(region, prev, page.width, page.height)
        _state.value = _state.value.copy(message = "Đã đặt cỡ khung #${region.id + 1} giống #${prev.id + 1}")
        commitPageChange(
            page,
            page.copy(regions = page.regions.map { if (it.id == region.id) updated else it }, edited = true),
            label = "Khớp cỡ khung",
        )
    }

    private fun snapCenterToPreviousRegion() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val idx = page.regions.indexOfFirst { it.id == region.id }
        val prev = page.regions.getOrNull(idx - 1) ?: page.regions.firstOrNull { it.id != region.id } ?: run {
            _state.value = _state.value.copy(message = "Cần ít nhất 2 khung để căn thẳng tâm")
            return
        }
        val updated = TextEditOperations.snapCenterXTo(region, prev, page.width, page.height)
        _state.value = _state.value.copy(message = "Đã căn thẳng tâm #${region.id + 1} theo #${prev.id + 1}")
        commitPageChange(
            page,
            page.copy(regions = page.regions.map { if (it.id == region.id) updated else it }, edited = true),
            label = "Thẳng tâm khung",
        )
    }

    private fun shiftZOrder(toFront: Boolean) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val targetZ = if (toFront) {
            (page.regions.maxOfOrNull { it.styleOverride?.zOrder ?: 0 } ?: 0) + 1
        } else {
            (page.regions.minOfOrNull { it.styleOverride?.zOrder ?: 0 } ?: 0) - 1
        }
        _state.value = _state.value.copy(
            message = if (toFront) "Đã đưa khung #${region.id + 1} lên lớp trên cùng" else "Đã đẩy khung #${region.id + 1} xuống lớp dưới cùng",
        )
        updateSelectedOverride { it.copy(zOrder = targetZ) }
    }

    private fun selectRelativeRegion(delta: Int) {
        val page = _state.value.page ?: return
        if (page.regions.isEmpty()) {
            _state.value = _state.value.copy(message = "Trang hiện chưa có khung chữ nào")
            return
        }
        val currentIdx = page.regions.indexOfFirst { it.id == _state.value.selectedRegionId }
        val nextIdx = if (currentIdx < 0) 0 else (currentIdx + delta + page.regions.size) % page.regions.size
        selectRegion(page.regions[nextIdx].id)
    }

    private fun deleteEmptyRegions() {
        val page = _state.value.page ?: return
        val emptyIds = page.regions.filter { region ->
            val tr = page.translations.firstOrNull { it.regionId == region.id }
            (tr?.translatedText.isNullOrBlank() && region.text.isBlank()) && region.styleOverride?.locked != true
        }.map { it.id }.toSet()
        if (emptyIds.isEmpty()) {
            _state.value = _state.value.copy(message = "Không có khung rỗng nào")
            return
        }
        val keptRegions = page.regions.filterNot { it.id in emptyIds }
        val keptTranslations = page.translations.filterNot { it.regionId in emptyIds }
        val sel = _state.value.selectedRegionId?.takeIf { it !in emptyIds }
        _state.value = _state.value.copy(selectedRegionId = sel, message = "Đã xóa ${emptyIds.size} khung rỗng")
        commitPageChange(page, page.copy(regions = keptRegions, translations = keptTranslations, edited = true), label = "Dọn khung rỗng")
    }

    private fun unlockAllRegions() {
        val page = _state.value.page ?: return
        val lockedCount = page.regions.count { it.styleOverride?.locked == true }
        if (lockedCount == 0) {
            _state.value = _state.value.copy(message = "Không có khung nào đang bị khóa")
            return
        }
        val updated = page.regions.map { r ->
            val ov = r.styleOverride
            if (ov?.locked == true) r.copy(styleOverride = ov.copy(locked = false)) else r
        }
        _state.value = _state.value.copy(message = "Đã mở khóa $lockedCount khung")
        commitPageChange(page, page.copy(regions = updated, edited = true), label = "Mở khóa hết")
    }

    private fun showAllRegions() {
        val page = _state.value.page ?: return
        val hiddenCount = page.regions.count { it.styleOverride?.hidden == true }
        if (hiddenCount == 0) {
            _state.value = _state.value.copy(message = "Tất cả khung đang hiển thị sẵn")
            return
        }
        val updated = page.regions.map { r ->
            val ov = r.styleOverride
            if (ov?.hidden == true) r.copy(styleOverride = ov.copy(hidden = false)) else r
        }
        _state.value = _state.value.copy(message = "Đã hiện lại $hiddenCount khung ẩn")
        commitPageChange(page, page.copy(regions = updated, edited = true), label = "Hiện hết khung")
    }

    private fun sortRegionsReadingOrder() {
        val page = _state.value.page ?: return
        val sorted = TextEditOperations.sortReadingOrder(page.regions)
        val idMap = sorted.mapIndexed { idx, r -> r.id to idx }.toMap()
        val renumberedRegions = sorted.mapIndexed { idx, r -> r.copy(id = idx) }
        val renumberedTranslations = page.translations.mapNotNull { tr ->
            idMap[tr.regionId]?.let { newId -> tr.copy(regionId = newId) }
        }
        val nextSelected = _state.value.selectedRegionId?.let { idMap[it] }
        _state.value = _state.value.copy(selectedRegionId = nextSelected, message = "Đã sắp xếp thứ tự đọc chuẩn")
        commitPageChange(page, page.copy(regions = renumberedRegions, translations = renumberedTranslations, edited = true), label = "Sắp xếp")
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
            } else it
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
            } else it
        }
        _state.value = _state.value.copy(
            message = if (nextHidden) "Đã ẩn chữ khung #${region.id + 1}" else "Đã hiện chữ khung #${region.id + 1}",
        )
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang vẽ lại")
    }

    // ---- Typography & Presets (#20..#30, #82..#88, #133..#142) ----

    fun setSelectedFont(family: FontFamilyKind?, customAssetPath: String? = null) {
        updateSelectedOverride { current ->
            current.copy(
                fontFamily = if (customAssetPath != null) FontFamilyKind.CUSTOM else family,
                customAssetPath = customAssetPath,
            )
        }
    }

    fun setSelectedFontSize(sizePx: Float?) {
        updateSelectedOverride {
            if (sizePx == null) {
                // Auto-fit returns the block to the layout engine inside its frame; keeping the
                // hand-drawn flag would pin it to the old source size instead.
                it.copy(fontSizePx = null, frameIsContainer = false)
            } else {
                it.copy(fontSizePx = sizePx.coerceIn(8f, 140f))
            }
        }
    }

    private fun stepSelectedFontSize(delta: Float) {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val current = region.styleOverride?.fontSizePx
            ?: _state.value.renderedFontSizes[region.id]
            ?: region.originalTextSizePx.takeIf { it > 0f }
            ?: 24f
        setSelectedFontSize((current + delta).coerceIn(8f, 140f))
    }

    fun setSelectedWeight(weight: FontWeightLevel) {
        updateSelectedOverride { it.copy(fontWeight = weight) }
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
        updateSelectedOverride { it.copy(fontWeight = nextWeight) }
    }

    fun toggleItalicSelected() {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val currentItalic = region.styleOverride?.italic ?: region.font.italic
        updateSelectedOverride { it.copy(italic = !currentItalic) }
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
                    uprightWidthPx = if (clamped == 0f) 0 else it.uprightWidthPx.takeIf { w -> w > 0 } ?: it.box.width,
                    uprightHeightPx = if (clamped == 0f) 0 else it.uprightHeightPx.takeIf { h -> h > 0 } ?: it.box.height,
                    lineAnglesDegrees = emptyList(),
                )
            } else it
        }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang xoay chữ")
    }

    private fun applyPresetDialogue() {
        updateSelectedOverride {
            it.copy(
                fontFamily = FontFamilyKind.SANS,
                fontWeight = FontWeightLevel.BOLD,
                italic = false,
                customAssetPath = null,
                alignment = TextAlignment.CENTER,
                strokeWidthFactor = 0.08f,
                opacity = 1f,
                backgroundColorArgb = 0,
            )
        }
    }

    private fun applyPresetShout() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val text = TextEditOperations.toUpperCase(_state.value.editingText.ifBlank {
            page.translations.firstOrNull { it.regionId == region.id }?.translatedText.orEmpty()
        })
        val updatedTr = upsertTranslation(page, region.id, text)
        val updatedRegion = region.copy(
            styleOverride = (region.styleOverride ?: RegionStyleOverride.Empty).copy(
                fontFamily = FontFamilyKind.CONDENSED,
                fontWeight = FontWeightLevel.BLACK,
                italic = false,
                customAssetPath = null,
                alignment = TextAlignment.CENTER,
                strokeWidthFactor = 0.14f,
                shadowEnabled = true,
            ),
        )
        _state.value = _state.value.copy(editingText = text)
        commitPageChange(
            page,
            page.copy(
                regions = page.regions.map { if (it.id == region.id) updatedRegion else it },
                translations = updatedTr,
                edited = true,
            ),
            label = "Preset Hét",
        )
    }

    private fun applyPresetThought() {
        updateSelectedOverride {
            it.copy(
                fontFamily = FontFamilyKind.SANS,
                fontWeight = FontWeightLevel.REGULAR,
                italic = true,
                customAssetPath = null,
                opacity = 0.86f,
                shadowEnabled = false,
            )
        }
    }

    private fun applyPresetNarration() {
        updateSelectedOverride {
            it.copy(
                fontFamily = FontFamilyKind.SERIF,
                fontWeight = FontWeightLevel.REGULAR,
                italic = false,
                customAssetPath = null,
                alignment = TextAlignment.LEFT,
                textColorArgb = 0xFF101010.toInt(),
                strokeColorArgb = 0xFFFFFFFF.toInt(),
                strokeWidthFactor = 0f,
                autoContrast = false,
                backgroundColorArgb = 0xF5FFFFFF.toInt(),
                plateShape = PlateShape.RECTANGLE,
                platePaddingPx = 8f,
            )
        }
    }

    private fun applySfxPreset() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val raw = _state.value.editingText.ifBlank {
            page.translations.firstOrNull { it.regionId == region.id }?.translatedText.orEmpty()
        }.ifBlank { region.text }
        val text = TextEditOperations.toUpperCase(raw)
        val updatedTr = upsertTranslation(page, region.id, text)
        val updatedRegion = region.copy(
            rotationDegrees = -10f,
            uprightWidthPx = region.uprightWidthPx.takeIf { it > 0 } ?: region.box.width,
            uprightHeightPx = region.uprightHeightPx.takeIf { it > 0 } ?: region.box.height,
            lineAnglesDegrees = emptyList(),
            styleOverride = (region.styleOverride ?: RegionStyleOverride.Empty).copy(
                fontFamily = FontFamilyKind.CONDENSED,
                fontWeight = FontWeightLevel.BLACK,
                customAssetPath = null,
                textColorArgb = 0xFFDC2626.toInt(),
                strokeColorArgb = 0xFFFFFFFF.toInt(),
                strokeWidthFactor = 0.16f,
                shadowEnabled = true,
                autoContrast = false,
            ),
        )
        _state.value = _state.value.copy(editingText = text)
        commitPageChange(
            page,
            page.copy(
                regions = page.regions.map { if (it.id == region.id) updatedRegion else it },
                translations = updatedTr,
                edited = true,
            ),
            label = "Preset SFX",
        )
    }

    private fun applyWhisperPreset() {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val baseSize = region.originalTextSizePx.takeIf { it > 0f } ?: 22f
        updateSelectedOverride {
            it.copy(
                fontFamily = FontFamilyKind.SANS,
                fontWeight = FontWeightLevel.REGULAR,
                italic = true,
                customAssetPath = null,
                fontSizePx = (baseSize * 0.78f).coerceAtLeast(11f),
                opacity = 0.72f,
                shadowEnabled = false,
            )
        }
    }

    private fun applySystemWindowPreset() {
        updateSelectedOverride {
            it.copy(
                fontFamily = FontFamilyKind.MONOSPACE,
                fontWeight = FontWeightLevel.BOLD,
                italic = false,
                customAssetPath = null,
                alignment = TextAlignment.CENTER,
                textColorArgb = 0xFF38BDF8.toInt(),
                strokeColorArgb = 0xFF0F172A.toInt(),
                strokeWidthFactor = 0.08f,
                backgroundColorArgb = 0xE60F172A.toInt(),
                plateShape = PlateShape.ROUNDED,
                platePaddingPx = 8f,
                autoContrast = false,
                shadowEnabled = true,
            )
        }
    }

    private fun applyFlashbackPreset() {
        updateSelectedOverride {
            it.copy(
                fontFamily = FontFamilyKind.SERIF,
                fontWeight = FontWeightLevel.REGULAR,
                italic = true,
                customAssetPath = null,
                textColorArgb = 0xFFFFFFFF.toInt(),
                strokeColorArgb = 0xFF101010.toInt(),
                strokeWidthFactor = 0.12f,
                autoContrast = false,
            )
        }
    }

    private fun resetAllRotations() {
        val page = _state.value.page ?: return
        val updated = page.regions.map { r ->
            if (r.styleOverride?.locked == true) r
            else r.copy(rotationDegrees = 0f, uprightWidthPx = 0, uprightHeightPx = 0, lineAnglesDegrees = emptyList())
        }
        _state.value = _state.value.copy(message = "Đã đưa toàn bộ góc xoay về 0°")
        commitPageChange(page, page.copy(regions = updated, edited = true), label = "Về 0° hết")
    }

    private fun reflowAllBoxes() {
        val page = _state.value.page ?: return
        val updated = page.regions.map { r ->
            if (r.styleOverride?.locked == true) r
            else r.copy(
                styleOverride = (r.styleOverride ?: RegionStyleOverride.Empty).copy(
                    autoWrap = true,
                    fontSizePx = null,
                    frameIsContainer = false,
                ),
            )
        }
        _state.value = _state.value.copy(message = "Đã cân dòng & cỡ chữ tự động cho toàn trang")
        commitPageChange(page, page.copy(regions = updated, edited = true), label = "Cân dòng hết")
    }

    // ---- Color, Stroke, Shadow & Style Tools (#31..#39, #89..#99) ----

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
            it.copy(shadowEnabled = enabled, shadowColorArgb = colorArgb ?: it.shadowColorArgb)
        }
    }

    fun setSelectedShadowGeometry(offsetX: Float?, offsetY: Float?, spreadPx: Float?) {
        updateSelectedOverride {
            it.copy(
                shadowEnabled = true,
                shadowOffsetX = offsetX?.coerceIn(-16f, 16f),
                shadowOffsetY = offsetY?.coerceIn(-16f, 16f),
                shadowSpreadPx = spreadPx?.coerceIn(0f, 24f),
            )
        }
    }

    fun setSelectedOpacity(opacity: Float?) {
        updateSelectedOverride { it.copy(opacity = opacity?.coerceIn(0.1f, 1f)) }
    }

    fun setSelectedPlateBackground(colorArgb: Int?) {
        updateSelectedOverride { it.copy(backgroundColorArgb = colorArgb ?: 0) }
    }

    fun setSelectedPlateStyle(shape: PlateShape, paddingPx: Float?) {
        updateSelectedOverride {
            it.copy(
                plateShape = shape,
                platePaddingPx = paddingPx?.coerceIn(0f, 32f),
            )
        }
    }

    private fun applyColorPair(textArgb: Int, strokeArgb: Int, strokeWidth: Float, shadow: Boolean? = null) {
        updateSelectedOverride {
            it.copy(
                textColorArgb = textArgb,
                strokeColorArgb = strokeArgb,
                strokeWidthFactor = strokeWidth,
                autoContrast = false,
                shadowEnabled = shadow ?: it.shadowEnabled,
            )
        }
    }

    private fun swapTextAndStrokeColor() {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val ov = region.styleOverride ?: RegionStyleOverride.Empty
        val curText = ov.textColorArgb ?: 0xFF101010.toInt()
        val curStroke = ov.strokeColorArgb ?: 0xFFFFFFFF.toInt()
        updateSelectedOverride {
            it.copy(textColorArgb = curStroke, strokeColorArgb = curText, autoContrast = false)
        }
    }

    private fun resetSelectedStyle() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val updated = page.regions.map { if (it.id == region.id) it.copy(styleOverride = null) else it }
        _state.value = _state.value.copy(message = "Đã đặt lại style mặc định cho khung #${region.id + 1}")
        commitPageChange(page, page.copy(regions = updated, edited = true), label = "Reset Style")
    }

    private fun toggleSelectedAutoContrast() {
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        val current = region.styleOverride?.autoContrast ?: true
        val next = !current
        updateSelectedOverride {
            if (next) it.copy(autoContrast = true, textColorArgb = null)
            else it.copy(autoContrast = false)
        }
        _state.value = _state.value.copy(
            message = if (next) "Đã bật tự động tương phản Đen/Trắng theo nền" else "Đã tắt tự động tương phản",
        )
    }

    fun setEyedropperTarget(target: EyedropperTarget) {
        _state.value = _state.value.copy(eyedropperTarget = target, activeTool = EditorTool.EYEDROPPER)
    }

    fun handleCanvasTapEyedropperOrBucket(imageX: Int, imageY: Int) {
        val tool = _state.value.activeTool
        if (tool == EditorTool.FLOOD_FILL_BUCKET) {
            applyFloodFillAt(imageX, imageY)
        } else {
            pickColorFromCanvas(imageX, imageY)
        }
    }

    fun pickColorFromCanvas(imageX: Int, imageY: Int) {
        val sourceImg = if (_state.value.showOriginal) source else (composed ?: cleaned)
        val img = sourceImg ?: return
        val sampled = CanvasRetouch.sampleColor(img, imageX, imageY, radius = 2)
        _state.value = _state.value.copy(sampledColorArgb = sampled)
        when (_state.value.eyedropperTarget) {
            EyedropperTarget.TEXT_COLOR -> {
                if (_state.value.selectedRegionId != null) setSelectedTextColor(sampled)
                else _state.value = _state.value.copy(message = "Đã hút màu #${Integer.toHexString(sampled).uppercase()}")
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
        if (copiedStyle == null && _state.value.selectedRegion != null) {
            copySelectedStyle()
        } else if (copiedStyle == null) {
            notifySelectRegionFirst()
        } else {
            _state.value = _state.value.copy(
                message = "Đã mở Copy/Paste Style — chọn Sao chép mới hoặc Dán Style vào khung đang chọn",
            )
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
            if (region.styleOverride?.locked == true) region else region.copy(styleOverride = style)
        }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Áp dụng toàn trang")
        _state.value = _state.value.copy(message = "Đã áp dụng kiểu chữ cho ${updatedRegions.size} khung")
    }

    // ---- Canvas Retouching & Image FX (#40..#46, #100..#120) ----

    fun setRetouchParams(
        colorArgb: Int? = null,
        sizePx: Float? = null,
        hardness: Float? = null,
        strength: Float? = null,
        borderWidthPx: Float? = null,
        tolerance: Float? = null,
        mosaicSize: Int? = null,
        fillUseSampled: Boolean? = null,
        fxWholePage: Boolean? = null,
    ) {
        _state.value = _state.value.copy(
            brushColorArgb = colorArgb ?: _state.value.brushColorArgb,
            brushSizePx = sizePx?.coerceIn(4f, 80f) ?: _state.value.brushSizePx,
            brushHardness = hardness?.coerceIn(0.1f, 1f) ?: _state.value.brushHardness,
            brushStrength = strength?.coerceIn(0.1f, 1f) ?: _state.value.brushStrength,
            shapeBorderWidthPx = borderWidthPx?.coerceIn(0f, 12f) ?: _state.value.shapeBorderWidthPx,
            floodFillTolerance = tolerance?.coerceIn(5f, 90f) ?: _state.value.floodFillTolerance,
            mosaicBlockSize = mosaicSize?.coerceIn(4, 32) ?: _state.value.mosaicBlockSize,
            fillRectUseSampledPaper = fillUseSampled ?: _state.value.fillRectUseSampledPaper,
            fxApplyWholePage = fxWholePage ?: _state.value.fxApplyWholePage,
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

    private fun applyFloodFillAt(imageX: Int, imageY: Int) {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val color = _state.value.brushColorArgb
        val tol = _state.value.floodFillTolerance
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang đổ màu")
            val patch = withContext(Dispatchers.Default) {
                CanvasRetouch.floodFillBucket(cleanedImage, imageX, imageY, color, tol)
            }
            if (patch == null) {
                _state.value = _state.value.copy(
                    busy = false,
                    message = "Vùng chạm gần trùng màu đang chọn — hãy chọn màu thùng sơn khác",
                )
                return@launch
            }
            history.record(EditorStep(page.regions, page.translations, page.regions, page.translations, patch, "Thùng sơn"))
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại", dirtyRect = patch.rect)
        }
    }

    fun applyRetouchStroke(points: List<PointF2>) {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        if (points.isEmpty()) return
        val s = _state.value
        val tool = s.activeTool
        val radius = s.brushSizePx / 2f

        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang xử lý nét vẽ")
            val patch: ImagePatch? = withContext(Dispatchers.Default) {
                when (tool) {
                    EditorTool.BRUSH_PAINT ->
                        CanvasRetouch.paintBrushStroke(cleanedImage, points, radius, s.brushColorArgb, s.brushHardness, s.brushStrength)
                    EditorTool.RESTORE_ORIGINAL_BRUSH -> {
                        val src = sourceImage(page) ?: return@withContext null
                        CanvasRetouch.restoreFromSourceStroke(cleanedImage, src, points, radius, s.brushHardness)
                    }
                    EditorTool.CLONE_STAMP -> {
                        val a = s.cloneAnchor ?: return@withContext null
                        val first = points.first()
                        CanvasRetouch.cloneStampStroke(cleanedImage, points, a.x - first.x, a.y - first.y, radius, s.brushHardness)
                    }
                    EditorTool.SMART_INPAINT_BRUSH ->
                        CanvasRetouch.smartInpaintStroke(cleanedImage, points, radius, container.onnxBackgroundFiller)
                    EditorTool.BLUR_BRUSH ->
                        CanvasRetouch.blurStroke(cleanedImage, points, radius)
                    EditorTool.SPRAY_HALFTONE_BRUSH ->
                        CanvasRetouch.sprayHalftoneStroke(cleanedImage, points, radius, s.brushStrength)
                    EditorTool.PIXELATE_BRUSH ->
                        CanvasRetouch.pixelateStroke(cleanedImage, points, radius, s.mosaicBlockSize)
                    EditorTool.DARKEN_BRUSH ->
                        CanvasRetouch.toneBrushStroke(cleanedImage, points, radius, delta = -26)
                    EditorTool.LIGHTEN_BRUSH ->
                        CanvasRetouch.toneBrushStroke(cleanedImage, points, radius, delta = 26)
                    else -> null
                }
            }
            if (patch == null) {
                _state.value = _state.value.copy(
                    busy = false,
                    message = when {
                        tool == EditorTool.CLONE_STAMP && s.cloneAnchor == null ->
                            "Hãy chạm chọn điểm lấy mẫu trước khi kéo tô"
                        tool == EditorTool.RESTORE_ORIGINAL_BRUSH ->
                            sourceMissingMessage("khôi phục bằng cọ gốc")
                        else -> null
                    },
                )
                return@launch
            }
            history.record(EditorStep(page.regions, page.translations, page.regions, page.translations, patch, tool.shortLabel))
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại", dirtyRect = patch.rect)
        }
    }

    fun applyRetouchLine(start: PointF2, end: PointF2) {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val s = _state.value
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang vẽ nét")
            val patch = withContext(Dispatchers.Default) {
                when (s.activeTool) {
                    EditorTool.LINE_BRUSH ->
                        CanvasRetouch.paintLineSegment(cleanedImage, start, end, (s.brushSizePx / 4f).coerceAtLeast(1.5f), s.brushColorArgb)
                    EditorTool.DRAW_SPEECH_TAIL ->
                        CanvasRetouch.drawSpeechTail(cleanedImage, start, end)
                    else -> null
                }
            }
            if (patch == null) {
                _state.value = _state.value.copy(busy = false)
                return@launch
            }
            history.record(EditorStep(page.regions, page.translations, page.regions, page.translations, patch, s.activeTool.shortLabel))
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại", dirtyRect = patch.rect)
        }
    }

    fun applyRetouchRect(rect: RectI) {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val s = _state.value
        val tool = s.activeTool
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang xử lý vùng")
            val patch = withContext(Dispatchers.Default) {
                when (tool) {
                    EditorTool.FILL_RECT -> CanvasRetouch.fillRect(
                        target = cleanedImage,
                        rect = rect,
                        explicitColorArgb = if (s.fillRectUseSampledPaper) null else s.brushColorArgb,
                    )
                    EditorTool.DRAW_BUBBLE_OVAL -> CanvasRetouch.drawSpeechBubble(
                        target = cleanedImage,
                        rect = rect,
                        borderWidthPx = s.shapeBorderWidthPx,
                    )
                    EditorTool.DRAW_RECT_BOX_CLEAN -> CanvasRetouch.drawBoxClean(
                        target = cleanedImage,
                        rect = rect,
                        rounded = false,
                        borderWidthPx = s.shapeBorderWidthPx.toInt(),
                    )
                    EditorTool.DRAW_ROUNDED_BOX_CLEAN -> CanvasRetouch.drawBoxClean(
                        target = cleanedImage,
                        rect = rect,
                        rounded = true,
                        borderWidthPx = s.shapeBorderWidthPx.toInt(),
                    )
                    EditorTool.CLEAN_RESIDUAL_INK_RECT ->
                        CanvasRetouch.smartInpaintRect(cleanedImage, rect, container.onnxBackgroundFiller)
                    EditorTool.RESTORE_RECT_ORIGINAL -> {
                        val src = sourceImage(page) ?: return@withContext null
                        CanvasRetouch.restoreRectFromSource(cleanedImage, src, rect)
                    }
                    else -> null
                }
            }
            if (patch == null) {
                _state.value = _state.value.copy(
                    busy = false,
                    message = "Vùng kéo quá nhỏ hoặc nằm ngoài ảnh — hãy kéo rộng hơn",
                )
                return@launch
            }
            history.record(EditorStep(page.regions, page.translations, page.regions, page.translations, patch, tool.shortLabel))
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại", dirtyRect = patch.rect)
        }
    }

    private fun applyImageFx(tool: EditorTool, op: (ArgbImage, RectI?) -> ImagePatch?) {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val selected = if (_state.value.fxApplyWholePage) null else _state.value.selectedRegion
        val targetRect = selected?.box
        val scopeLabel = if (selected != null) "khung #${selected.id + 1}" else "cả trang"
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang áp dụng ${tool.shortLabel}")
            val patch = withContext(Dispatchers.Default) { op(cleanedImage, targetRect) }
            if (patch == null) {
                _state.value = _state.value.copy(busy = false)
                return@launch
            }
            history.record(EditorStep(page.regions, page.translations, page.regions, page.translations, patch, tool.shortLabel))
            _state.value = _state.value.copy(message = "Đã áp dụng ${tool.shortLabel} ($scopeLabel)")
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại", dirtyRect = patch.rect)
        }
    }

    private fun revertCleanedAll() {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Khôi phục nền gốc")
            val src = sourceImage(page) ?: initialCleanedBackup
            val patch = withContext(Dispatchers.Default) {
                src?.let { CanvasRetouch.restoreRectFromSource(cleanedImage, it, RectI(0, 0, cleanedImage.width, cleanedImage.height)) }
            }
            if (patch == null) {
                _state.value = _state.value.copy(busy = false)
                return@launch
            }
            history.record(EditorStep(page.regions, page.translations, page.regions, page.translations, patch, "Nền gốc"))
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại", dirtyRect = patch.rect)
        }
    }

    // ---- Undo / Redo, OCR Area & Re-OCR Selected (#47..#49, #143) ----

    fun undo() {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val restored = history.undoStep(cleanedImage) ?: return
        val updatedPage = page.copy(regions = restored.regions, translations = restored.translations, edited = true)
        val selectedId = _state.value.selectedRegionId?.takeIf { id -> restored.regions.any { it.id == id } }
        _state.value = _state.value.copy(
            selectedRegionId = selectedId,
            editingText = selectedId?.let { id -> restored.translations.firstOrNull { it.regionId == id }?.translatedText }.orEmpty(),
        )
        renderAndPersist(
            updatedPage,
            label = "Đang hoàn tác",
            writeCleaned = restored.imagePatch != null,
            dirtyRect = restored.imagePatch?.rect,
        )
    }

    fun redo() {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val restored = history.redoStep(cleanedImage) ?: return
        val updatedPage = page.copy(regions = restored.regions, translations = restored.translations, edited = true)
        val selectedId = _state.value.selectedRegionId?.takeIf { id -> restored.regions.any { it.id == id } }
        _state.value = _state.value.copy(
            selectedRegionId = selectedId,
            editingText = selectedId?.let { id -> restored.translations.firstOrNull { it.regionId == id }?.translatedText }.orEmpty(),
        )
        renderAndPersist(
            updatedPage,
            label = "Đang làm lại",
            writeCleaned = restored.imagePatch != null,
            dirtyRect = restored.imagePatch?.rect,
        )
    }

    private fun reOcrSelectedRegion() {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        viewModelScope.launch {
            val original = sourceImage(page) ?: run {
                _state.value = _state.value.copy(message = sourceMissingMessage("đọc lại OCR"))
                return@launch
            }
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang đọc lại OCR")
            try {
                val reading = withContext(Dispatchers.Default) {
                    container.engine.readArea(original, region.box.expanded(24), settings)
                }
                val overlapping = reading.regions.filter { overlapShare(it.box, region.box.expanded(12)) > 0.15f }
                val chosen = overlapping.ifEmpty { reading.regions }
                val freshText = chosen.joinToString(" ") { it.text }.trim()
                val chosenIds = chosen.map { it.id }.toSet()
                val freshTr = reading.translations
                    .filter { it.regionId in chosenIds }
                    .joinToString(" ") { it.translatedText }
                    .ifBlank { reading.translations.joinToString(" ") { it.translatedText } }
                    .trim()
                if (freshText.isBlank()) {
                    _state.value = _state.value.copy(busy = false, message = "Không đọc được chữ mới trong khung")
                    return@launch
                }
                val updatedRegions = page.regions.map { if (it.id == region.id) it.copy(text = freshText) else it }
                val updatedTr = upsertTranslation(page, region.id, freshTr.ifBlank { freshText })
                _state.value = _state.value.copy(
                    editingText = freshTr.ifBlank { freshText },
                    message = "Đã đọc lại OCR cho khung #${region.id + 1}",
                )
                commitPageChange(page, page.copy(regions = updatedRegions, translations = updatedTr, edited = true), label = "Đang vẽ lại")
            } catch (error: Exception) {
                _state.value = _state.value.copy(busy = false, message = error.message ?: "Đọc lại OCR thất bại")
            }
        }
    }

    fun readArea(area: RectI) {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        viewModelScope.launch {
            val original = sourceImage(page)
            if (original == null) {
                _state.value = _state.value.copy(message = sourceMissingMessage("đọc vùng"))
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
                dirtyRect = patchRect,
            )
        }
    }

    private fun navigateRelativePage(delta: Int) {
        val page = _state.value.page ?: return
        val group = _state.value.groupPages
        val idx = group.indexOfFirst { it.id == page.id }
        val target = group.getOrNull(idx + delta) ?: run {
            _state.value = _state.value.copy(message = if (delta < 0) "Đang ở trang đầu" else "Đang ở trang cuối")
            return
        }
        _events.tryEmit(EditorEvent.NavigateToPage(target.id))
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

    private fun updateSelectedOverrideIfSelected(transform: (RegionStyleOverride) -> RegionStyleOverride) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: return
        if (region.styleOverride?.locked == true) return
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
                } else translation
            }
        } else {
            val src = page.regions.firstOrNull { it.id == regionId }?.text.orEmpty()
            page.translations + RegionTranslation(regionId, src, text, TranslationStatus.EDITED)
        }
    }

    private fun commitPageChange(
        before: SavedPage,
        after: SavedPage,
        label: String,
        skipNormalize: Boolean = false,
        precomputedItems: Map<Int, RenderItem?> = emptyMap(),
    ) {
        val planned = HashMap<Int, RenderItem?>(precomputedItems)
        val normalized = if (skipNormalize) after else fitManualFrameRegions(after, before, planned)
        history.record(
            EditorStep(
                regionsBefore = before.regions,
                translationsBefore = before.translations,
                regionsAfter = normalized.regions,
                translationsAfter = normalized.translations,
                label = label,
            ),
        )
        // Geometry and text changes never touch the cleaned artwork, so the page can move
        // without re-encoding a full-page PNG or flashing a blocking busy chip.
        renderAndPersist(
            normalized,
            label = label,
            showBusy = false,
            writeCleaned = false,
            skipNormalize = true,
            precomputedItems = planned,
        )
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

    private fun sourceMissingMessage(action: String): String =
        "Ảnh gốc của trang này không còn trên máy nên không $action được. " +
            "Hãy dịch lại từ ảnh gốc để dùng công cụ này."

    private fun overlapShare(region: RectI, existing: RectI): Float {
        val shared = region.intersection(existing)?.area ?: 0L
        return shared.toFloat() / region.area.coerceAtLeast(1L).toFloat()
    }

    private fun pageLetteringPxOf(regions: List<TextRegion>): Float? {
        val sizes = regions.map { it.originalTextSizePx }.filter { it > 0f }.sorted()
        return sizes.getOrNull(sizes.size / 2)
    }

    private fun pageStrokeRatioOf(regions: List<TextRegion>): Float? {
        val ratios = regions.map { it.strokeRatio }.filter { it > 0f }.sorted()
        return ratios.getOrNull(ratios.size / 2)
    }

    /**
     * Repaints only the rectangles affected by an edit onto the existing composed page.
     *
     * A full page is 11 MP on a tall webtoon strip. Restoring the changed rectangle from the
     * cleaned plate, redrawing the blocks that touch it in z-order, and copying the small result
     * into both the composed pixels and the display bitmap keeps an edit local instead of paying
     * for a full-page compose and a new full-page bitmap. Returns false when anything makes that
     * unsafe, in which case the caller falls back to the full render.
     */
    private fun tryFastPatch(
        previous: SavedPage,
        next: SavedPage,
        cleanedImage: ArgbImage,
        writeCleaned: Boolean,
        dirtyRect: RectI?,
        newLettering: Float?,
        newStroke: Float?,
        revisionToSave: Int,
        precomputedItems: Map<Int, RenderItem?> = emptyMap(),
    ): Boolean {
        val render = lastRender ?: return false
        val composedImage = composed ?: return false
        if (renderedPage != previous) return false
        val renderSettings = renderedSettings
        if (renderSettings !== settings && renderSettings != settings) return false
        if (composedImage.width != cleanedImage.width || composedImage.height != cleanedImage.height) return false
        if (render.pageLetteringPx != newLettering || render.pageStrokeRatio != newStroke) return false
        if (render.items.any { it.regionId == null }) return false
        val current = _state.value
        if (current.showOriginal || current.peekCleanedOnly) return false
        val display = displayBitmap
        if (display == null || display.isRecycled || display.width != cleanedImage.width || display.height != cleanedImage.height) {
            return false
        }
        if (writeCleaned && dirtyRect == null) return false
        val pageW = cleanedImage.width
        val pageH = cleanedImage.height
        val cleanedDirty = if (writeCleaned) dirtyRect?.clamped(pageW, pageH) else null
        if (writeCleaned && cleanedDirty == null) return false

        val oldRegions = previous.regions.associateBy { it.id }
        val newRegions = next.regions.associateBy { it.id }
        val oldTranslations = previous.translations.associateBy { it.regionId }
        val newTranslations = next.translations.associateBy { it.regionId }
        val changedIds = HashSet<Int>()
        val allIds = oldRegions.keys + newRegions.keys
        for (id in allIds) {
            if (oldRegions[id] != newRegions[id] || oldTranslations[id] != newTranslations[id]) {
                changedIds += id
            }
        }

        val oldItems = HashMap<Int, RenderItem>()
        for (item in render.items) {
            val id = item.regionId ?: return false
            oldItems[id] = item
        }
        val newChangedItems = HashMap<Int, RenderItem?>()
        for (id in changedIds) {
            if (precomputedItems.containsKey(id)) {
                newChangedItems[id] = precomputedItems[id]
            } else {
                val region = newRegions[id]
                newChangedItems[id] = if (region == null) null else planBlock(next, region, newLettering, newStroke)
            }
        }

        fun expandedBounds(region: TextRegion, item: RenderItem?): RectI {
            var box = region.box.union(region.uprightBox())
            item?.layout?.box?.let { box = box.union(it) }
            return box.expanded(renderMarginFor(region, item))
        }

        var patchArea: RectI? = cleanedDirty
        fun includeExpanded(expanded: RectI) {
            patchArea = patchArea?.union(expanded) ?: expanded
        }
        for (id in changedIds) {
            oldRegions[id]?.let { includeExpanded(expandedBounds(it, oldItems[id])) }
            newRegions[id]?.let { includeExpanded(expandedBounds(it, newChangedItems[id])) }
        }
        val candidates = ArrayList<Pair<TextRegion, RenderItem?>>(previous.regions.size + next.regions.size)
        for (region in previous.regions) candidates += region to oldItems[region.id]
        for (region in next.regions) {
            val item = if (region.id in changedIds) newChangedItems[region.id] else oldItems[region.id]
            candidates += region to item
        }
        var guard = 0
        while (patchArea != null && guard++ < 12) {
            val area = patchArea ?: break
            var grew = false
            for ((region, item) in candidates) {
                val expanded = expandedBounds(region, item)
                if (expanded.intersects(area) && !area.contains(expanded)) {
                    val before = patchArea
                    includeExpanded(expanded)
                    if (patchArea != before) grew = true
                }
            }
            if (!grew) break
        }
        val patchRect = patchArea?.clamped(pageW, pageH)
        if (patchArea != null && patchRect == null) return false
        if (patchRect != null && patchRect.area > 3_000_000L) return false

        val itemsById = HashMap<Int, RenderItem>(oldItems)
        val faces = render.faces.toMutableMap()
        val fontSizes = render.fontSizes.toMutableMap()
        val nextIds = newRegions.keys
        itemsById.keys.retainAll(nextIds)
        faces.keys.retainAll(nextIds)
        fontSizes.keys.retainAll(nextIds)

        val orderedRegions = next.regions.sortedBy { it.styleOverride?.zOrder ?: 0 }
        val redrawItems = ArrayList<RenderItem>()
        for (region in orderedRegions) {
            val id = region.id
            val inChanged = id in changedIds
            val intersects = patchRect != null && run {
                val oldExpanded = oldRegions[id]?.let { expandedBounds(it, oldItems[id]) }
                val newItem = if (inChanged) newChangedItems[id] else oldItems[id]
                oldExpanded?.intersects(patchRect) == true || expandedBounds(region, newItem).intersects(patchRect)
            }
            if (!inChanged && !intersects) continue
            if (!inChanged) {
                val existing = itemsById[id] ?: continue
                redrawItems += existing
                continue
            }
            val item = newChangedItems[id]
            if (item == null) {
                itemsById.remove(id)
                faces.remove(id)
                fontSizes.remove(id)
            } else {
                itemsById[id] = item
                faces[id] = item.layout.facePath
                fontSizes[id] = item.layout.textSizePx
                redrawItems += item
            }
        }

        if (patchRect != null) {
            val width = patchRect.width
            val height = patchRect.height
            val offset = patchRect.top * pageW + patchRect.left
            display.setPixels(
                cleanedImage.pixels,
                offset,
                pageW,
                patchRect.left,
                patchRect.top,
                width,
                height,
            )
            if (redrawItems.isNotEmpty()) {
                container.engine.drawItemsOnto(
                    bitmap = display,
                    page = cleanedImage,
                    items = redrawItems,
                    originX = 0,
                    originY = 0,
                    clipLeft = patchRect.left,
                    clipTop = patchRect.top,
                    clipWidth = width,
                    clipHeight = height,
                )
            }
            display.getPixels(
                composedImage.pixels,
                offset,
                pageW,
                patchRect.left,
                patchRect.top,
                width,
                height,
            )
        }

        val updatedItems = orderedRegions.mapNotNull { itemsById[it.id] }
        lastRender = render.copy(
            image = composedImage,
            faces = faces,
            fontSizes = fontSizes,
            items = updatedItems,
            pageLetteringPx = newLettering,
            pageStrokeRatio = newStroke,
        )
        renderedPage = next
        renderedSettings = settings
        clearPreviewOverlay()
        val latest = _state.value
        val pixelsChanged = patchRect != null
        _state.value = latest.copy(
            page = next,
            busy = false,
            faceLabel = ManhwaFonts.faceTally(faces.values).ifBlank { faceLabelFor(settings) },
            renderedFontSizes = fontSizes,
            image = if (pixelsChanged) display.asImageBitmap() else latest.image,
            imageVersion = if (pixelsChanged) latest.imageVersion + 1 else latest.imageVersion,
            canUndo = history.canUndo,
            canRedo = history.canRedo,
        )
        launchPersist(next, cleanedImage, composedImage, revisionToSave)
        return true
    }

    private fun launchPersist(
        page: SavedPage,
        cleanedImage: ArgbImage,
        preview: ArgbImage,
        revisionToSave: Int,
    ) {
        val version = ++persistVersion
        viewModelScope.launch(Dispatchers.IO) {
            try {
                persistMutex.withLock {
                    if (version != persistVersion) return@withLock
                    val needsCleaned = revisionToSave > savedCleanedRevision
                    container.projectStore.updatePage(
                        page = page,
                        cleaned = cleanedImage,
                        preview = preview,
                        writeCleaned = needsCleaned,
                    )
                    if (needsCleaned) savedCleanedRevision = maxOf(savedCleanedRevision, revisionToSave)
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (version == persistVersion) {
                    _state.value = _state.value.copy(
                        message = "Không lưu được dự án: ${error.message}",
                    )
                }
            }
        }
    }

    private fun renderAndPersist(
        page: SavedPage,
        label: String,
        showBusy: Boolean = true,
        writeCleaned: Boolean = true,
        dirtyRect: RectI? = null,
        skipNormalize: Boolean = false,
        precomputedItems: Map<Int, RenderItem?> = emptyMap(),
    ) {
        val cleanedImage = cleaned ?: return
        val previousPage = _state.value.page
        val planned = HashMap<Int, RenderItem?>(precomputedItems)
        val normalizedPage = if (skipNormalize) page else fitManualFrameRegions(page, previousPage, planned)
        if (writeCleaned) cleanedRevision++
        val revisionToSave = cleanedRevision
        val version = ++renderVersion
        displayVersion++
        renderJob?.cancel()
        clearPreviewOverlay()
        val newLettering = pageLetteringPxOf(normalizedPage.regions)
        val newStroke = pageStrokeRatioOf(normalizedPage.regions)
        if (previousPage != null &&
            tryFastPatch(
                previous = previousPage,
                next = normalizedPage,
                cleanedImage = cleanedImage,
                writeCleaned = writeCleaned,
                dirtyRect = dirtyRect,
                newLettering = newLettering,
                newStroke = newStroke,
                revisionToSave = revisionToSave,
                precomputedItems = planned,
            )
        ) {
            return
        }
        _state.value = _state.value.copy(
            page = normalizedPage,
            canUndo = history.canUndo,
            canRedo = history.canRedo,
            busy = _state.value.busy || showBusy,
            busyLabel = if (showBusy) label else _state.value.busyLabel,
        )
        val renderSettings = settings
        renderJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) { composeResult(normalizedPage, cleanedImage, renderSettings) }
            if (version != renderVersion) return@launch
            val composedImage = result.image
            composed = composedImage
            lastRender = result
            renderedPage = normalizedPage
            renderedSettings = renderSettings
            displayVersion++
            clearPreviewOverlay()
            val display = when {
                _state.value.showOriginal -> {
                    displayBitmap = null
                    sourceImage(normalizedPage)?.toImageBitmap()
                }
                _state.value.peekCleanedOnly -> {
                    displayBitmap = null
                    cleanedImage.toImageBitmap()
                }
                else -> composedImage.toDisplayBitmap().also { displayBitmap = it }.asImageBitmap()
            }
            _state.value = _state.value.copy(
                busy = false,
                page = normalizedPage,
                faceLabel = ManhwaFonts.faceTally(result.faces.values).ifBlank { faceLabelFor(renderSettings) },
                renderedFontSizes = result.fontSizes,
                image = display,
                imageVersion = _state.value.imageVersion + 1,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
            )
            launchPersist(normalizedPage, cleanedImage, composedImage, revisionToSave)
        }
    }

    fun saveToGallery(cleanedOnly: Boolean = false) {
        val page = _state.value.page ?: return
        val image = (if (cleanedOnly) cleaned else composed) ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang lưu ảnh")
            try {
                val suffix = if (cleanedOnly) "clean" else "translated"
                val name = "manhwa-${page.pageIndex + 1}-$suffix-${System.currentTimeMillis()}.png"
                container.imageStore.exportToGallery(image, name)
                _state.value = _state.value.copy(
                    busy = false,
                    message = if (cleanedOnly) "Đã lưu ảnh nền sạch vào thư viện" else "Đã lưu vào thư viện ảnh",
                )
            } catch (error: Exception) {
                _state.value = _state.value.copy(busy = false, message = "Không lưu được ảnh: ${error.message}")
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
                _state.value = _state.value.copy(busy = false, message = "Không chia sẻ được: ${error.message}")
            }
        }
    }

    /** Fullscreen canvas-first mode using the same 150-tool studio and AI assistant. */
    fun enterCanvasStudio() {
        _state.value = _state.value.copy(
            activeCategory = ToolCategory.RETOUCH,
            activeTool = EditorTool.BRUSH_PAINT,
            dockCollapsed = true,
            showBoxes = false,
            showGrid = false,
            message = "Canvas Studio · ${EditorTool.entries.size} công cụ + AI",
        )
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

    // ---- AI Studio Assistant (150-tool Manager + Cloud/Free/Custom/Offline) ----

    fun setAiAssistantVisible(visible: Boolean) {
        val current = _state.value
        val nextMsgs = if (visible && current.aiChatMessages.isEmpty()) {
            listOf(
                AiChatMessageUi(
                    id = ++aiMsgSeq,
                    isUser = false,
                    text = "Tôi là Trợ lý AI quản lý toàn bộ 150 công cụ Canvas. Bạn có thể ra lệnh bất cứ điều gì — " +
                        "ví dụ: chỉnh cỡ/font/màu/viền/nền, dịch lại theo giọng văn mong muốn, phục hồi vùng về bản gốc, " +
                        "tẩy chữ, gộp/tách khung, tìm & thay thế cả trang hoặc tự động làm đẹp toàn trang!",
                    badge = "${current.aiPreset.shortLabel} • ${current.aiModel}",
                ),
            )
        } else current.aiChatMessages
        _state.value = current.copy(
            showAiAssistantSheet = visible,
            aiChatMessages = nextMsgs,
            aiHardwareSummary = container.hardwareProfileSummary(),
        )
    }

    fun updateAiInput(text: String) {
        _state.value = _state.value.copy(aiInputText = text)
    }

    fun selectAiPreset(preset: AiProviderPreset) {
        val savedKey = container.secretsStore.apiKeyForPreset(preset.id, preset.legacyTranslationType)
        val defaultModel = preset.defaultModel
        _state.value = _state.value.copy(
            aiPreset = preset,
            aiBaseUrl = preset.defaultBaseUrl,
            aiModel = defaultModel,
            aiApiKeyInput = savedKey,
            aiHasSavedKey = savedKey.isNotBlank(),
            aiLiveModels = preset.suggestedModels,
        )
        viewModelScope.launch {
            container.settingsRepository.update {
                it.copy(
                    aiAssistantPresetId = preset.id,
                    aiAssistantBaseUrl = preset.defaultBaseUrl,
                    aiAssistantModel = defaultModel,
                )
            }
        }
    }

    fun updateAiConfig(
        baseUrl: String? = null,
        model: String? = null,
        apiKey: String? = null,
        persistKey: Boolean = false,
    ) {
        val cur = _state.value
        val nextUrl = baseUrl ?: cur.aiBaseUrl
        val nextModel = model ?: cur.aiModel
        val nextKey = apiKey ?: cur.aiApiKeyInput
        if (persistKey) {
            container.secretsStore.setApiKeyForPreset(cur.aiPreset.id, nextKey)
        }
        _state.value = cur.copy(
            aiBaseUrl = nextUrl,
            aiModel = nextModel,
            aiApiKeyInput = nextKey,
            aiHasSavedKey = nextKey.isNotBlank(),
        )
        viewModelScope.launch {
            container.settingsRepository.update {
                it.copy(
                    aiAssistantBaseUrl = nextUrl,
                    aiAssistantModel = nextModel,
                )
            }
        }
    }

    fun saveAiApiKey() {
        val cur = _state.value
        container.secretsStore.setApiKeyForPreset(cur.aiPreset.id, cur.aiApiKeyInput)
        _state.value = cur.copy(
            aiHasSavedKey = cur.aiApiKeyInput.isNotBlank(),
            message = if (cur.aiApiKeyInput.isBlank()) "Đã xóa key ${cur.aiPreset.shortLabel}" else "Đã lưu key ${cur.aiPreset.shortLabel}",
        )
    }

    fun setAiHybridInstant(enabled: Boolean) {
        _state.value = _state.value.copy(aiHybridInstant = enabled)
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(aiAssistantHybridInstant = enabled) }
        }
    }

    fun setAiDeepThinking(enabled: Boolean) {
        _state.value = _state.value.copy(aiDeepThinking = enabled)
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(aiAssistantDeepThinking = enabled) }
        }
    }

    fun setAiAutoExecute(enabled: Boolean) {
        _state.value = _state.value.copy(aiAutoExecute = enabled)
        viewModelScope.launch {
            container.settingsRepository.update { it.copy(aiAssistantAutoExecute = enabled) }
        }
    }

    fun fetchAiLiveModels() {
        val cur = _state.value
        if (cur.aiFetchingModels) return
        viewModelScope.launch {
            _state.value = _state.value.copy(aiFetchingModels = true)
            runCatching {
                container.aiAssistantService.fetchLiveModels(
                    preset = cur.aiPreset,
                    baseUrl = cur.aiBaseUrl,
                    apiKey = cur.aiApiKeyInput,
                )
            }.onSuccess { models ->
                val chosen = if (cur.aiModel in models || models.isEmpty()) cur.aiModel else models.first()
                _state.value = _state.value.copy(
                    aiFetchingModels = false,
                    aiLiveModels = models,
                    aiModel = chosen,
                    message = "Tìm thấy ${models.size} model từ ${cur.aiPreset.shortLabel}",
                )
                container.settingsRepository.update { it.copy(aiAssistantModel = chosen) }
            }.onFailure { err ->
                _state.value = _state.value.copy(
                    aiFetchingModels = false,
                    message = err.message ?: "Không lấy được danh sách model",
                )
            }
        }
    }

    fun testAiConnection() {
        val cur = _state.value
        viewModelScope.launch {
            _state.value = _state.value.copy(aiBusy = true, aiBusyStatus = "Đang kiểm tra ${cur.aiPreset.shortLabel}...")
            runCatching {
                container.aiAssistantService.testConnection(
                    preset = cur.aiPreset,
                    baseUrl = cur.aiBaseUrl,
                    apiKey = cur.aiApiKeyInput,
                    model = cur.aiModel,
                )
            }.onSuccess { summary ->
                _state.value = _state.value.copy(aiBusy = false, aiBusyStatus = "", message = summary)
            }.onFailure { err ->
                _state.value = _state.value.copy(aiBusy = false, aiBusyStatus = "", message = err.message ?: "Kiểm tra thất bại")
            }
        }
    }

    fun cancelAiChat() {
        aiChatJob?.cancel()
        aiChatJob = null
        _state.value = _state.value.copy(aiBusy = false, aiBusyStatus = "")
    }

    fun clearAiChat() {
        _state.value = _state.value.copy(aiChatMessages = emptyList())
    }

    fun sendAiPrompt(overrideText: String? = null) {
        val cur = _state.value
        val prompt = (overrideText ?: cur.aiInputText).trim()
        if (prompt.isBlank() || cur.aiBusy) return
        val page = cur.page ?: return

        val userMsg = AiChatMessageUi(id = ++aiMsgSeq, isUser = true, text = prompt)
        _state.value = cur.copy(
            aiInputText = if (overrideText == null) "" else cur.aiInputText,
            aiChatMessages = cur.aiChatMessages + userMsg,
            aiBusy = true,
            aiBusyStatus = if (cur.aiPreset.isOffline) "Đang chạy trên CPU/GPU máy..." else "Đang gọi ${cur.aiPreset.shortLabel}...",
            aiStreamingText = "",
        )

        val snapshot = buildAiPageSnapshot(page, cur)
        val recentHistory = cur.aiChatMessages.takeLast(6).map { (if (it.isUser) "User" else "Assistant") to it.text }
        // Only the cloud path streams; an offline answer is already immediate, so the field stays
        // blank there and the sheet keeps its plain spinner.
        val streamToUi: suspend (String) -> Unit = { partial ->
            _state.value = _state.value.copy(aiStreamingText = partial, aiBusyStatus = "")
        }

        aiChatJob = viewModelScope.launch {
            try {
                val response = container.aiAssistantService.askAndPlan(
                    preset = cur.aiPreset,
                    baseUrl = cur.aiBaseUrl,
                    apiKey = cur.aiApiKeyInput,
                    model = cur.aiModel,
                    snapshot = snapshot,
                    recentHistory = recentHistory,
                    userCommand = prompt,
                    hybridInstantOffline = cur.aiHybridInstant,
                    deepThinking = cur.aiDeepThinking,
                    onDelta = if (cur.aiPreset.isOffline) null else streamToUi,
                )
                val plan = response.plan
                if (plan.actions.isNotEmpty() && _state.value.aiAutoExecute) {
                    val batch1 = applyAiPlanInternal(plan)
                    var afterSnap = batch1.afterPage?.let { buildAiPageSnapshot(it, _state.value) } ?: snapshot
                    var verification = CanvasPostVerifier.verify(
                        before = snapshot,
                        after = afterSnap,
                        userCommand = prompt,
                        plannedActions = plan.actions,
                        appliedLabels = batch1.labels,
                        pixelsModified = batch1.pixelsModified,
                    )
                    val combinedLabels = batch1.labels.toMutableList()
                    var totalChanged = batch1.pageChanged
                    val thinkingSections = mutableListOf<String>()
                    if (plan.thinking.isNotBlank()) thinkingSections += plan.thinking

                    // Round-2 autonomous verification & refinement pass when deep thinking detects leftover issues
                    if (cur.aiDeepThinking && verification.needsFollowUpRefinement && !cur.aiPreset.isOffline) {
                        _state.value = _state.value.copy(aiBusyStatus = "Đang tự kiểm chứng & tinh chỉnh vòng 2...")
                        val round2 = runCatching {
                            container.aiAssistantService.verifyAndRefine(
                                preset = cur.aiPreset,
                                baseUrl = cur.aiBaseUrl,
                                apiKey = cur.aiApiKeyInput,
                                model = cur.aiModel,
                                userCommand = prompt,
                                verification = verification,
                                afterSnapshot = afterSnap,
                            )
                        }.getOrNull()
                        if (round2 != null) {
                            if (round2.thinking.isNotBlank()) thinkingSections += "Vòng 2 (Tự kiểm chứng):\n${round2.thinking}"
                            if (round2.actions.isNotEmpty()) {
                                val batch2 = applyAiPlanInternal(round2)
                                combinedLabels += batch2.labels
                                totalChanged = totalChanged || batch2.pageChanged
                                afterSnap = batch2.afterPage?.let { buildAiPageSnapshot(it, _state.value) } ?: afterSnap
                                verification = CanvasPostVerifier.verify(
                                    before = snapshot,
                                    after = afterSnap,
                                    userCommand = prompt,
                                    plannedActions = plan.actions + round2.actions,
                                    appliedLabels = combinedLabels.distinct(),
                                    pixelsModified = batch1.pixelsModified || batch2.pixelsModified,
                                )
                            }
                        }
                    } else if (thinkingSections.isEmpty() && cur.aiDeepThinking) {
                        val preDiag = CanvasPageInspector.inspect(snapshot)
                        thinkingSections += "Phân tích trước sửa: ${preDiag.toPromptSummary()}"
                    }

                    val aiMsg = AiChatMessageUi(
                        id = ++aiMsgSeq,
                        isUser = false,
                        text = plan.reply,
                        thinking = thinkingSections.joinToString("\n\n"),
                        verificationReport = verification.formatAuditBlock(),
                        badge = "${response.backendBadge} · ${response.modelUsed}",
                        latencyMs = response.latencyMs,
                        appliedTools = (combinedLabels + verification.verifiedBadges).distinct(),
                        pendingPlan = null,
                        canUndoBatch = totalChanged,
                    )
                    _state.value = _state.value.copy(
                        aiBusy = false,
                        aiBusyStatus = "",
                        aiStreamingText = "",
                        aiChatMessages = _state.value.aiChatMessages + aiMsg,
                    )
                } else {
                    val preDiag = if (cur.aiDeepThinking && plan.thinking.isBlank()) {
                        CanvasPageInspector.inspect(snapshot).toPromptSummary()
                    } else ""
                    val aiMsg = AiChatMessageUi(
                        id = ++aiMsgSeq,
                        isUser = false,
                        text = plan.reply,
                        thinking = listOf(plan.thinking, preDiag).firstOrNull { it.isNotBlank() }.orEmpty(),
                        badge = "${response.backendBadge} · ${response.modelUsed}",
                        latencyMs = response.latencyMs,
                        pendingPlan = plan.takeIf { it.actions.isNotEmpty() },
                    )
                    _state.value = _state.value.copy(
                        aiBusy = false,
                        aiBusyStatus = "",
                        aiStreamingText = "",
                        aiChatMessages = _state.value.aiChatMessages + aiMsg,
                    )
                }
            } catch (cancelled: CancellationException) {
                val aiMsg = AiChatMessageUi(
                    id = ++aiMsgSeq,
                    isUser = false,
                    text = "Đã dừng yêu cầu AI.",
                    badge = "Đã hủy",
                )
                _state.value = _state.value.copy(
                    aiBusy = false,
                    aiBusyStatus = "",
                    aiStreamingText = "",
                    aiChatMessages = _state.value.aiChatMessages + aiMsg,
                )
            } catch (error: Exception) {
                val aiMsg = AiChatMessageUi(
                    id = ++aiMsgSeq,
                    isUser = false,
                    text = error.message ?: "Lỗi kết nối mô hình AI.",
                    badge = cur.aiPreset.shortLabel,
                    isError = true,
                )
                _state.value = _state.value.copy(
                    aiBusy = false,
                    aiBusyStatus = "",
                    aiStreamingText = "",
                    aiChatMessages = _state.value.aiChatMessages + aiMsg,
                )
            }
        }
    }

    fun applyPendingAiPlan(messageId: Long) {
        val msg = _state.value.aiChatMessages.firstOrNull { it.id == messageId } ?: return
        val plan = msg.pendingPlan ?: return
        val beforePage = _state.value.page ?: return
        val beforeSnap = buildAiPageSnapshot(beforePage, _state.value)
        viewModelScope.launch {
            _state.value = _state.value.copy(aiBusy = true, aiBusyStatus = "Đang áp dụng ${plan.actions.size} lệnh...")
            val batch = applyAiPlanInternal(plan)
            val afterSnap = batch.afterPage?.let { buildAiPageSnapshot(it, _state.value) } ?: beforeSnap
            val verification = CanvasPostVerifier.verify(
                before = beforeSnap,
                after = afterSnap,
                userCommand = "",
                plannedActions = plan.actions,
                appliedLabels = batch.labels,
                pixelsModified = batch.pixelsModified,
            )
            val updatedMsgs = _state.value.aiChatMessages.map {
                if (it.id == messageId) {
                    it.copy(
                        pendingPlan = null,
                        verificationReport = verification.formatAuditBlock(),
                        appliedTools = (batch.labels + verification.verifiedBadges).distinct(),
                        canUndoBatch = batch.pageChanged,
                    )
                } else it
            }
            _state.value = _state.value.copy(aiBusy = false, aiBusyStatus = "", aiChatMessages = updatedMsgs)
        }
    }

    private data class AppliedAiBatchResult(
        val labels: List<String>,
        val pageChanged: Boolean,
        val afterPage: SavedPage?,
        val pixelsModified: Boolean,
    )

    private suspend fun applyAiPlanInternal(plan: AiAssistantPlan): AppliedAiBatchResult {
        val currentState = _state.value
        val page = currentState.page ?: return AppliedAiBatchResult(emptyList(), false, null, false)
        val cleanedImage = cleaned
        val src = sourceImage(page)
        val result = withContext(Dispatchers.Default) {
            AiCanvasExecutor.executeBatch(
                page = page,
                selectedRegionId = currentState.selectedRegionId,
                cleaned = cleanedImage,
                source = src,
                initialCleanedBackup = initialCleanedBackup,
                plan = plan,
            )
        }

        // Handle history steps first if plan contained Undo/Redo
        result.historySteps.forEach { (isRedo, steps) ->
            repeat(steps) {
                if (isRedo) redo() else undo()
            }
        }

        // Apply any style/ui state updates
        result.updatedComicStyle?.let { style ->
            container.settingsRepository.update { it.copy(comicStyle = style) }
        }
        val selId = result.selectedRegionId
        val selText = selId?.let { id -> result.pageAfter.translations.firstOrNull { it.regionId == id }?.translatedText }
        _state.value = _state.value.copy(
            selectedRegionId = selId,
            editingText = selText ?: _state.value.editingText,
            showBoxes = result.showBoxes ?: _state.value.showBoxes,
            showGrid = result.showGrid ?: _state.value.showGrid,
            dockCollapsed = result.dockCollapsed ?: _state.value.dockCollapsed,
            activeTool = result.activeTool ?: _state.value.activeTool,
            activeCategory = result.activeTool?.category ?: _state.value.activeCategory,
        )

        var workingPage = result.pageAfter
        var workingChanged = result.pageChanged

        // Record single atomic batch step for sync edits
        if (workingChanged && cleanedImage != null) {
            history.record(
                EditorStep(
                    regionsBefore = result.pageBefore.regions,
                    translationsBefore = result.pageBefore.translations,
                    regionsAfter = workingPage.regions,
                    translationsAfter = workingPage.translations,
                    imagePatch = result.imagePatch,
                    label = "AI: ${plan.sourceLabel}",
                ),
            )
        }

        // Execute async AI re-translations (if requested by the Assistant plan)
        val extraLabels = mutableListOf<String>()
        for ((targetIds, instruction) in result.retranslateRequests) {
            val regionsToTranslate = (targetIds ?: workingPage.regions.map { it.id })
                .mapNotNull { id -> workingPage.regions.firstOrNull { it.id == id } }
                .filter { it.text.isNotBlank() && it.styleOverride?.locked != true }
            if (regionsToTranslate.isEmpty()) continue
            runCatching {
                val baseTuning = settings.toTranslationTuning()
                val tuned = if (!instruction.isNullOrBlank()) {
                    baseTuning.copy(
                        customPrompt = listOf(baseTuning.customPrompt, instruction)
                            .filter { it.isNotBlank() }
                            .joinToString("; "),
                    )
                } else baseTuning
                val preset = _state.value.aiPreset
                val provider = if (!preset.isOffline && preset != AiProviderPreset.GEMINI &&
                    (_state.value.aiApiKeyInput.isNotBlank() || preset == AiProviderPreset.KILO_FREE)
                ) {
                    OpenAiTranslationProvider(
                        baseUrl = _state.value.aiBaseUrl,
                        apiKey = _state.value.aiApiKeyInput,
                        model = _state.value.aiModel,
                        tuning = tuned,
                        requireKey = preset.requiresApiKey,
                        source = settings.sourceLanguage,
                    )
                } else {
                    container.providerFor(settings.copy(customTranslationPrompt = tuned.customPrompt))
                }
                val translated = provider.translate(
                    texts = regionsToTranslate.map { it.text },
                    sourceLanguage = settings.sourceScript,
                    target = settings.target,
                )
                var nextTr = workingPage.translations
                regionsToTranslate.forEachIndexed { i, r ->
                    val ans = translated.getOrNull(i).orEmpty()
                    if (ans.isNotBlank()) {
                        nextTr = nextTr.filterNot { it.regionId == r.id } +
                            RegionTranslation(r.id, r.text, ans, TranslationStatus.EDITED)
                    }
                }
                val afterRetrans = workingPage.copy(translations = nextTr, edited = true)
                history.record(
                    EditorStep(
                        regionsBefore = workingPage.regions,
                        translationsBefore = workingPage.translations,
                        regionsAfter = afterRetrans.regions,
                        translationsAfter = afterRetrans.translations,
                        label = "AI Dịch lại ${regionsToTranslate.size} khung",
                    ),
                )
                workingPage = afterRetrans
                workingChanged = true
                extraLabels += "✓ Dịch lại ${regionsToTranslate.size} khung"
            }.onFailure { err ->
                extraLabels += "⚠ Dịch lại lỗi: ${err.message}"
            }
        }

        if (workingChanged || result.imagePatch != null) {
            renderAndPersist(
                workingPage,
                label = "AI đang vẽ lại",
                writeCleaned = result.imagePatch != null,
                dirtyRect = result.imagePatch?.rect,
            )
        }

        result.zoomActions.forEach { action ->
            val zoom = when (action) {
                "IN" -> ZoomAction.ZOOM_IN
                "OUT" -> ZoomAction.ZOOM_OUT
                "100" -> ZoomAction.ZOOM_100
                "200" -> ZoomAction.ZOOM_200
                "SELECTED" -> ZoomAction.ZOOM_TO_SELECTED
                else -> ZoomAction.FIT
            }
            issueZoom(zoom)
        }
        result.sideEffectTools.forEach { tool -> activateTool(tool) }

        return AppliedAiBatchResult(
            labels = (result.appliedLabels + extraLabels).distinct(),
            pageChanged = workingChanged,
            afterPage = workingPage,
            pixelsModified = result.imagePatch != null,
        )
    }

    private fun buildAiPageSnapshot(page: SavedPage, cur: EditorUiState): AiPageSnapshot =
        AiPageSnapshot(
            pageWidth = page.width,
            pageHeight = page.height,
            selectedRegionId = cur.selectedRegionId,
            activeTool = cur.activeTool,
            comicStyle = settings.comicStyle,
            targetLanguageLabel = settings.target.label,
            regions = page.regions.map { r ->
                val tr = page.translations.firstOrNull { it.regionId == r.id }
                AiRegionSnapshot(
                    id = r.id,
                    box = r.box,
                    originalText = r.text,
                    translatedText = tr?.translatedText.orEmpty(),
                    fontSizePx = r.styleOverride?.fontSizePx,
                    locked = r.styleOverride?.locked == true,
                    hidden = r.styleOverride?.hidden == true,
                    rotationDeg = r.rotationDegrees,
                    isSfx = r.rotationDegrees != 0f || r.originalTextSizePx >= 42f,
                )
            },
        )
}

/**
 * Says which file is missing rather than that "the image is broken": source.jpg and cleaned.png
 * fail for different reasons, and only one of them can be rebuilt from the other. The free space is
 * included because a full disk is what silently truncated these files in the first place.
 */
internal fun unreadablePageMessage(
    sourceThere: Boolean,
    plateThere: Boolean,
    freeBytes: Long,
    detail: String? = null,
): String {
    val missing = buildList {
        if (!sourceThere) add("ảnh gốc (source.jpg)")
        if (!plateThere) add("nền đã tẩy (cleaned.png)")
    }
    val suffix = detail?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
    val freeText = if (freeBytes > 0) {
        " Máy còn trống ${freeBytes / (1024 * 1024)} MB."
    } else {
        ""
    }
    return if (missing.isEmpty()) {
        "Không đọc được ảnh của trang này dù cả hai tệp vẫn còn trên máy$suffix.$freeText " +
            "Hãy thử lại; nếu vẫn lỗi, xoá trang trong thư viện rồi dịch lại ảnh gốc."
    } else {
        "Không mở được trang này: thiếu ${missing.joinToString(" và ")}$suffix.$freeText " +
            "Xoá trang này rồi dịch lại từ ảnh gốc."
    }
}
