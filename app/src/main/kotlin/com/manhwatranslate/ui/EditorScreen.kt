package com.manhwatranslate.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manhwatranslate.core.edit.EditorTool
import com.manhwatranslate.core.edit.PointF2
import com.manhwatranslate.core.edit.ToolCategory
import com.manhwatranslate.core.edit.ToolInteractionMode
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.data.SavedPage
import com.manhwatranslate.ui.components.AppTopBar
import com.manhwatranslate.ui.editor.AiAssistantBottomSheet
import com.manhwatranslate.ui.editor.AllToolsStudioSheet
import com.manhwatranslate.ui.editor.CategoryToolStrip
import com.manhwatranslate.ui.editor.FindReplaceDialog
import com.manhwatranslate.ui.editor.ToolCategoryBar
import com.manhwatranslate.ui.editor.ToolControlContent
import com.manhwatranslate.ui.editor.TranslatorNoteDialog
import com.manhwatranslate.ui.theme.LocalAccents
import com.manhwatranslate.ui.theme.Motion
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import androidx.compose.material3.Button

@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    onBack: () -> Unit,
    onNavigateToPage: (String) -> Unit,
    studioMode: Boolean = false,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) viewModel.saveToGallery()
    }

    LaunchedEffect(studioMode) {
        if (studioMode) viewModel.enterCanvasStudio()
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is EditorEvent.Message -> snackbar.showSnackbar(event.text)
                is EditorEvent.Share -> context.startActivity(event.intent)
                is EditorEvent.NavigateToPage -> onNavigateToPage(event.pageId)
                EditorEvent.Closed -> onBack()
            }
        }
    }

    EditorContent(
        state = state,
        snackbar = snackbar,
        viewModel = viewModel,
        onBack = onBack,
        onNavigateToPage = onNavigateToPage,
        studioMode = studioMode,
        onSave = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                viewModel.saveToGallery()
            } else {
                permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        },
    )
}

