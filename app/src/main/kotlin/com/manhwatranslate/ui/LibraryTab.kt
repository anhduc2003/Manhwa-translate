package com.manhwatranslate.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Merge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.data.PageGroup
import com.manhwatranslate.data.SavedPage
import com.manhwatranslate.ui.components.GroupCard
import com.manhwatranslate.ui.components.SectionTitle
import com.manhwatranslate.ui.components.StatusBadge
import com.manhwatranslate.ui.theme.LocalAccents
import java.io.File
import kotlin.math.roundToInt

/** One group as the library shows it: a name, a cover and how much is inside. */
internal data class LibraryGroup(
    val groupId: String,
    val title: String,
    val coverPage: SavedPage,
    val totalPages: Int,
    val latestTimestamp: Long,
    val totalRegions: Int,
    val isCompleted: Boolean,
)

internal fun libraryGroups(pages: List<SavedPage>, groups: List<PageGroup>): List<LibraryGroup> {
    val titles = groups.associate { it.id to it.title }
    return pages
        .groupBy { it.groupId }
        .map { (groupId, groupPages) ->
            val sorted = groupPages.sortedBy { it.pageIndex }
            val cover = sorted.first()
            LibraryGroup(
                groupId = groupId,
                title = titles[groupId]?.takeIf { it.isNotBlank() }
                    ?: cover.title.substringBeforeLast('.').ifBlank { "Nhóm ảnh" },
                coverPage = cover,
                totalPages = groupPages.size,
                latestTimestamp = groupPages.maxOf { it.createdAt },
                totalRegions = groupPages.sumOf { it.regions.size },
                isCompleted = groupPages.none { page ->
                    page.translations.any { it.status == TranslationStatus.FAILED }
                } && groupPages.any { it.regions.isNotEmpty() },
            )
        }
        .sortedByDescending { it.latestTimestamp }
}

/** Which groups are picked in the library, and whether the picking has started. */
internal class LibrarySelectionState {
    var active by mutableStateOf(false)
    var ids by mutableStateOf<Set<String>>(emptySet())

    fun start(id: String) {
        active = true
        ids = ids + id
    }

    fun toggle(id: String) {
        ids = if (id in ids) ids - id else ids + id
        if (ids.isEmpty()) active = false
    }

    fun selectAll(all: Collection<String>) {
        active = true
        ids = all.toSet()
    }

    fun clear() {
        active = false
        ids = emptySet()
    }
}

/**
 * A card being dragged across the library. A group card that lands on another group is merged
 * into it, which is the gesture-side answer to "I translated this image alone and now it is stuck
 * in a group of one".
 */
internal class LibraryDragState {
    var sourceId by mutableStateOf<String?>(null)
    var targetId by mutableStateOf<String?>(null)
    var start by mutableStateOf(Offset.Zero)
    var current by mutableStateOf(Offset.Zero)

    val delta: Offset get() = current - start

    fun begin(id: String, bounds: Rect?, local: Offset) {
        sourceId = id
        targetId = null
        start = (bounds?.topLeft ?: Offset.Zero) + local
        current = start
    }

    fun move(by: Offset, bounds: Map<String, Rect>) {
        current += by
        targetId = bounds.entries.firstOrNull { (id, rect) ->
            id != sourceId && rect.contains(current)
        }?.key
    }

    fun takeDrop(): Pair<String, String>? {
        val source = sourceId ?: return null
        val target = targetId ?: return null
        return source to target
    }

    fun reset() {
        sourceId = null
        targetId = null
        start = Offset.Zero
        current = Offset.Zero
    }
}

/**
 * The library tab: every group once, with select-all, delete, rename, merge and drag-to-merge.
 */
internal fun LazyListScope.librarySection(
    groups: List<LibraryGroup>,
    selection: LibrarySelectionState,
    drag: LibraryDragState,
    bounds: MutableMap<String, Rect>,
    onOpenGroup: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onDeleteGroups: (Set<String>) -> Unit,
    onRenameGroup: (String, String) -> Unit,
    onMergeGroups: (String, String) -> Unit,
    onAddImagesToGroup: (String) -> Unit,
    onPickImages: () -> Unit,
) {
    item(key = "libraryTitle") {
        SectionTitle(
            text = if (selection.active) "Đã chọn ${selection.ids.size} nhóm" else "Tất cả nhóm đã dịch",
            trailing = if (groups.isEmpty()) null else "${groups.size} nhóm",
        )
    }
    if (groups.isEmpty()) {
        item(key = "emptyLibrary") { EmptyLibrary(onPickImages = onPickImages) }
        return
    }
    item(key = "libraryActions") {
        LibraryActionBar(
            groups = groups,
            selection = selection,
            onMergeGroups = onMergeGroups,
            onDeleteSelected = {
                onDeleteGroups(selection.ids)
                selection.clear()
            },
            onRenameGroup = onRenameGroup,
        )
    }
    items(groups, key = { "library-${it.groupId}" }) { group ->
        val dragging = drag.sourceId == group.groupId
        val targeted = drag.targetId == group.groupId
        LibraryGroupCard(
            group = group,
            selected = group.groupId in selection.ids,
            selectionMode = selection.active,
            highlightDrop = targeted,
            onOpen = {
                if (selection.active) selection.toggle(group.groupId) else onOpenGroup(group.groupId)
            },
            onLongPress = { selection.start(group.groupId) },
            onDelete = { onDeleteGroup(group.groupId) },
            onAddImages = { onAddImagesToGroup(group.groupId) },
            modifier = Modifier
                .onGloballyPositioned { bounds[group.groupId] = it.boundsInWindow() }
                .pointerInputDrag(
                    key = group.groupId,
                    onDragStart = { local ->
                        drag.begin(group.groupId, bounds[group.groupId], local)
                        selection.clear()
                    },
                    onDrag = { delta -> drag.move(delta, bounds) },
                    onDragEnd = {
                        drag.takeDrop()?.let { (source, target) -> onMergeGroups(source, target) }
                        drag.reset()
                    },
                    onDragCancel = { drag.reset() },
                )
                .offset {
                    if (dragging) IntOffset(drag.delta.x.roundToInt(), drag.delta.y.roundToInt()) else IntOffset.Zero
                }
                .zIndex(if (dragging) 2f else 0f)
                .animateItem(),
        )
    }
}

