package com.manhwatranslate.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.FormatAlignLeft
import androidx.compose.material.icons.outlined.FormatAlignRight
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.FormatColorText
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatLineSpacing
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MergeType
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SpaceBar
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WrapText
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.util.Locale
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.manhwatranslate.core.edit.EditorTool
import com.manhwatranslate.core.edit.ToolCategory
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontLibrary
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.TextAlignment
import com.manhwatranslate.data.SavedPage
import com.manhwatranslate.ui.EditorUiState
import com.manhwatranslate.ui.EyedropperTarget
import com.manhwatranslate.ui.theme.LocalAccents
import kotlin.math.roundToInt

private val MANHWA_COLORS = listOf(
    0xFF101010.toInt(),
    0xFFFFFFFF.toInt(),
    0xFFFFF8E7.toInt(),
    0xFFDC2626.toInt(),
    0xFFEA580C.toInt(),
    0xFFEAB308.toInt(),
    0xFF16A34A.toInt(),
    0xFF0284C7.toInt(),
    0xFF2563EB.toInt(),
    0xFF7C3AED.toInt(),
    0xFFDB2777.toInt(),
    0xFF6B7280.toInt(),
)

private val MANHWA_SYMBOLS = listOf("…", "—", "?!", "!?", "~", "「", "」", "\n")

fun EditorTool.icon(): ImageVector = when (this) {
    EditorTool.SELECT_MOVE -> Icons.Outlined.OpenWith
    EditorTool.RESIZE_BOX -> Icons.Outlined.AspectRatio
    EditorTool.ADD_TEXT_BOX -> Icons.Outlined.AddBox
    EditorTool.DUPLICATE_REGION -> Icons.Outlined.ContentCopy
    EditorTool.DELETE_REGION -> Icons.Outlined.DeleteOutline
    EditorTool.MERGE_REGIONS -> Icons.Outlined.MergeType
    EditorTool.SPLIT_REGION -> Icons.Outlined.CallSplit
    EditorTool.CENTER_HORIZ -> Icons.Outlined.CenterFocusStrong
    EditorTool.LOCK_REGION -> Icons.Outlined.Lock
    EditorTool.TOGGLE_VISIBILITY -> Icons.Outlined.VisibilityOff
    EditorTool.EDIT_TEXT -> Icons.Outlined.Edit
    EditorTool.RETRANSLATE_AI -> Icons.Outlined.Translate
    EditorTool.RESTORE_SOURCE_TEXT -> Icons.Outlined.Refresh
    EditorTool.CASE_UPPER -> Icons.Outlined.Title
    EditorTool.CASE_LOWER -> Icons.Outlined.TextFields
    EditorTool.CASE_SENTENCE -> Icons.Outlined.FormatSize
    EditorTool.AUTO_WRAP -> Icons.Outlined.WrapText
    EditorTool.CLEAN_PUNCTUATION -> Icons.Outlined.AutoFixHigh
    EditorTool.FIND_REPLACE -> Icons.Outlined.FindReplace
    EditorTool.FONT_PICKER -> Icons.Outlined.TextFields
    EditorTool.FONT_SIZE -> Icons.Outlined.FormatSize
    EditorTool.AUTO_FIT_SIZE -> Icons.Outlined.AspectRatio
    EditorTool.BOLD -> Icons.Outlined.FormatBold
    EditorTool.ITALIC -> Icons.Outlined.FormatItalic
    EditorTool.ALIGN_LEFT -> Icons.Outlined.FormatAlignLeft
    EditorTool.ALIGN_CENTER -> Icons.Outlined.FormatAlignCenter
    EditorTool.ALIGN_RIGHT -> Icons.Outlined.FormatAlignRight
    EditorTool.LINE_SPACING -> Icons.Outlined.FormatLineSpacing
    EditorTool.LETTER_SPACING -> Icons.Outlined.SpaceBar
    EditorTool.ROTATE_REGION -> Icons.Outlined.RotateRight
    EditorTool.TEXT_COLOR -> Icons.Outlined.FormatColorText
    EditorTool.EYEDROPPER -> Icons.Outlined.Colorize
    EditorTool.STROKE_COLOR -> Icons.Outlined.BorderColor
    EditorTool.STROKE_WIDTH -> Icons.Outlined.FormatSize
    EditorTool.DROP_SHADOW -> Icons.Outlined.Layers
    EditorTool.OPACITY -> Icons.Outlined.Opacity
    EditorTool.BUBBLE_BG_FILL -> Icons.Outlined.FormatColorFill
    EditorTool.AUTO_CONTRAST -> Icons.Outlined.AutoAwesome
    EditorTool.COPY_PASTE_STYLE -> Icons.Outlined.ContentPaste
    EditorTool.BRUSH_PAINT -> Icons.Outlined.Brush
    EditorTool.RESTORE_ORIGINAL_BRUSH -> Icons.Outlined.Refresh
    EditorTool.CLONE_STAMP -> Icons.Outlined.ContentCopy
    EditorTool.SMART_INPAINT_BRUSH -> Icons.Outlined.Healing
    EditorTool.FILL_RECT -> Icons.Outlined.CropFree
    EditorTool.DRAW_BUBBLE_OVAL -> Icons.Outlined.AddBox
    EditorTool.BLUR_BRUSH -> Icons.Outlined.BlurOn
    EditorTool.UNDO -> Icons.Outlined.Undo
    EditorTool.REDO -> Icons.Outlined.Redo
    EditorTool.OCR_AREA -> Icons.Outlined.Search
    EditorTool.APPLY_STYLE_ALL -> Icons.Outlined.DoneAll
}

