package com.manhwatranslate.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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

/** A card being dragged across the library. A loose image dropped on a group joins it; a group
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

/** The library tab. Loose images — what a single-image translation produces — stand on their own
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
        LibraryGroupCard(
            group = group,
            selected = group.groupId in groupSelection.ids,
            selectionMode = groupSelection.active,
            onOpen = {
                if (groupSelection.active) groupSelection.toggle(group.groupId) else onOpenGroup(group.groupId)
            },
            onLongPress = { groupSelection.start(group.groupId) },
            onDelete = { onDeleteGroup(group.groupId) },
            onAddImages = { onAddImagesToGroup(group.groupId) },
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
            onDrag = onDrag,
            onDragEnd = onEnd,
            onDragCancel = onCancel,
            dragThreshold = 8.dp,
        )
    }
)