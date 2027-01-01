package com.manhwatranslate.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.rounded.AutoAwesome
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.manhwatranslate.core.model.ComicModePreference
import com.manhwatranslate.core.model.TranslationProviderType
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.data.SavedPage
import com.manhwatranslate.data.WebChapterRecord
import com.manhwatranslate.data.coverFile
import com.manhwatranslate.ui.components.AccentPill
import com.manhwatranslate.ui.components.AppBackdrop
import com.manhwatranslate.ui.components.AppLogo
import com.manhwatranslate.ui.components.CustomManhwaHeroCard
import com.manhwatranslate.ui.components.HeroStyleConfig
import com.manhwatranslate.ui.components.GroupCard
import com.manhwatranslate.ui.components.IconTile
import com.manhwatranslate.ui.components.ManhwaBottomNavBar
import com.manhwatranslate.ui.components.ResponsiveContentFrame
import com.manhwatranslate.ui.components.SectionTitle
import com.manhwatranslate.ui.components.StatusBadge
import com.manhwatranslate.ui.theme.LocalAccents
import com.manhwatranslate.ui.theme.Motion
import com.manhwatranslate.update.UpdateState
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
    onOpenLiveScreen: () -> Unit = {},
    onOpenJccAssistant: () -> Unit = {},
    onOpenChapter: (String) -> Unit = {},
    updateState: UpdateState = UpdateState(),
    onOpenUpdate: () -> Unit = {},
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
        onPickImages = {
            pickImages.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        },
        onCapture = {
            val file = File(context.cacheDir, "capture").apply { mkdirs() }
                .resolve("shot-${System.currentTimeMillis()}.jpg")
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            pendingCapture = uri
            takePicture.launch(uri)
        },
        onOpenSettings = onOpenSettings,
        onOpenWebReader = onOpenWebReader,
        onOpenLiveScreen = onOpenLiveScreen,
        onOpenJccAssistant = onOpenJccAssistant,
        onSelectComicModePreference = { preference ->
            viewModel.updateSettings { it.withComicModePreference(preference) }
        },
        onOpenPage = onOpenPage,
        onOpenGroup = onOpenGroup,
        onDeletePage = { viewModel.deletePage(it) },
        onDeleteGroup = { viewModel.deleteGroup(it) },
        onDeleteGroups = { viewModel.deleteGroups(it) },
        onDeletePages = { viewModel.deletePages(it) },
        onGroupPages = { ids, title -> viewModel.groupPages(ids, title) },
        onMovePagesToGroup = { ids, groupId -> viewModel.movePagesToGroup(ids, groupId) },
        onDetachPages = { viewModel.detachPages(it) },
        onRenameGroup = { groupId, title -> viewModel.renameGroup(groupId, title) },
        onMergeGroups = { source, target -> viewModel.mergeGroups(source, target) },
        onAddImagesToGroup = { groupId ->
            pendingGroup = groupId
            addToGroup.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onCancelProcessing = { viewModel.cancel() },
        onOpenChapter = onOpenChapter,
        onDeleteWebChapter = { viewModel.deleteWebChapter(it) },
        updateState = updateState,
        onOpenUpdate = onOpenUpdate,
    )
}

