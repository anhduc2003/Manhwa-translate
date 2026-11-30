package com.manhwatranslate.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manhwatranslate.core.edit.EditorTool
import com.manhwatranslate.core.edit.PointF2
import com.manhwatranslate.core.edit.ToolInteractionMode
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.data.SavedPage
import com.manhwatranslate.ui.components.AppTopBar
import com.manhwatranslate.ui.editor.AllToolsStudioSheet
import com.manhwatranslate.ui.editor.CategoryToolStrip
import com.manhwatranslate.ui.editor.FindReplaceDialog
import com.manhwatranslate.ui.editor.ToolCategoryBar
import com.manhwatranslate.ui.editor.ToolControlContent
import com.manhwatranslate.ui.theme.LocalAccents
import com.manhwatranslate.ui.theme.Motion
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    onBack: () -> Unit,
    onNavigateToPage: (String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) viewModel.saveToGallery()
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is EditorEvent.Message -> snackbar.showSnackbar(event.text)
                is EditorEvent.Share -> context.startActivity(event.intent)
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
    onSave: () -> Unit,
) {
    val page = state.page
    val groupPages = state.groupPages
    val currentIndex = groupPages.indexOfFirst { it.id == page?.id }
    val accents = LocalAccents.current
    var menuOpen by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            AppTopBar(
                title = if (page != null && page.pageCount > 1) {
                    "Trang ${page.pageIndex + 1}/${page.pageCount}"
                } else {
                    "Canvas Studio"
                },
                subtitle = page?.let {
                    listOfNotNull(
                        "${it.regions.size} vùng",
                        state.activeTool.shortLabel,
                        state.faceLabel.takeIf { label -> label.isNotBlank() },
                    ).joinToString(" · ")
                },
                onBack = onBack,
                actions = {
                    IconButton(onClick = { viewModel.undo() }, enabled = state.canUndo) {
                        Icon(Icons.Outlined.Undo, contentDescription = "Hoàn tác")
                    }
                    IconButton(onClick = { viewModel.redo() }, enabled = state.canRedo) {
                        Icon(Icons.Outlined.Redo, contentDescription = "Làm lại")
                    }
                    IconButton(onClick = { viewModel.toggleOriginal() }) {
                        Icon(
                            Icons.Outlined.Compare,
                            contentDescription = if (state.showOriginal) "Xem bản dịch" else "Xem bản gốc",
                            tint = if (state.showOriginal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onSave) {
                        Icon(Icons.Outlined.SaveAlt, contentDescription = "Lưu ảnh")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "Thêm")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Tất cả 50 công cụ") },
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
            if (bitmap != null) {
                InteractiveCanvasViewport(
                    bitmap = bitmap,
                    regions = page?.regions.orEmpty(),
                    selectedRegionId = state.selectedRegionId,
                    showBoxes = state.showBoxes && !state.showOriginal,
                    showGrid = state.showGrid,
                    activeTool = state.activeTool,
                    brushSizePx = state.brushSizePx,
                    brushColorArgb = state.brushColorArgb,
                    cloneAnchor = state.cloneAnchor,
                    fitZoomNonce = state.fitZoomNonce,
                    onSelectRegion = { viewModel.selectRegion(it) },
                    onMoveRegion = { dx, dy -> viewModel.moveSelectedRegionBy(dx, dy) },
                    onResizeRegion = { box -> viewModel.resizeSelectedRegion(box) },
                    onDragRect = { rect ->
                        when (state.activeTool) {
                            EditorTool.ADD_TEXT_BOX -> viewModel.addManualTextBox(rect)
                            EditorTool.OCR_AREA -> {
                                viewModel.activateTool(EditorTool.SELECT_MOVE)
                                viewModel.readArea(rect)
                            }
                            EditorTool.FILL_RECT, EditorTool.DRAW_BUBBLE_OVAL -> viewModel.applyRetouchRect(rect)
                            else -> Unit
                        }
                    },
                    onBrushStroke = { points -> viewModel.applyRetouchStroke(points) },
                    onSetCloneAnchor = { pt -> viewModel.setCloneAnchor(pt) },
                    onPickColor = { x, y -> viewModel.pickColorFromCanvas(x, y) },
                )
            }
            if (state.loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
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
                    .padding(bottom = 10.dp),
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
                        Text(state.busyLabel, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            state.message?.let { message ->
                LaunchedEffect(message) {
                    snackbar.showSnackbar(message)
                    viewModel.consumeMessage()
                }
            }
            if (state.showOriginal) {
                Surface(
                    shape = CircleShape,
                    color = accents.selection.copy(alpha = 0.92f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                ) {
                    Text(
                        text = "Bản gốc",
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
}

private enum class DragCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

@Composable
private fun InteractiveCanvasViewport(
    bitmap: ImageBitmap,
    regions: List<TextRegion>,
    selectedRegionId: Int?,
    showBoxes: Boolean,
    showGrid: Boolean,
    activeTool: EditorTool,
    brushSizePx: Float,
    brushColorArgb: Int,
    cloneAnchor: PointF2?,
    fitZoomNonce: Int,
    onSelectRegion: (Int?) -> Unit,
    onMoveRegion: (Int, Int) -> Unit,
    onResizeRegion: (RectI) -> Unit,
    onDragRect: (RectI) -> Unit,
    onBrushStroke: (List<PointF2>) -> Unit,
    onSetCloneAnchor: (PointF2) -> Unit,
    onPickColor: (Int, Int) -> Unit,
) {
    var canvasSize by remember { mutableStateOf(Size.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    var previewRectStart by remember { mutableStateOf<Offset?>(null) }
    var previewRectEnd by remember { mutableStateOf<Offset?>(null) }
    var previewMoveDelta by remember { mutableStateOf(Offset.Zero) }
    var previewResizeBox by remember { mutableStateOf<RectI?>(null) }
    var previewStroke by remember { mutableStateOf<List<PointF2>>(emptyList()) }

    val accents = LocalAccents.current
    val currentRegions by rememberUpdatedState(regions)
    val currentSelectedId by rememberUpdatedState(selectedRegionId)
    val currentTool by rememberUpdatedState(activeTool)
    val currentCloneAnchor by rememberUpdatedState(cloneAnchor)

    val fitScale = remember(canvasSize, bitmap) {
        if (canvasSize.width <= 0f || canvasSize.height <= 0f) 1f
        else min(
            canvasSize.width / bitmap.width.toFloat(),
            canvasSize.height / bitmap.height.toFloat(),
        )
    }

    LaunchedEffect(canvasSize, bitmap.width, bitmap.height, fitZoomNonce) {
        if (canvasSize.width > 0f && canvasSize.height > 0f) {
            scale = fitScale
            offset = Offset(
                (canvasSize.width - bitmap.width * fitScale) / 2f,
                (canvasSize.height - bitmap.height * fitScale) / 2f,
            )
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .onSizeChanged { canvasSize = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(fitScale) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val mode = currentTool.interactionMode
                    val startImg = screenToImage(firstDown.position)
                    val selected = currentRegions.firstOrNull { it.id == currentSelectedId }
                    val locked = selected?.styleOverride?.locked == true

                    var dragCorner: DragCorner? = null
                    var draggingMove = false
                    if (mode == ToolInteractionMode.REGION_MANIPULATION && selected != null && !locked) {
                        dragCorner = hitCorner(selected, startImg)
                        if (dragCorner == null && selected.box.expanded(8).contains(startImg.x.roundToInt(), startImg.y.roundToInt())) {
                            draggingMove = true
                        }
                    }

                    val strokeBuf = ArrayList<PointF2>()
                    if (mode == ToolInteractionMode.BRUSH_STROKE) {
                        strokeBuf += PointF2(startImg.x, startImg.y)
                        previewStroke = strokeBuf.toList()
                    } else if (mode == ToolInteractionMode.DRAG_RECT) {
                        previewRectStart = startImg
                        previewRectEnd = startImg
                    }

                    var multiTouchUsed = false
                    var movedPx = 0f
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
                            previewStroke = emptyList()
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = false)
                            val newScale = (scale * zoomChange).coerceIn(fitScale * 0.8f, fitScale * 10f)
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

                        when (mode) {
                            ToolInteractionMode.BRUSH_STROKE -> {
                                strokeBuf += PointF2(curImg.x, curImg.y)
                                previewStroke = strokeBuf.toList()
                                change.consume()
                            }
                            ToolInteractionMode.DRAG_RECT -> {
                                previewRectEnd = curImg
                                change.consume()
                            }
                            ToolInteractionMode.EYEDROPPER -> {
                                change.consume()
                            }
                            ToolInteractionMode.REGION_MANIPULATION -> {
                                if (dragCorner != null && selected != null) {
                                    val b = selected.box
                                    val ix = curImg.x.roundToInt()
                                    val iy = curImg.y.roundToInt()
                                    val candidate = when (dragCorner) {
                                        DragCorner.TOP_LEFT -> RectI(min(ix, b.right - 20), min(iy, b.bottom - 20), b.right, b.bottom)
                                        DragCorner.TOP_RIGHT -> RectI(b.left, min(iy, b.bottom - 20), max(ix, b.left + 20), b.bottom)
                                        DragCorner.BOTTOM_LEFT -> RectI(min(ix, b.right - 20), b.top, b.right, max(iy, b.top + 20))
                                        DragCorner.BOTTOM_RIGHT -> RectI(b.left, b.top, max(ix, b.left + 20), max(iy, b.top + 20))
                                    }
                                    previewResizeBox = candidate
                                    change.consume()
                                } else if (draggingMove) {
                                    previewMoveDelta = Offset(curImg.x - startImg.x, curImg.y - startImg.y)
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

                    if (!multiTouchUsed) {
                        val wasTap = movedPx < 10f
                        when (mode) {
                            ToolInteractionMode.BRUSH_STROKE -> {
                                previewStroke = emptyList()
                                if (currentTool == EditorTool.CLONE_STAMP && (wasTap || currentCloneAnchor == null)) {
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
                            ToolInteractionMode.REGION_MANIPULATION, ToolInteractionMode.INSTANT_OR_PANEL -> {
                                val resized = previewResizeBox
                                val moved = previewMoveDelta
                                previewResizeBox = null
                                previewMoveDelta = Offset.Zero
                                when {
                                    resized != null -> onResizeRegion(resized)
                                    draggingMove && !wasTap -> onMoveRegion(moved.x.roundToInt(), moved.y.roundToInt())
                                    wasTap -> {
                                        val hit = currentRegions.firstOrNull { region ->
                                            region.box.expanded(12).contains(startImg.x.roundToInt(), startImg.y.roundToInt())
                                        }
                                        onSelectRegion(hit?.id)
                                    }
                                }
                            }
                            ToolInteractionMode.EYEDROPPER -> {
                                val pickImg = screenToImage(lastScreen)
                                onPickColor(pickImg.x.roundToInt(), pickImg.y.roundToInt())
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
                    val gridColor = Color(0x5538BDF8)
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
                        color = Color(0x88F43F5E),
                        start = Offset(bitmap.width / 2f, 0f),
                        end = Offset(bitmap.width / 2f, bitmap.height.toFloat()),
                        strokeWidth = gridStroke * 1.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f / scale, 8f / scale)),
                    )
                }

                if (showBoxes) {
                    val strokeWidth = max(1.5f, 2.2f / scale)
                    regions.forEach { region ->
                        val selected = region.id == selectedRegionId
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
                        val color = when {
                            selected -> accents.selection
                            isHidden -> Color(0x8894A3B8)
                            isLocked -> Color(0xFFF59E0B)
                            else -> Color(0xFF38BDF8)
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
                                pathEffect = if (isHidden) {
                                    PathEffect.dashPathEffect(floatArrayOf(10f / scale, 6f / scale))
                                } else null,
                            ),
                        )
                        if (selected && !isLocked && activeTool.interactionMode == ToolInteractionMode.REGION_MANIPULATION) {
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
                }

                val rs = previewRectStart
                val re = previewRectEnd
                if (rs != null && re != null) {
                    val topLeft = Offset(min(rs.x, re.x), min(rs.y, re.y))
                    val size = Size(abs(re.x - rs.x), abs(re.y - rs.y))
                    if (activeTool == EditorTool.DRAW_BUBBLE_OVAL) {
                        drawOval(Color.White.copy(alpha = 0.65f), topLeft = topLeft, size = size)
                        drawOval(Color.Black, topLeft = topLeft, size = size, style = Stroke(width = max(2f, 3f / scale)))
                    } else {
                        drawRect(accents.selection.copy(alpha = 0.16f), topLeft = topLeft, size = size)
                        drawRect(
                            color = accents.selection,
                            topLeft = topLeft,
                            size = size,
                            style = Stroke(width = max(1.8f, 2.5f / scale)),
                        )
                    }
                }

                if (previewStroke.isNotEmpty()) {
                    val path = Path().apply {
                        moveTo(previewStroke.first().x, previewStroke.first().y)
                        for (i in 1 until previewStroke.size) {
                            lineTo(previewStroke[i].x, previewStroke[i].y)
                        }
                    }
                    val previewColor = when (activeTool) {
                        EditorTool.BRUSH_PAINT -> Color(brushColorArgb).copy(alpha = 0.7f)
                        EditorTool.SMART_INPAINT_BRUSH -> Color(0x88EC4899)
                        EditorTool.RESTORE_ORIGINAL_BRUSH -> Color(0x8822C55E)
                        else -> Color(0x8838BDF8)
                    }
                    drawPath(
                        path = path,
                        color = previewColor,
                        style = Stroke(
                            width = brushSizePx,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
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
                    drawCircle(Color(0xFFF43F5E), radius = r, center = Offset(cx, cy), style = Stroke(width = w))
                    drawLine(Color(0xFFF43F5E), Offset(cx - r * 1.4f, cy), Offset(cx + r * 1.4f, cy), strokeWidth = w)
                    drawLine(Color(0xFFF43F5E), Offset(cx, cy - r * 1.4f), Offset(cx, cy + r * 1.4f), strokeWidth = w)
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
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        border = BorderStroke(
            1.dp,
            Brush.horizontalGradient(listOf(accents.glowStart, accents.glowEnd)),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 10.dp, bottom = 10.dp)
                .animateContentSize(tween(Motion.Panel, easing = Motion.Standard)),
        ) {
            if (page.regions.isNotEmpty()) {
                val chipListState = rememberLazyListState()
                val selectedIndex = page.regions.indexOfFirst { it.id == state.selectedRegionId }
                LaunchedEffect(selectedIndex) {
                    if (selectedIndex >= 0) chipListState.animateScrollToItem(selectedIndex)
                }
                LazyRow(
                    state = chipListState,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 8.dp),
                ) {
                    items(page.regions, key = { it.id }) { region ->
                        val translation = page.translations.firstOrNull { it.regionId == region.id }
                        val selected = region.id == state.selectedRegionId
                        RegionChip(
                            label = "#${region.id + 1}",
                            text = translation?.translatedText.orEmpty().ifBlank { region.text },
                            selected = selected,
                            locked = region.styleOverride?.locked == true,
                            hidden = region.styleOverride?.hidden == true,
                            onClick = { viewModel.selectRegion(if (selected) null else region.id) },
                        )
                    }
                }
            }

            ToolCategoryBar(
                activeCategory = state.activeCategory,
                onSelectCategory = { viewModel.selectCategory(it) },
                onOpenAllTools = { viewModel.setAllToolsSheetVisible(true) },
            )

            CategoryToolStrip(
                category = state.activeCategory,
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
                onSetFont = { f, p -> viewModel.setSelectedFont(f, p) },
                onSetFontSize = { viewModel.setSelectedFontSize(it) },
                onSetLineSpacing = { viewModel.setSelectedLineSpacing(it) },
                onSetLetterSpacing = { viewModel.setSelectedLetterSpacing(it) },
                onSetRotation = { viewModel.setSelectedRotation(it) },
                onSetTextColor = { viewModel.setSelectedTextColor(it) },
                onSetStrokeColor = { viewModel.setSelectedStrokeColor(it) },
                onSetStrokeWidth = { viewModel.setSelectedStrokeWidth(it) },
                onSetShadow = { e, c -> viewModel.setSelectedShadow(e, c) },
                onSetOpacity = { viewModel.setSelectedOpacity(it) },
                onSetPlateBg = { viewModel.setSelectedPlateBackground(it) },
                onSetEyedropperTarget = { viewModel.setEyedropperTarget(it) },
                onCopyStyle = { viewModel.copySelectedStyle() },
                onPasteStyle = { viewModel.pasteStyleToSelected() },
                onApplyStyleAll = { viewModel.applySelectedStyleToAll() },
                onSetBrushParams = { c, s, h, f -> viewModel.setBrushParams(c, s, h, f) },
                onClearCloneAnchor = { viewModel.clearCloneAnchor() },
                onDoneInteractiveMode = { viewModel.activateTool(EditorTool.SELECT_MOVE) },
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
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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
                    modifier = Modifier.widthIn(max = 120.dp),
                )
            }
        }
    }
}
