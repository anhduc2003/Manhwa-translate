package com.manhwatranslate.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Merge
import androidx.compose.material.icons.outlined.PlaylistAdd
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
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

/** Applies to named groups only; a lone page is a loose image, not a group of one. */
internal fun libraryGroups(pages: List<SavedPage>, groups: List<PageGroup>): List<LibraryGroup> {
    val titles = groups.associate { it.id to it.title }
    return pages
        .filter { it.groupId.isNotBlank() }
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

internal fun looseLibraryPages(pages: List<SavedPage>): List<SavedPage> =
    pages.filter { it.groupId.isBlank() }.sortedByDescending { it.createdAt }

/** Which rows are picked in the library, and whether the picking has started. */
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
 * A card being dragged across the library. A loose image dropped on a group joins it; a group
 * dropped on another group is merged into it.
 */
internal class LibraryDragState {
    var sourcePageId by mutableStateOf<String?>(null)
    var sourceGroupId by mutableStateOf<String?>(null)
    var targetGroupId by mutableStateOf<String?>(null)
    var start by mutableStateOf(Offset.Zero)
    var current by mutableStateOf(Offset.Zero)

    val delta: Offset get() = current - start
    val active: Boolean get() = sourcePageId != null || sourceGroupId != null

    fun begin(pageId: String?, groupId: String?, bounds: Rect?, local: Offset) {
        sourcePageId = pageId
        sourceGroupId = groupId
        targetGroupId = null
        start = (bounds?.topLeft ?: Offset.Zero) + local
        current = start
    }

    fun move(by: Offset, groupBounds: Map<String, Rect>) {
        current += by
        targetGroupId = groupBounds.entries.firstOrNull { (id, rect) ->
            id != sourceGroupId && rect.contains(current)
        }?.key
    }

    fun reset() {
        sourcePageId = null
        sourceGroupId = null
        targetGroupId = null
        start = Offset.Zero
        current = Offset.Zero
    }
}

/**
 * The library tab. Loose images — what a single-image translation produces — stand on their own
 * and can be pulled into a group; groups can be renamed, merged, dragged into each other, or
 * deleted in bulk with select-all.
 */
internal fun LazyListScope.librarySection(
    groups: List<LibraryGroup>,
    loosePages: List<SavedPage>,
    groupSelection: LibrarySelectionState,
    pageSelection: LibrarySelectionState,
    drag: LibraryDragState,
    groupBounds: MutableMap<String, Rect>,
    pageBounds: MutableMap<String, Rect>,
    onOpenGroup: (String) -> Unit,
    onOpenPage: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onDeleteGroups: (Set<String>) -> Unit,
    onRenameGroup: (String, String) -> Unit,
    onMergeGroups: (String, String) -> Unit,
    onAddImagesToGroup: (String) -> Unit,
    onDeletePages: (Set<String>) -> Unit,
    onGroupPages: (Set<String>, String) -> Unit,
    onMovePagesToGroup: (Set<String>, String) -> Unit,
    onDetachPages: (Set<String>) -> Unit = {},
    onPickImages: () -> Unit,
) {
    item(key = "libraryOverview") {
        LibraryOverviewCard(
            groups = groups,
            loosePages = loosePages,
            onPickImages = onPickImages,
        )
    }
    if (loosePages.isNotEmpty()) {
        item(key = "looseTitle") {
            SectionTitle(text = "Ảnh lẻ", trailing = "${loosePages.size} ảnh")
        }
        item(key = "looseActions") {
            LoosePagesActionBar(
                pages = loosePages,
                selection = pageSelection,
                groups = groups,
                onDeletePages = {
                    onDeletePages(pageSelection.ids)
                    pageSelection.clear()
                },
                onGroupPages = { title ->
                    onGroupPages(pageSelection.ids, title)
                    pageSelection.clear()
                },
                onMovePagesToGroup = { groupId ->
                    onMovePagesToGroup(pageSelection.ids, groupId)
                    pageSelection.clear()
                },
            )
        }
        items(loosePages.chunked(2), key = { row -> "loose-" + row.joinToString("-") { it.id } }) { rowPages ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                rowPages.forEach { page ->
                    val dragging = drag.sourcePageId == page.id
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .onGloballyPositioned { pageBounds[page.id] = it.boundsInWindow() }
                            .dragAfterLongPress(
                                key = page.id,
                                onStart = { local -> drag.begin(page.id, null, pageBounds[page.id], local) },
                                onDrag = { delta -> drag.move(delta, groupBounds) },
                                onEnd = {
                                    drag.targetGroupId?.let { target -> onMovePagesToGroup(setOf(page.id), target) }
                                    drag.reset()
                                },
                                onCancel = { drag.reset() },
                            )
                            .offset {
                                if (dragging) IntOffset(drag.delta.x.roundToInt(), drag.delta.y.roundToInt())
                                else IntOffset.Zero
                            }
                            .zIndex(if (dragging) 2f else 0f),
                    ) {
                        PageCard(
                            page = page,
                            onOpen = {
                                if (pageSelection.active) pageSelection.toggle(page.id) else onOpenPage(page.id)
                            },
                            onDelete = { onDeletePages(setOf(page.id)) },
                            onLongPress = {
                                pageSelection.start(page.id)
                                drag.reset()
                            },
                        )
                        if (pageSelection.active) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (page.id in pageSelection.ids) MaterialTheme.colorScheme.primary
                                        else Color.Black.copy(alpha = 0.45f),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (page.id in pageSelection.ids) {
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

    item(key = "libraryTitle") {
        SectionTitle(
            text = if (groupSelection.active) "Đã chọn ${groupSelection.ids.size} nhóm" else "Nhóm đã dịch",
            trailing = if (groups.isEmpty()) null else "${groups.size} nhóm",
        )
    }
    if (groups.isEmpty()) {
        item(key = "emptyLibrary") {
            LooseHint(onPickImages = onPickImages, looseCount = loosePages.size)
        }
        return
    }
    item(key = "libraryActions") {
        GroupActionBar(
            groups = groups,
            selection = groupSelection,
            onDeleteSelected = {
                onDeleteGroups(groupSelection.ids)
                groupSelection.clear()
            },
            onRenameGroup = onRenameGroup,
            onMergeGroups = onMergeGroups,
        )
    }
    items(groups, key = { "library-${it.groupId}" }) { group ->
        val dragging = drag.sourceGroupId == group.groupId
        val targeted = drag.targetGroupId == group.groupId
        LibraryGroupCard(
            group = group,
            selected = group.groupId in groupSelection.ids,
            selectionMode = groupSelection.active,
            highlightDrop = targeted,
            onOpen = {
                if (groupSelection.active) groupSelection.toggle(group.groupId) else onOpenGroup(group.groupId)
            },
            onLongPress = { groupSelection.start(group.groupId) },
            onDelete = { onDeleteGroup(group.groupId) },
            onAddImages = { onAddImagesToGroup(group.groupId) },
            modifier = Modifier
                .onGloballyPositioned { groupBounds[group.groupId] = it.boundsInWindow() }
                .dragAfterLongPress(
                    key = group.groupId,
                    onStart = { local ->
                        drag.begin(null, group.groupId, groupBounds[group.groupId], local)
                        groupSelection.clear()
                    },
                    onDrag = { delta -> drag.move(delta, groupBounds) },
                    onEnd = {
                        val source = drag.sourceGroupId
                        val target = drag.targetGroupId
                        if (source != null && target != null) onMergeGroups(source, target)
                        drag.reset()
                    },
                    onCancel = { drag.reset() },
                )
                .offset {
                    if (dragging) IntOffset(drag.delta.x.roundToInt(), drag.delta.y.roundToInt()) else IntOffset.Zero
                }
                .zIndex(if (dragging) 2f else 0f)
                .animateItem(),
        )
    }
}

private fun Modifier.dragAfterLongPress(
    key: String,
    onStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onEnd: () -> Unit,
    onCancel: () -> Unit,
): Modifier = this.then(
    Modifier.pointerInput(key) {
        detectDragGesturesAfterLongPress(
            onDragStart = onStart,
            onDrag = { change, delta ->
                change.consume()
                onDrag(delta)
            },
            onDragEnd = onEnd,
            onDragCancel = onCancel,
        )
    },
)

/**
 * The library's own header: how much is saved, split into groups, pages and dialogue regions,
 * with the pick-images action right there. The tab used to open straight onto a list of section
 * labels with no sense of the whole.
 */
@Composable
private fun LibraryOverviewCard(
    groups: List<LibraryGroup>,
    loosePages: List<SavedPage>,
    onPickImages: () -> Unit,
) {
    val accents = LocalAccents.current
    val totalPages = groups.sumOf { it.totalPages } + loosePages.size
    val totalRegions = groups.sumOf { it.totalRegions } + loosePages.sumOf { it.regions.size }
    GroupCard(glowBorder = true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Thư viện của bạn",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (totalPages == 0) {
                            "Chưa có trang nào được dịch"
                        } else {
                            "Tất cả trang đã dịch nằm trên máy này"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd)))
                        .clickable(onClick = onPickImages)
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.AddPhotoAlternate,
                            contentDescription = null,
                            tint = accents.onChipSelected,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Chọn ảnh",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = accents.onChipSelected,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LibraryStatTile(label = "Nhóm", value = groups.size.toString(), modifier = Modifier.weight(1f))
                LibraryStatTile(label = "Trang", value = totalPages.toString(), modifier = Modifier.weight(1f))
                LibraryStatTile(label = "Vùng thoại", value = totalRegions.toString(), modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LibraryStatTile(label: String, value: String, modifier: Modifier = Modifier) {
    val accents = LocalAccents.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(accents.chipBg.copy(alpha = 0.7f))
            .border(1.dp, accents.hairline, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LooseHint(onPickImages: () -> Unit, looseCount: Int) {
    GroupCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = if (looseCount == 0) "Chưa có ảnh nào" else "Ảnh lẻ đang đứng riêng",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Dịch một ảnh thì ảnh đó nằm riêng ở mục Ảnh lẻ. Dịch từ hai ảnh trở lên sẽ tạo nhóm. " +
                    "Có thể kéo ảnh lẻ thả lên một nhóm để đưa vào nhóm đó.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onPickImages) { Text("Chọn ảnh") }
        }
    }
}

/** Actions for the loose images: select all, make a group, move into a group, delete. */
@Composable
private fun LoosePagesActionBar(
    pages: List<SavedPage>,
    selection: LibrarySelectionState,
    groups: List<LibraryGroup>,
    onDeletePages: () -> Unit,
    onGroupPages: (String) -> Unit,
    onMovePagesToGroup: (String) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val accents = LocalAccents.current
    var grouping by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    val defaultTitle = remember(selection.ids) {
        pages.firstOrNull { it.id in selection.ids }?.title?.substringBeforeLast('.')?.ifBlank { null }
            ?: "Nhóm mới"
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = accents.chipBg.copy(alpha = 0.75f),
        border = BorderStroke(1.dp, accents.hairline),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (selection.active) "Đã chọn ${selection.ids.size} ảnh" else "${pages.size} ảnh lẻ",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                if (selection.active) {
                    TextButton(onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (selection.ids.size == pages.size) selection.clear() else selection.selectAll(pages.map { it.id })
                    }) {
                        Text(if (selection.ids.size == pages.size) "Bỏ chọn" else "Chọn tất cả")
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
                    IconButton(onClick = { grouping = true }, enabled = selection.ids.isNotEmpty()) {
                        Icon(Icons.Outlined.PlaylistAdd, contentDescription = "Tạo nhóm từ ảnh đã chọn")
                    }
                    IconButton(
                        onClick = { moving = true },
                        enabled = selection.ids.isNotEmpty() && groups.isNotEmpty(),
                    ) {
                        Icon(Icons.Outlined.Merge, contentDescription = "Đưa vào nhóm có sẵn")
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { confirmingDelete = true }, enabled = selection.ids.isNotEmpty()) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "Xoá ảnh đã chọn",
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

    if (grouping) {
        var title by remember(defaultTitle) { mutableStateOf(defaultTitle) }
        AlertDialog(
            onDismissRequest = { grouping = false },
            title = { Text("Tạo nhóm từ ${selection.ids.size} ảnh") },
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
                    onGroupPages(title)
                    grouping = false
                }) { Text("Tạo nhóm") }
            },
            dismissButton = { TextButton(onClick = { grouping = false }) { Text("Huỷ") } },
        )
    }

    if (moving) {
        AlertDialog(
            onDismissRequest = { moving = false },
            title = { Text("Đưa ${selection.ids.size} ảnh vào nhóm") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    groups.forEach { target ->
                        Text(
                            text = "${target.title} · ${target.totalPages} ảnh",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onMovePagesToGroup(target.groupId)
                                    moving = false
                                }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { moving = false }) { Text("Huỷ") } },
        )
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Xoá ${selection.ids.size} ảnh?") },
            text = { Text("Ảnh đã dịch và dữ liệu nhận diện sẽ bị xoá khỏi máy.") },
            confirmButton = {
                TextButton(onClick = {
                    onDeletePages()
                    confirmingDelete = false
                }) { Text("Xoá") }
            },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("Huỷ") } },
        )
    }
}

/** Actions for the groups: select all, rename, merge, delete. */
@Composable
private fun GroupActionBar(
    groups: List<LibraryGroup>,
    selection: LibrarySelectionState,
    onDeleteSelected: () -> Unit,
    onRenameGroup: (String, String) -> Unit,
    onMergeGroups: (String, String) -> Unit,
) {
    var renaming by remember { mutableStateOf<LibraryGroup?>(null) }
    var confirmingDelete by remember { mutableStateOf(false) }
    val selected = groups.filter { it.groupId in selection.ids }
    val haptics = LocalHapticFeedback.current
    val accents = LocalAccents.current

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = accents.chipBg.copy(alpha = 0.75f),
        border = BorderStroke(1.dp, accents.hairline),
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
                    IconButton(onClick = { confirmingDelete = true }, enabled = selected.isNotEmpty()) {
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

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Xoá ${selection.ids.size} nhóm?") },
            text = { Text("Toàn bộ ảnh trong các nhóm này sẽ bị xoá khỏi máy.") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteSelected()
                    confirmingDelete = false
                }) { Text("Xoá") }
            },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("Huỷ") } },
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
            val coverShape = RoundedCornerShape(16.dp)
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(coverShape)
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
                Box(
                    Modifier
                        .matchParentSize()
                        .border(
                            1.dp,
                            Brush.linearGradient(
                                listOf(
                                    accents.glowStart.copy(alpha = 0.55f),
                                    accents.glowEnd.copy(alpha = 0.40f),
                                ),
                            ),
                            coverShape,
                        ),
                )
                if (!selectionMode) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.55f),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(5.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.Layers,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(10.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "${group.totalPages}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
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
