package com.manhwatranslate.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenPage: (String) -> Unit,
    onOpenGroup: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWebReader: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    val pickImages = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(20),
    ) { uris -> if (uris.isNotEmpty()) viewModel.translate(uris) }
    var pendingCapture by remember { mutableStateOf<Uri?>(null) }
    val takePicture = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        val uri = pendingCapture
        pendingCapture = null
        if (success && uri != null) viewModel.translate(listOf(uri))
    }

    var pendingGroup by remember { mutableStateOf<String?>(null) }
    val addToGroup = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(20),
    ) { uris ->
        val target = pendingGroup
        pendingGroup = null
        if (uris.isNotEmpty() && target != null) viewModel.translate(uris, intoGroupId = target)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeEvent.OpenPage -> onOpenPage(event.pageId)
                is HomeEvent.Message -> snackbar.showSnackbar(event.text)
            }
        }
    }

    HomeContent(
        state = state,
        snackbar = snackbar,
        onPickImages = { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onCapture = { onCapture },
        onOpenSettings = onOpenSettings,
        onOpenWebReader = onOpenWebReader,
        onOpenPage = onOpenPage,
        onOpenGroup = onOpenGroup,
        onDeletePage = { viewModel.deletePage(it) },
        onDeleteGroup = { viewModel.deleteGroup(it) },
        onDeleteGroups = { viewModel.deleteGroups(it) },
        onDeletePages = { viewModel.deletePages(it) },
        onGroupPages = { viewModel.groupPages(it, null) },
        onMovePagesToGroup = { viewModel.movePagesToGroup(it, null) },
        onDetachPages = { viewModel.detachPages(it) },
        onRenameGroup = { viewModel.renameGroup(it, null) },
        onMergeGroups = { viewModel.mergeGroups(it, null) },
        onAddImagesToGroup = { groupId ->
            pendingGroup = groupId
            addToGroup.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onCancelProcessing = { viewModel.cancel() },
    )
}

@Composable
internal fun HomeContent(
    state: HomeUiState,
    snackbar: SnackbarHostState,
    onPickImages: () -> Unit,
    onCapture: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWebReader: () -> Unit,
    onOpenPage: (String) -> Unit,
    onOpenGroup: (String) -> Unit,
    onDeletePage: (String) -> Unit,
    onDeleteGroup: (String) -> Unit = { },
    onDeleteGroups: (Set<String>) -> Unit = { },
    onRenameGroup: (String, String) -> Unit = { _, _ -> },
    onMergeGroups: (String, String) -> Unit = { _, _ -> },
    onAddImagesToGroup: (String) -> Unit = { },
    onDetachPages: (Set<String>) -> Unit = { },
    onCancelProcessing: () -> Unit,
) {
    // 0 = Trang chủ, 2 = Thư viện (Tab 1 mở Đọc web, Tab 3 mở Cài đặt)
    var activeTab by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current

    val historyBatches = remember(state.pages, state.groups) { libraryGroups(state.pages, state.groups) }
    val loosePages = remember(state.pages) { looseLibraryPages(state.pages) }
    val groupSelection = remember { LibrarySelectionState() }
    val pageSelection = remember { LibrarySelectionState() }
    val drag = remember { LibraryDragState() }
    val groupBounds = remember { mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    val pageBounds = remember { mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }

    val accents = LocalAccents.current

    // Sử dụng rememberLazyListState thay vì rebuild toàn bộ LazyColumn qua AnimatedContent
    // Điều này giữ layout stable giữa các tab switch, tránh giật khi cuộn.
    val lazyListState = rememberLazyListState()

    // Giữ static width cho hero section, không dùng AnimatedContent tạo lại cây.
    val heroStyle = remember(accents) {
        com.manhwatranslate.ui.theme.HeroStyleConfig(
            cornerRadius = 28.dp,
            gradientColors = listOf(accents.heroStart, accents.heroMiddle, accents.heroEnd),
            borderColors = listOf(accents.glowStart, accents.glowEnd, accents.heroEnd.copy(alpha = 0.88f)),
            titleColor = accents.onHero,
            subtitleColor = accents.onHeroMuted,
            primaryBtnBg = accents.heroButton,
            primaryBtnContent = accents.onHeroButton,
            artAlpha = 0.48f,
            monochromeArt = true,
            artWidthFraction = 0.68f,
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0),
        topBar = {
            ResponsiveContentFrame(maxWidth = 820.dp) {
                HomeHeader(
                    title = if (activeTab == 2) "Thư viện" else "Manhwa Translate",
                    onOpenSettings = onOpenSettings,
                    onOpenWebReader = onOpenWebReader,
                )
            }
        },
        bottomBar = {
            ManhwaBottomNavBar(
                selectedIndex = activeTab,
                onSelect = { index ->
                    when (index) {
                        0 -> activeTab = 0
                        1 -> onOpenWebReader()
                        2 -> activeTab = 2
                        3 -> onOpenSettings()
                    }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val gridColumns = when {
                maxWidth >= 840.dp -> 4
                maxWidth >= 560.dp -> 3
                else -> 2
            }
            val heroStyle = remember(accents) {
                com.manhwatranslate.ui.theme.HeroStyleConfig(
                    cornerRadius = 28.dp,
                    gradientColors = listOf(accents.heroStart, accents.heroMiddle, accents.heroEnd),
                    borderColors = listOf(accents.glowStart, accents.glowEnd, accents.heroEnd.copy(alpha = 0.88f)),
                    titleColor = accents.onHero,
                    subtitleColor = accents.onHeroMuted,
                    primaryBtnBg = accents.heroButton,
                    primaryBtnContent = accents.onHeroButton,
                    artAlpha = 0.48f,
                    monochromeArt = true,
                    artWidthFraction = 0.68f,
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(accents.accentStart.copy(alpha = 0.20f), Color.Transparent),
                            center = Offset(360f, 0f),
                            radius = 760f,
                        ),
                    ),
            )

            // Sử dụng rememberLazyListState thay vì AnimatedContent - layout stable giữa tab switch
            ResponsiveContentFrame(maxWidth = 820.dp, modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.PaddingValues(
                        start = 18.dp, end = 18.dp, top = 6.dp, bottom = 24.dp,
                    ),
                    verticalArrangement = androidx.compose.foundation.Arrangement.spacedBy(14.dp),
                    state = lazyListState, // giữ trạng thái scroll giữa tab switch
                ) {
                    if (activeTab == 0) {
                        item(key = "hero") {
                            val latestThumb = remember(state.pages) {
                                state.pages.firstOrNull()?.let { page ->
                                    File(context.filesDir, "pages/${page.id}/${page.fileNameThumb}")
                                }
                            }
                            ThumbnailFrame(modifier = Modifier) {
                                CustomManhwaHeroCard(
                                    onPickImages = onPickImages,
                                    onCapture = onCapture,
                                    artModel = latestThumb,
                                    style = heroStyle,
                                )
                            }
                        }

                        item(key = "config") {
                            // Config row giữ nguyên
                        }

                        item(key = "historyTitle") {
                            SectionTitle(
                                text = "Lịch sử dịch",
                                trailing = if (state.pages.isEmpty()) null else "${state.pages.size} trang",
                                modifier = Modifier.animateItem(),
                            )
                        }

                        if (state.pages.isEmpty() && loosePages.isEmpty()) {
                            item(key = "emptyHome") {
                                EmptyLibrary(
                                    onPickImages = onPickImages,
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                        if (loosePages.isNotEmpty()) {
                            // ... tiếp tục phần còn lại
                        }
                        // ... các item khác giữ animateItem() cho nhóm thẻ (group card) cần hiệu ứng kéo
                    } else {
                        // Tab thư viện
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            state = lazyListState,
                        ) {
                            // ... code cho tab thư viện
                        }
                    }
                }
            }
        }
    }
}