@Composable
private fun WebChapterHistoryRow(
    record: WebChapterRecord,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accents = LocalAccents.current
    val context = LocalContext.current
    val cover = remember(record.key, record.cover) { record.coverFile(context) }
    val rowShape = RoundedCornerShape(20.dp)
    Surface(
        onClick = onOpen,
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 5.dp,
                shape = rowShape,
                ambientColor = accents.accentStart.copy(alpha = 0.18f),
                spotColor = accents.accentEnd.copy(alpha = 0.12f),
            ),
        shape = rowShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(
                listOf(
                    accents.glowStart.copy(alpha = 0.45f),
                    accents.glowEnd.copy(alpha = 0.30f),
                    accents.hairline,
                ),
            ),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (cover != null) {
                Surface(
                    modifier = Modifier.size(44.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    border = BorderStroke(
                        1.dp,
                        Brush.linearGradient(listOf(accents.glowStart, accents.glowEnd)),
                    ),
                ) {
                    AsyncImage(
                        model = cover,
                        contentDescription = record.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                IconTile(icon = Icons.Outlined.Layers, tint = accents.accentStart)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = record.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${record.pages.size}/${record.total.coerceAtLeast(record.pages.size)} ảnh · " +
                        SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
                            .format(Date(record.lastReadAt.coerceAtLeast(record.updatedAt))),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = "Xoá khỏi lịch sử",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun HomeContent(
    state: HomeUiState,
    snackbar: SnackbarHostState,
    onPickImages: () -> Unit,
    onCapture: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWebReader: () -> Unit,
    onOpenLiveScreen: () -> Unit = {},
    onOpenJccAssistant: () -> Unit = {},
    onSelectComicModePreference: (ComicModePreference) -> Unit = {},
    onOpenPage: (String) -> Unit,
    onOpenGroup: (String) -> Unit,
    onDeletePage: (String) -> Unit,
    onDeleteGroup: (String) -> Unit = {},
    onDeleteGroups: (Set<String>) -> Unit = {},
    onRenameGroup: (String, String) -> Unit = { _, _ -> },
    onMergeGroups: (String, String) -> Unit = { _, _ -> },
    onAddImagesToGroup: (String) -> Unit = {},
    onDeletePages: (Set<String>) -> Unit = {},
    onGroupPages: (Set<String>, String) -> Unit = { _, _ -> },
    onMovePagesToGroup: (Set<String>, String) -> Unit = { _, _ -> },
    onDetachPages: (Set<String>) -> Unit = {},
    onCancelProcessing: () -> Unit,
    onOpenChapter: (String) -> Unit = {},
    onDeleteWebChapter: (String) -> Unit = {},
    initialTab: Int = 0,
    updateState: UpdateState = UpdateState(),
    onOpenUpdate: () -> Unit = {},
) {
    // 0 = Trang chủ, 2 = Thư viện (Tab 1 mở Đọc web, Tab 3 mở Cài đặt)
    var activeTab by rememberSaveable { mutableIntStateOf(initialTab) }
    val context = LocalContext.current

    val historyBatches = remember(state.pages, state.groups) { libraryGroups(state.pages, state.groups) }
    val loosePages = remember(state.pages) { looseLibraryPages(state.pages) }
    val groupSelection = remember { LibrarySelectionState() }
    val pageSelection = remember { LibrarySelectionState() }
    val drag = remember { LibraryDragState() }
    val groupBounds = remember { mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    val pageBounds = remember { mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }

    val accents = LocalAccents.current
    AppBackdrop {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            contentWindowInsets = WindowInsets(0),
            topBar = {
                ResponsiveContentFrame(maxWidth = 820.dp) {
                    HomeHeader(
                        title = if (activeTab == 2) "Thư viện" else "Manhwa Translate",
                        subtitle = if (activeTab == 2) "Trang đã dịch và nhóm ảnh" else "Dịch truyện tranh bằng AI",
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
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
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
                    HeroStyleConfig(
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

                ResponsiveContentFrame(maxWidth = 820.dp, modifier = Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = activeTab,
                        transitionSpec = { Motion.horizontalTabSlide(forward = targetState > initialState) },
                        label = "homeTabSlide",
                    ) { tab ->
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (tab == 0) {
                                if (updateState.hasUpdate && !updateState.dialogVisible) {
                                    item(key = "updateBanner") {
                                        UpdateBanner(
                                            state = updateState,
                                            onClick = onOpenUpdate,
                                            modifier = Modifier.animateItem(),
                                        )
                                    }
                                }
                                item(key = "hero") {
                                    val latestThumb = remember(state.pages) {
                                        state.pages.firstOrNull()?.let { page ->
                                            File(context.filesDir, "pages/${page.id}/${page.fileNameThumb}")
                                        }
                                    }
                                    CustomManhwaHeroCard(
                                        onPickImages = onPickImages,
                                        onCapture = onCapture,
                                        artModel = latestThumb,
                                        style = heroStyle,
                                    )
                                }

                                item(key = "config") {
                                    ConfigRow(
                                        settings = state.settings,
                                        onOpenSettings = onOpenSettings,
                                        onSelectComicModePreference = onSelectComicModePreference,
                                    )
                                }

                                item(key = "liveScreen") {
                                    LiveScreenEntryCard(
                                        onClick = onOpenLiveScreen,
                                        modifier = Modifier.animateItem(),
                                    )
                                }

                                item(key = "jccAssistant") {
                                    JccAssistantEntryCard(
                                        onClick = onOpenJccAssistant,
                                        modifier = Modifier.animateItem(),
                                    )
                                }

                                if (state.webHistory.isNotEmpty()) {
                                    item(key = "webHistoryTitle") {
                                        SectionTitle(
                                            text = "Chương web đã dịch",
                                            trailing = "${state.webHistory.size} chương",
                                            modifier = Modifier.animateItem(),
                                        )
                                    }
                                    items(state.webHistory, key = { "web-" + it.key }) { record ->
                                        WebChapterHistoryRow(
                                            record = record,
                                            onOpen = { onOpenChapter(record.url) },
                                            onDelete = { onDeleteWebChapter(record.url) },
                                            modifier = Modifier.animateItem(),
                                        )
                                    }
                                }

                                item(key = "historyTitle") {
                                    SectionTitle(
                                        text = "Lịch sử dịch",
                                        trailing = if (state.pages.isEmpty()) null else "${state.pages.size} trang",
                                        modifier = Modifier.animateItem(),
                                    )
                                }

                                if (historyBatches.isEmpty() && loosePages.isEmpty()) {
                                    item(key = "emptyHome") {
                                        EmptyLibrary(
                                            onPickImages = onPickImages,
                                            modifier = Modifier.animateItem(),
                                        )
                                    }
                                }
                                if (loosePages.isNotEmpty()) {
                                    // The hero/history cards used a fixed two-column row while the
                                    // gridColumns value above was computed and never read; on a tablet
                                    // the same cards sat tiny in a wide window. Chunk by the real count.
                                    items(loosePages.chunked(gridColumns), key = { row -> "home-loose-" + row.joinToString("-") { it.id } }) { rowPages ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().animateItem(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            rowPages.forEach { page ->
                                                Box(Modifier.weight(1f)) {
                                                    PageCard(page = page, onOpen = { onOpenPage(page.id) }, onDelete = { onDeletePages(setOf(page.id)) })
                                                }
                                            }
                                            repeat(gridColumns - rowPages.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                                if (historyBatches.isNotEmpty()) {
                                    items(historyBatches, key = { it.groupId }) { batch ->
                                        LibraryGroupCard(
                                            group = batch,
                                            onOpen = { onOpenGroup(batch.groupId) },
                                            onDelete = { onDeleteGroup(batch.groupId) },
                                            onAddImages = { onAddImagesToGroup(batch.groupId) },
                                            modifier = Modifier.animateItem(),
                                        )
                                    }
                                }
                            } else {
                                librarySection(
                                    groups = historyBatches,
                                    loosePages = loosePages,
                                    groupSelection = groupSelection,
                                    pageSelection = pageSelection,
                                    drag = drag,
                                    groupBounds = groupBounds,
                                    pageBounds = pageBounds,
                                    onOpenGroup = onOpenGroup,
                                    onOpenPage = onOpenPage,
                                    onDeleteGroup = onDeleteGroup,
                                    onDeleteGroups = onDeleteGroups,
                                    onRenameGroup = onRenameGroup,
                                    onMergeGroups = onMergeGroups,
                                    onAddImagesToGroup = onAddImagesToGroup,
                                    onDeletePages = onDeletePages,
                                    onGroupPages = onGroupPages,
                                    onMovePagesToGroup = onMovePagesToGroup,
                                    onPickImages = onPickImages,
                                )
                            }
                        }
                    }
                }
            }
        }

    }

    state.processing?.let { processing ->
        ProcessingDialog(processing, onCancel = onCancelProcessing)
    }
}

@Composable
private fun HomeHeader(
    title: String,
    subtitle: String,
    onOpenSettings: () -> Unit,
    onOpenWebReader: () -> Unit,
) {
    val accents = LocalAccents.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(start = 18.dp, end = 14.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppLogo(size = 34.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onOpenSettings) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Outlined.Settings,
                        contentDescription = "Cài đặt",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .size(38.dp)
                .shadow(
                    elevation = 10.dp,
                    shape = CircleShape,
                    ambientColor = accents.accentPink.copy(alpha = 0.6f),
                    spotColor = accents.accentPink.copy(alpha = 0.6f),
                )
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(accents.accentStart, accents.accentEnd)))
                .clickable(onClick = onOpenWebReader),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.AutoAwesome,
                contentDescription = "Đọc web nhanh",
                modifier = Modifier.size(19.dp),
                tint = Color.White,
            )
        }
    }
}

@Composable
private fun LiveScreenEntryCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GroupCard(modifier = modifier, glowBorder = true) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(icon = Icons.Outlined.Translate, gradient = true)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Dịch màn hình trực tiếp",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    AccentPill(text = "Mới", maxWidth = 56.dp)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Dịch game và ứng dụng khác bằng lớp phủ theo thời gian thực",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun JccAssistantEntryCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GroupCard(modifier = modifier, glowBorder = true) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(icon = Icons.Outlined.SportsEsports, gradient = true)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Trợ lý 金铲铲之战",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    AccentPill(text = "Meta", maxWidth = 64.dp)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Meta tự cập nhật, cách đặt bài và gợi ý lõi trong trận",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ConfigRow(
    settings: AppSettings,
    onOpenSettings: () -> Unit,
    onSelectComicModePreference: (ComicModePreference) -> Unit,
) {
    val accents = LocalAccents.current
    GroupCard(glowBorder = true) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenSettings)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(icon = Icons.Outlined.SwapHoriz)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Ngôn ngữ và bộ dịch",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = settings.sourceScript.shortLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(horizontal = 6.dp)
                            .size(15.dp),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        text = settings.target.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            AccentPill(text = settings.provider.shortLabel(), maxWidth = 112.dp)
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Chế độ",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ComicModePreference.entries.forEach { preference ->
                val selected = settings.comicModePreference == preference
                val chipShape = RoundedCornerShape(50)
                Box(
                    modifier = Modifier
                        .clip(chipShape)
                        .background(
                            if (selected) {
                                Brush.linearGradient(listOf(accents.accentStart, accents.accentEnd))
                            } else {
                                SolidColor(accents.chipBg)
                            },
                        )
                        .then(
                            if (selected) {
                                Modifier
                            } else {
                                Modifier.border(1.dp, accents.hairline, chipShape)
                            },
                        )
                        .clickable { onSelectComicModePreference(preference) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = preference.shortLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) {
                            accents.onChipSelected
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun EmptyLibrary(
    onPickImages: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accents = LocalAccents.current
    GroupCard(modifier = modifier) {
        Column {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(112.dp)
                            .background(
                                Brush.radialGradient(
                                    listOf(accents.glowStart.copy(alpha = 0.30f), Color.Transparent),
                                ),
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .clip(CircleShape)
                            .background(accents.chipBg.copy(alpha = 0.55f))
                            .border(
                                1.dp,
                                Brush.sweepGradient(
                                    listOf(
                                        accents.glowStart.copy(alpha = 0.9f),
                                        accents.glowEnd.copy(alpha = 0.45f),
                                        accents.glowStart.copy(alpha = 0.9f),
                                    ),
                                ),
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconTile(
                            icon = Icons.Outlined.PhotoLibrary,
                            size = 54.dp,
                            gradient = true,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Chưa có lịch sử dịch nào",
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Chọn ảnh truyện hoặc đọc trên web — các trang đã dịch sẽ lưu gọn tại đây.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd)))
                        .clickable(onClick = onPickImages)
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = "Chọn ảnh đầu tiên",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = accents.onChipSelected,
                    )
                }
            }
            EmptyLibraryDunes(accent = accents.glowStart, modifier = Modifier.fillMaxWidth().height(52.dp))
        }
    }
}

/** Dải đồi tím mờ ở đáy thẻ trống, giữ đúng tinh thần bản thiết kế. */
@Composable
private fun EmptyLibraryDunes(accent: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val base = size.height
        val far = accent.copy(alpha = 0.16f)
        val near = accent.copy(alpha = 0.10f)
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, base * 0.65f)
            cubicTo(size.width * 0.22f, base * 0.28f, size.width * 0.42f, base * 0.82f, size.width * 0.62f, base * 0.58f)
            cubicTo(size.width * 0.78f, base * 0.40f, size.width * 0.90f, base * 0.60f, size.width, base * 0.42f)
            lineTo(size.width, base)
            lineTo(0f, base)
            close()
        }
        drawPath(path, far)
        val path2 = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, base * 0.88f)
            cubicTo(size.width * 0.30f, base * 0.62f, size.width * 0.55f, base * 0.96f, size.width * 0.78f, base * 0.74f)
            cubicTo(size.width * 0.88f, base * 0.64f, size.width * 0.96f, base * 0.78f, size.width, base * 0.70f)
            lineTo(size.width, base)
            lineTo(0f, base)
            close()
        }
        drawPath(path2, near)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun PageCard(
    page: SavedPage,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: () -> Unit = {},
) {
    var confirmDelete by remember { mutableStateOf(false) }
    val accents = LocalAccents.current
    val cardShape = RoundedCornerShape(22.dp)
    Surface(
        modifier = modifier
            .shadow(
                elevation = 6.dp,
                shape = cardShape,
                ambientColor = accents.accentStart.copy(alpha = 0.20f),
                spotColor = accents.accentEnd.copy(alpha = 0.14f),
            )
            .combinedClickable(onClick = onOpen, onLongClick = onLongPress),
        shape = cardShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(
                listOf(
                    accents.glowStart.copy(alpha = 0.45f),
                    accents.glowEnd.copy(alpha = 0.30f),
                    accents.hairline,
                ),
            ),
        ),
    ) {
        Column {
            Box {
                AsyncImage(
                    model = File(
                        LocalContext.current.filesDir,
                        "pages/${page.id}/${page.fileNameThumb}",
                    ),
                    contentDescription = page.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.74f),
                )
                // A bottom fade keeps the page count and the delete button readable on a
                // bright thumbnail, where white-on-white used to disappear.
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(46.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f)),
                            ),
                        ),
                )
                if (accents.imageScrim.alpha > 0f) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(accents.imageScrim),
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable { confirmDelete = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f),
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = "Xoá",
                                modifier = Modifier.size(16.dp),
                                tint = Color.White,
                            )
                        }
                    }
                }
                if (page.pageCount > 1) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f),
                        modifier = Modifier
                            .padding(8.dp)
                            .align(Alignment.BottomStart),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.Layers,
                                contentDescription = null,
                                modifier = Modifier.size(11.dp),
                                tint = Color.White,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "${page.pageIndex + 1}/${page.pageCount}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
            Column(Modifier.padding(horizontal = 11.dp, vertical = 10.dp)) {
                Text(
                    text = page.title.substringBeforeLast('.').ifBlank { "Trang đã dịch" },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${page.regions.size} vùng · ${formatDate(page.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Xoá trang này?") },
            text = { Text("Ảnh đã dịch và dữ liệu nhận diện sẽ bị xoá khỏi máy.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text("Xoá") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Huỷ") }
            },
        )
    }
}