private fun Modifier.pointerInputDrag(
    key: String,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
): Modifier = this.then(
    Modifier.pointerInput(key) {
        detectDragGesturesAfterLongPress(
            onDragStart = onDragStart,
            onDrag = { change, delta ->
                change.consume()
                onDrag(delta)
            },
            onDragEnd = onDragEnd,
            onDragCancel = onDragCancel,
        )
    },
)

@Composable
private fun LibraryActionBar(
    groups: List<LibraryGroup>,
    selection: LibrarySelectionState,
    onMergeGroups: (String, String) -> Unit,
    onDeleteSelected: () -> Unit,
    onRenameGroup: (String, String) -> Unit,
) {
    var renaming by remember { mutableStateOf<LibraryGroup?>(null) }
    val selected = groups.filter { it.groupId in selection.ids }
    val haptics = LocalHapticFeedback.current

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (selection.active) "Đã chọn ${selection.ids.size}" else "${groups.size} nhóm",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                if (selection.active) {
                    TextButton(onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (selection.ids.size == groups.size) selection.clear() else selection.selectAll(groups.map { it.groupId })
                    }) {
                        Text(if (selection.ids.size == groups.size) "Bỏ chọn" else "Chọn tất cả")
                    }
                } else {
                    TextButton(onClick = { selection.active = true }) { Text("Chọn") }
                }
            }
            if (selection.active) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { selected.singleOrNull()?.let { renaming = it } }, enabled = selected.size == 1) {
                        Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = "Đổi tên nhóm")
                    }
                    IconButton(
                        onClick = {
                            val target = selected.maxByOrNull { it.latestTimestamp } ?: return@IconButton
                            selected.filter { it.groupId != target.groupId }.forEach { source ->
                                onMergeGroups(source.groupId, target.groupId)
                            }
                            selection.clear()
                        },
                        enabled = selected.size >= 2,
                    ) {
                        Icon(Icons.Outlined.Merge, contentDescription = "Gộp các nhóm đã chọn")
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onDeleteSelected) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "Xoá nhóm đã chọn",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                    IconButton(onClick = { selection.clear() }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Thoát chọn")
                    }
                }
            }
        }
    }

    renaming?.let { group ->
        var title by remember(group.groupId) { mutableStateOf(group.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Đổi tên nhóm") },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(60) },
                    singleLine = true,
                    label = { Text("Tên nhóm") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRenameGroup(group.groupId, title)
                    renaming = null
                }) { Text("Lưu") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Huỷ") } },
        )
    }
}

/**
 * One group card. Tap opens it (or picks it, once selection has started), long press starts
 * selection, and a long press held while moving drags it onto another group to merge the two.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryGroupCard(
    group: LibraryGroup,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    highlightDrop: Boolean = false,
    onOpen: () -> Unit = {},
    onLongPress: () -> Unit = {},
    onDelete: () -> Unit = {},
    onAddImages: () -> Unit = {},
    showActions: Boolean = true,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    val page = group.coverPage
    val accents = LocalAccents.current
    val haptics = LocalHapticFeedback.current
    val borderColor = when {
        highlightDrop -> MaterialTheme.colorScheme.primary
        selected -> MaterialTheme.colorScheme.primary
        else -> null
    }

    GroupCard(
        modifier = modifier,
        border = borderColor?.let { BorderStroke(2.dp, it) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onOpen,
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPress()
                    },
                )
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                AsyncImage(
                    model = File(LocalContext.current.filesDir, "pages/${page.id}/${page.fileNameThumb}"),
                    contentDescription = group.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (accents.imageScrim.alpha > 0f) {
                    Box(Modifier.matchParentSize().background(accents.imageScrim))
                }
                if (selectionMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else Color.Black.copy(alpha = 0.45f),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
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

            Spacer(Modifier.width(14.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${formatRelativeTime(group.latestTimestamp)} • ${group.totalPages} ảnh",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (group.isCompleted) {
                    Spacer(Modifier.height(2.dp))
                    StatusBadge(text = "Đã hoàn thành", positive = true)
                } else {
                    Text(
                        text = "${group.totalRegions} vùng thoại · ${page.providerName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (showActions && !selectionMode) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(onClick = onAddImages, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Outlined.AddPhotoAlternate,
                            contentDescription = "Thêm ảnh vào nhóm",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(onClick = { confirmDelete = true }, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "Xoá nhóm",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (group.totalPages > 1) "Xoá nhóm ${group.totalPages} ảnh?" else "Xoá ảnh này?") },
            text = { Text("Ảnh đã dịch và dữ liệu nhận diện sẽ bị xoá khỏi máy.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text("Xoá") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Huỷ") } },
        )
    }
}