@Composable
internal fun ToolCategoryBar(
    activeCategory: ToolCategory,
    onSelectCategory: (ToolCategory) -> Unit,
    onOpenAllTools: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = onOpenAllTools,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Apps, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("50 công cụ", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
        }
        ToolCategory.entries.forEach { category ->
            val selected = category == activeCategory
            Surface(
                onClick = { onSelectCategory(category) },
                shape = CircleShape,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
internal fun CategoryToolStrip(
    category: ToolCategory,
    activeTool: EditorTool,
    state: EditorUiState,
    onSelectTool: (EditorTool) -> Unit,
) {
    val tools = remember(category) { EditorTool.byCategory(category) }
    val override = state.selectedOverride
    val selectedRegion = state.selectedRegion

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 8.dp),
    ) {
        items(tools, key = { it.number }) { tool ->
            val enabled = when (tool) {
                EditorTool.UNDO -> state.canUndo
                EditorTool.REDO -> state.canRedo
                else -> true
            }
            val highlighted = when (tool) {
                EditorTool.LOCK_REGION -> override.locked
                EditorTool.TOGGLE_VISIBILITY -> override.hidden
                EditorTool.BOLD -> (override.fontWeight ?: selectedRegion?.font?.weight)?.let {
                    it.androidWeight >= FontWeightLevel.BOLD.androidWeight
                } == true
                EditorTool.ITALIC -> override.italic ?: selectedRegion?.font?.italic ?: false
                EditorTool.ALIGN_LEFT -> override.alignment == TextAlignment.LEFT
                EditorTool.ALIGN_CENTER -> override.alignment == TextAlignment.CENTER
                EditorTool.ALIGN_RIGHT -> override.alignment == TextAlignment.RIGHT
                EditorTool.AUTO_WRAP -> !override.autoWrap
                EditorTool.AUTO_CONTRAST -> override.autoContrast == false
                else -> tool == activeTool
            }
            Surface(
                onClick = { if (enabled) onSelectTool(tool) },
                shape = RoundedCornerShape(12.dp),
                color = when {
                    !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    highlighted -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
                border = if (highlighted) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                } else {
                    null
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = tool.icon(),
                        contentDescription = tool.title,
                        modifier = Modifier.size(15.dp),
                        tint = when {
                            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            highlighted -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = tool.shortLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            highlighted -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ToolControlContent(
    page: SavedPage,
    state: EditorUiState,
    onTextChange: (String) -> Unit,
    onInsertSymbol: (String) -> Unit,
    onApplyText: () -> Unit,
    onRetranslate: () -> Unit,
    onSetFont: (FontFamilyKind?, String?) -> Unit,
    onSetFontSize: (Float?) -> Unit,
    onSetLineSpacing: (Float?) -> Unit,
    onSetLetterSpacing: (Float?) -> Unit,
    onSetRotation: (Float) -> Unit,
    onSetTextColor: (Int?) -> Unit,
    onSetStrokeColor: (Int?) -> Unit,
    onSetStrokeWidth: (Float?) -> Unit,
    onSetShadow: (Boolean, Int?) -> Unit,
    onSetOpacity: (Float?) -> Unit,
    onSetPlateBg: (Int?) -> Unit,
    onSetEyedropperTarget: (EyedropperTarget) -> Unit,
    onCopyStyle: () -> Unit,
    onPasteStyle: () -> Unit,
    onApplyStyleAll: () -> Unit,
    onSetBrushParams: (Int?, Float?, Float?, Boolean?) -> Unit,
    onClearCloneAnchor: () -> Unit,
    onDoneInteractiveMode: () -> Unit,
) {
    val accents = LocalAccents.current
    val region = state.selectedRegion
    val override = state.selectedOverride

    when (state.activeTool) {
        EditorTool.FONT_PICKER -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            var search by remember { mutableStateOf("") }
            val filteredFonts = remember(search) {
                if (search.isBlank()) FontLibrary.faces
                else FontLibrary.faces.filter { it.displayName.contains(search, ignoreCase = true) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val families = listOf(
                        null to "Tự động",
                        FontFamilyKind.SANS to "Thoại",
                        FontFamilyKind.SERIF to "Kể chuyện",
                        FontFamilyKind.CONDENSED to "Hét / Tiêu đề",
                        FontFamilyKind.MONOSPACE to "Máy chữ",
                    )
                    families.forEach { (kind, label) ->
                        val selected = override.customAssetPath == null && override.fontFamily == kind
                        FilterChip(
                            selected = selected,
                            onClick = { onSetFont(kind, null) },
                            label = { Text(label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Tìm trong ${FontLibrary.faces.size} font truyện tranh…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(filteredFonts, key = { it.file }) { face ->
                        val selected = override.customAssetPath == face.assetPath
                        FilterChip(
                            selected = selected,
                            onClick = { onSetFont(FontFamilyKind.CUSTOM, face.assetPath) },
                            label = { Text(face.displayName) },
                        )
                    }
                }
            }
        }

        EditorTool.FONT_SIZE -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            val currentSize = override.fontSizePx ?: region.originalTextSizePx.takeIf { it > 0f } ?: 24f
            SliderControlRow(
                label = { v -> "Cỡ chữ: ${v.roundToInt()}px" + if (override.fontSizePx == null) " (Tự động)" else "" },
                value = currentSize.coerceIn(8f, 120f),
                range = 8f..120f,
                onValueChange = { onSetFontSize(it) },
                onReset = { onSetFontSize(null) },
                resetLabel = "Tự co giãn",
            )
        }

        EditorTool.LINE_SPACING -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            val current = override.lineSpacing ?: 1.12f
            SliderControlRow(
                label = { v -> "Giãn dòng: ${String.format(Locale.US, "%.2f", v)}x" },
                value = current.coerceIn(0.85f, 1.85f),
                range = 0.85f..1.85f,
                onValueChange = { onSetLineSpacing(it) },
                onReset = { onSetLineSpacing(null) },
            )
        }

        EditorTool.LETTER_SPACING -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            val current = override.letterSpacingEm ?: region.font.tracking
            SliderControlRow(
                label = { v -> "Giãn chữ: ${String.format(Locale.US, "%.2f", v)} em" },
                value = current.coerceIn(-0.08f, 0.25f),
                range = -0.08f..0.25f,
                onValueChange = { onSetLetterSpacing(it) },
                onReset = { onSetLetterSpacing(null) },
            )
        }

        EditorTool.ROTATE_REGION -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            val angle = region.rotationDegrees.coerceIn(-45f, 45f)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SliderControlRow(
                    label = { v -> "Góc xoay: ${v.roundToInt()}°" },
                    value = angle,
                    range = -45f..45f,
                    onValueChange = { onSetRotation(it) },
                    onReset = { onSetRotation(0f) },
                    resetLabel = "Về 0°",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(-20f, -10f, 0f, 10f, 20f).forEach { preset ->
                        FilterChip(
                            selected = kotlin.math.abs(angle - preset) < 0.8f,
                            onClick = { onSetRotation(preset) },
                            label = { Text("${preset.toInt()}°") },
                        )
                    }
                }
            }
        }

        EditorTool.TEXT_COLOR -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            ColorSwatchEditor(
                title = "Màu chữ",
                selectedArgb = override.textColorArgb,
                onSelectColor = onSetTextColor,
                onEyedropper = { onSetEyedropperTarget(EyedropperTarget.TEXT_COLOR) },
                clearLabel = "Tự động",
            )
        }

        EditorTool.STROKE_COLOR -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            ColorSwatchEditor(
                title = "Màu viền chữ",
                selectedArgb = override.strokeColorArgb,
                onSelectColor = onSetStrokeColor,
                onEyedropper = { onSetEyedropperTarget(EyedropperTarget.STROKE_COLOR) },
                clearLabel = "Mặc định",
            )
        }

        EditorTool.STROKE_WIDTH -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            val current = override.strokeWidthFactor ?: region.strokeWidthFactor.takeIf { it > 0f } ?: 0.09f
            SliderControlRow(
                label = { v -> "Độ dày viền: ${(v * 100).roundToInt()}%" },
                value = current.coerceIn(0f, 0.25f),
                range = 0f..0.25f,
                onValueChange = { onSetStrokeWidth(it) },
                onReset = { onSetStrokeWidth(0f) },
                resetLabel = "Tắt viền",
            )
        }

        EditorTool.DROP_SHADOW -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            val enabled = override.shadowEnabled ?: true
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Bật đổ bóng chữ", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = enabled,
                        onCheckedChange = { onSetShadow(it, override.shadowColorArgb) },
                    )
                }
                if (enabled) {
                    ColorSwatchEditor(
                        title = "Màu bóng đổ",
                        selectedArgb = override.shadowColorArgb,
                        onSelectColor = { onSetShadow(true, it) },
                        onEyedropper = null,
                        clearLabel = "Tự động",
                    )
                }
            }
        }

        EditorTool.OPACITY -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            val current = override.opacity ?: 1f
            SliderControlRow(
                label = { v -> "Độ mờ chữ: ${(v * 100).roundToInt()}%" },
                value = current.coerceIn(0.1f, 1f),
                range = 0.1f..1f,
                onValueChange = { onSetOpacity(it) },
                onReset = { onSetOpacity(null) },
                resetLabel = "100%",
            )
        }

        EditorTool.BUBBLE_BG_FILL -> {
            if (region == null) {
                PromptSelectRegion()
                return
            }
            ColorSwatchEditor(
                title = "Nền hộp sau chữ",
                selectedArgb = override.backgroundColorArgb?.takeIf { it != 0 },
                onSelectColor = onSetPlateBg,
                onEyedropper = { onSetEyedropperTarget(EyedropperTarget.BUBBLE_BG) },
                clearLabel = "Trong suốt",
            )
        }

        EditorTool.COPY_PASTE_STYLE -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onCopyStyle,
                    enabled = region != null,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Sao chép")
                }
                Button(
                    onClick = onPasteStyle,
                    enabled = region != null && state.hasCopiedStyle,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Dán Style")
                }
                OutlinedButton(
                    onClick = onApplyStyleAll,
                    enabled = region != null,
                ) {
                    Text("Cả trang")
                }
            }
        }

        EditorTool.EYEDROPPER -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(state.sampledColorArgb))
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                    )
                    Text(
                        text = "Chạm lên ảnh để hút màu (${state.eyedropperTarget.label})",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDoneInteractiveMode) { Text("Xong") }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    EyedropperTarget.entries.forEach { target ->
                        FilterChip(
                            selected = target == state.eyedropperTarget,
                            onClick = { onSetEyedropperTarget(target) },
                            label = { Text(target.label) },
                        )
                    }
                }
            }
        }

        EditorTool.BRUSH_PAINT,
        EditorTool.RESTORE_ORIGINAL_BRUSH,
        EditorTool.CLONE_STAMP,
        EditorTool.SMART_INPAINT_BRUSH,
        EditorTool.BLUR_BRUSH,
        EditorTool.FILL_RECT,
        EditorTool.DRAW_BUBBLE_OVAL -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = when (state.activeTool) {
                            EditorTool.CLONE_STAMP ->
                                if (state.cloneAnchor == null) "Bước 1: Chạm điểm lấy mẫu trên ảnh"
                                else "Bước 2: Kéo tô để nhân bản vùng mẫu"
                            EditorTool.FILL_RECT -> "Kéo hình chữ nhật trên ảnh để tô lấp"
                            EditorTool.DRAW_BUBBLE_OVAL -> "Kéo hình chữ nhật để vẽ bong bóng trắng viền đen"
                            else -> state.activeTool.description
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.activeTool == EditorTool.CLONE_STAMP && state.cloneAnchor != null) {
                        TextButton(onClick = onClearCloneAnchor) { Text("Đổi mẫu") }
                    }
                    TextButton(onClick = onDoneInteractiveMode) { Text("Xong") }
                }
                if (state.activeTool != EditorTool.FILL_RECT && state.activeTool != EditorTool.DRAW_BUBBLE_OVAL) {
                    SliderControlRow(
                        label = { v -> "Cỡ cọ: ${v.roundToInt()}px" },
                        value = state.brushSizePx,
                        range = 4f..72f,
                        onValueChange = { onSetBrushParams(null, it, null, null) },
                        onReset = null,
                    )
                }
                if (state.activeTool == EditorTool.FILL_RECT) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = state.fillRectUseSampledPaper,
                            onClick = { onSetBrushParams(null, null, null, true) },
                            label = { Text("Tự lấy màu nền xung quanh") },
                        )
                        FilterChip(
                            selected = !state.fillRectUseSampledPaper,
                            onClick = { onSetBrushParams(null, null, null, false) },
                            label = { Text("Dùng màu đã chọn") },
                        )
                    }
                }
                if (state.activeTool == EditorTool.BRUSH_PAINT ||
                    (state.activeTool == EditorTool.FILL_RECT && !state.fillRectUseSampledPaper)
                ) {
                    ColorSwatchEditor(
                        title = "Màu cọ",
                        selectedArgb = state.brushColorArgb,
                        onSelectColor = { c -> if (c != null) onSetBrushParams(c, null, null, null) },
                        onEyedropper = { onSetEyedropperTarget(EyedropperTarget.BRUSH_COLOR) },
                        clearLabel = null,
                    )
                }
            }
        }

        EditorTool.ADD_TEXT_BOX, EditorTool.OCR_AREA -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = state.activeTool.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDoneInteractiveMode) { Text("Hủy") }
            }
        }

        else -> {
            if (region == null) {
                Text(
                    text = "Chạm vào khung chữ trên ảnh để chỉnh sửa (${page.regions.size} vùng)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (region.text.isNotBlank()) {
                        Text(
                            text = "Gốc: ${region.text}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MANHWA_SYMBOLS.forEach { sym ->
                            Surface(
                                onClick = { onInsertSymbol(sym) },
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                            ) {
                                Text(
                                    text = if (sym == "\n") "↵" else sym,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = state.editingText,
                        onValueChange = onTextChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp),
                        textStyle = MaterialTheme.typography.bodyLarge,
                        label = { Text("Bản dịch #${region.id + 1}") },
                        shape = MaterialTheme.shapes.medium,
                        maxLines = 4,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onApplyText,
                            enabled = !state.busy,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            shape = MaterialTheme.shapes.small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accents.heroButton,
                                contentColor = accents.onHeroButton,
                            ),
                        ) {
                            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Áp dụng", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onRetranslate,
                            enabled = !state.busy && region.text.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Dịch lại")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PromptSelectRegion() {
    Text(
        text = "Chạm chọn một khung chữ trên ảnh trước để dùng công cụ này",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SliderControlRow(
    label: (Float) -> String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onReset: (() -> Unit)?,
    resetLabel: String = "Mặc định",
) {
    val clamped = value.coerceIn(range.start, range.endInclusive)
    var draftValue by remember(clamped) { mutableFloatStateOf(clamped) }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label(draftValue), style = MaterialTheme.typography.labelLarge)
            if (onReset != null) {
                TextButton(onClick = onReset, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Text(resetLabel)
                }
            }
        }
        Slider(
            value = draftValue,
            onValueChange = { draftValue = it },
            onValueChangeFinished = { onValueChange(draftValue) },
            valueRange = range,
        )
    }
}

@Composable
private fun ColorSwatchEditor(
    title: String,
    selectedArgb: Int?,
    onSelectColor: (Int?) -> Unit,
    onEyedropper: (() -> Unit)?,
    clearLabel: String?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Row {
                if (onEyedropper != null) {
                    IconButton(onClick = onEyedropper, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Colorize, contentDescription = "Hút màu", modifier = Modifier.size(18.dp))
                    }
                }
                if (clearLabel != null) {
                    TextButton(
                        onClick = { onSelectColor(null) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text(clearLabel)
                    }
                }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(MANHWA_COLORS) { argb ->
                val isSelected = selectedArgb == argb
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            shape = CircleShape,
                        )
                        .clickable { onSelectColor(argb) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AllToolsStudioSheet(
    activeTool: EditorTool,
    onSelectTool: (EditorTool) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        if (query.isBlank()) EditorTool.entries
        else EditorTool.entries.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.description.contains(query, ignoreCase = true) ||
                it.category.label.contains(query, ignoreCase = true) ||
                it.number.toString() == query.trim()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Bộ 50 công cụ chỉnh sửa Manhwa",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Đóng")
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Tìm kiếm trong 50 công cụ (vd: font, xoay, clone, xóa…)") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                modifier = Modifier.fillMaxWidth(),
            )
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.heightIn(max = 440.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.number }) { tool ->
                    val active = tool == activeTool
                    Surface(
                        onClick = { onSelectTool(tool) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        border = if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(tool.icon(), contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "#${tool.number} ${tool.shortLabel}",
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = tool.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FindReplaceDialog(
    query: String,
    replace: String,
    ignoreCase: Boolean,
    onFieldsChange: (String?, String?, Boolean?) -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tìm & Thay thế toàn trang") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { onFieldsChange(it, null, null) },
                    label = { Text("Tìm từ / cụm từ") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = replace,
                    onValueChange = { onFieldsChange(null, it, null) },
                    label = { Text("Thay thế bằng") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { onFieldsChange(null, null, !ignoreCase) },
                ) {
                    Checkbox(
                        checked = ignoreCase,
                        onCheckedChange = { onFieldsChange(null, null, it) },
                    )
                    Text("Không phân biệt HOA / thường", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Button(onClick = onApply) {
                Text("Thay tất cả")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Đóng")
            }
        },
    )
}
