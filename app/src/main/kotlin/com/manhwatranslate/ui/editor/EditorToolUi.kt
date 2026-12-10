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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.BrightnessLow
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloseFullscreen
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.RotateLeft
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExposureNeg1
import androidx.compose.material.icons.outlined.ExposurePlus1
import androidx.compose.material.icons.outlined.FilterCenterFocus
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.FlipToBack
import androidx.compose.material.icons.outlined.FlipToFront
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.FormatAlignLeft
import androidx.compose.material.icons.outlined.FormatAlignRight
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.FormatColorText
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatLineSpacing
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Grain
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InvertColors
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MergeType
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material.icons.outlined.SpaceBar
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WrapText
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material.icons.outlined.ZoomOutMap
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontLibrary
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.TextAlignment
import com.manhwatranslate.core.model.PlateShape
import com.manhwatranslate.data.SavedPage
import com.manhwatranslate.ui.EditorUiState
import com.manhwatranslate.ui.EyedropperTarget
import com.manhwatranslate.ui.components.ManhwaModalBottomSheet
import com.manhwatranslate.ui.theme.LocalAccents
import java.util.Locale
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

private val MANHWA_SYMBOLS = listOf("…", "—", "?!", "!?", "~", "「", "」", "【", "】", "\n")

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
    EditorTool.RESTORE_ORIGINAL_BRUSH -> Icons.Outlined.Restore
    EditorTool.CLONE_STAMP -> Icons.Outlined.ContentCopy
    EditorTool.SMART_INPAINT_BRUSH -> Icons.Outlined.Healing
    EditorTool.FILL_RECT -> Icons.Outlined.CropFree
    EditorTool.DRAW_BUBBLE_OVAL -> Icons.Outlined.AddBox
    EditorTool.BLUR_BRUSH -> Icons.Outlined.BlurOn
    EditorTool.UNDO -> Icons.Outlined.Undo
    EditorTool.REDO -> Icons.Outlined.Redo
    EditorTool.OCR_AREA -> Icons.Outlined.Search
    EditorTool.APPLY_STYLE_ALL -> Icons.Outlined.DoneAll
    EditorTool.RESTORE_REGION_ORIGINAL -> Icons.Outlined.Restore
    EditorTool.NUDGE_UP -> Icons.Outlined.ArrowUpward
    EditorTool.NUDGE_DOWN -> Icons.Outlined.ArrowDownward
    EditorTool.NUDGE_LEFT -> Icons.Outlined.ArrowBack
    EditorTool.NUDGE_RIGHT -> Icons.Outlined.ArrowForward
    EditorTool.EXPAND_BOX -> Icons.Outlined.OpenInFull
    EditorTool.SHRINK_BOX -> Icons.Outlined.CloseFullscreen
    EditorTool.ALIGN_CANVAS_CENTER_V -> Icons.Outlined.FilterCenterFocus
    EditorTool.ALIGN_BOX_LEFT_PAGE -> Icons.Outlined.FormatAlignLeft
    EditorTool.ALIGN_BOX_RIGHT_PAGE -> Icons.Outlined.FormatAlignRight
    EditorTool.MATCH_PREV_SIZE -> Icons.Outlined.AspectRatio
    EditorTool.SNAP_CENTER_TO_PREV -> Icons.Outlined.CenterFocusStrong
    EditorTool.BRING_TO_FRONT -> Icons.Outlined.FlipToFront
    EditorTool.SEND_TO_BACK -> Icons.Outlined.FlipToBack
    EditorTool.SELECT_PREV_REGION -> Icons.Outlined.ChevronLeft
    EditorTool.SELECT_NEXT_REGION -> Icons.Outlined.ChevronRight
    EditorTool.DELETE_EMPTY_REGIONS -> Icons.Outlined.DeleteSweep
    EditorTool.UNLOCK_ALL_REGIONS -> Icons.Outlined.LockOpen
    EditorTool.SHOW_ALL_REGIONS -> Icons.Outlined.Visibility
    EditorTool.SORT_READING_ORDER -> Icons.Outlined.Sort
    EditorTool.CASE_TITLE -> Icons.Outlined.Title
    EditorTool.INSERT_DASH_DIALOGUE -> Icons.Outlined.FormatListBulleted
    EditorTool.SWAP_COMMA_DOT -> Icons.Outlined.SwapHoriz
    EditorTool.WRAP_BALANCED_2_LINES -> Icons.Outlined.WrapText
    EditorTool.WRAP_BALANCED_3_LINES -> Icons.Outlined.FormatLineSpacing
    EditorTool.JOIN_SINGLE_LINE -> Icons.Outlined.SpaceBar
    EditorTool.STRIP_EXTRA_SPACES -> Icons.Outlined.AutoFixHigh
    EditorTool.ADD_BRACKETS_THOUGHT -> Icons.Outlined.Edit
    EditorTool.PRONOUN_PRESET_CASUAL -> Icons.Outlined.Translate
    EditorTool.PRONOUN_PRESET_FORMAL -> Icons.Outlined.Translate
    EditorTool.TRANSLATE_ALL_FAILED -> Icons.Outlined.AutoAwesome
    EditorTool.FONT_SIZE_STEP_UP -> Icons.Outlined.ExposurePlus1
    EditorTool.FONT_SIZE_STEP_DOWN -> Icons.Outlined.ExposureNeg1
    EditorTool.WEIGHT_SLIDER -> Icons.Outlined.FormatBold
    EditorTool.PRESET_FONT_DIALOGUE -> Icons.Outlined.TextFields
    EditorTool.PRESET_FONT_SHOUT -> Icons.Outlined.Title
    EditorTool.PRESET_FONT_THOUGHT -> Icons.Outlined.FormatItalic
    EditorTool.PRESET_FONT_NARRATION -> Icons.Outlined.CropSquare
    EditorTool.CUSTOM_HEX_COLOR -> Icons.Outlined.Palette
    EditorTool.PRESET_BLACK_ON_WHITE -> Icons.Outlined.FormatColorText
    EditorTool.PRESET_WHITE_ON_BLACK -> Icons.Outlined.FormatColorText
    EditorTool.PRESET_RED_SHOUT -> Icons.Outlined.FormatColorText
    EditorTool.PRESET_GOLD_SYSTEM -> Icons.Outlined.FormatColorText
    EditorTool.SWAP_TEXT_STROKE_COLOR -> Icons.Outlined.SwapHoriz
    EditorTool.NO_STROKE_QUICK -> Icons.Outlined.BorderColor
    EditorTool.THICK_STROKE_QUICK -> Icons.Outlined.BorderColor
    EditorTool.SHADOW_OFFSET_BLUR -> Icons.Outlined.Layers
    EditorTool.PLATE_STYLE_SHAPE -> Icons.Outlined.RoundedCorner
    EditorTool.RESET_REGION_STYLE -> Icons.Outlined.Refresh
    EditorTool.LINE_BRUSH -> Icons.Outlined.BorderColor
    EditorTool.DRAW_RECT_BOX_CLEAN -> Icons.Outlined.CropSquare
    EditorTool.DRAW_ROUNDED_BOX_CLEAN -> Icons.Outlined.RoundedCorner
    EditorTool.DRAW_SPEECH_TAIL -> Icons.Outlined.AddBox
    EditorTool.PIXELATE_BRUSH -> Icons.Outlined.GridOn
    EditorTool.DARKEN_BRUSH -> Icons.Outlined.BrightnessLow
    EditorTool.LIGHTEN_BRUSH -> Icons.Outlined.BrightnessHigh
    EditorTool.FLOOD_FILL_BUCKET -> Icons.Outlined.FormatColorFill
    EditorTool.SPRAY_HALFTONE_BRUSH -> Icons.Outlined.Grain
    EditorTool.CLEAN_RESIDUAL_INK_RECT -> Icons.Outlined.Healing
    EditorTool.RESTORE_RECT_ORIGINAL -> Icons.Outlined.Restore
    EditorTool.BRIGHTNESS_UP -> Icons.Outlined.BrightnessHigh
    EditorTool.BRIGHTNESS_DOWN -> Icons.Outlined.BrightnessLow
    EditorTool.CONTRAST_BOOST -> Icons.Outlined.Contrast
    EditorTool.SHARPEN_CLEAN -> Icons.Outlined.Tune
    EditorTool.DENOISE_CLEAN -> Icons.Outlined.BlurOn
    EditorTool.WHITES_LEVEL_CLEAN -> Icons.Outlined.AutoFixHigh
    EditorTool.GRAYSCALE_PAGE -> Icons.Outlined.Compare
    EditorTool.SEPIA_FLASHBACK -> Icons.Outlined.Palette
    EditorTool.INVERT_RECT_COLORS -> Icons.Outlined.InvertColors
    EditorTool.REVERT_CLEANED_ALL -> Icons.Outlined.Restore
    EditorTool.ZOOM_IN -> Icons.Outlined.ZoomIn
    EditorTool.ZOOM_OUT -> Icons.Outlined.ZoomOut
    EditorTool.ZOOM_100_PIXEL -> Icons.Outlined.ZoomOutMap
    EditorTool.ZOOM_200 -> Icons.Outlined.ZoomIn
    EditorTool.ZOOM_TO_SELECTED -> Icons.Outlined.CenterFocusStrong
    EditorTool.FIT_TO_SCREEN -> Icons.Outlined.ZoomOutMap
    EditorTool.TOGGLE_CANVAS_MAX -> Icons.Outlined.Fullscreen
    EditorTool.TOGGLE_GRID_OVERLAY -> Icons.Outlined.GridOn
    EditorTool.TOGGLE_BOXES_OVERLAY -> Icons.Outlined.Visibility
    EditorTool.COMPARE_ORIGINAL_TOGGLE -> Icons.Outlined.Compare
    EditorTool.PEEK_CLEANED_ONLY -> Icons.Outlined.Image
    EditorTool.LOCK_PAN_SINGLE_FINGER -> Icons.Outlined.PanTool
    EditorTool.SFX_STYLE_PRESET -> Icons.Outlined.AutoAwesome
    EditorTool.WHISPER_STYLE_PRESET -> Icons.Outlined.Opacity
    EditorTool.SYSTEM_WINDOW_PRESET -> Icons.Outlined.CropSquare
    EditorTool.FLASHBACK_TEXT_PRESET -> Icons.Outlined.FormatItalic
    EditorTool.NARRATOR_BOX_PRESET -> Icons.Outlined.RoundedCorner
    EditorTool.AUTO_CLEAN_PAGE_TEXT -> Icons.Outlined.AutoFixHigh
    EditorTool.ALL_CAPS_PAGE -> Icons.Outlined.Title
    EditorTool.SENTENCE_CASE_PAGE -> Icons.Outlined.FormatSize
    EditorTool.RESET_ALL_ROTATIONS -> Icons.Outlined.RotateRight
    EditorTool.REFLOW_ALL_BOXES -> Icons.Outlined.WrapText
    EditorTool.RE_OCR_SELECTED -> Icons.Outlined.Search
    EditorTool.RETRANSLATE_ALL_PAGE -> Icons.Outlined.Translate
    EditorTool.ADD_TRANSLATION_NOTE -> Icons.Outlined.NoteAdd
    EditorTool.EXPORT_CLEAN_NO_TEXT -> Icons.Outlined.Image
    EditorTool.EXPORT_PNG_HQ -> Icons.Outlined.SaveAlt
    EditorTool.SHARE_PAGE -> Icons.Outlined.Share
    EditorTool.PREV_PAGE -> Icons.Outlined.ChevronLeft
    EditorTool.NEXT_PAGE -> Icons.Outlined.ChevronRight
    EditorTool.CROP_TRANSFORM -> Icons.Outlined.CropFree
    EditorTool.SELECT_ALL_REGIONS -> Icons.Outlined.SelectAll
    EditorTool.MARQUEE_ADDITIVE -> Icons.Outlined.LibraryAdd
    EditorTool.ROTATE_CROP_LEFT -> Icons.Outlined.RotateLeft
    EditorTool.ROTATE_CROP_RIGHT -> Icons.Outlined.RotateRight
    EditorTool.FLIP_CROP_HORIZONTAL -> Icons.Outlined.Flip
    EditorTool.FLIP_CROP_VERTICAL -> Icons.Outlined.SwapVert
    EditorTool.AUTO_REDRAW_STROKES -> Icons.Outlined.Healing
    EditorTool.RESTORE_BRUSH_IN_SELECTION -> Icons.Outlined.Restore
    EditorTool.CROP_REGION_FRAME -> Icons.Outlined.Crop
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
                Text("${EditorTool.entries.size} công cụ", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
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
                EditorTool.AUTO_CONTRAST -> override.autoContrast ?: true
                EditorTool.MERGE_REGIONS -> state.pendingMergeSourceId != null || tool == activeTool
                EditorTool.TOGGLE_GRID_OVERLAY -> state.showGrid
                EditorTool.TOGGLE_BOXES_OVERLAY -> state.showBoxes
                EditorTool.COMPARE_ORIGINAL_TOGGLE -> state.showOriginal
                EditorTool.PEEK_CLEANED_ONLY -> state.peekCleanedOnly
                EditorTool.LOCK_PAN_SINGLE_FINGER -> state.lockSingleFingerPan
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
                border = if (highlighted) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) else null,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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
    onRestoreRegionOriginal: () -> Unit,
    onWrapBrackets: (String, String) -> Unit,
    onApplyPronouns: (List<Pair<String, String>>, Boolean) -> Unit,
    onSetNudgeStep: (Int) -> Unit,
    onSetFontSizeStep: (Float) -> Unit,
    onSetFont: (FontFamilyKind?, String?) -> Unit,
    onSetWeight: (FontWeightLevel) -> Unit,
    onSetFontSize: (Float?) -> Unit,
    onSetLineSpacing: (Float?) -> Unit,
    onSetLetterSpacing: (Float?) -> Unit,
    onSetRotation: (Float) -> Unit,
    onSetTextColor: (Int?) -> Unit,
    onSetStrokeColor: (Int?) -> Unit,
    onSetStrokeWidth: (Float?) -> Unit,
    onSetShadow: (Boolean, Int?) -> Unit,
    onSetShadowGeometry: (Float?, Float?, Float?) -> Unit,
    onSetOpacity: (Float?) -> Unit,
    onSetPlateBg: (Int?) -> Unit,
    onSetPlateStyle: (PlateShape, Float?) -> Unit,
    onSetEyedropperTarget: (EyedropperTarget) -> Unit,
    onCopyStyle: () -> Unit,
    onPasteStyle: () -> Unit,
    onApplyStyleAll: () -> Unit,
    onSetRetouchParams: (Int?, Float?, Float?, Float?, Float?, Float?, Int?, Boolean?, Boolean?) -> Unit,
    onResizeDelta: (Int, Int) -> Unit,
    onMergeNext: () -> Unit,
    onCancelMerge: () -> Unit,
    onClearCloneAnchor: () -> Unit,
    onDoneInteractiveMode: () -> Unit,
    onCropRotation: (Float) -> Unit,
    onCropRotateBy: (Float) -> Unit,
    onCropFlip: (Boolean) -> Unit,
    onCropSource: (Boolean) -> Unit,
    onCropApply: () -> Unit,
    onCropCancel: () -> Unit,
    onSelectAllRegions: () -> Unit,
    onToggleAdditive: () -> Unit,
    onAutoRedraw: () -> Unit,
) {
    val accents = LocalAccents.current
    val region = state.selectedRegion
    val override = state.selectedOverride

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 240.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.pendingMergeSourceId != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Chạm khung thứ 2 để gộp với #${state.pendingMergeSourceId + 1}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onMergeNext, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                        Text("Gộp kế tiếp")
                    }
                    TextButton(onClick = onCancelMerge, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                        Text("Hủy")
                    }
                }
            }
        }

        when (state.activeTool) {
            EditorTool.SELECT_MOVE -> {
                val selectedCount = state.selectedRegionIds.size
                Text(
                    text = "Kéo trên vùng trống để khoanh nhiều khung như kéo chuột; kéo bên trong vùng " +
                        "đang chọn để dời cả nhóm cùng lúc. Chạm một khung để chọn riêng.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = selectedCount > 1,
                        onClick = onSelectAllRegions,
                        label = { Text("Chọn tất cả (${page.regions.size})") },
                    )
                    FilterChip(
                        selected = state.multiSelectAdditive,
                        onClick = onToggleAdditive,
                        label = { Text(if (state.multiSelectAdditive) "Cộng dồn: bật" else "Cộng dồn vùng") },
                    )
                    FilterChip(
                        selected = false,
                        onClick = onDoneInteractiveMode,
                        label = { Text(if (selectedCount > 1) "Đang chọn $selectedCount khung" else "Xong") },
                    )
                }
            }

            EditorTool.CROP_REGION_FRAME -> {
                if (region == null) {
                    PromptSelectRegion()
                } else {
                    Text(
                        text = "Khung #${region.id + 1} hiện ${region.box.width}×${region.box.height}px. " +
                            "Kéo một khung trên ảnh theo hướng bất kỳ để cắt lại — khung chữ khớp đúng vùng chữ gốc.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onDoneInteractiveMode() }) { Text("Xong") }
                    }
                }
            }

            EditorTool.CROP_TRANSFORM -> {
                val session = state.cropTransform
                if (session == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Kéo khoanh một vùng ảnh theo hướng bất kỳ — vùng đó được cắt ra để xoay, lật tự do.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onDoneInteractiveMode) { Text("Xong") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = state.cropUseSource,
                            onClick = { onCropSource(true) },
                            label = { Text("Ảnh gốc (có chữ gốc)") },
                        )
                        FilterChip(
                            selected = !state.cropUseSource,
                            onClick = { onCropSource(false) },
                            label = { Text("Nền đã tẩy chữ") },
                        )
                    }
                } else {
                    Text(
                        text = "Vùng cắt ${session.patchWidth}×${session.patchHeight}px · đang ở " +
                            "(${session.centerX}, ${session.centerY}) — kéo trên ảnh để dời vùng.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    SliderControlRow(
                        label = { v -> "Góc xoay: ${v.roundToInt()}°" },
                        value = session.rotationDegrees,
                        range = -180f..180f,
                        onValueChange = onCropRotation,
                        onReset = { onCropRotation(0f) },
                        resetLabel = "Về 0°",
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(onClick = { onCropRotateBy(-90f) }) { Text("↺ 90°") }
                        OutlinedButton(onClick = { onCropRotateBy(90f) }) { Text("↻ 90°") }
                        FilterChip(
                            selected = session.flipHorizontal,
                            onClick = { onCropFlip(true) },
                            label = { Text("Lật ngang") },
                        )
                        FilterChip(
                            selected = session.flipVertical,
                            onClick = { onCropFlip(false) },
                            label = { Text("Lật dọc") },
                        )
                        FilterChip(
                            selected = session.fromSource,
                            onClick = { onCropSource(!session.fromSource) },
                            label = { Text(if (session.fromSource) "Ảnh gốc" else "Nền sạch") },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onCropApply) { Text("Áp dụng vào trang") }
                        OutlinedButton(onClick = onCropCancel) { Text("Huỷ vùng cắt") }
                    }
                }
            }

            EditorTool.SELECT_ALL_REGIONS -> {
                Text(
                    text = "Chọn toàn bộ ${page.regions.size} khung trên trang để dời, xoá, đổi style " +
                        "hoặc nhờ AI xử lý cùng lúc.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onSelectAllRegions) { Text("Chọn tất cả khung") }
                    OutlinedButton(onClick = onDoneInteractiveMode) { Text("Xong") }
                }
            }

            EditorTool.MARQUEE_ADDITIVE -> {
                Text(
                    text = "Bật để mỗi lần khoanh hoặc chạm là cộng thêm vào vùng đang chọn, " +
                        "tắt để lần khoanh mới thay thế vùng cũ.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilterChip(
                    selected = state.multiSelectAdditive,
                    onClick = onToggleAdditive,
                    label = { Text(if (state.multiSelectAdditive) "Đang cộng dồn" else "Đang thay thế") },
                )
            }

            EditorTool.AUTO_REDRAW_STROKES -> {
                Text(
                    text = "Nối lại nét vẽ bị mất khi tẩy chữ. Áp dụng cho vùng đang khoanh; nếu chưa " +
                        "chọn gì thì chạy cả trang.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onAutoRedraw) { Text("Vẽ lại nét ngay") }
                    OutlinedButton(onClick = onDoneInteractiveMode) { Text("Xong") }
                }
            }

            EditorTool.RESIZE_BOX -> {
                if (region == null) {
                    PromptSelectRegion()
                } else {
                    Text(
                        text = "Cỡ khung #${region.id + 1}: ${region.box.width} × ${region.box.height}px (kéo 4 góc trên ảnh hoặc chỉnh nhanh):",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(onClick = { onResizeDelta(10, 0) }) { Text("Rộng +10") }
                        OutlinedButton(onClick = { onResizeDelta(-10, 0) }) { Text("Rộng -10") }
                        OutlinedButton(onClick = { onResizeDelta(0, 10) }) { Text("Cao +10") }
                        OutlinedButton(onClick = { onResizeDelta(0, -10) }) { Text("Cao -10") }
                        OutlinedButton(onClick = { onResizeDelta(12, 12) }) { Text("Nới đều") }
                        OutlinedButton(onClick = { onResizeDelta(-12, -12) }) { Text("Thu đều") }
                    }
                }
            }

            EditorTool.NUDGE_UP, EditorTool.NUDGE_DOWN, EditorTool.NUDGE_LEFT, EditorTool.NUDGE_RIGHT -> {
                Text("Bước dịch chuyển (pixel):", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 2, 5, 12).forEach { px ->
                        FilterChip(
                            selected = state.nudgeStepPx == px,
                            onClick = { onSetNudgeStep(px) },
                            label = { Text("${px}px") },
                        )
                    }
                }
            }

            EditorTool.ADD_BRACKETS_THOUGHT -> {
                if (region == null) {
                    PromptSelectRegion()
                } else {
                    Text("Chọn kiểu ngoặc bọc quanh lời thoại:", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("(" to ")", "「" to "」", "[" to "]", "【" to "】").forEach { (op, cl) ->
                            OutlinedButton(onClick = { onWrapBrackets(op, cl) }) {
                                Text("$op … $cl")
                            }
                        }
                    }
                }
            }

            EditorTool.PRONOUN_PRESET_CASUAL, EditorTool.PRONOUN_PRESET_FORMAL -> {
                var applyWholePage by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Chọn bộ xưng hô nhanh:", style = MaterialTheme.typography.labelLarge)
                    FilterChip(
                        selected = applyWholePage,
                        onClick = { applyWholePage = !applyWholePage },
                        label = { Text(if (applyWholePage) "Áp cả trang" else "Khung đang chọn") },
                    )
                }
                val presets = if (state.activeTool == EditorTool.PRONOUN_PRESET_CASUAL) {
                    listOf(
                        "Tớ / Cậu" to listOf("tôi" to "tớ", "bạn" to "cậu"),
                        "Anh / Em" to listOf("tôi" to "anh", "bạn" to "em"),
                        "Em / Anh" to listOf("tôi" to "em", "bạn" to "anh"),
                        "Tao / Mày" to listOf("tôi" to "tao", "bạn" to "mày", "cậu" to "mày"),
                    )
                } else {
                    listOf(
                        "Ta / Ngươi" to listOf("tôi" to "ta", "bạn" to "ngươi", "cậu" to "ngươi"),
                        "Huynh / Đệ" to listOf("tôi" to "huynh", "anh" to "huynh", "em" to "đệ"),
                        "Tại hạ / Các hạ" to listOf("tôi" to "tại hạ", "bạn" to "các hạ"),
                        "Thần / Bệ hạ" to listOf("tôi" to "thần", "ngài" to "bệ hạ"),
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    presets.forEach { (label, pairs) ->
                        OutlinedButton(onClick = { onApplyPronouns(pairs, applyWholePage) }) {
                            Text(label)
                        }
                    }
                }
            }

            EditorTool.FONT_PICKER -> {
                if (region == null) {
                    PromptSelectRegion()
                } else {
                    var search by remember { mutableStateOf("") }
                    val filteredFonts = remember(search) {
                        if (search.isBlank()) FontLibrary.faces
                        else FontLibrary.faces.filter { it.displayName.contains(search, ignoreCase = true) }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            null to "Tự động",
                            FontFamilyKind.SANS to "Thoại",
                            FontFamilyKind.SERIF to "Kể chuyện",
                            FontFamilyKind.CONDENSED to "Hét / Tiêu đề",
                            FontFamilyKind.MONOSPACE to "Máy chữ",
                        ).forEach { (kind, label) ->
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
                            FilterChip(
                                selected = override.customAssetPath == face.assetPath,
                                onClick = { onSetFont(FontFamilyKind.CUSTOM, face.assetPath) },
                                label = { Text(face.displayName) },
                            )
                        }
                    }
                }
            }

            EditorTool.FONT_SIZE, EditorTool.FONT_SIZE_STEP_UP, EditorTool.FONT_SIZE_STEP_DOWN -> {
                if (region == null) {
                    PromptSelectRegion()
                } else {
                    val currentSize = override.fontSizePx
                        ?: state.renderedFontSizes[region.id]
                        ?: region.originalTextSizePx.takeIf { it > 0f }
                        ?: 24f
                    SliderControlRow(
                        label = { v -> "Cỡ chữ: ${v.roundToInt()}px" + if (override.fontSizePx == null) " (Tự động)" else "" },
                        value = currentSize.coerceIn(8f, 120f),
                        range = 8f..120f,
                        onValueChange = { onSetFontSize(it) },
                        onReset = { onSetFontSize(null) },
                        resetLabel = "Tự co giãn",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = { onSetFontSize((currentSize - state.fontSizeStepPx).coerceIn(8f, 120f)) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        ) { Text("-${state.fontSizeStepPx.toInt()}px") }
                        OutlinedButton(
                            onClick = { onSetFontSize((currentSize + state.fontSizeStepPx).coerceIn(8f, 120f)) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        ) { Text("+${state.fontSizeStepPx.toInt()}px") }
                        Text("Bước:", style = MaterialTheme.typography.labelMedium)
                        listOf(1f, 2f, 4f).forEach { step ->
                            FilterChip(
                                selected = state.fontSizeStepPx == step,
                                onClick = { onSetFontSizeStep(step) },
                                label = { Text("${step.toInt()}px") },
                            )
                        }
                    }
                }
            }

            EditorTool.WEIGHT_SLIDER -> {
                if (region == null) {
                    PromptSelectRegion()
                } else {
                    val cur = override.fontWeight ?: region.font.weight
                    Text("Độ đậm nét chữ:", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FontWeightLevel.entries.forEach { level ->
                            FilterChip(
                                selected = cur == level,
                                onClick = { onSetWeight(level) },
                                label = { Text("${level.name} (${level.androidWeight})") },
                            )
                        }
                    }
                }
            }

            EditorTool.LINE_SPACING -> {
                if (region == null) PromptSelectRegion() else {
                    val current = override.lineSpacing ?: 1.12f
                    SliderControlRow(
                        label = { v -> "Giãn dòng: ${String.format(Locale.US, "%.2f", v)}x" },
                        value = current.coerceIn(0.85f, 1.85f),
                        range = 0.85f..1.85f,
                        onValueChange = { onSetLineSpacing(it) },
                        onReset = { onSetLineSpacing(null) },
                    )
                }
            }

            EditorTool.LETTER_SPACING -> {
                if (region == null) PromptSelectRegion() else {
                    val current = override.letterSpacingEm ?: region.font.tracking
                    SliderControlRow(
                        label = { v -> "Giãn chữ: ${String.format(Locale.US, "%.2f", v)} em" },
                        value = current.coerceIn(-0.08f, 0.25f),
                        range = -0.08f..0.25f,
                        onValueChange = { onSetLetterSpacing(it) },
                        onReset = { onSetLetterSpacing(null) },
                    )
                }
            }

            EditorTool.ROTATE_REGION -> {
                if (region == null) PromptSelectRegion() else {
                    val angle = region.rotationDegrees.coerceIn(-180f, 180f)
                    SliderControlRow(
                        label = { v -> "Góc xoay tự do: ${v.roundToInt()}°" },
                        value = angle,
                        range = -180f..180f,
                        onValueChange = { onSetRotation(it) },
                        onReset = { onSetRotation(0f) },
                        resetLabel = "Về 0°",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(-180f, -90f, -45f, -20f, -10f, 0f, 10f, 20f, 45f, 90f, 180f).forEach { preset ->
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
                if (region == null) PromptSelectRegion() else {
                    ColorSwatchEditor(
                        title = "Màu chữ",
                        selectedArgb = override.textColorArgb,
                        onSelectColor = onSetTextColor,
                        onEyedropper = { onSetEyedropperTarget(EyedropperTarget.TEXT_COLOR) },
                        clearLabel = "Tự động",
                    )
                }
            }

            EditorTool.STROKE_COLOR -> {
                if (region == null) PromptSelectRegion() else {
                    ColorSwatchEditor(
                        title = "Màu viền chữ",
                        selectedArgb = override.strokeColorArgb,
                        onSelectColor = onSetStrokeColor,
                        onEyedropper = { onSetEyedropperTarget(EyedropperTarget.STROKE_COLOR) },
                        clearLabel = "Mặc định",
                    )
                }
            }

            EditorTool.CUSTOM_HEX_COLOR -> {
                var target by remember { mutableStateOf(EyedropperTarget.TEXT_COLOR) }
                val initialArgb = when (target) {
                    EyedropperTarget.TEXT_COLOR -> override.textColorArgb ?: 0xFF101010.toInt()
                    EyedropperTarget.STROKE_COLOR -> override.strokeColorArgb ?: 0xFFFFFFFF.toInt()
                    EyedropperTarget.BUBBLE_BG -> override.backgroundColorArgb ?: 0xFFFFFFFF.toInt()
                    EyedropperTarget.BRUSH_COLOR -> state.brushColorArgb
                }
                var red by remember(target, initialArgb) { mutableIntStateOf(Colors.red(initialArgb)) }
                var green by remember(target, initialArgb) { mutableIntStateOf(Colors.green(initialArgb)) }
                var blue by remember(target, initialArgb) { mutableIntStateOf(Colors.blue(initialArgb)) }
                val composedArgb = Colors.opaque(red, green, blue)

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    EyedropperTarget.entries.forEach { t ->
                        FilterChip(selected = t == target, onClick = { target = t }, label = { Text(t.label) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(composedArgb))
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                    )
                    Text(
                        text = "#%02X%02X%02X".format(red, green, blue),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            when (target) {
                                EyedropperTarget.TEXT_COLOR -> onSetTextColor(composedArgb)
                                EyedropperTarget.STROKE_COLOR -> onSetStrokeColor(composedArgb)
                                EyedropperTarget.BUBBLE_BG -> onSetPlateBg(composedArgb)
                                EyedropperTarget.BRUSH_COLOR -> onSetRetouchParams(composedArgb, null, null, null, null, null, null, null, null)
                            }
                        },
                    ) { Text("Áp dụng màu") }
                }
                SliderControlRow(label = { v -> "Đỏ (R): ${v.roundToInt()}" }, value = red.toFloat(), range = 0f..255f, onValueChange = { red = it.roundToInt() }, onReset = null)
                SliderControlRow(label = { v -> "Lục (G): ${v.roundToInt()}" }, value = green.toFloat(), range = 0f..255f, onValueChange = { green = it.roundToInt() }, onReset = null)
                SliderControlRow(label = { v -> "Lam (B): ${v.roundToInt()}" }, value = blue.toFloat(), range = 0f..255f, onValueChange = { blue = it.roundToInt() }, onReset = null)
            }

            EditorTool.STROKE_WIDTH -> {
                if (region == null) PromptSelectRegion() else {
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
            }

            EditorTool.DROP_SHADOW, EditorTool.SHADOW_OFFSET_BLUR -> {
                if (region == null) PromptSelectRegion() else {
                    val enabled = override.shadowEnabled ?: true
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Bật đổ bóng chữ", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = enabled, onCheckedChange = { onSetShadow(it, override.shadowColorArgb) })
                    }
                    if (enabled) {
                        ColorSwatchEditor(
                            title = "Màu bóng đổ",
                            selectedArgb = override.shadowColorArgb,
                            onSelectColor = { onSetShadow(true, it) },
                            onEyedropper = null,
                            clearLabel = "Tự động",
                        )
                        val ox = override.shadowOffsetX ?: 2f
                        val oy = override.shadowOffsetY ?: 2f
                        val sp = override.shadowSpreadPx ?: 2f
                        SliderControlRow(label = { v -> "Lệch ngang X: ${v.roundToInt()}px" }, value = ox, range = -14f..14f, onValueChange = { onSetShadowGeometry(it, oy, sp) }, onReset = null)
                        SliderControlRow(label = { v -> "Lệch dọc Y: ${v.roundToInt()}px" }, value = oy, range = -14f..14f, onValueChange = { onSetShadowGeometry(ox, it, sp) }, onReset = null)
                        SliderControlRow(label = { v -> "Độ tán xạ mờ: ${v.roundToInt()}px" }, value = sp, range = 0f..20f, onValueChange = { onSetShadowGeometry(ox, oy, it) }, onReset = { onSetShadowGeometry(null, null, null) })
                    }
                }
            }

            EditorTool.OPACITY -> {
                if (region == null) PromptSelectRegion() else {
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
            }

            EditorTool.BUBBLE_BG_FILL, EditorTool.PLATE_STYLE_SHAPE -> {
                if (region == null) PromptSelectRegion() else {
                    ColorSwatchEditor(
                        title = "Nền hộp sau chữ",
                        selectedArgb = override.backgroundColorArgb?.takeIf { it != 0 },
                        onSelectColor = onSetPlateBg,
                        onEyedropper = { onSetEyedropperTarget(EyedropperTarget.BUBBLE_BG) },
                        clearLabel = "Trong suốt",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            PlateShape.ROUNDED to "Bo tròn",
                            PlateShape.RECTANGLE to "Chữ nhật",
                            PlateShape.OVAL to "Elip",
                        ).forEach { (shape, label) ->
                            FilterChip(
                                selected = override.plateShape == shape,
                                onClick = { onSetPlateStyle(shape, override.platePaddingPx) },
                                label = { Text(label) },
                            )
                        }
                    }
                    SliderControlRow(
                        label = { v -> "Đệm lề hộp nền: ${v.roundToInt()}px" },
                        value = (override.platePaddingPx ?: 4f).coerceIn(0f, 32f),
                        range = 0f..32f,
                        onValueChange = { onSetPlateStyle(override.plateShape, it) },
                        onReset = { onSetPlateStyle(override.plateShape, null) },
                    )
                }
            }

            EditorTool.COPY_PASTE_STYLE -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onCopyStyle, enabled = region != null, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sao chép")
                    }
                    Button(onClick = onPasteStyle, enabled = region != null && state.hasCopiedStyle, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Dán Style")
                    }
                    OutlinedButton(onClick = onApplyStyleAll, enabled = region != null) {
                        Text("Cả trang")
                    }
                }
            }

            EditorTool.EYEDROPPER, EditorTool.FLOOD_FILL_BUCKET -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(if (state.activeTool == EditorTool.FLOOD_FILL_BUCKET) state.brushColorArgb else state.sampledColorArgb))
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                    )
                    Text(
                        text = if (state.activeTool == EditorTool.FLOOD_FILL_BUCKET) {
                            "Chạm vào vùng kín trên ảnh để đổ màu (dung sai ${state.floodFillTolerance.roundToInt()})"
                        } else {
                            "Chạm lên ảnh để hút màu (${state.eyedropperTarget.label})"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDoneInteractiveMode) { Text("Xong") }
                }
                if (state.activeTool == EditorTool.FLOOD_FILL_BUCKET) {
                    SliderControlRow(
                        label = { v -> "Dung sai độ lệch màu: ${v.roundToInt()}" },
                        value = state.floodFillTolerance,
                        range = 5f..90f,
                        onValueChange = { onSetRetouchParams(null, null, null, null, null, it, null, null, null) },
                        onReset = null,
                    )
                    ColorSwatchEditor(
                        title = "Màu thùng sơn",
                        selectedArgb = state.brushColorArgb,
                        onSelectColor = { c -> if (c != null) onSetRetouchParams(c, null, null, null, null, null, null, null, null) },
                        onEyedropper = { onSetEyedropperTarget(EyedropperTarget.BRUSH_COLOR) },
                        clearLabel = null,
                    )
                } else {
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
            EditorTool.RESTORE_BRUSH_IN_SELECTION,
            EditorTool.CLONE_STAMP,
            EditorTool.SMART_INPAINT_BRUSH,
            EditorTool.BLUR_BRUSH,
            EditorTool.SPRAY_HALFTONE_BRUSH,
            EditorTool.PIXELATE_BRUSH,
            EditorTool.DARKEN_BRUSH,
            EditorTool.LIGHTEN_BRUSH,
            EditorTool.LINE_BRUSH,
            EditorTool.FILL_RECT,
            EditorTool.DRAW_BUBBLE_OVAL,
            EditorTool.DRAW_RECT_BOX_CLEAN,
            EditorTool.DRAW_ROUNDED_BOX_CLEAN,
            EditorTool.DRAW_SPEECH_TAIL,
            EditorTool.CLEAN_RESIDUAL_INK_RECT,
            EditorTool.RESTORE_RECT_ORIGINAL -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = when (state.activeTool) {
                            EditorTool.CLONE_STAMP ->
                                if (state.cloneAnchor == null) "Bước 1: Chạm điểm mẫu trên ảnh"
                                else "Bước 2: Kéo tô để nhân bản vùng mẫu"
                            EditorTool.RESTORE_BRUSH_IN_SELECTION ->
                                "Quét trong vùng đang chọn để lấy lại nét gốc bị xoá sai — chỉ vẽ trong vùng khoanh"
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
                if (state.activeTool.interactionMode == com.manhwatranslate.core.edit.ToolInteractionMode.BRUSH_STROKE ||
                    state.activeTool == EditorTool.LINE_BRUSH
                ) {
                    SliderControlRow(
                        label = { v -> "Cỡ nét / cọ: ${v.roundToInt()}px" },
                        value = state.brushSizePx,
                        range = 4f..80f,
                        onValueChange = { onSetRetouchParams(null, it, null, null, null, null, null, null, null) },
                        onReset = null,
                    )
                }
                if (state.activeTool == EditorTool.BRUSH_PAINT) {
                    SliderControlRow(
                        label = { v -> "Độ đậm mực cọ: ${(v * 100).roundToInt()}%" },
                        value = state.brushStrength,
                        range = 0.1f..1f,
                        onValueChange = { onSetRetouchParams(null, null, null, it, null, null, null, null, null) },
                        onReset = null,
                    )
                }
                if (state.activeTool == EditorTool.PIXELATE_BRUSH) {
                    SliderControlRow(
                        label = { v -> "Cỡ ô Mosaic: ${v.roundToInt()}px" },
                        value = state.mosaicBlockSize.toFloat(),
                        range = 4f..32f,
                        onValueChange = { onSetRetouchParams(null, null, null, null, null, null, it.roundToInt(), null, null) },
                        onReset = null,
                    )
                }
                if (state.activeTool in setOf(EditorTool.DRAW_BUBBLE_OVAL, EditorTool.DRAW_RECT_BOX_CLEAN, EditorTool.DRAW_ROUNDED_BOX_CLEAN)) {
                    SliderControlRow(
                        label = { v -> "Độ dày viền hộp/bong bóng: ${v.roundToInt()}px" },
                        value = state.shapeBorderWidthPx,
                        range = 0f..12f,
                        onValueChange = { onSetRetouchParams(null, null, null, null, it, null, null, null, null) },
                        onReset = null,
                    )
                }
                if (state.activeTool == EditorTool.FILL_RECT) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = state.fillRectUseSampledPaper,
                            onClick = { onSetRetouchParams(null, null, null, null, null, null, null, true, null) },
                            label = { Text("Tự lấy màu nền xung quanh") },
                        )
                        FilterChip(
                            selected = !state.fillRectUseSampledPaper,
                            onClick = { onSetRetouchParams(null, null, null, null, null, null, null, false, null) },
                            label = { Text("Dùng màu đã chọn") },
                        )
                    }
                }
                if (state.activeTool == EditorTool.BRUSH_PAINT ||
                    state.activeTool == EditorTool.LINE_BRUSH ||
                    (state.activeTool == EditorTool.FILL_RECT && !state.fillRectUseSampledPaper)
                ) {
                    ColorSwatchEditor(
                        title = "Màu cọ / đường thẳng",
                        selectedArgb = state.brushColorArgb,
                        onSelectColor = { c -> if (c != null) onSetRetouchParams(c, null, null, null, null, null, null, null, null) },
                        onEyedropper = { onSetEyedropperTarget(EyedropperTarget.BRUSH_COLOR) },
                        clearLabel = null,
                    )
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
                if (state.activeCategory == ToolCategory.IMAGE_FX) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Phạm vi lọc ảnh:", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = !state.fxApplyWholePage,
                                onClick = { onSetRetouchParams(null, null, null, null, null, null, null, null, false) },
                                label = { Text("Khung đang chọn") },
                            )
                            FilterChip(
                                selected = state.fxApplyWholePage,
                                onClick = { onSetRetouchParams(null, null, null, null, null, null, null, null, true) },
                                label = { Text("Cả trang") },
                            )
                        }
                    }
                }

                if (region == null) {
                    Text(
                        text = "Chạm vào khung chữ trên ảnh để chỉnh sửa (${page.regions.size} vùng)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    if (region.text.isNotBlank()) {
                        Text(
                            text = "Gốc: ${region.text}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val noteText = page.translations.firstOrNull { it.regionId == region.id }?.note
                    if (!noteText.isNullOrBlank()) {
                        Text(
                            text = "Ghi chú PR: $noteText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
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
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = state.editingText,
                        onValueChange = onTextChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 58.dp),
                        textStyle = MaterialTheme.typography.bodyLarge,
                        label = { Text("Bản dịch #${region.id + 1}") },
                        shape = MaterialTheme.shapes.medium,
                        maxLines = 4,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = onApplyText,
                            enabled = !state.busy,
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                            shape = MaterialTheme.shapes.small,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accents.heroButton,
                                contentColor = accents.onHeroButton,
                            ),
                        ) {
                            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Áp dụng", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onRetranslate,
                            enabled = !state.busy && region.text.isNotBlank(),
                            modifier = Modifier.height(42.dp),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Dịch lại")
                        }
                        OutlinedButton(
                            onClick = onRestoreRegionOriginal,
                            enabled = !state.busy,
                            modifier = Modifier.height(42.dp),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Về gốc")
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
    var draftValue by remember { mutableFloatStateOf(clamped) }
    var isDragging by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(clamped) {
        if (!isDragging) {
            draftValue = clamped
        }
    }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label(draftValue), style = MaterialTheme.typography.labelLarge)
            if (onReset != null) {
                TextButton(
                    onClick = {
                        isDragging = false
                        onReset()
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(resetLabel)
                }
            }
        }
        Slider(
            value = draftValue.coerceIn(range.start, range.endInclusive),
            onValueChange = {
                isDragging = true
                draftValue = it
            },
            onValueChangeFinished = {
                isDragging = false
                onValueChange(draftValue)
            },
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
                        .size(30.dp)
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
    var selectedCategory by remember { mutableStateOf<ToolCategory?>(null) }
    val filtered = remember(query, selectedCategory) {
        EditorTool.entries.filter { tool ->
            val catOk = selectedCategory == null || tool.category == selectedCategory
            val qOk = query.isBlank() ||
                tool.title.contains(query, ignoreCase = true) ||
                tool.description.contains(query, ignoreCase = true) ||
                tool.category.label.contains(query, ignoreCase = true) ||
                tool.number.toString() == query.trim()
            catOk && qOk
        }
    }

    ManhwaModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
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
                    text = "Bộ ${EditorTool.entries.size} công cụ Manhwa Studio",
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
                placeholder = { Text("Tìm trong ${EditorTool.entries.size} công cụ (vd: khôi phục, font, clone, lọc)…") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text("Tất cả (${EditorTool.entries.size})") },
                )
                ToolCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                        label = { Text("${cat.label} (${EditorTool.byCategory(cat).size})") },
                    )
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 154.dp),
                modifier = Modifier.heightIn(max = 420.dp),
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
                            Text(
                                text = tool.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 3.dp),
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
                    Checkbox(checked = ignoreCase, onCheckedChange = { onFieldsChange(null, null, it) })
                    Text("Không phân biệt HOA / thường", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { Button(onClick = onApply) { Text("Thay tất cả") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
    )
}

@Composable
internal fun TranslatorNoteDialog(
    note: String,
    onNoteChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ghi chú biên tập (PR Note)") },
        text = {
            OutlinedTextField(
                value = note,
                onValueChange = onNoteChange,
                label = { Text("Ghi chú cho khung thoại này") },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { Button(onClick = onSave) { Text("Lưu ghi chú") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
    )
}
