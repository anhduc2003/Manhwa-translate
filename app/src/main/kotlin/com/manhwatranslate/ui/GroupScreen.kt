package com.manhwatranslate.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manhwatranslate.ui.components.AppBackdrop
import com.manhwatranslate.ui.theme.LocalAccents

/**
 * One group: every page it holds, plus the things the group was missing — add more images, pick
 * some or all of them, move one into another group, rename the group.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupScreen(
    viewModel: HomeViewModel,
    groupId: String,
    onBack: () -> Unit,
    onOpenPage: (String) -> Unit,
) {
    val accents = LocalAccents.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pages = remember(state.pages, groupId) {
        state.pages.filter { it.groupId == groupId }.sortedBy { it.pageIndex }
    }
    val group = remember(state.groups, groupId) { state.groups.firstOrNull { it.id == groupId } }
    val title = group?.title?.takeIf { it.isNotBlank() }
        ?: pages.firstOrNull()?.title?.substringBeforeLast('.')?.ifBlank { "Nhóm ảnh" }
        ?: "Nhóm ảnh"
    val otherGroups = remember(state.groups, groupId) { state.groups.filter { it.id != groupId } }
    val busy = state.processing != null
    val snackbar = remember { SnackbarHostState() }

    // Adding images here runs the same import as the home screen, and its answers — the summary,
    // "chưa nhập API key", a page that failed to decode — arrive as events. Without a collector on
    // this screen the picker just closed and nothing ever said why no page appeared.
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeEvent.Message -> snackbar.showSnackbar(event.text)
                // A page is only opened for a loose import; nothing on this screen asks for that.
                is HomeEvent.OpenPage -> Unit
            }
        }
    }

    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var renaming by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val addImages = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(20),
    ) { uris -> if (uris.isNotEmpty()) viewModel.translate(uris, intoGroupId = groupId) }

    // A group that lost its last page has nothing left to show. The library loads from disk on
    // a cold start, so an empty list right away only means "not read yet" — wait until the group
    // has been seen with pages at least once.
    var everHadPages by remember(groupId) { mutableStateOf(false) }
    LaunchedEffect(pages) { if (pages.isNotEmpty()) everHadPages = true }
    LaunchedEffect(pages.isEmpty(), busy) {
        if (everHadPages && pages.isEmpty() && !busy) onBack()
    }

    AppBackdrop {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        Brush.horizontalGradient(listOf(accents.glowStart, accents.glowEnd)),
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { if (selecting) { selecting = false; selected = emptySet() } else onBack() }) {
                            Icon(
                                imageVector = if (selecting) Icons.Outlined.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = if (selecting) "Thoát chọn" else "Quay lại",
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (selecting) "Đã chọn ${selected.size} ảnh" else title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (busy) "Đang dịch thêm ảnh…" else "${pages.size} ảnh",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!selecting) {
                            IconButton(onClick = { renaming = true }) {
                                Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = "Đổi tên nhóm")
                            }
                            IconButton(onClick = { addImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                                Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = "Thêm ảnh vào nhóm")
                            }
                        }
                    }
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (selecting) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(0.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = {
                                selected = if (selected.size == pages.size) emptySet() else pages.map { it.id }.toSet()
                            }) {
                                Text(if (selected.size == pages.size) "Bỏ chọn" else "Chọn tất cả")
                            }
                            TextButton(
                                onClick = {
                                    viewModel.detachPages(selected)
                                    selecting = false
                                    selected = emptySet()
                                },
                                enabled = selected.isNotEmpty(),
                            ) { Text("Tách ra") }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { if (otherGroups.isNotEmpty()) moving = true }, enabled = selected.isNotEmpty()) {
                                Icon(Icons.Outlined.DriveFileMove, contentDescription = "Chuyển sang nhóm khác")
                            }
                            IconButton(onClick = { confirmDelete = true }, enabled = selected.isNotEmpty()) {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = "Xoá ảnh đã chọn",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                } else if (pages.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { selecting = true }) {
                            Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Chọn nhiều")
                        }
                    }
                }

                if (pages.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (busy) "Đang dịch ảnh mới…" else "Nhóm này chưa có ảnh",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(pages.chunked(2), key = { row -> row.joinToString("-") { it.id } }) { rowPages ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                rowPages.forEach { page ->
                                    Box(modifier = Modifier.weight(1f)) {
                                        PageCard(
                                            page = page,
                                            onOpen = {
                                                if (selecting) {
                                                    selected = if (page.id in selected) selected - page.id else selected + page.id
                                                } else {
                                                    onOpenPage(page.id)
                                                }
                                            },
                                            onDelete = { viewModel.deletePages(listOf(page.id)) },
                                            onLongPress = {
                                                selecting = true
                                                selected = selected + page.id
                                            },
                                        )
                                        if (selecting) {
                                            Box(
                                                modifier = Modifier
                                                    .padding(6.dp)
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (page.id in selected) MaterialTheme.colorScheme.primary
                                                        else Color.Black.copy(alpha = 0.45f),
                                                    ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (page.id in selected) {
                                                    Icon(
                                                        Icons.Outlined.Done,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onPrimary,
                                                        modifier = Modifier.size(15.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                repeat(2 - rowPages.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }

    }

    if (renaming) {
        var text by remember(groupId) { mutableStateOf(title) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Đổi tên nhóm") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(60) },
                    singleLine = true,
                    label = { Text("Tên nhóm") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameGroup(groupId, text)
                    renaming = false
                }) { Text("Lưu") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Huỷ") } },
        )
    }

    if (moving) {
        AlertDialog(
            onDismissRequest = { moving = false },
            title = { Text("Chuyển ${selected.size} ảnh sang nhóm") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    otherGroups.forEach { target ->
                        Text(
                            text = target.title,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.movePagesToGroup(selected, target.id)
                                    moving = false
                                    selecting = false
                                    selected = emptySet()
                                }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.movePagesToNewGroup(selected, "Nhóm mới")
                    moving = false
                    selecting = false
                    selected = emptySet()
                }) { Text("Tạo nhóm mới") }
            },
            dismissButton = { TextButton(onClick = { moving = false }) { Text("Huỷ") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Xoá ${selected.size} ảnh?") },
            text = { Text("Ảnh đã dịch và dữ liệu nhận diện sẽ bị xoá khỏi máy.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePages(selected)
                    confirmDelete = false
                    selecting = false
                    selected = emptySet()
                }) { Text("Xoá") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Huỷ") } },
        )
    }

    // The import runs here too; without this the header only said "đang dịch" and offered no way
    // out of a long chapter.
    state.processing?.let { processing ->
        ProcessingDialog(processing, onCancel = { viewModel.cancel() })
    }
}