@Composable
internal fun EditorContent(
    state: EditorUiState,
    snackbar: SnackbarHostState,
    viewModel: EditorViewModel,
    onBack: () -> Unit,
    onNavigateToPage: (String) -> Unit,
    studioMode: Boolean = false,
    onSave: () -> Unit,
) {
    val page = state.page
    val groupPages = state.groupPages
    val currentIndex = groupPages.indexOfFirst { it.id == page?.id }
    val accents = LocalAccents.current
    var menuOpen by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0),
        topBar = {
            AppTopBar(
                title = when {
                    studioMode -> "Canvas Studio"
                    page != null && page.pageCount > 1 -> "Trang ${page.pageIndex + 1}/${page.pageCount}"
                    else -> "Canvas"
                },
                subtitle = page?.let {
                    listOfNotNull(
                        "${it.regions.size} vùng",
                        "chọn ${state.selectedRegionIds.size}".takeIf { _ -> state.selectedRegionIds.size > 1 },
                        "#${state.activeTool.number} ${state.activeTool.shortLabel}",
                        state.faceLabel.takeIf { label -> label.isNotBlank() },
                    ).joinToString(" · ")
                },
                onBack = onBack,
                actions = {
                    if (!studioMode) {
                        IconButton(
                            onClick = { viewModel.enterCanvasStudio() },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Outlined.Brush,
                                contentDescription = "Canvas Studio",
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                    IconButton(onClick = { viewModel.setAiAssistantVisible(true) }, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Outlined.AutoAwesome,
                            contentDescription = "Trợ lý AI (150 công cụ)",
                            tint = if (state.showAiAssistantSheet || state.aiBusy) accents.accentEnd else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(onClick = { viewModel.undo() }, enabled = state.canUndo, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.Undo, contentDescription = "Hoàn tác", modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = { viewModel.redo() }, enabled = state.canRedo, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.Redo, contentDescription = "Làm lại", modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = { viewModel.toggleOriginal() }, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Outlined.Compare,
                            contentDescription = if (state.showOriginal) "Xem bản dịch" else "Xem bản gốc",
                            tint = if (state.showOriginal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(onClick = onSave, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.SaveAlt, contentDescription = "Lưu ảnh", modifier = Modifier.size(19.dp))
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "Thêm", modifier = Modifier.size(19.dp))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Tất cả ${EditorTool.entries.size} công cụ") },
                                leadingIcon = { Icon(Icons.Outlined.Apps, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    viewModel.setAllToolsSheetVisible(true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Tìm & Thay thế toàn trang") },
                                leadingIcon = { Icon(Icons.Outlined.FindReplace, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    viewModel.activateTool(EditorTool.FIND_REPLACE)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Áp dụng Style cho cả trang") },
                                leadingIcon = { Icon(Icons.Outlined.DoneAll, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    viewModel.applySelectedStyleToAll()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (state.showGrid) "Ẩn lưới căn lề" else "Hiện lưới căn lề") },
                                leadingIcon = { Icon(Icons.Outlined.GridOn, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    viewModel.toggleGrid()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (state.showBoxes) "Ẩn viền khung chữ" else "Hiện viền khung chữ") },
                                leadingIcon = {
                                    Icon(
                                        if (state.showBoxes) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    viewModel.toggleBoxes()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Thu phóng vừa màn hình") },
                                leadingIcon = { Icon(Icons.Outlined.ZoomOutMap, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    viewModel.requestFitZoom()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Lưu ảnh nền sạch (Raw Clean)") },
                                leadingIcon = { Icon(Icons.Outlined.SaveAlt, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    viewModel.saveToGallery(cleanedOnly = true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Chia sẻ") },
                                leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    viewModel.share()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Xoá trang") },
                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    viewModel.deletePage()
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (page != null) {
                CanvasEditorDock(page = page, state = state, viewModel = viewModel)
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val bitmap = state.image
            if (bitmap != null && page != null) {
                InteractiveCanvasViewport(
                    pageId = page.id,
                    bitmap = bitmap,
                    regions = page.regions,
                    selectedRegionId = state.selectedRegionId,
                    selectedRegionIds = state.selectedRegionIds,
                    cropTransform = state.cropTransform,
                    multiSelectAdditive = state.multiSelectAdditive,
                    pendingMergeSourceId = state.pendingMergeSourceId,
                    showBoxes = state.showBoxes && !state.showOriginal && !state.peekCleanedOnly,
                    showGrid = state.showGrid,
                    lockSingleFingerPan = state.lockSingleFingerPan,
                    activeTool = state.activeTool,
                    brushSizePx = state.brushSizePx,
                    brushColorArgb = state.brushColorArgb,
                    cloneAnchor = state.cloneAnchor,
                    zoomCommand = state.zoomCommand,
                    onSelectRegion = { viewModel.selectRegion(it) },
                    onToggleRegion = { viewModel.toggleRegionSelection(it) },
                    onMarqueeSelect = { viewModel.selectRegionsInRect(it) },
                    onMoveRegion = { dx, dy -> viewModel.moveSelectedRegionBy(dx, dy) },
                    onResizeRegion = { box -> viewModel.resizeSelectedRegion(box) },
                    onDragLine = { start, end -> viewModel.applyRetouchLine(start, end) },
                    onDragRect = { rect ->
                        when (state.activeTool) {
                            EditorTool.ADD_TEXT_BOX -> viewModel.addManualTextBox(rect)
                            EditorTool.OCR_AREA -> viewModel.readArea(rect)
                            EditorTool.FILL_RECT,
                            EditorTool.DRAW_BUBBLE_OVAL,
                            EditorTool.DRAW_RECT_BOX_CLEAN,
                            EditorTool.DRAW_ROUNDED_BOX_CLEAN,
                            EditorTool.CLEAN_RESIDUAL_INK_RECT,
                            EditorTool.RESTORE_RECT_ORIGINAL -> viewModel.applyRetouchRect(rect)
                            EditorTool.CROP_TRANSFORM -> viewModel.beginCropTransform(rect)
                            EditorTool.CROP_REGION_FRAME -> viewModel.reframeSelectedRegion(rect)
                            else -> Unit
                        }
                    },
                    onBrushStroke = { points -> viewModel.applyRetouchStroke(points) },
                    onSetCloneAnchor = { pt -> viewModel.setCloneAnchor(pt) },
                    onTapPointTool = { x, y -> viewModel.handleCanvasTapEyedropperOrBucket(x, y) },
                    onMoveCrop = { dx, dy -> viewModel.moveCropBy(dx, dy) },
                )
            }

            if (!state.loading && page != null && state.selectedRegionIds.size > 1) {
                SelectionActionBar(
                    count = state.selectedRegionIds.size,
                    additive = state.multiSelectAdditive,
                    onToggleAdditive = { viewModel.setMultiSelectAdditive(!state.multiSelectAdditive) },
                    onAi = { viewModel.openAiForSelection() },
                    onRetranslate = { viewModel.retranslateSelected() },
                    onRedraw = { viewModel.autoRedrawStrokes() },
                    onRestoreBrush = { viewModel.activateTool(EditorTool.RESTORE_BRUSH_IN_SELECTION) },
                    onDuplicate = { viewModel.duplicateSelected() },
                    onDelete = { viewModel.deleteSelected() },
                    onClear = { viewModel.clearRegionSelection() },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 10.dp, end = 10.dp, top = 54.dp),
                )
            }

            if (state.loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            // A page whose image cannot be read used to leave a blank canvas with a toast that
            // faded away. Say what happened and offer the two ways out.
            if (!state.loading && page == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.padding(28.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Không mở được trang này", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = state.message ?: "Tệp ảnh của trang bị hỏng hoặc đã mất khỏi máy.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { viewModel.retryLoad() }) { Text("Thử lại") }
                                Button(onClick = onBack) { Text("Quay lại") }
                            }
                            // The message tells the user to delete the page and translate the
                            // original again; doing it here saves a trip through the library.
                            TextButton(onClick = { viewModel.deletePage() }) {
                                Text("Xoá trang này khỏi thư viện")
                            }
                        }
                    }
                }
            }

            // Floating compact Zoom & Canvas Expand HUD (top-right)
            if (!state.loading && page != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { viewModel.activateTool(EditorTool.ZOOM_OUT) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Outlined.ZoomOut, contentDescription = "Thu nhỏ", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { viewModel.activateTool(EditorTool.ZOOM_IN) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Outlined.ZoomIn, contentDescription = "Phóng to", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { viewModel.requestFitZoom() },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Outlined.ZoomOutMap, contentDescription = "Vừa màn hình", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { viewModel.toggleDockCollapsed() },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                if (state.dockCollapsed) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                                contentDescription = if (state.dockCollapsed) "Mở thanh công cụ" else "Rộng vùng Canvas",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(
                            onClick = { viewModel.setAiAssistantVisible(true) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Outlined.AutoAwesome,
                                contentDescription = "Trợ lý AI",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // Floating quick pill when a region is selected (fast 1-tap restore/edit/delete without opening full dock)
            val selRegion = state.selectedRegion
            if (selRegion != null && !state.showOriginal && state.selectedRegionIds.size <= 1) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 10.dp, bottom = if (groupPages.size > 1) 52.dp else 10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                viewModel.activateTool(EditorTool.EDIT_TEXT)
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Sửa chữ", modifier = Modifier.size(17.dp))
                        }
                        IconButton(
                            onClick = { viewModel.restoreSelectedRegionToOriginal() },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Outlined.Restore,
                                contentDescription = "Khôi phục vùng gốc",
                                modifier = Modifier.size(17.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        IconButton(
                            onClick = { viewModel.activateTool(EditorTool.ZOOM_TO_SELECTED) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Outlined.ZoomIn, contentDescription = "Zoom vào khung", modifier = Modifier.size(17.dp))
                        }
                        IconButton(
                            onClick = { viewModel.deleteSelected() },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Xóa khung", modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = groupPages.size > 1 && currentIndex >= 0,
                enter = fadeIn(tween(Motion.Panel, easing = Motion.Standard)) +
                    slideInVertically(tween(Motion.Panel, easing = Motion.Emphasized)) { it / 2 },
                exit = fadeOut(tween(Motion.Fast)) +
                    slideOutVertically(tween(Motion.Panel, easing = Motion.Emphasized)) { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp),
            ) {
                PageSwitcher(
                    index = currentIndex.coerceAtLeast(0),
                    count = groupPages.size,
                    onPrevious = if (currentIndex > 0) {
                        { onNavigateToPage(groupPages[currentIndex - 1].id) }
                    } else null,
                    onNext = if (currentIndex in 0 until groupPages.lastIndex) {
                        { onNavigateToPage(groupPages[currentIndex + 1].id) }
                    } else null,
                )
            }

            AnimatedVisibility(
                visible = state.busy,
                enter = fadeIn() + slideInVertically { -it / 3 },
                exit = fadeOut() + slideOutVertically { -it / 3 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shape = CircleShape,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp),
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                        )
                        Spacer(Modifier.width(8.dp))
                        var busySeconds by remember { mutableIntStateOf(0) }
                        LaunchedEffect(state.busyLabel) {
                            busySeconds = 0
                            while (true) {
                                delay(1000)
                                busySeconds++
                            }
                        }
                        Text(
                            text = if (busySeconds >= 3) "${state.busyLabel} · ${busySeconds}s" else state.busyLabel,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            state.message?.let { message ->
                LaunchedEffect(message) {
                    snackbar.showSnackbar(message)
                    viewModel.consumeMessage()
                }
            }

            if (!state.sourceAvailable && !state.showOriginal && !state.peekCleanedOnly) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                ) {
                    Text(
                        text = "Thiếu ảnh gốc — công cụ khôi phục/đọc lại tắt",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            if (state.showOriginal || state.peekCleanedOnly) {
                Surface(
                    shape = CircleShape,
                    color = accents.selection.copy(alpha = 0.92f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                ) {
                    Text(
                        text = if (state.showOriginal) "Bản gốc" else "Nền đã tẩy",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Black.copy(alpha = 0.85f),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }

    if (state.showAllToolsSheet) {
        AllToolsStudioSheet(
            activeTool = state.activeTool,
            onSelectTool = { viewModel.activateTool(it) },
            onDismiss = { viewModel.setAllToolsSheetVisible(false) },
        )
    }

    if (state.showAiAssistantSheet) {
        AiAssistantBottomSheet(
            state = state,
            onDismiss = { viewModel.setAiAssistantVisible(false) },
            onUpdateInput = { viewModel.updateAiInput(it) },
            onSendPrompt = { viewModel.sendAiPrompt(it) },
            onCancelChat = { viewModel.cancelAiChat() },
            onClearChat = { viewModel.clearAiChat() },
            onApplyPendingPlan = { viewModel.applyPendingAiPlan(it) },
            onUndoBatch = { viewModel.undo() },
            onSelectPreset = { viewModel.selectAiPreset(it) },
            onUpdateConfig = { url, model, key -> viewModel.updateAiConfig(url, model, key) },
            onSaveApiKey = { viewModel.saveAiApiKey() },
            onSetHybridInstant = { viewModel.setAiHybridInstant(it) },
            onSetDeepThinking = { viewModel.setAiDeepThinking(it) },
            onSetAutoExecute = { viewModel.setAiAutoExecute(it) },
            onFetchLiveModels = { viewModel.fetchAiLiveModels() },
            onTestConnection = { viewModel.testAiConnection() },
        )
    }

    if (state.showFindReplaceDialog) {
        FindReplaceDialog(
            query = state.findQuery,
            replace = state.replaceQuery,
            ignoreCase = state.findIgnoreCase,
            onFieldsChange = { q, r, c -> viewModel.updateFindReplaceFields(q, r, c) },
            onApply = { viewModel.applyFindReplace() },
            onDismiss = { viewModel.setFindReplaceVisible(false) },
        )
    }

    if (state.showNoteDialog) {
        TranslatorNoteDialog(
            note = state.editingNote,
            onNoteChange = { viewModel.updateEditingNote(it) },
            onSave = { viewModel.saveSelectedNote() },
            onDismiss = { viewModel.setNoteDialogVisible(false) },
        )
    }
}

private enum class DragCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

@Composable
internal fun InteractiveCanvasViewport(
    pageId: String,
    bitmap: ImageBitmap,
    regions: List<TextRegion>,
    selectedRegionId: Int?,
    selectedRegionIds: Set<Int>,
    cropTransform: CropTransformUi?,
    multiSelectAdditive: Boolean,
    pendingMergeSourceId: Int?,
    showBoxes: Boolean,
    showGrid: Boolean,
    lockSingleFingerPan: Boolean,
    activeTool: EditorTool,
    brushSizePx: Float,
    brushColorArgb: Int,
    cloneAnchor: PointF2?,
    zoomCommand: ZoomCommand?,
    onSelectRegion: (Int?) -> Unit,
    onToggleRegion: (Int) -> Unit,
    onMarqueeSelect: (RectI) -> Unit,
    onMoveRegion: (Int, Int) -> Unit,
    onResizeRegion: (RectI) -> Unit,
    onDragLine: (PointF2, PointF2) -> Unit,
    onDragRect: (RectI) -> Unit,
    onBrushStroke: (List<PointF2>) -> Unit,
    onSetCloneAnchor: (PointF2) -> Unit,
    onTapPointTool: (Int, Int) -> Unit,
    onMoveCrop: (Int, Int) -> Unit,
) {
    var canvasSize by remember { mutableStateOf(Size.Zero) }
    var lastCanvasSize by remember(pageId) { mutableStateOf(Size.Zero) }
    var viewportInitialized by remember(pageId) { mutableStateOf(false) }
    var scale by remember(pageId) { mutableFloatStateOf(1f) }
    var offset by remember(pageId) { mutableStateOf(Offset.Zero) }

    var previewRectStart by remember { mutableStateOf<Offset?>(null) }
    var previewRectEnd by remember { mutableStateOf<Offset?>(null) }
    var previewMoveDelta by remember { mutableStateOf(Offset.Zero) }
    var previewResizeBox by remember { mutableStateOf<RectI?>(null) }
    val previewStroke = remember { mutableStateListOf<PointF2>() }

    val accents = LocalAccents.current
    val currentRegions by rememberUpdatedState(regions)
    val currentSelectedId by rememberUpdatedState(selectedRegionId)
    val currentSelectedIds by rememberUpdatedState(selectedRegionIds)
    val currentCrop by rememberUpdatedState(cropTransform)
    val currentAdditive by rememberUpdatedState(multiSelectAdditive)
    val currentTool by rememberUpdatedState(activeTool)
    val currentCloneAnchor by rememberUpdatedState(cloneAnchor)
    val currentLockPan by rememberUpdatedState(lockSingleFingerPan)

    val fitScale = remember(canvasSize, bitmap.width, bitmap.height) {
        if (canvasSize.width <= 0f || canvasSize.height <= 0f) 1f
        else min(
            canvasSize.width / bitmap.width.toFloat(),
            canvasSize.height / bitmap.height.toFloat(),
        )
    }

    // Initialize viewport once per page, and when dock height changes preserve current zoom & visual center!
    LaunchedEffect(pageId, canvasSize, bitmap.width, bitmap.height) {
        if (canvasSize.width <= 0f || canvasSize.height <= 0f) return@LaunchedEffect
        if (!viewportInitialized) {
            scale = fitScale
            offset = Offset(
                (canvasSize.width - bitmap.width * fitScale) / 2f,
                (canvasSize.height - bitmap.height * fitScale) / 2f,
            )
            viewportInitialized = true
            lastCanvasSize = canvasSize
        } else if (lastCanvasSize != canvasSize && lastCanvasSize.width > 0f && lastCanvasSize.height > 0f) {
            // Keep what the user is zoomed on centered when bottom dock expands/collapses
            offset += Offset(
                (canvasSize.width - lastCanvasSize.width) / 2f,
                (canvasSize.height - lastCanvasSize.height) / 2f,
            )
            lastCanvasSize = canvasSize
        }
    }

    // Explicit zoom commands (#121..#126)
    LaunchedEffect(zoomCommand?.nonce) {
        val cmd = zoomCommand ?: return@LaunchedEffect
        if (canvasSize.width <= 0f || canvasSize.height <= 0f) return@LaunchedEffect
        val center = Offset(canvasSize.width / 2f, canvasSize.height / 2f)
        when (cmd.action) {
            ZoomAction.FIT -> {
                scale = fitScale
                offset = Offset(
                    (canvasSize.width - bitmap.width * fitScale) / 2f,
                    (canvasSize.height - bitmap.height * fitScale) / 2f,
                )
            }
            ZoomAction.ZOOM_IN -> {
                val next = (scale * 1.35f).coerceIn(fitScale * 0.6f, max(fitScale * 14f, 6f))
                val factor = next / scale
                offset = (offset - center) * factor + center
                scale = next
            }
            ZoomAction.ZOOM_OUT -> {
                val next = (scale * 0.74f).coerceIn(fitScale * 0.6f, max(fitScale * 14f, 6f))
                val factor = next / scale
                offset = (offset - center) * factor + center
                scale = next
            }
            ZoomAction.ZOOM_100 -> {
                val next = 1f.coerceIn(fitScale * 0.6f, max(fitScale * 14f, 6f))
                val factor = next / scale
                offset = (offset - center) * factor + center
                scale = next
            }
            ZoomAction.ZOOM_200 -> {
                val next = 2f.coerceIn(fitScale * 0.6f, max(fitScale * 14f, 6f))
                val factor = next / scale
                offset = (offset - center) * factor + center
                scale = next
            }
            ZoomAction.ZOOM_TO_SELECTED -> {
                val selectedIds = currentSelectedIds.ifEmpty { setOfNotNull(currentSelectedId) }
                val sel = currentRegions
                    .filter { it.id in selectedIds }
                    .reduceOrNull { a, b -> if (a.box.area >= b.box.area) a else b }
                    ?: return@LaunchedEffect
                val targetScale = min(
                    canvasSize.width / (sel.box.width * 1.8f).coerceAtLeast(80f),
                    canvasSize.height / (sel.box.height * 2.2f).coerceAtLeast(80f),
                ).coerceIn(fitScale, max(fitScale * 14f, 6f))
                scale = targetScale
                offset = Offset(
                    center.x - sel.box.centerX * targetScale,
                    center.y - sel.box.centerY * targetScale,
                )
            }
        }
    }

    fun screenToImage(pos: Offset): Offset =
        Offset((pos.x - offset.x) / scale, (pos.y - offset.y) / scale)

    fun hitCorner(region: TextRegion, imgPos: Offset): DragCorner? {
        val tol = max(20f / scale, 18f)
        val b = region.box
        val corners = listOf(
            DragCorner.TOP_LEFT to Offset(b.left.toFloat(), b.top.toFloat()),
            DragCorner.TOP_RIGHT to Offset(b.right.toFloat(), b.top.toFloat()),
            DragCorner.BOTTOM_LEFT to Offset(b.left.toFloat(), b.bottom.toFloat()),
            DragCorner.BOTTOM_RIGHT to Offset(b.right.toFloat(), b.bottom.toFloat()),
        )
        return corners.minByOrNull { hypot(it.second.x - imgPos.x, it.second.y - imgPos.y) }
            ?.takeIf { hypot(it.second.x - imgPos.x, it.second.y - imgPos.y) <= tol }
            ?.first
    }

    fun regionAt(imgPos: Offset, candidates: List<TextRegion>): TextRegion? {
        val ix = imgPos.x.roundToInt()
        val iy = imgPos.y.roundToInt()
        return candidates
            .filter { it.box.expanded(12).contains(ix, iy) }
            .sortedWith(
                compareByDescending<TextRegion> { it.styleOverride?.zOrder ?: 0 }
                    .thenBy { it.box.area },
            )
            .firstOrNull()
    }

    val isSegmentTool = activeTool == EditorTool.LINE_BRUSH || activeTool == EditorTool.DRAW_SPEECH_TAIL

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .onSizeChanged { canvasSize = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(pageId) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val mode = if (currentLockPan) ToolInteractionMode.INSTANT_OR_PANEL else currentTool.interactionMode
                    val startImg = screenToImage(firstDown.position)
                    val selectionSet = currentSelectedIds.ifEmpty { setOfNotNull(currentSelectedId) }
                    val selectedRegions = currentRegions.filter { it.id in selectionSet }
                    val primary = selectedRegions.firstOrNull { it.id == currentSelectedId }
                        ?: selectedRegions.firstOrNull()
                    val cropSession = currentCrop

                    var dragCorner: DragCorner? = null
                    var draggingMove = false
                    var draggingMarquee = false
                    var pendingSelectId: Int? = null
                    if (cropSession == null && mode == ToolInteractionMode.REGION_MANIPULATION) {
                        if (selectedRegions.size == 1 && primary != null && primary.styleOverride?.locked != true) {
                            dragCorner = hitCorner(primary, startImg)
                        }
                        if (dragCorner == null) {
                            val ix = startImg.x.roundToInt()
                            val iy = startImg.y.roundToInt()
                            val onSelection = selectedRegions.any { it.box.expanded(8).contains(ix, iy) }
                            val hit = regionAt(startImg, currentRegions)
                            when {
                                // Dragging inside the selection moves the whole group at once.
                                onSelection -> draggingMove = true
                                hit != null && hit.styleOverride?.locked != true -> {
                                    draggingMove = true
                                    pendingSelectId = hit.id
                                }
                                // Dragging on empty canvas draws the marquee that catches blocks.
                                else -> {
                                    draggingMarquee = true
                                    previewRectStart = startImg
                                    previewRectEnd = startImg
                                }
                            }
                        }
                    }

                    val strokeBuf = ArrayList<PointF2>()
                    if (cropSession == null && mode == ToolInteractionMode.BRUSH_STROKE) {
                        val pt = PointF2(startImg.x, startImg.y)
                        strokeBuf += pt
                        previewStroke.clear()
                        previewStroke.add(pt)
                    } else if (cropSession == null && mode == ToolInteractionMode.DRAG_RECT) {
                        previewRectStart = startImg
                        previewRectEnd = startImg
                    }

                    var multiTouchUsed = false
                    var movedPx = 0f
                    var cropDrag = Offset.Zero
                    var lastScreen = firstDown.position

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (pressed.size >= 2) {
                            multiTouchUsed = true
                            previewRectStart = null
                            previewRectEnd = null
                            previewMoveDelta = Offset.Zero
                            previewResizeBox = null
                            previewStroke.clear()
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = false)
                            val maxZoom = max(fitScale * 14f, 6f)
                            val newScale = (scale * zoomChange).coerceIn(fitScale * 0.6f, maxZoom)
                            val factor = newScale / scale
                            offset = (offset - centroid) * factor + centroid + panChange
                            scale = newScale
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                            continue
                        }

                        if (multiTouchUsed) continue
                        val change = pressed.first()
                        val deltaScreen = change.position - lastScreen
                        lastScreen = change.position
                        movedPx += hypot(deltaScreen.x, deltaScreen.y)
                        val curImg = screenToImage(change.position)

                        if (cropSession != null) {
                            // The floating crop follows the finger, in page pixels, so its centre
                            // matches what the reader sees at any zoom level.
                            cropDrag += Offset(deltaScreen.x / scale, deltaScreen.y / scale)
                            change.consume()
                            continue
                        }

                        when (mode) {
                            ToolInteractionMode.BRUSH_STROKE -> {
                                val pt = PointF2(curImg.x, curImg.y)
                                strokeBuf += pt
                                previewStroke.add(pt)
                                change.consume()
                            }
                            ToolInteractionMode.DRAG_RECT -> {
                                previewRectEnd = curImg
                                change.consume()
                            }
                            ToolInteractionMode.EYEDROPPER -> change.consume()
                            ToolInteractionMode.REGION_MANIPULATION -> {
                                if (dragCorner != null && primary != null) {
                                    val b = primary.box
                                    val ix = curImg.x.roundToInt()
                                    val iy = curImg.y.roundToInt()
                                    previewResizeBox = when (dragCorner) {
                                        DragCorner.TOP_LEFT -> RectI(min(ix, b.right - 20), min(iy, b.bottom - 20), b.right, b.bottom)
                                        DragCorner.TOP_RIGHT -> RectI(b.left, min(iy, b.bottom - 20), max(ix, b.left + 20), b.bottom)
                                        DragCorner.BOTTOM_LEFT -> RectI(min(ix, b.right - 20), b.top, b.right, max(iy, b.top + 20))
                                        DragCorner.BOTTOM_RIGHT -> RectI(b.left, b.top, max(ix, b.left + 20), max(iy, b.top + 20))
                                    }
                                    change.consume()
                                } else if (draggingMove) {
                                    if (pendingSelectId != null && movedPx > 6f) {
                                        // Dragging a block that was not selected picks it first.
                                        onSelectRegion(pendingSelectId)
                                        pendingSelectId = null
                                    }
                                    previewMoveDelta = Offset(curImg.x - startImg.x, curImg.y - startImg.y)
                                    change.consume()
                                } else if (draggingMarquee) {
                                    previewRectEnd = curImg
                                    change.consume()
                                } else if (movedPx > 6f) {
                                    offset += deltaScreen
                                    change.consume()
                                }
                            }
                            ToolInteractionMode.INSTANT_OR_PANEL -> {
                                if (movedPx > 6f) {
                                    offset += deltaScreen
                                    change.consume()
                                }
                            }
                        }
                    }

                    if (!multiTouchUsed && cropSession != null) {
                        if (movedPx >= 6f && (cropDrag.x != 0f || cropDrag.y != 0f)) {
                            onMoveCrop(cropDrag.x.roundToInt(), cropDrag.y.roundToInt())
                        }
                        return@awaitEachGesture
                    }

                    if (!multiTouchUsed) {
                        val wasTap = movedPx < 10f
                        when (mode) {
                            ToolInteractionMode.BRUSH_STROKE -> {
                                previewStroke.clear()
                                if (currentTool == EditorTool.CLONE_STAMP && currentCloneAnchor == null) {
                                    onSetCloneAnchor(PointF2(startImg.x, startImg.y))
                                } else if (strokeBuf.isNotEmpty()) {
                                    onBrushStroke(strokeBuf.toList())
                                }
                            }
                            ToolInteractionMode.DRAG_RECT -> {
                                val s = previewRectStart
                                val e = previewRectEnd
                                previewRectStart = null
                                previewRectEnd = null
                                if (s != null && e != null && !wasTap) {
                                    if (currentTool == EditorTool.LINE_BRUSH || currentTool == EditorTool.DRAW_SPEECH_TAIL) {
                                        onDragLine(PointF2(s.x, s.y), PointF2(e.x, e.y))
                                    } else {
                                        onDragRect(
                                            RectI(
                                                min(s.x, e.x).roundToInt(),
                                                min(s.y, e.y).roundToInt(),
                                                max(s.x, e.x).roundToInt(),
                                                max(s.y, e.y).roundToInt(),
                                            ),
                                        )
                                    }
                                }
                            }
                            ToolInteractionMode.REGION_MANIPULATION, ToolInteractionMode.INSTANT_OR_PANEL -> {
                                val resized = previewResizeBox
                                val moved = previewMoveDelta
                                val marqueeStart = previewRectStart
                                val marqueeEnd = previewRectEnd
                                previewResizeBox = null
                                previewMoveDelta = Offset.Zero
                                previewRectStart = null
                                previewRectEnd = null
                                when {
                                    resized != null -> onResizeRegion(resized)
                                    draggingMove && !wasTap -> onMoveRegion(moved.x.roundToInt(), moved.y.roundToInt())
                                    draggingMarquee && !wasTap && marqueeStart != null && marqueeEnd != null -> {
                                        onMarqueeSelect(
                                            RectI(
                                                min(marqueeStart.x, marqueeEnd.x).roundToInt(),
                                                min(marqueeStart.y, marqueeEnd.y).roundToInt(),
                                                max(marqueeStart.x, marqueeEnd.x).roundToInt(),
                                                max(marqueeStart.y, marqueeEnd.y).roundToInt(),
                                            ),
                                        )
                                    }
                                    wasTap && !currentLockPan -> {
                                        val hit = regionAt(startImg, currentRegions)
                                        if (hit != null && currentAdditive) onToggleRegion(hit.id) else onSelectRegion(hit?.id)
                                    }
                                }
                            }
                            ToolInteractionMode.EYEDROPPER -> {
                                val pickImg = screenToImage(lastScreen)
                                onTapPointTool(pickImg.x.roundToInt(), pickImg.y.roundToInt())
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.TopStart,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            withTransform({
                translate(offset.x, offset.y)
                scale(scale, scale, pivot = Offset.Zero)
            }) {
                drawImage(
                    image = bitmap,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(bitmap.width, bitmap.height),
                )

                if (showGrid) {
                    val gridStep = max(60f, bitmap.width / 8f)
                    val gridStroke = max(1f, 1.2f / scale)
                    val gridColor = Color(0x55B66CFF)
                    var gx = gridStep
                    while (gx < bitmap.width) {
                        drawLine(gridColor, Offset(gx, 0f), Offset(gx, bitmap.height.toFloat()), strokeWidth = gridStroke)
                        gx += gridStep
                    }
                    var gy = gridStep
                    while (gy < bitmap.height) {
                        drawLine(gridColor, Offset(0f, gy), Offset(bitmap.width.toFloat(), gy), strokeWidth = gridStroke)
                        gy += gridStep
                    }
                    drawLine(
                        color = Color(0x88F04CB8),
                        start = Offset(bitmap.width / 2f, 0f),
                        end = Offset(bitmap.width / 2f, bitmap.height.toFloat()),
                        strokeWidth = gridStroke * 1.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f / scale, 8f / scale)),
                    )
                }

                val activeSelection = selectedRegionIds.ifEmpty { setOfNotNull(selectedRegionId) }

                if (showBoxes) {
                    val strokeWidth = max(1.5f, 2.2f / scale)
                    val selectedDisplayBoxes = ArrayList<RectI>(activeSelection.size)
                    regions.forEach { region ->
                        val selected = region.id in activeSelection
                        val override = region.styleOverride
                        val isHidden = override?.hidden == true
                        val isLocked = override?.locked == true
                        val displayBox = when {
                            selected && previewResizeBox != null -> previewResizeBox!!
                            selected && previewMoveDelta != Offset.Zero -> region.box.translated(
                                previewMoveDelta.x.roundToInt(),
                                previewMoveDelta.y.roundToInt(),
                            )
                            else -> region.box
                        }
                        if (selected) selectedDisplayBoxes += displayBox
                        val color = when {
                            region.id == pendingMergeSourceId -> Color(0xFFF04CB8)
                            selected -> accents.selection
                            isHidden -> Color(0x8894A3B8)
                            isLocked -> Color(0xFFE5B04B)
                            else -> Color(0xFFB66CFF)
                        }
                        val rectSize = Size(displayBox.width.toFloat(), displayBox.height.toFloat())
                        val topLeft = Offset(displayBox.left.toFloat(), displayBox.top.toFloat())
                        if (selected) {
                            drawRect(color = color.copy(alpha = 0.14f), topLeft = topLeft, size = rectSize)
                        }
                        drawRect(
                            color = color,
                            topLeft = topLeft,
                            size = rectSize,
                            style = Stroke(
                                width = if (selected) strokeWidth * 2 else strokeWidth,
                                pathEffect = if (isHidden) PathEffect.dashPathEffect(floatArrayOf(10f / scale, 6f / scale)) else null,
                            ),
                        )
                        // Handles belong to a single block; a group is dragged as a whole instead.
                        if (
                            selected &&
                            activeSelection.size == 1 &&
                            !isLocked &&
                            activeTool.interactionMode == ToolInteractionMode.REGION_MANIPULATION
                        ) {
                            val handleR = max(6f, 8f / scale)
                            listOf(
                                Offset(displayBox.left.toFloat(), displayBox.top.toFloat()),
                                Offset(displayBox.right.toFloat(), displayBox.top.toFloat()),
                                Offset(displayBox.left.toFloat(), displayBox.bottom.toFloat()),
                                Offset(displayBox.right.toFloat(), displayBox.bottom.toFloat()),
                            ).forEach { corner ->
                                drawCircle(Color.White, radius = handleR, center = corner)
                                drawCircle(color, radius = handleR, center = corner, style = Stroke(width = strokeWidth * 1.4f))
                            }
                        }
                    }
                    if (selectedDisplayBoxes.size > 1) {
                        val union = selectedDisplayBoxes.reduce { a, b -> a.union(b) }
                        drawRect(
                            color = accents.selection.copy(alpha = 0.9f),
                            topLeft = Offset(union.left.toFloat(), union.top.toFloat()),
                            size = Size(union.width.toFloat(), union.height.toFloat()),
                            style = Stroke(
                                width = max(1.2f, 1.8f / scale),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f / scale, 8f / scale)),
                            ),
                        )
                    }
                }

                val rs = previewRectStart
                val re = previewRectEnd
                if (rs != null && re != null) {
                    if (isSegmentTool) {
                        if (activeTool == EditorTool.DRAW_SPEECH_TAIL) {
                            val vx = re.x - rs.x
                            val vy = re.y - rs.y
                            val len = hypot(vx.toDouble(), vy.toDouble()).toFloat()
                            if (len >= 6f) {
                                val nx = -vy / len * 14f
                                val ny = vx / len * 14f
                                val tailPath = Path().apply {
                                    moveTo(rs.x + nx, rs.y + ny)
                                    lineTo(re.x, re.y)
                                    lineTo(rs.x - nx, rs.y - ny)
                                    close()
                                }
                                drawPath(tailPath, color = Color.White.copy(alpha = 0.72f))
                                drawPath(
                                    tailPath,
                                    color = accents.selection,
                                    style = Stroke(width = max(2f, 2.5f / scale), cap = StrokeCap.Round, join = StrokeJoin.Round),
                                )
                            } else {
                                drawLine(accents.selection, rs, re, strokeWidth = max(2f, 2.5f / scale))
                            }
                        } else {
                            drawLine(
                                color = Color(brushColorArgb),
                                start = rs,
                                end = re,
                                strokeWidth = max(2f, brushSizePx / 4f),
                                cap = StrokeCap.Round,
                            )
                        }
                    } else {
                        val topLeft = Offset(min(rs.x, re.x), min(rs.y, re.y))
                        val size = Size(abs(re.x - rs.x), abs(re.y - rs.y))
                        when (activeTool) {
                            EditorTool.DRAW_BUBBLE_OVAL -> {
                                drawOval(Color.White.copy(alpha = 0.65f), topLeft = topLeft, size = size)
                                drawOval(Color.Black, topLeft = topLeft, size = size, style = Stroke(width = max(2f, 3f / scale)))
                            }
                            EditorTool.DRAW_ROUNDED_BOX_CLEAN -> {
                                val r = min(size.width, size.height) * 0.2f
                                drawRoundRect(Color.White.copy(alpha = 0.65f), topLeft, size, CornerRadius(r, r))
                                drawRoundRect(Color.Black, topLeft, size, CornerRadius(r, r), style = Stroke(width = max(2f, 3f / scale)))
                            }
                            else -> {
                                drawRect(accents.selection.copy(alpha = 0.16f), topLeft = topLeft, size = size)
                                drawRect(
                                    accents.selection,
                                    topLeft = topLeft,
                                    size = size,
                                    style = Stroke(
                                        width = max(1.8f, 2.5f / scale),
                                        pathEffect = if (activeTool.interactionMode == ToolInteractionMode.REGION_MANIPULATION) {
                                            PathEffect.dashPathEffect(floatArrayOf(12f / scale, 7f / scale))
                                        } else {
                                            null
                                        },
                                    ),
                                )
                            }
                        }
                    }
                }

                if (previewStroke.isNotEmpty()) {
                    val path = Path().apply {
                        moveTo(previewStroke.first().x, previewStroke.first().y)
                        for (i in 1 until previewStroke.size) lineTo(previewStroke[i].x, previewStroke[i].y)
                    }
                    val previewColor = when (activeTool) {
                        EditorTool.BRUSH_PAINT -> Color(brushColorArgb).copy(alpha = 0.7f)
                        EditorTool.SMART_INPAINT_BRUSH -> Color(0x88F04CB8)
                        EditorTool.RESTORE_ORIGINAL_BRUSH -> Color(0x8822C55E)
                        EditorTool.RESTORE_BRUSH_IN_SELECTION -> Color(0x8822C55E)
                        EditorTool.PIXELATE_BRUSH -> Color(0x88D9A441)
                        else -> Color(0x88B66CFF)
                    }
                    drawPath(
                        path = path,
                        color = previewColor,
                        style = Stroke(width = brushSizePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    val head = previewStroke.last()
                    drawCircle(
                        color = Color.White,
                        radius = brushSizePx / 2f,
                        center = Offset(head.x, head.y),
                        style = Stroke(width = max(1.5f, 2f / scale)),
                    )
                }

                if (activeTool == EditorTool.CLONE_STAMP && cloneAnchor != null) {
                    val cx = cloneAnchor.x
                    val cy = cloneAnchor.y
                    val r = max(12f, 14f / scale)
                    val w = max(1.5f, 2f / scale)
                    drawCircle(Color(0xFFF04CB8), radius = r, center = Offset(cx, cy), style = Stroke(width = w))
                    drawLine(Color(0xFFF04CB8), Offset(cx - r * 1.4f, cy), Offset(cx + r * 1.4f, cy), strokeWidth = w)
                    drawLine(Color(0xFFF04CB8), Offset(cx, cy - r * 1.4f), Offset(cx, cy + r * 1.4f), strokeWidth = w)
                }

                val crop = cropTransform
                if (crop != null) {
                    val frameStroke = max(1.4f, 2f / scale)
                    val dash = PathEffect.dashPathEffect(floatArrayOf(9f / scale, 6f / scale))
                    // Where the patch was cut from, so the reader can see how far it has moved.
                    drawRect(
                        color = Color(0x99F04CB8),
                        topLeft = Offset(crop.frame.left.toFloat(), crop.frame.top.toFloat()),
                        size = Size(crop.frame.width.toFloat(), crop.frame.height.toFloat()),
                        style = Stroke(width = frameStroke, pathEffect = dash),
                    )
                    val center = Offset(crop.centerX.toFloat(), crop.centerY.toFloat())
                    val halfWidth = crop.patchWidth / 2f
                    val halfHeight = crop.patchHeight / 2f
                    withTransform({
                        rotate(crop.rotationDegrees, center)
                        if (crop.flipHorizontal || crop.flipVertical) {
                            scale(
                                if (crop.flipHorizontal) -1f else 1f,
                                if (crop.flipVertical) -1f else 1f,
                                center,
                            )
                        }
                    }) {
                        drawImage(
                            image = crop.preview,
                            dstOffset = IntOffset(
                                (center.x - halfWidth).roundToInt(),
                                (center.y - halfHeight).roundToInt(),
                            ),
                            dstSize = IntSize(crop.patchWidth, crop.patchHeight),
                        )
                    }
                    drawRect(
                        color = accents.selection,
                        topLeft = Offset(center.x - halfWidth, center.y - halfHeight),
                        size = Size(crop.patchWidth.toFloat(), crop.patchHeight.toFloat()),
                        style = Stroke(width = frameStroke, pathEffect = dash),
                    )
                }
            }
        }
    }
}

@Composable
private fun CanvasEditorDock(
    page: SavedPage,
    state: EditorUiState,
    viewModel: EditorViewModel,
) {
    val accents = LocalAccents.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        border = BorderStroke(
            1.dp,
            Brush.horizontalGradient(listOf(accents.glowStart, accents.glowEnd)),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                )
                .padding(horizontal = 14.dp)
                .padding(top = 6.dp, bottom = 8.dp)
                .animateContentSize(tween(Motion.Panel, easing = Motion.Standard)),
        ) {
            // Compact header bar with Dock Collapse/Expand toggle for maximum Canvas comfort
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (state.dockCollapsed) 0.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        onClick = { viewModel.setAllToolsSheetVisible(true) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Apps, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("${EditorTool.entries.size}", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "#${state.activeTool.number} ${state.activeTool.title}",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = { viewModel.toggleDockCollapsed() },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        if (state.dockCollapsed) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                        contentDescription = if (state.dockCollapsed) "Mở rộng bảng công cụ" else "Thu gọn bảng công cụ",
                    )
                }
            }

            if (!state.dockCollapsed) {
                if (page.regions.isNotEmpty()) {
                    val chipListState = rememberLazyListState()
                    val selectedIndex = page.regions.indexOfFirst { it.id == state.selectedRegionId }
                    LaunchedEffect(selectedIndex) {
                        if (selectedIndex >= 0) chipListState.animateScrollToItem(selectedIndex)
                    }
                    LazyRow(
                        state = chipListState,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 6.dp),
                    ) {
                        items(page.regions, key = { it.id }) { region ->
                            val translation = page.translations.firstOrNull { it.regionId == region.id }
                            val selected = region.id in state.selectedRegionIds || region.id == state.selectedRegionId
                            RegionChip(
                                label = "#${region.id + 1}",
                                text = translation?.translatedText.orEmpty().ifBlank { region.text },
                                selected = selected,
                                locked = region.styleOverride?.locked == true,
                                hidden = region.styleOverride?.hidden == true,
                                onClick = {
                                    when {
                                        state.multiSelectAdditive -> viewModel.toggleRegionSelection(region.id)
                                        selected -> viewModel.selectRegion(null)
                                        else -> viewModel.selectRegion(region.id)
                                    }
                                },
                            )
                        }
                    }
                }

                ToolCategoryBar(
                    activeCategory = state.activeCategory,
                    onSelectCategory = { viewModel.selectCategory(it) },
                    onOpenAllTools = { viewModel.setAllToolsSheetVisible(true) },
                )

                AnimatedContent(
                    targetState = state.activeCategory,
                    transitionSpec = {
                        Motion.horizontalTabSlide(forward = targetState.ordinal >= initialState.ordinal)
                    },
                    label = "editorCategorySlide",
                ) { category ->
                    Column {
                        CategoryToolStrip(
                            category = category,
                            activeTool = state.activeTool,
                            state = state,
                            onSelectTool = { viewModel.activateTool(it) },
                        )

                        ToolControlContent(
                            page = page,
                            state = state,
                            onTextChange = { viewModel.updateEditingText(it) },
                            onInsertSymbol = { viewModel.insertSymbol(it) },
                            onApplyText = { viewModel.applyEdit() },
                            onRetranslate = { viewModel.retranslateSelected() },
                            onRestoreRegionOriginal = { viewModel.restoreSelectedRegionToOriginal() },
                            onWrapBrackets = { op, cl -> viewModel.wrapSelectedWithBrackets(op, cl) },
                            onApplyPronouns = { pairs, wholePage -> viewModel.applyPronounPairsToPageOrSelected(pairs, wholePage) },
                            onSetNudgeStep = { viewModel.setNudgeStep(it) },
                            onSetFontSizeStep = { viewModel.setFontSizeStep(it) },
                            onSetFont = { f, p -> viewModel.setSelectedFont(f, p) },
                            onSetWeight = { viewModel.setSelectedWeight(it) },
                            onSetFontSize = { viewModel.setSelectedFontSize(it) },
                            onSetLineSpacing = { viewModel.setSelectedLineSpacing(it) },
                            onSetLetterSpacing = { viewModel.setSelectedLetterSpacing(it) },
                            onSetRotation = { viewModel.setSelectedRotation(it) },
                            onSetTextColor = { viewModel.setSelectedTextColor(it) },
                            onSetStrokeColor = { viewModel.setSelectedStrokeColor(it) },
                            onSetStrokeWidth = { viewModel.setSelectedStrokeWidth(it) },
                            onSetShadow = { e, c -> viewModel.setSelectedShadow(e, c) },
                            onSetShadowGeometry = { ox, oy, sp -> viewModel.setSelectedShadowGeometry(ox, oy, sp) },
                            onSetOpacity = { viewModel.setSelectedOpacity(it) },
                            onSetPlateBg = { viewModel.setSelectedPlateBackground(it) },
                            onSetPlateStyle = { shape, pad -> viewModel.setSelectedPlateStyle(shape, pad) },
                            onSetEyedropperTarget = { viewModel.setEyedropperTarget(it) },
                            onCopyStyle = { viewModel.copySelectedStyle() },
                            onPasteStyle = { viewModel.pasteStyleToSelected() },
                            onApplyStyleAll = { viewModel.applySelectedStyleToAll() },
                            onSetRetouchParams = { c, s, h, st, bw, tol, ms, fs, fx ->
                                viewModel.setRetouchParams(c, s, h, st, bw, tol, ms, fs, fx)
                            },
                            onResizeDelta = { dw, dh -> viewModel.resizeSelectedRegionByDelta(dw, dh) },
                            onMergeNext = { viewModel.mergeWithNextRegion() },
                            onCancelMerge = { viewModel.cancelMerge() },
                            onClearCloneAnchor = { viewModel.clearCloneAnchor() },
                            onDoneInteractiveMode = { viewModel.activateTool(EditorTool.SELECT_MOVE) },
                            onCropRotation = { viewModel.setCropRotation(it) },
                            onCropRotateBy = { viewModel.rotateCropBy(it) },
                            onCropFlip = { viewModel.flipCrop(horizontal = it) },
                            onCropSource = { viewModel.setCropUseSource(it) },
                            onCropApply = { viewModel.applyCropTransform() },
                            onCropCancel = { viewModel.cancelCropTransform() },
                            onSelectAllRegions = { viewModel.selectAllRegions() },
                            onToggleAdditive = { viewModel.setMultiSelectAdditive(!state.multiSelectAdditive) },
                            onAutoRedraw = { viewModel.autoRedrawStrokes() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SelectionActionBar(
    count: Int,
    additive: Boolean,
    onToggleAdditive: () -> Unit,
    onAi: () -> Unit,
    onRetranslate: () -> Unit,
    onRedraw: () -> Unit,
    onRestoreBrush: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accents = LocalAccents.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, accents.selection.copy(alpha = 0.55f)),
        shadowElevation = 3.dp,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = accents.selection.copy(alpha = 0.18f),
            ) {
                Text(
                    text = "$count khung",
                    style = MaterialTheme.typography.labelMedium,
                    color = accents.selection,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            SelectionActionChip("AI", Icons.Outlined.AutoAwesome, onAi)
            SelectionActionChip("Dịch lại", Icons.Outlined.Translate, onRetranslate)
            SelectionActionChip("Nhân đôi", Icons.Outlined.ContentCopy, onDuplicate)
            SelectionActionChip("Xoá", Icons.Outlined.DeleteOutline, onDelete)
            SelectionActionChip("Vẽ lại nét", Icons.Outlined.Healing, onRedraw)
            SelectionActionChip("Khôi phục cọ", Icons.Outlined.Brush, onRestoreBrush)
            SelectionActionChip("Bỏ chọn", Icons.Outlined.Close, onClear)
            SelectionActionChip(
                label = if (additive) "Cộng dồn: bật" else "Cộng dồn",
                icon = Icons.Outlined.Add,
                onClick = onToggleAdditive,
                highlighted = additive,
            )
        }
    }
}

@Composable
private fun SelectionActionChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    highlighted: Boolean = false,
) {
    val accents = LocalAccents.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (highlighted) accents.selection.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = if (highlighted) accents.selection else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (highlighted) accents.selection else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PageSwitcher(
    index: Int,
    count: Int,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { onPrevious?.invoke() }, enabled = onPrevious != null) {
                Icon(Icons.Outlined.ChevronLeft, contentDescription = "Trang trước", modifier = Modifier.size(20.dp))
            }
            Text(
                text = "${index + 1}/$count",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            IconButton(onClick = { onNext?.invoke() }, enabled = onNext != null) {
                Icon(Icons.Outlined.ChevronRight, contentDescription = "Trang sau", modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun RegionChip(
    label: String,
    text: String,
    selected: Boolean,
    locked: Boolean,
    hidden: Boolean,
    onClick: () -> Unit,
) {
    val container by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        animationSpec = tween(Motion.Fast, easing = Motion.Standard),
        label = "chipContainer",
    )
    val content by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(Motion.Fast, easing = Motion.Standard),
        label = "chipContent",
    )
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = CircleShape,
        color = container,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) else null,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (locked) {
                Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(12.dp), tint = content)
                Spacer(Modifier.width(3.dp))
            }
            if (hidden) {
                Icon(Icons.Outlined.VisibilityOff, contentDescription = null, modifier = Modifier.size(12.dp), tint = content)
                Spacer(Modifier.width(3.dp))
            }
            Text(text = label, style = MaterialTheme.typography.labelMedium, color = content)
            if (text.isNotBlank()) {
                Spacer(Modifier.width(5.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = content.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 110.dp),
                )
            }
        }
    }
}