@Composable
internal fun ProcessingDialog(state: ProcessingState, onCancel: () -> Unit) {
    val accents = LocalAccents.current
    val progress by animateFloatAsState(
        targetValue = state.progress.coerceIn(0f, 1f),
        animationSpec = tween(Motion.Screen, easing = Motion.Emphasized),
        label = "processing",
    )
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    Dialog(onDismissRequest = { }) {
        AnimatedVisibility(
            visible = visible,
            enter = Motion.dialogEnter(),
            exit = Motion.dialogExit(),
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    Brush.linearGradient(listOf(accents.glowStart, accents.glowEnd)),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { progress },
                            strokeWidth = 6.dp,
                            modifier = Modifier.size(96.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                        Text(
                            text = "${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = if (state.pageCount > 1) {
                            "Trang ${state.pageIndex}/${state.pageCount}"
                        } else {
                            "Đang xử lý"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = state.stage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = onCancel) {
                        Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Huỷ")
                    }
                }
            }
        }
    }
}

private fun TranslationProviderType.shortLabel(): String = when (this) {
    TranslationProviderType.FREE_AUTO -> "Miễn phí"
    TranslationProviderType.ON_DEVICE -> "ML Kit"
    TranslationProviderType.GOOGLE_FREE -> "Google Dịch"
    TranslationProviderType.MYMEMORY -> "MyMemory"
    TranslationProviderType.LIBRE_TRANSLATE -> "LibreTranslate"
    TranslationProviderType.GOOGLE_CLOUD -> "Google Cloud"
    TranslationProviderType.DEEPL -> "DeepL"
    TranslationProviderType.OPENAI_COMPATIBLE -> "OpenAI"
    TranslationProviderType.GEMINI -> "Gemini"
}

internal fun formatRelativeTime(timestamp: Long): String {
    val diff = (System.currentTimeMillis() - timestamp).coerceAtLeast(0L)
    val minutes = diff / 60_000L
    val hours = diff / 3_600_000L
    val days = diff / 86_400_000L
    return when {
        minutes < 1 -> "Dịch vừa xong"
        minutes < 60 -> "Dịch $minutes phút trước"
        hours < 24 -> "Dịch $hours giờ trước"
        days == 1L -> "Dịch hôm qua"
        days < 7 -> "Dịch $days ngày trước"
        else -> "Dịch ${formatDate(timestamp)}"
    }
}

private fun formatDate(timestamp: Long): String =
    SimpleDateFormat("dd/MM", Locale.getDefault()).format(Date(timestamp))


