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
import com.manhwatranslate.core.edit.InkRedraw
import com.manhwatranslate.core.edit.PatchTransform
import com.manhwatranslate.core.edit.PointF2
import com.manhwatranslate.core.edit.SelectionMarquee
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
import kotlinx.coroutines.withContext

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

/**
 * The floating crop a reader is turning and mirroring. [preview] is the bytes the canvas draws,
 * [frame] is where it was cut from, and [centerX]/[centerY] is where it will be stamped.
 */
data class CropTransformUi(
    val frame: RectI,
    val patchWidth: Int,
    val patchHeight: Int,
    val preview: ImageBitmap,
    val centerX: Int,
    val centerY: Int,
    val rotationDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val fromSource: Boolean = true,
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
    /** Every block the reader has selected; a marquee can catch several and they act as one. */
    val selectedRegionIds: Set<Int> = emptySet(),
    /** When on, each marquee drag or tap adds to the selection instead of replacing it. */
    val multiSelectAdditive: Boolean = false,
    val cropTransform: CropTransformUi? = null,
    /** Cut the floating crop from the original page (lettering included) rather than the clean plate. */
    val cropUseSource: Boolean = true,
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

    /** Every selected block, in page order. */
    val selectedRegions: List<TextRegion>
        get() = page?.regions?.filter { it.id in selectedRegionIds }.orEmpty()

    val selectionBounds: RectI?
        get() = page?.let { SelectionMarquee.boundsOf(it.regions, selectedRegionIds) }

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
    private var cropPatch: ArgbImage? = null
    private var zoomNonce = 0
    private var aiMsgSeq = 0L
    private var aiChatJob: Job? = null
    private var renderJob: Job? = null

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
        viewModelScope.launch {
            cropPatch = null
            _state.value = _state.value.copy(loading = true, cropTransform = null)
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
                initialCleanedBackup = cleanedImage.copy()
                history.clear()
                val result = withContext(Dispatchers.Default) { composeResult(page, cleanedImage) }
                composed = result.image
                _state.value = _state.value.copy(
                    loading = false,
                    page = page,
                    faceLabel = ManhwaFonts.faceTally(result.faces.values).ifBlank { faceLabelFor(settings) },
                    renderedFontSizes = result.fontSizes,
                    groupPages = container.projectStore.groupOf(page.groupId),
                    image = result.image.toImageBitmap(),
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

    // ---- Tool & Viewport Dispatch (#1 .. #159) ----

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
        // Turning and mirroring act on the floating crop, so the crop panel stays open after them.
        if (tool == EditorTool.ROTATE_CROP_LEFT || tool == EditorTool.ROTATE_CROP_RIGHT ||
            tool == EditorTool.FLIP_CROP_HORIZONTAL || tool == EditorTool.FLIP_CROP_VERTICAL
        ) {
            when (tool) {
                EditorTool.ROTATE_CROP_LEFT -> rotateCropBy(-90f)
                EditorTool.ROTATE_CROP_RIGHT -> rotateCropBy(90f)
                EditorTool.FLIP_CROP_HORIZONTAL -> flipCrop(horizontal = true)
                EditorTool.FLIP_CROP_VERTICAL -> flipCrop(horizontal = false)
                else -> Unit
            }
            _state.value = _state.value.copy(
                showAllToolsSheet = false,
                activeCategory = ToolCategory.REGION,
                activeTool = EditorTool.CROP_TRANSFORM,
                dockCollapsed = false,
            )
            return
        }

        if (_state.value.cropTransform != null && tool != EditorTool.CROP_TRANSFORM) {
            // Leaving the crop studio drops the floating patch instead of stranding it without controls.
            cropPatch = null
            _state.value = _state.value.copy(cropTransform = null)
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

            // Marquee, free crop & erase repair (#151..#159)
            EditorTool.SELECT_ALL_REGIONS -> selectAllRegions()
            EditorTool.MARQUEE_ADDITIVE -> setMultiSelectAdditive(!_state.value.multiSelectAdditive)
            EditorTool.CROP_TRANSFORM -> _state.value = _state.value.copy(
                message = "Kéo khoanh một vùng trên ảnh — hướng nào cũng được — rồi xoay, lật tuỳ ý",
            )
            EditorTool.AUTO_REDRAW_STROKES -> autoRedrawStrokes()
            EditorTool.CROP_REGION_FRAME -> _state.value = _state.value.copy(
                message = "Kéo một khung bất kỳ trên ảnh để đặt lại khung chữ đang chọn",
            )
            EditorTool.RESTORE_BRUSH_IN_SELECTION -> {
                if (_state.value.selectionBounds == null) {
                    _state.value = _state.value.copy(
                        message = "Hãy chạm chọn khung hoặc khoanh vùng trước, rồi quét để khôi phục",
                    )
                }
            }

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
        _state.value = current.copy(
            showOriginal = next,
            peekCleanedOnly = if (next) false else current.peekCleanedOnly,
            imageVersion = current.imageVersion + 1,
        )
        viewModelScope.launch {
            val bitmap = if (next) sourceImage(page)?.toImageBitmap() else composed?.toImageBitmap()
            _state.value = _state.value.copy(image = bitmap)
        }
    }

    private fun togglePeekCleanedOnly() {
        val current = _state.value
        val next = !current.peekCleanedOnly
        _state.value = current.copy(
            peekCleanedOnly = next,
            showOriginal = false,
            imageVersion = current.imageVersion + 1,
        )
        viewModelScope.launch {
            val bitmap = if (next) cleaned?.toImageBitmap() else composed?.toImageBitmap()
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
        issueZoom(ZoomAction.FIT)
    }

    private suspend fun sourceImage(page: SavedPage): ArgbImage? {
        source?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { container.projectStore.loadImage(page, PageImage.SOURCE) }.getOrNull()
        }?.also { source = it }
    }

    fun selectRegion(regionId: Int?) = selectRegions(setOfNotNull(regionId))

    /**
     * Replaces (or, when [additive], extends) the selection. A marquee catches several blocks at
     * once, and every group tool then works on the whole set.
     */
    fun selectRegions(ids: Set<Int>, additive: Boolean = false, preferredPrimary: Int? = null) {
        val page = _state.value.page ?: return
        val valid = ids.filterTo(LinkedHashSet()) { id -> page.regions.any { it.id == id } }
        val mergeSourceId = _state.value.pendingMergeSourceId
        if (mergeSourceId != null && valid.size == 1 && valid.first() != mergeSourceId) {
            mergeRegions(mergeSourceId, valid.first())
            return
        }
        val next = if (additive) _state.value.selectedRegionIds + valid else valid
        applySelection(page, next, preferredPrimary)
    }

    /** Adds or removes one block, which is how a tap behaves while additive selection is on. */
    fun toggleRegionSelection(regionId: Int) {
        val current = _state.value.selectedRegionIds
        selectRegions(
            ids = if (regionId in current) current - regionId else current + regionId,
            preferredPrimary = regionId,
        )
    }

    fun selectAllRegions() {
        val page = _state.value.page ?: return
        if (page.regions.isEmpty()) {
            _state.value = _state.value.copy(message = "Trang hiện chưa có khung chữ nào")
            return
        }
        selectRegions(page.regions.map { it.id }.toSet())
        _state.value = _state.value.copy(message = "Đã chọn ${page.regions.size} khung — kéo nhóm, xoá hay nhờ AI xử lý cùng lúc")
    }

    fun clearRegionSelection() {
        val page = _state.value.page ?: return
        applySelection(page, emptySet())
    }

    fun setMultiSelectAdditive(enabled: Boolean) {
        _state.value = _state.value.copy(
            multiSelectAdditive = enabled,
            message = if (enabled) {
                "Khoanh cộng dồn: mỗi lần kéo hoặc chạm sẽ thêm vào vùng đang chọn"
            } else {
                "Khoanh thay thế: mỗi lần kéo hoặc chạm sẽ chọn lại từ đầu"
            },
        )
    }

    /** Commits a rubber-band drag: every block the box touches joins the selection. */
    fun selectRegionsInRect(rect: RectI) {
        val page = _state.value.page ?: return
        val caught = SelectionMarquee.regionsTouched(page.regions, rect)
        if (caught.isEmpty() && !_state.value.multiSelectAdditive) {
            clearRegionSelection()
            return
        }
        selectRegions(caught, additive = _state.value.multiSelectAdditive)
    }

    private fun applySelection(page: SavedPage, ids: Set<Int>, preferredPrimary: Int? = null) {
        val active = _state.value
        val ordered = page.regions.filter { it.id in ids }.map { it.id }
        val nextIds = ordered.toSet()
        val primary = when {
            preferredPrimary != null && preferredPrimary in nextIds -> preferredPrimary
            active.selectedRegionId != null && active.selectedRegionId in nextIds -> active.selectedRegionId
            else -> ordered.firstOrNull()
        }
        val translation = page.translations.firstOrNull { it.regionId == primary }
        _state.value = active.copy(
            selectedRegionId = primary,
            selectedRegionIds = nextIds,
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
            renderAndPersist(nextPage, label = "Đang vẽ lại")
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
        val ids = activeSelectionIds()
        if (ids.isEmpty()) {
            notifySelectRegionFirst()
            return
        }
        val targets = page.regions.filter { it.id in ids && it.styleOverride?.locked != true }
        if (targets.isEmpty()) return
        val primaryId = _state.value.selectedRegionId
        var updated = page.translations
        var primaryText: String? = null
        targets.forEach { region ->
            val editing = if (region.id == primaryId) _state.value.editingText else ""
            val current = editing.ifBlank {
                updated.firstOrNull { it.regionId == region.id }?.translatedText.orEmpty()
            }.ifBlank { region.text }
            val next = transform(current)
            updated = upsertTranslation(updated, region, next)
            if (region.id == primaryId) primaryText = next
        }
        _state.value = _state.value.copy(editingText = primaryText ?: _state.value.editingText)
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
        val ids = activeSelectionIds()
        val targets = page.regions.filter { region ->
            region.id in ids && region.styleOverride?.locked != true && region.text.isNotBlank()
        }
        if (targets.isEmpty()) {
            _state.value = _state.value.copy(
                message = if (ids.isEmpty()) {
                    "Hãy chạm chọn một khung chữ trước"
                } else {
                    "Các khung đang chọn không có văn bản gốc để dịch lại"
                },
            )
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(
                busy = true,
                busyLabel = if (targets.size > 1) "Đang dịch lại ${targets.size} khung" else "Đang dịch lại",
            )
            try {
                // Batched through the service so a group of bubbles stays aligned with its answers.
                // An explicit retranslate must ask the backend again, so the session memory is off:
                // otherwise the answer the reader wants to replace comes straight back from the cache.
                // The rest of the page travels as context so pronouns and names stay consistent.
                val service = TranslationService(
                    container.providerFor(settings),
                    backups = container.backupsFor(settings),
                    memory = null,
                    memoryVariant = settings.translationVariant(),
                    maxParallelBatches = settings.provider.parallelBatches,
                )
                val specificScript = targets
                    .map { it.script }
                    .filter { it != SourceScript.AUTO }
                    .distinct()
                    .singleOrNull()
                val batch = service.translate(
                    regions = targets,
                    script = specificScript ?: settings.sourceScript,
                    target = settings.target,
                    minLetterCount = 0,
                    context = TranslationContext(
                        pageIndex = page.pageIndex + 1,
                        pageCount = page.pageCount,
                        chapterTitle = page.title,
                        sourceLines = page.regions.map { it.text.trim() }.filter { it.isNotEmpty() },
                    ),
                )
                val results = batch.asMap()
                var updated = page.translations
                var retranslated = 0
                var kept = 0
                targets.forEach { region ->
                    val answer = results[region.id]
                    val fresh = answer?.translatedText?.trim().orEmpty()
                    val usable = answer != null &&
                        answer.status != TranslationStatus.FAILED &&
                        answer.status != TranslationStatus.SKIPPED &&
                        fresh.isNotBlank() &&
                        !fresh.equals(region.text.trim(), ignoreCase = true)
                    if (usable) {
                        updated = upsertTranslation(updated, region, fresh)
                        retranslated++
                    } else {
                        kept++
                    }
                }
                val primaryText = _state.value.selectedRegionId?.let { id ->
                    updated.firstOrNull { it.regionId == id }?.translatedText
                }
                _state.value = _state.value.copy(
                    busy = false,
                    editingText = primaryText ?: _state.value.editingText,
                    message = when {
                        retranslated == 0 -> {
                            val why = batch.warnings.firstOrNull()?.takeIf { it.isNotBlank() }
                                ?: "bộ dịch trả về nguyên văn"
                            if (targets.size > 1) {
                                "Không dịch lại được ${targets.size} khung: $why. " +
                                    "Thử lại hoặc đổi bộ dịch trong Cài đặt."
                            } else {
                                "Không dịch lại được khung #${targets.first().id + 1}: $why. " +
                                    "Thử lại hoặc đổi bộ dịch trong Cài đặt."
                            }
                        }
                        kept > 0 -> "Đã dịch lại $retranslated khung, giữ nguyên $kept khung lỗi"
                        targets.size > 1 -> "Đã dịch lại $retranslated khung đang chọn"
                        else -> "Đã dịch lại khung #${targets.first().id + 1}"
                    },
                )
                if (retranslated > 0) {
                    commitPageChange(page, page.copy(translations = updated, edited = true), label = "Đang vẽ lại")
                }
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
                val service = TranslationService(
                    container.providerFor(settings),
                    backups = container.backupsFor(settings),
                    memory = container.translationMemory,
                    memoryVariant = settings.translationVariant(),
                    maxParallelBatches = settings.provider.parallelBatches,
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
        val ids = activeSelectionIds()
        if (ids.isEmpty()) {
            if (dx != 0 || dy != 0) notifySelectRegionFirst()
            return
        }
        if (dx == 0 && dy == 0) return
        val moved = SelectionMarquee.moveGroup(page.regions, ids, dx, dy, page.width, page.height)
        if (moved == page.regions) return
        commitPageChange(page, page.copy(regions = moved, edited = true), label = "Đang di chuyển")
    }

    fun resizeSelectedRegion(newBox: RectI) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: return
        if (region.styleOverride?.locked == true) return
        val resized = TextEditOperations.resizeRegion(region, newBox, page.width, page.height)
        val updatedRegions = page.regions.map { if (it.id == region.id) resized else it }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang đổi cỡ khung")
    }

    fun expandOrShrinkSelected(deltaPx: Int) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val updated = TextEditOperations.expandOrShrinkRegion(region, deltaPx, page.width, page.height)
        val updatedRegions = page.regions.map { if (it.id == region.id) updated else it }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đổi cỡ khung")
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
        val resized = TextEditOperations.resizeRegion(region, target, page.width, page.height)
        val updatedRegions = page.regions.map { if (it.id == region.id) resized else it }
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đổi cỡ khung")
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
            selectedRegionIds = setOf(newId),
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
        val ids = activeSelectionIds()
        if (ids.isEmpty()) {
            notifySelectRegionFirst()
            return
        }
        val duplicated = SelectionMarquee.duplicateGroup(
            regions = page.regions,
            translations = page.translations,
            ids = ids,
            pageWidth = page.width,
            pageHeight = page.height,
        )
        val primary = duplicated.newIds.firstOrNull()
        _state.value = _state.value.copy(
            selectedRegionId = primary,
            selectedRegionIds = duplicated.newIds,
            editingText = duplicated.translations.firstOrNull { it.regionId == primary }?.translatedText.orEmpty(),
            message = if (duplicated.newIds.size > 1) "Đã nhân đôi ${duplicated.newIds.size} khung" else null,
        )
        commitPageChange(
            page,
            page.copy(regions = duplicated.regions, translations = duplicated.translations, edited = true),
            label = "Đang nhân đôi",
        )
    }

    fun deleteSelected() {
        val page = _state.value.page ?: return
        val ids = activeSelectionIds()
        if (ids.isEmpty()) {
            notifySelectRegionFirst()
            return
        }
        val removable = page.regions
            .filter { it.id in ids && it.styleOverride?.locked != true }
            .map { it.id }
            .toSet()
        if (removable.isEmpty()) {
            _state.value = _state.value.copy(message = "Các khung đang chọn đều bị khóa — hãy mở khóa trước")
            return
        }
        val updatedRegions = page.regions.filterNot { it.id in removable }
        val updatedTranslations = page.translations.filterNot { it.regionId in removable }
        val kept = ids - removable
        _state.value = _state.value.copy(
            selectedRegionId = null,
            selectedRegionIds = emptySet(),
            editingText = "",
            editingNote = "",
            message = if (removable.size > 1) "Đã xóa ${removable.size} khung đang chọn" else null,
        )
        commitPageChange(
            page,
            page.copy(regions = updatedRegions, translations = updatedTranslations, edited = true),
            label = "Đang xóa khung",
        )
        if (kept.isNotEmpty()) {
            _state.value = _state.value.copy(
                message = "${kept.size} khung bị khóa vẫn được giữ lại",
            )
        }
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
            selectedRegionIds = setOf(merged.id),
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
        val firstPiece = split.first.first()
        _state.value = _state.value.copy(
            selectedRegionId = firstPiece.id,
            selectedRegionIds = setOf(firstPiece.id),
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
        _state.value = _state.value.copy(
            selectedRegionId = sel,
            selectedRegionIds = _state.value.selectedRegionIds - emptyIds,
            message = "Đã xóa ${emptyIds.size} khung rỗng",
        )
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
        _state.value = _state.value.copy(
            selectedRegionId = nextSelected,
            selectedRegionIds = _state.value.selectedRegionIds.mapNotNullTo(LinkedHashSet()) { idMap[it] },
            message = "Đã sắp xếp thứ tự đọc chuẩn",
        )
        commitPageChange(page, page.copy(regions = renumberedRegions, translations = renumberedTranslations, edited = true), label = "Sắp xếp")
    }

    fun toggleLockSelected() {
        val page = _state.value.page ?: return
        val ids = activeSelectionIds()
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (ids.isEmpty()) return
        val nextLocked = !(region.styleOverride?.locked ?: false)
        val updatedRegions = page.regions.map {
            if (it.id in ids) {
                it.copy(styleOverride = (it.styleOverride ?: RegionStyleOverride.Empty).copy(locked = nextLocked))
            } else it
        }
        _state.value = _state.value.copy(
            message = when {
                ids.size > 1 && nextLocked -> "Đã khóa ${ids.size} khung đang chọn"
                ids.size > 1 -> "Đã mở khóa ${ids.size} khung đang chọn"
                nextLocked -> "Đã khóa khung #${region.id + 1}"
                else -> "Đã mở khóa khung #${region.id + 1}"
            },
        )
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang cập nhật")
    }

    fun toggleVisibilitySelected() {
        val page = _state.value.page ?: return
        val ids = activeSelectionIds()
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (ids.isEmpty()) return
        val nextHidden = !(region.styleOverride?.hidden ?: false)
        val updatedRegions = page.regions.map {
            if (it.id in ids) {
                it.copy(styleOverride = (it.styleOverride ?: RegionStyleOverride.Empty).copy(hidden = nextHidden))
            } else it
        }
        _state.value = _state.value.copy(
            message = when {
                ids.size > 1 && nextHidden -> "Đã ẩn chữ ${ids.size} khung đang chọn"
                ids.size > 1 -> "Đã hiện chữ ${ids.size} khung đang chọn"
                nextHidden -> "Đã ẩn chữ khung #${region.id + 1}"
                else -> "Đã hiện chữ khung #${region.id + 1}"
            },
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
        updateSelectedOverride { it.copy(fontSizePx = sizePx?.coerceIn(8f, 140f)) }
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
        val ids = activeSelectionIds()
        if (ids.isEmpty()) {
            notifySelectRegionFirst()
            return
        }
        val clamped = degrees.coerceIn(-180f, 180f)
        val updatedRegions = page.regions.map {
            if (it.id in ids && it.styleOverride?.locked != true) {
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
            else r.copy(styleOverride = (r.styleOverride ?: RegionStyleOverride.Empty).copy(autoWrap = true, fontSizePx = null))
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
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại")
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
                    EditorTool.RESTORE_BRUSH_IN_SELECTION -> {
                        val src = sourceImage(page) ?: return@withContext null
                        val clip = s.selectionBounds ?: return@withContext null
                        CanvasRetouch.restoreFromSourceStroke(
                            target = cleanedImage,
                            source = src,
                            points = points,
                            radiusPx = radius,
                            hardness = s.brushHardness,
                            clipTo = clip,
                        )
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
                        tool == EditorTool.RESTORE_BRUSH_IN_SELECTION ->
                            "Hãy chọn khung hoặc khoanh vùng trước khi quét khôi phục"
                        else -> null
                    },
                )
                return@launch
            }
            history.record(EditorStep(page.regions, page.translations, page.regions, page.translations, patch, tool.shortLabel))
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại")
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
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại")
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
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại")
        }
    }

    // ---- Marquee crop, free rotate & flip (#151 .. #157) ----

    fun setCropUseSource(useSource: Boolean) {
        if (_state.value.cropUseSource == useSource) return
        val frame = _state.value.cropTransform?.frame
        _state.value = _state.value.copy(
            cropUseSource = useSource,
            message = if (useSource) "Vùng cắt lấy từ ảnh gốc (có chữ gốc)" else "Vùng cắt lấy từ nền đã tẩy chữ",
        )
        if (frame != null) beginCropTransform(frame)
    }

    /**
     * Cuts a freely drawn frame out of the page and floats it for turning and mirroring. The frame
     * may be dragged in any direction, of any size and aspect — it is the crop the reader drew.
     */
    fun beginCropTransform(frame: RectI) {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val clamped = frame.clamped(page.width, page.height) ?: run {
            _state.value = _state.value.copy(message = "Khung cắt nằm ngoài trang — hãy khoanh lại trong ảnh")
            return
        }
        if (!PatchTransform.isPatchSizeSupported(clamped.width, clamped.height)) {
            _state.value = _state.value.copy(
                message = "Vùng cắt quá lớn (tối đa 2048px mỗi cạnh) — hãy khoanh vùng nhỏ hơn",
            )
            return
        }
        val useSource = _state.value.cropUseSource
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang cắt vùng khoanh")
            val original = if (useSource) sourceImage(page) else null
            val layer = original ?: cleanedImage
            val patch = withContext(Dispatchers.Default) { PatchTransform.crop(layer, clamped) }
            if (patch == null) {
                _state.value = _state.value.copy(busy = false, message = "Vùng khoanh quá nhỏ — hãy kéo rộng hơn một chút")
                return@launch
            }
            cropPatch = patch
            val preview = patch.toImageBitmap()
            _state.value = _state.value.copy(
                busy = false,
                cropTransform = CropTransformUi(
                    frame = clamped,
                    patchWidth = patch.width,
                    patchHeight = patch.height,
                    preview = preview,
                    centerX = clamped.centerX,
                    centerY = clamped.centerY,
                    fromSource = original != null,
                ),
                message = if (original != null) {
                    "Đã cắt vùng ${patch.width}×${patch.height}px từ ảnh gốc — xoay, lật rồi Áp dụng"
                } else {
                    "Đã cắt vùng ${patch.width}×${patch.height}px từ nền sạch — xoay, lật rồi Áp dụng"
                },
            )
        }
    }

    fun setCropRotation(degrees: Float) {
        val session = _state.value.cropTransform ?: return
        _state.value = _state.value.copy(
            cropTransform = session.copy(rotationDegrees = normalizeDegrees(degrees)),
        )
    }

    fun rotateCropBy(deltaDegrees: Float) {
        val session = _state.value.cropTransform ?: run {
            _state.value = _state.value.copy(message = "Hãy khoanh một vùng cắt trước rồi mới xoay")
            return
        }
        _state.value = _state.value.copy(
            cropTransform = session.copy(rotationDegrees = normalizeDegrees(session.rotationDegrees + deltaDegrees)),
        )
    }

    fun flipCrop(horizontal: Boolean) {
        val session = _state.value.cropTransform ?: run {
            _state.value = _state.value.copy(message = "Hãy khoanh một vùng cắt trước rồi mới lật")
            return
        }
        _state.value = _state.value.copy(
            cropTransform = if (horizontal) {
                session.copy(flipHorizontal = !session.flipHorizontal)
            } else {
                session.copy(flipVertical = !session.flipVertical)
            },
        )
    }

    fun moveCropBy(dx: Int, dy: Int) {
        val session = _state.value.cropTransform ?: return
        val page = _state.value.page ?: return
        _state.value = _state.value.copy(
            cropTransform = session.copy(
                centerX = (session.centerX + dx).coerceIn(0, page.width),
                centerY = (session.centerY + dy).coerceIn(0, page.height),
            ),
        )
    }

    fun cancelCropTransform() {
        if (_state.value.cropTransform == null && cropPatch == null) return
        cropPatch = null
        _state.value = _state.value.copy(cropTransform = null, message = "Đã huỷ vùng cắt")
    }

    /** Stamps the turned, mirrored crop back onto the page as one undoable step. */
    fun applyCropTransform() {
        val session = _state.value.cropTransform ?: return
        val patch = cropPatch ?: return
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang dán vùng đã xoay")
            val result = withContext(Dispatchers.Default) {
                val turned = PatchTransform.transform(
                    patch = patch,
                    rotationDegrees = session.rotationDegrees,
                    flipHorizontal = session.flipHorizontal,
                    flipVertical = session.flipVertical,
                )
                if (!PatchTransform.isPatchSizeSupported(turned.width, turned.height)) {
                    Pair(null, false)
                } else {
                    val imagePatch = PatchTransform.stampWithPatch(
                        dest = cleanedImage,
                        patch = turned,
                        centerX = session.centerX,
                        centerY = session.centerY,
                    )
                    Pair(imagePatch, true)
                }
            }
            val imagePatch = result.first
            if (!result.second) {
                _state.value = _state.value.copy(
                    busy = false,
                    message = "Vùng xoay quá lớn để dán — hãy chọn góc nhỏ hơn hoặc khoanh vùng nhỏ hơn",
                )
                return@launch
            }
            // The pasted artwork brings the original lettering back, so the blocks it lands on step
            // aside. A turned patch has transparent corners, and a block under one keeps its text.
            val updatedRegions = if (session.fromSource) {
                page.regions.map { region ->
                    val covered = PatchTransform.coverageOf(
                        rect = region.box,
                        patchWidth = patch.width,
                        patchHeight = patch.height,
                        centerX = session.centerX,
                        centerY = session.centerY,
                        rotationDegrees = session.rotationDegrees,
                    )
                    if (covered >= 0.6f) {
                        region.copy(styleOverride = (region.styleOverride ?: RegionStyleOverride.Empty).copy(hidden = true))
                    } else {
                        region
                    }
                }
            } else {
                page.regions
            }
            val hiddenCount = updatedRegions.count { it.styleOverride?.hidden == true } -
                page.regions.count { it.styleOverride?.hidden == true }
            cropPatch = null
            history.record(
                EditorStep(
                    regionsBefore = page.regions,
                    translationsBefore = page.translations,
                    regionsAfter = updatedRegions,
                    translationsAfter = page.translations,
                    imagePatch = imagePatch,
                    label = "Cắt & biến đổi vùng",
                ),
            )
            val turns = session.rotationDegrees.toInt()
            val flips = listOfNotNull(
                "lật ngang".takeIf { session.flipHorizontal },
                "lật dọc".takeIf { session.flipVertical },
            ).joinToString(", ")
            _state.value = _state.value.copy(
                busy = false,
                cropTransform = null,
                message = buildString {
                    append("Đã dán vùng cắt")
                    if (turns != 0) append(" · xoay $turns°")
                    if (flips.isNotBlank()) append(" · $flips")
                    if (hiddenCount > 0) append(" · ẩn $hiddenCount khung chữ gốc bên dưới")
                },
            )
            renderAndPersist(page.copy(regions = updatedRegions, edited = true), label = "Đang dán vùng cắt")
        }
    }

    private fun normalizeDegrees(degrees: Float): Float {
        var value = degrees % 360f
        if (value > 180f) value -= 360f
        if (value < -180f) value += 360f
        return value
    }

    /** Sets the selected block's frame to a freely drawn box, cropping it wherever the reader wants. */
    fun reframeSelectedRegion(frame: RectI) {
        val page = _state.value.page ?: return
        val region = _state.value.selectedRegion ?: run {
            notifySelectRegionFirst()
            return
        }
        if (isSelectedLocked(page, region.id)) return
        val cropped = SelectionMarquee.cropFrame(region, frame, page.width, page.height)
        if (cropped.box == region.box) return
        val updatedRegions = page.regions.map { if (it.id == region.id) cropped else it }
        _state.value = _state.value.copy(
            message = "Đã cắt lại khung #${region.id + 1}: ${cropped.box.width}×${cropped.box.height}px",
        )
        commitPageChange(page, page.copy(regions = updatedRegions, edited = true), label = "Đang cắt khung")
    }

    // ---- Erase repair: redraw lost strokes, restore by hand (#158, #159) ----

    /** Reconnects the linework an erase cut, inside the selection or the tapped block. */
    fun autoRedrawStrokes() {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val state = _state.value
        val area = state.selectionBounds ?: state.selectedRegion?.box
        val scope = when {
            state.selectedRegionIds.size > 1 -> "${state.selectedRegionIds.size} khung đang chọn"
            area != null -> "khung #${(state.selectedRegionId ?: 0) + 1}"
            else -> "cả trang"
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, busyLabel = "Đang vẽ lại nét bị xoá")
            val original = sourceImage(page) ?: run {
                _state.value = _state.value.copy(busy = false, message = "Không mở được ảnh gốc để dò nét bị xoá")
                return@launch
            }
            val patch = withContext(Dispatchers.Default) {
                InkRedraw.redrawErasedStrokes(cleanedImage, original, area)
            }
            if (patch == null) {
                _state.value = _state.value.copy(
                    busy = false,
                    message = "Không thấy nét nào bị xoá trong $scope — hãy khoanh đúng vùng bị mất nét",
                )
                return@launch
            }
            history.record(
                EditorStep(page.regions, page.translations, page.regions, page.translations, patch, "Vẽ lại nét bị xoá"),
            )
            _state.value = _state.value.copy(message = "Đã vẽ lại nét bị xoá trong $scope")
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại nét")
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
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại")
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
            renderAndPersist(page.copy(edited = true), label = "Đang vẽ lại")
        }
    }

    // ---- Undo / Redo, OCR Area & Re-OCR Selected (#47..#49, #143) ----

    fun undo() {
        val page = _state.value.page ?: return
        val cleanedImage = cleaned ?: return
        val restored = history.undo(cleanedImage) ?: return
        val updatedPage = page.copy(regions = restored.first, translations = restored.second, edited = true)
        val selectedId = _state.value.selectedRegionId?.takeIf { id -> restored.first.any { it.id == id } }
        cropPatch = null
        _state.value = _state.value.copy(
            cropTransform = null,
            selectedRegionId = selectedId,
            selectedRegionIds = _state.value.selectedRegionIds.filterTo(LinkedHashSet()) { id -> restored.first.any { it.id == id } },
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
        cropPatch = null
        _state.value = _state.value.copy(
            cropTransform = null,
            selectedRegionId = selectedId,
            selectedRegionIds = _state.value.selectedRegionIds.filterTo(LinkedHashSet()) { id -> restored.first.any { it.id == id } },
            editingText = selectedId?.let { id -> restored.second.firstOrNull { it.regionId == id }?.translatedText }.orEmpty(),
        )
        renderAndPersist(updatedPage, label = "Đang làm lại")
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
            val firstNewId = idMap.values.firstOrNull()
            _state.value = _state.value.copy(
                activeTool = EditorTool.SELECT_MOVE,
                selectedRegionId = firstNewId,
                selectedRegionIds = setOfNotNull(firstNewId),
                editingText = updatedTranslations.lastOrNull()?.translatedText.orEmpty(),
            )
            renderAndPersist(
                page.copy(regions = updatedRegions, translations = updatedTranslations, edited = true),
                label = "Đang vẽ lại",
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
        val ids = activeSelectionIds()
        if (ids.isEmpty()) {
            notifySelectRegionFirst()
            return
        }
        applyOverrideToSelection(page, ids, transform)
    }

    private fun updateSelectedOverrideIfSelected(transform: (RegionStyleOverride) -> RegionStyleOverride) {
        val page = _state.value.page ?: return
        val ids = activeSelectionIds()
        if (ids.isEmpty()) return
        applyOverrideToSelection(page, ids, transform)
    }

    /** Applies one style change to every unlocked block in the selection, in a single undo step. */
    private fun applyOverrideToSelection(
        page: SavedPage,
        ids: Set<Int>,
        transform: (RegionStyleOverride) -> RegionStyleOverride,
    ) {
        val targets = page.regions.filter { it.id in ids && it.styleOverride?.locked != true }
        if (targets.isEmpty()) {
            _state.value = _state.value.copy(message = "Các khung đang chọn đều bị khóa")
            return
        }
        val updatedRegions = page.regions.map { region ->
            if (region.id in ids && region.styleOverride?.locked != true) {
                region.copy(styleOverride = transform(region.styleOverride ?: RegionStyleOverride.Empty))
            } else {
                region
            }
        }
        commitPageChange(
            page,
            page.copy(regions = updatedRegions, edited = true),
            label = if (targets.size > 1) "Đang vẽ lại ${targets.size} khung" else "Đang vẽ lại",
        )
    }

    /** Ids the canvas tools act on: the whole marquee when there is one, else the tapped block. */
    private fun activeSelectionIds(): Set<Int> {
        val current = _state.value
        if (current.selectedRegionIds.isNotEmpty()) return current.selectedRegionIds
        return setOfNotNull(current.selectedRegionId)
    }

    private fun upsertTranslation(page: SavedPage, regionId: Int, text: String): List<RegionTranslation> {
        val region = page.regions.firstOrNull { it.id == regionId }
        if (region != null) return upsertTranslation(page.translations, region, text)
        val exists = page.translations.any { it.regionId == regionId }
        return if (exists) {
            page.translations.map { translation ->
                if (translation.regionId == regionId) {
                    translation.copy(translatedText = text, status = TranslationStatus.EDITED)
                } else translation
            }
        } else {
            page.translations + RegionTranslation(regionId, "", text, TranslationStatus.EDITED)
        }
    }

    private fun upsertTranslation(
        translations: List<RegionTranslation>,
        region: TextRegion,
        text: String,
    ): List<RegionTranslation> {
        val exists = translations.any { it.regionId == region.id }
        return if (exists) {
            translations.map { translation ->
                if (translation.regionId == region.id) {
                    translation.copy(translatedText = text, status = TranslationStatus.EDITED)
                } else translation
            }
        } else {
            translations + RegionTranslation(region.id, region.text, text, TranslationStatus.EDITED)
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
        // Geometry and text changes never touch the cleaned artwork, so the page can move
        // without re-encoding a full-page PNG or flashing a blocking busy chip.
        renderAndPersist(after, label = label, showBusy = false, writeCleaned = false)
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

    private fun renderAndPersist(
        page: SavedPage,
        label: String,
        showBusy: Boolean = true,
        writeCleaned: Boolean = true,
    ) {
        val cleanedImage = cleaned ?: return
        if (writeCleaned) cleanedRevision++
        _state.value = _state.value.copy(
            page = page,
            canUndo = history.canUndo,
            canRedo = history.canRedo,
            busy = _state.value.busy || showBusy,
            busyLabel = if (showBusy) label else _state.value.busyLabel,
        )
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) { composeResult(page, cleanedImage) }
            val composedImage = result.image
            composed = composedImage
            val display = when {
                _state.value.showOriginal -> sourceImage(page)?.toImageBitmap()
                _state.value.peekCleanedOnly -> cleanedImage.toImageBitmap()
                else -> composedImage.toImageBitmap()
            }
            _state.value = _state.value.copy(
                busy = false,
                page = page,
                faceLabel = ManhwaFonts.faceTally(result.faces.values).ifBlank { faceLabelFor(settings) },
                renderedFontSizes = result.fontSizes,
                image = display,
                imageVersion = _state.value.imageVersion + 1,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
            )
            val revisionToSave = cleanedRevision
            val needsCleaned = revisionToSave > savedCleanedRevision
            try {
                withContext(Dispatchers.IO) {
                    container.projectStore.updatePage(
                        page = page,
                        cleaned = cleanedImage,
                        preview = composedImage,
                        writeCleaned = needsCleaned,
                    )
                }
                if (needsCleaned) savedCleanedRevision = revisionToSave
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                _state.value = _state.value.copy(
                    message = "Không lưu được dự án: ${error.message}",
                )
            }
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

    /** Fullscreen canvas-first mode using the same 159-tool studio and AI assistant. */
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

    // ---- AI Studio Assistant (159-tool Manager + Cloud/Free/Custom/Offline) ----

    /** Opens the assistant with the marquee already in its prompt, so a group command lands at once. */
    fun openAiForSelection() {
        val count = activeSelectionIds().size
        setAiAssistantVisible(true)
        _state.value = _state.value.copy(
            aiInputText = if (count > 1) "Xử lý $count khung đang chọn: " else "Xử lý khung đang chọn: ",
            message = if (count > 1) {
                "AI đã nhận $count khung đang chọn — lệnh không nêu vùng sẽ áp cho cả nhóm"
            } else {
                "AI đã nhận khung đang chọn"
            },
        )
    }

    fun setAiAssistantVisible(visible: Boolean) {
        val current = _state.value
        val nextMsgs = if (visible && current.aiChatMessages.isEmpty()) {
            listOf(
                AiChatMessageUi(
                    id = ++aiMsgSeq,
                    isUser = false,
                    text = "Tôi là Trợ lý AI quản lý toàn bộ ${EditorTool.entries.size} công cụ Canvas. Bạn có thể ra lệnh bất cứ điều gì — " +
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
                selectedRegionIds = currentState.selectedRegionIds.toList(),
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
        val survivingIds = result.selectedRegionIds
            .filter { id -> result.pageAfter.regions.any { it.id == id } }
            .toSet()
        val selId = result.selectedRegionId?.takeIf { it in survivingIds } ?: survivingIds.firstOrNull()
        val selText = selId?.let { id -> result.pageAfter.translations.firstOrNull { it.regionId == id }?.translatedText }
        _state.value = _state.value.copy(
            selectedRegionId = selId,
            selectedRegionIds = survivingIds,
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

        if (workingChanged) {
            renderAndPersist(workingPage, label = "AI đang vẽ lại")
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
            selectedRegionIds = cur.selectedRegionIds.toList(),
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
