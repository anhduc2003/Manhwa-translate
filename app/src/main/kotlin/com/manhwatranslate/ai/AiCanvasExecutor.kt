package com.manhwatranslate.ai

import com.manhwatranslate.core.edit.AiAssistantPlan
import com.manhwatranslate.core.edit.AiCommandAction
import com.manhwatranslate.core.edit.CanvasRetouch
import com.manhwatranslate.core.edit.EditorTool
import com.manhwatranslate.core.edit.ImageFxKind
import com.manhwatranslate.core.edit.ImagePatch
import com.manhwatranslate.core.edit.InkRedraw
import com.manhwatranslate.core.edit.PointF2
import com.manhwatranslate.core.edit.RetouchShapeKind
import com.manhwatranslate.core.edit.TextEditOperations
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.TextAlignment
import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.PlateShape
import com.manhwatranslate.core.model.RegionStyleOverride
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.data.SavedPage
import kotlin.math.max
import kotlin.math.min

data class AiBatchExecutionResult(
    val pageBefore: SavedPage,
    val pageAfter: SavedPage,
    val pageChanged: Boolean,
    val imagePatch: ImagePatch?,
    val selectedRegionId: Int?,
    val selectedRegionIds: List<Int>,
    val appliedLabels: List<String>,
    val zoomActions: List<String>,
    val historySteps: List<Pair<Boolean, Int>>,
    val sideEffectTools: List<EditorTool>,
    val retranslateRequests: List<Pair<List<Int>?, String?>>,
    val updatedComicStyle: ComicTranslationStyle?,
    val showBoxes: Boolean?,
    val showGrid: Boolean?,
    val dockCollapsed: Boolean?,
    val activeTool: EditorTool?,
)

/**
 * Executes structured [AiAssistantPlan] tool calls atomically across regions, styles, text,
 * layout, restore-to-original, pixel retouching, and Image FX, recording at most one dirty
 * [ImagePatch] so Undo/Redo reverts an entire multi-step AI command in a single step.
 */
object AiCanvasExecutor {

    fun executeBatch(
        page: SavedPage,
        selectedRegionId: Int?,
        selectedRegionIds: List<Int> = emptyList(),
        cleaned: ArgbImage?,
        source: ArgbImage?,
        initialCleanedBackup: ArgbImage?,
        plan: AiAssistantPlan,
    ): AiBatchExecutionResult {
        var regions = page.regions
        val initialRegionMap = page.regions.associateBy { it.id }
        var translations = page.translations
        var currentSelectedId = selectedRegionId
        var currentSelection = selectedRegionIds.filter { id -> page.regions.any { it.id == id } }
        if (currentSelection.isEmpty()) currentSelection = listOfNotNull(selectedRegionId)

        val appliedLabels = mutableListOf<String>()
        val zoomActions = mutableListOf<String>()
        val historySteps = mutableListOf<Pair<Boolean, Int>>()
        val sideEffectTools = mutableListOf<EditorTool>()
        val retranslateRequests = mutableListOf<Pair<List<Int>?, String?>>()

        var updatedComicStyle: ComicTranslationStyle? = null
        var showBoxes: Boolean? = null
        var showGrid: Boolean? = null
        var dockCollapsed: Boolean? = null
        var nextActiveTool: EditorTool? = null

        var cleanedSnapshotBefore: ArgbImage? = null
        var dirtyRect: RectI? = null

        fun ensurePixelSnapshot() {
            if (cleaned != null && cleanedSnapshotBefore == null) {
                cleanedSnapshotBefore = cleaned.copy()
            }
        }

        fun expandDirty(rect: RectI?) {
            if (rect == null || rect.isEmpty) return
            dirtyRect = dirtyRect?.let { existing ->
                RectI(
                    min(existing.left, rect.left),
                    min(existing.top, rect.top),
                    max(existing.right, rect.right),
                    max(existing.bottom, rect.bottom),
                )
            } ?: rect
        }

        fun resolveTargets(explicit: List<Int>?, defaultAllIfNoSelection: Boolean = false): List<Int> {
            if (explicit != null && explicit.isNotEmpty()) {
                return explicit.filter { id -> regions.any { it.id == id } }
            }
            val survivingSelection = currentSelection.filter { id -> regions.any { it.id == id } }
            if (survivingSelection.isNotEmpty()) return survivingSelection
            if (currentSelectedId != null && regions.any { it.id == currentSelectedId }) {
                return listOf(currentSelectedId!!)
            }
            return if (defaultAllIfNoSelection) regions.map { it.id } else emptyList()
        }

        fun selectOnly(regionId: Int?) {
            currentSelectedId = regionId
            currentSelection = listOfNotNull(regionId)
        }

        fun translationOf(regionId: Int): String =
            translations.firstOrNull { it.regionId == regionId }?.translatedText.orEmpty()

        fun upsertText(regionId: Int, text: String) {
            val exists = translations.any { it.regionId == regionId }
            translations = if (exists) {
                translations.map { tr ->
                    if (tr.regionId == regionId) tr.copy(translatedText = text, status = TranslationStatus.EDITED) else tr
                }
            } else {
                val orig = regions.firstOrNull { it.id == regionId }?.text.orEmpty()
                translations + RegionTranslation(regionId, orig, text, TranslationStatus.EDITED)
            }
        }

        fun updateOverrideForIds(ids: List<Int>, respectLock: Boolean = true, transform: (RegionStyleOverride) -> RegionStyleOverride): Boolean {
            if (ids.isEmpty()) return false
            val targetSet = ids.toSet()
            var modified = false
            regions = regions.map { r ->
                if (r.id in targetSet && (!respectLock || r.styleOverride?.locked != true)) {
                    modified = true
                    r.copy(styleOverride = transform(r.styleOverride ?: RegionStyleOverride.Empty))
                } else r
            }
            return modified
        }

        fun applyFxRect(fx: ImageFxKind, rect: RectI?) {
            val img = cleaned ?: return
            ensurePixelSnapshot()
            val patch = when (fx) {
                ImageFxKind.BRIGHTNESS_UP -> CanvasRetouch.adjustBrightness(img, rect, 16)
                ImageFxKind.BRIGHTNESS_DOWN -> CanvasRetouch.adjustBrightness(img, rect, -16)
                ImageFxKind.CONTRAST -> CanvasRetouch.adjustContrast(img, rect, 1.24f)
                ImageFxKind.SHARPEN -> CanvasRetouch.sharpen(img, rect, 0.45f)
                ImageFxKind.DENOISE -> CanvasRetouch.denoise(img, rect)
                ImageFxKind.WHITEN_PAPER -> CanvasRetouch.whitenPaper(img, rect, 224)
                ImageFxKind.GRAYSCALE -> CanvasRetouch.toGrayscale(img, rect)
                ImageFxKind.SEPIA -> CanvasRetouch.toSepia(img, rect)
                ImageFxKind.INVERT -> CanvasRetouch.invertColors(img, rect)
                ImageFxKind.MOSAIC -> {
                    val b = rect ?: RectI(0, 0, img.width, img.height)
                    val pts = listOf(PointF2(b.left.toFloat(), b.centerY.toFloat()), PointF2(b.right.toFloat(), b.centerY.toFloat()))
                    CanvasRetouch.pixelateStroke(img, pts, radiusPx = (min(b.width, b.height) / 2f).coerceAtLeast(12f), blockSize = 10)
                }
                ImageFxKind.BLUR -> {
                    val b = rect ?: RectI(0, 0, img.width, img.height)
                    val pts = listOf(PointF2(b.left.toFloat(), b.centerY.toFloat()), PointF2(b.right.toFloat(), b.centerY.toFloat()))
                    CanvasRetouch.blurStroke(img, pts, radiusPx = (min(b.width, b.height) / 2f).coerceAtLeast(12f), kernel = 3)
                }
                ImageFxKind.CLEAN_FILL -> rect?.let { CanvasRetouch.fillRect(img, it, null) }
                ImageFxKind.SMART_INPAINT -> rect?.let { CanvasRetouch.smartInpaintRect(img, it, null) }
            }
            expandDirty(patch?.rect)
        }

        fun runSingleTool(tool: EditorTool, explicitTargets: List<Int>?) {
            val ids = resolveTargets(explicitTargets, defaultAllIfNoSelection = false)
            when (tool) {
                EditorTool.UNDO -> { historySteps += (false to 1); appliedLabels += "✓ Hoàn tác" }
                EditorTool.REDO -> { historySteps += (true to 1); appliedLabels += "✓ Làm lại" }

                EditorTool.DUPLICATE_REGION -> {
                    val srcId = ids.firstOrNull() ?: return
                    val src = regions.firstOrNull { it.id == srcId } ?: return
                    val nextId = (regions.maxOfOrNull { it.id } ?: -1) + 1
                    val (dup, dupTr) = TextEditOperations.duplicateRegion(src, translations.firstOrNull { it.regionId == srcId }, nextId, page.width, page.height)
                    regions = regions + dup
                    translations = translations + dupTr
                    selectOnly(nextId)
                    appliedLabels += "✓ #${tool.number} Nhân đôi"
                }

                EditorTool.DELETE_REGION -> {
                    val delSet = ids.filter { id -> regions.firstOrNull { it.id == id }?.styleOverride?.locked != true }.toSet()
                    if (delSet.isNotEmpty()) {
                        regions = regions.filterNot { it.id in delSet }
                        translations = translations.filterNot { it.regionId in delSet }
                        currentSelection = currentSelection.filterNot { it in delSet }
                        if (currentSelectedId in delSet) currentSelectedId = currentSelection.firstOrNull() ?: regions.firstOrNull()?.id
                        appliedLabels += "✓ #${tool.number} Xóa ${delSet.size} khung"
                    }
                }

                EditorTool.MERGE_REGIONS -> {
                    val pairIds = if (ids.size >= 2) ids.take(2) else {
                        val a = ids.firstOrNull() ?: return
                        val b = regions.firstOrNull { it.id != a }?.id ?: return
                        listOf(a, b)
                    }
                    val first = regions.firstOrNull { it.id == pairIds[0] } ?: return
                    val second = regions.firstOrNull { it.id == pairIds[1] } ?: return
                    val (merged, mergedTr) = TextEditOperations.mergeRegions(
                        first,
                        second,
                        translations.firstOrNull { it.regionId == first.id },
                        translations.firstOrNull { it.regionId == second.id },
                    )
                    regions = regions.filterNot { it.id == second.id }.map { if (it.id == first.id) merged else it }
                    translations = translations.filterNot { it.regionId == first.id || it.regionId == second.id } + mergedTr
                    selectOnly(merged.id)
                    appliedLabels += "✓ #${tool.number} Gộp khung"
                }

                EditorTool.SPLIT_REGION -> {
                    val targetId = ids.firstOrNull() ?: return
                    val region = regions.firstOrNull { it.id == targetId } ?: return
                    val tr = translations.firstOrNull { it.regionId == targetId }
                    val nextId = (regions.maxOfOrNull { it.id } ?: -1) + 1
                    val (splitRegions, splitTrs) = TextEditOperations.splitRegion(region, tr, nextId) ?: return
                    regions = regions.filterNot { it.id == targetId } + splitRegions
                    translations = translations.filterNot { it.regionId == targetId } + splitTrs
                    selectOnly(splitRegions.firstOrNull()?.id)
                    appliedLabels += "✓ #${tool.number} Tách khung"
                }

                EditorTool.RESTORE_REGION_ORIGINAL -> {
                    val targetIds = resolveTargets(explicitTargets, defaultAllIfNoSelection = false)
                    val img = cleaned ?: return
                    val src = source ?: return
                    ensurePixelSnapshot()
                    for (id in targetIds) {
                        val r = regions.firstOrNull { it.id == id } ?: continue
                        expandDirty(CanvasRetouch.restoreRectFromSource(img, src, r.box, paddingPx = 4)?.rect)
                    }
                    updateOverrideForIds(targetIds, respectLock = false) { it.copy(hidden = true) }
                    if (targetIds.isNotEmpty()) appliedLabels += "✓ #51 Về bản gốc (${targetIds.size})"
                }

                EditorTool.CENTER_HORIZ -> {
                    val targetSet = ids.toSet()
                    regions = regions.map { if (it.id in targetSet && it.styleOverride?.locked != true) TextEditOperations.centerHorizontally(it, page.width) else it }
                    appliedLabels += "✓ #${tool.number} Căn giữa ngang"
                }
                EditorTool.ALIGN_CANVAS_CENTER_V -> {
                    val targetSet = ids.toSet()
                    regions = regions.map { if (it.id in targetSet && it.styleOverride?.locked != true) TextEditOperations.centerVertically(it, page.height) else it }
                    appliedLabels += "✓ #${tool.number} Căn giữa dọc"
                }
                EditorTool.ALIGN_BOX_LEFT_PAGE -> {
                    val targetSet = ids.toSet()
                    regions = regions.map { if (it.id in targetSet && it.styleOverride?.locked != true) TextEditOperations.alignToPageMargin(it, page.width, alignLeft = true) else it }
                    appliedLabels += "✓ #${tool.number} Sát lề trái"
                }
                EditorTool.ALIGN_BOX_RIGHT_PAGE -> {
                    val targetSet = ids.toSet()
                    regions = regions.map { if (it.id in targetSet && it.styleOverride?.locked != true) TextEditOperations.alignToPageMargin(it, page.width, alignLeft = false) else it }
                    appliedLabels += "✓ #${tool.number} Sát lề phải"
                }
                EditorTool.EXPAND_BOX, EditorTool.SHRINK_BOX -> {
                    val delta = if (tool == EditorTool.EXPAND_BOX) 8 else -8
                    val targetSet = ids.toSet()
                    regions = regions.map { if (it.id in targetSet && it.styleOverride?.locked != true) TextEditOperations.expandOrShrinkRegion(it, delta, page.width, page.height) else it }
                    appliedLabels += "✓ #${tool.number} ${tool.shortLabel}"
                }
                EditorTool.NUDGE_UP, EditorTool.NUDGE_DOWN, EditorTool.NUDGE_LEFT, EditorTool.NUDGE_RIGHT -> {
                    val (dx, dy) = when (tool) {
                        EditorTool.NUDGE_UP -> 0 to -4
                        EditorTool.NUDGE_DOWN -> 0 to 4
                        EditorTool.NUDGE_LEFT -> -4 to 0
                        else -> 4 to 0
                    }
                    val targetSet = ids.toSet()
                    regions = regions.map { if (it.id in targetSet && it.styleOverride?.locked != true) TextEditOperations.moveRegion(it, dx, dy, page.width, page.height) else it }
                    appliedLabels += "✓ #${tool.number} ${tool.shortLabel}"
                }

                EditorTool.LOCK_REGION -> {
                    if (updateOverrideForIds(ids, respectLock = false) { it.copy(locked = !it.locked) }) {
                        appliedLabels += "✓ #9 Khóa/Mở khóa"
                    }
                }
                EditorTool.UNLOCK_ALL_REGIONS -> {
                    updateOverrideForIds(regions.map { it.id }, respectLock = false) { it.copy(locked = false) }
                    appliedLabels += "✓ #68 Mở khóa tất cả"
                }
                EditorTool.TOGGLE_VISIBILITY -> {
                    if (updateOverrideForIds(ids, respectLock = false) { it.copy(hidden = !it.hidden) }) {
                        appliedLabels += "✓ #10 Ẩn/Hiện chữ"
                    }
                }
                EditorTool.SHOW_ALL_REGIONS -> {
                    updateOverrideForIds(regions.map { it.id }, respectLock = false) { it.copy(hidden = false) }
                    appliedLabels += "✓ #69 Hiện tất cả"
                }

                EditorTool.BRING_TO_FRONT, EditorTool.SEND_TO_BACK -> {
                    val top = tool == EditorTool.BRING_TO_FRONT
                    val z = if (top) (regions.maxOfOrNull { it.styleOverride?.zOrder ?: 0 } ?: 0) + 1
                    else (regions.minOfOrNull { it.styleOverride?.zOrder ?: 0 } ?: 0) - 1
                    if (updateOverrideForIds(ids, respectLock = false) { it.copy(zOrder = z) }) {
                        appliedLabels += "✓ #${tool.number} ${tool.shortLabel}"
                    }
                }

                EditorTool.DELETE_EMPTY_REGIONS -> {
                    val emptyIds = regions.filter { r ->
                        val tr = translations.firstOrNull { it.regionId == r.id }
                        tr?.translatedText.isNullOrBlank() && r.text.isBlank() && r.styleOverride?.locked != true
                    }.map { it.id }.toSet()
                    if (emptyIds.isNotEmpty()) {
                        regions = regions.filterNot { it.id in emptyIds }
                        translations = translations.filterNot { it.regionId in emptyIds }
                        currentSelection = currentSelection.filterNot { it in emptyIds }
                        if (currentSelectedId in emptyIds) currentSelectedId = currentSelection.firstOrNull() ?: regions.firstOrNull()?.id
                        appliedLabels += "✓ #67 Xóa ${emptyIds.size} khung rỗng"
                    }
                }

                EditorTool.SORT_READING_ORDER -> {
                    val sorted = TextEditOperations.sortReadingOrder(regions)
                    val idMap = sorted.mapIndexed { idx, r -> r.id to idx }.toMap()
                    regions = sorted.mapIndexed { idx, r -> r.withId(idx) }
                    translations = translations.mapNotNull { tr ->
                        idMap[tr.regionId]?.let { newId -> tr.copy(regionId = newId) }
                    }
                    currentSelectedId = regions.firstOrNull()?.id
                    appliedLabels += "✓ #70 Xếp thứ tự đọc"
                }

                EditorTool.MATCH_PREV_SIZE -> {
                    val id = ids.firstOrNull() ?: return
                    val idx = regions.indexOfFirst { it.id == id }
                    val prev = regions.getOrNull(idx - 1) ?: regions.firstOrNull { it.id != id } ?: return
                    val cur = regions[idx]
                    regions = regions.map { if (it.id == id) TextEditOperations.matchSizeOf(cur, prev, page.width, page.height) else it }
                    appliedLabels += "✓ #61 Khớp cỡ khung trước"
                }
                EditorTool.SNAP_CENTER_TO_PREV -> {
                    val id = ids.firstOrNull() ?: return
                    val idx = regions.indexOfFirst { it.id == id }
                    val prev = regions.getOrNull(idx - 1) ?: regions.firstOrNull { it.id != id } ?: return
                    val cur = regions[idx]
                    regions = regions.map { if (it.id == id) TextEditOperations.snapCenterXTo(cur, prev, page.width, page.height) else it }
                    appliedLabels += "✓ #62 Thẳng tâm khung trước"
                }

                EditorTool.CASE_UPPER -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.toUpperCase(translationOf(id))) }
                    appliedLabels += "✓ #14 IN HOA"
                }
                EditorTool.CASE_LOWER -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.toLowerCase(translationOf(id))) }
                    appliedLabels += "✓ #15 chữ thường"
                }
                EditorTool.CASE_SENTENCE -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.toSentenceCase(translationOf(id))) }
                    appliedLabels += "✓ #16 Hoa đầu câu"
                }
                EditorTool.CASE_TITLE -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.toTitleCase(translationOf(id))) }
                    appliedLabels += "✓ #71 Hoa đầu từ"
                }
                EditorTool.CLEAN_PUNCTUATION -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.cleanManhwaPunctuation(translationOf(id))) }
                    appliedLabels += "✓ #18 Chuẩn hóa dấu"
                }
                EditorTool.INSERT_DASH_DIALOGUE -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.insertDialogueDash(translationOf(id))) }
                    appliedLabels += "✓ #72 Gạch thoại"
                }
                EditorTool.SWAP_COMMA_DOT -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.cycleEndingPunctuation(translationOf(id))) }
                    appliedLabels += "✓ #73 Đổi dấu cuối"
                }
                EditorTool.WRAP_BALANCED_2_LINES -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.wrapBalancedLines(translationOf(id), 2)) }
                    updateOverrideForIds(ids) { it.copy(autoWrap = false) }
                    appliedLabels += "✓ #74 Chia 2 dòng"
                }
                EditorTool.WRAP_BALANCED_3_LINES -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.wrapBalancedLines(translationOf(id), 3)) }
                    updateOverrideForIds(ids) { it.copy(autoWrap = false) }
                    appliedLabels += "✓ #75 Chia 3 dòng"
                }
                EditorTool.JOIN_SINGLE_LINE -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.joinSingleLine(translationOf(id))) }
                    updateOverrideForIds(ids) { it.copy(autoWrap = true) }
                    appliedLabels += "✓ #76 Gộp 1 dòng"
                }
                EditorTool.STRIP_EXTRA_SPACES -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.stripExtraSpaces(translationOf(id))) }
                    appliedLabels += "✓ #77 Dọn khoảng trống"
                }
                EditorTool.ADD_BRACKETS_THOUGHT -> {
                    ids.forEach { id -> upsertText(id, TextEditOperations.wrapWithBrackets(translationOf(id), "(", ")")) }
                    appliedLabels += "✓ #78 Bọc ngoặc"
                }
                EditorTool.AUTO_WRAP -> {
                    updateOverrideForIds(ids) { it.copy(autoWrap = !it.autoWrap) }
                    appliedLabels += "✓ #17 Ngắt dòng"
                }
                EditorTool.RESTORE_SOURCE_TEXT -> {
                    ids.forEach { id ->
                        regions.firstOrNull { it.id == id }?.let { r -> upsertText(id, r.text) }
                    }
                    appliedLabels += "✓ #13 Text gốc"
                }

                EditorTool.AUTO_CLEAN_PAGE_TEXT -> {
                    translations = translations.map { tr ->
                        tr.copy(translatedText = TextEditOperations.cleanManhwaPunctuation(tr.translatedText), status = TranslationStatus.EDITED)
                    }
                    appliedLabels += "✓ #138 Dọn dấu cả trang"
                }
                EditorTool.ALL_CAPS_PAGE -> {
                    translations = translations.map { tr ->
                        tr.copy(translatedText = TextEditOperations.toUpperCase(tr.translatedText), status = TranslationStatus.EDITED)
                    }
                    appliedLabels += "✓ #139 IN HOA cả trang"
                }
                EditorTool.SENTENCE_CASE_PAGE -> {
                    translations = translations.map { tr ->
                        tr.copy(translatedText = TextEditOperations.toSentenceCase(tr.translatedText), status = TranslationStatus.EDITED)
                    }
                    appliedLabels += "✓ #140 Hoa đầu câu cả trang"
                }
                EditorTool.RESET_ALL_ROTATIONS -> {
                    regions = regions.map { r ->
                        if (r.styleOverride?.locked == true) r else r.copy(rotationDegrees = 0f, uprightWidthPx = 0, uprightHeightPx = 0)
                    }
                    appliedLabels += "✓ #141 Góc 0° cả trang"
                }
                EditorTool.REFLOW_ALL_BOXES -> {
                    updateOverrideForIds(regions.map { it.id }) { it.copy(autoWrap = true, fontSizePx = null) }
                    appliedLabels += "✓ #142 Cân dòng cả trang"
                }

                EditorTool.AUTO_FIT_SIZE -> {
                    updateOverrideForIds(ids) { it.copy(fontSizePx = null) }
                    appliedLabels += "✓ #22 Tự co giãn"
                }
                EditorTool.FONT_SIZE_STEP_UP, EditorTool.FONT_SIZE_STEP_DOWN -> {
                    val delta = if (tool == EditorTool.FONT_SIZE_STEP_UP) 2f else -2f
                    updateOverrideForIds(ids) { ov ->
                        val base = ov.fontSizePx ?: 24f
                        ov.copy(fontSizePx = (base + delta).coerceIn(8f, 120f))
                    }
                    appliedLabels += "✓ #${tool.number} ${tool.shortLabel}"
                }
                EditorTool.BOLD -> {
                    updateOverrideForIds(ids) { ov ->
                        val nextW = if ((ov.fontWeight ?: FontWeightLevel.BOLD).androidWeight >= FontWeightLevel.BOLD.androidWeight) {
                            FontWeightLevel.REGULAR
                        } else FontWeightLevel.BOLD
                        ov.copy(fontWeight = nextW)
                    }
                    appliedLabels += "✓ #23 Đậm"
                }
                EditorTool.ITALIC -> {
                    updateOverrideForIds(ids) { ov -> ov.copy(italic = !(ov.italic ?: false)) }
                    appliedLabels += "✓ #24 Nghiêng"
                }
                EditorTool.ALIGN_LEFT -> {
                    updateOverrideForIds(ids) { it.copy(alignment = TextAlignment.LEFT) }
                    appliedLabels += "✓ #25 Căn trái"
                }
                EditorTool.ALIGN_CENTER -> {
                    updateOverrideForIds(ids) { it.copy(alignment = TextAlignment.CENTER) }
                    appliedLabels += "✓ #26 Căn giữa"
                }
                EditorTool.ALIGN_RIGHT -> {
                    updateOverrideForIds(ids) { it.copy(alignment = TextAlignment.RIGHT) }
                    appliedLabels += "✓ #27 Căn phải"
                }
                EditorTool.AUTO_CONTRAST -> {
                    updateOverrideForIds(ids) { it.copy(autoContrast = !(it.autoContrast ?: true)) }
                    appliedLabels += "✓ #38 Tương phản tự động"
                }
                EditorTool.PRESET_BLACK_ON_WHITE -> {
                    updateOverrideForIds(ids) {
                        it.copy(textColorArgb = 0xFF101010.toInt(), strokeColorArgb = 0xFFFFFFFF.toInt(), strokeWidthFactor = 0.09f, autoContrast = false)
                    }
                    appliedLabels += "✓ #90 Đen/Trắng"
                }
                EditorTool.PRESET_WHITE_ON_BLACK -> {
                    updateOverrideForIds(ids) {
                        it.copy(textColorArgb = 0xFFFFFFFF.toInt(), strokeColorArgb = 0xFF101010.toInt(), strokeWidthFactor = 0.11f, autoContrast = false)
                    }
                    appliedLabels += "✓ #91 Trắng/Đen"
                }
                EditorTool.PRESET_RED_SHOUT -> {
                    updateOverrideForIds(ids) {
                        it.copy(textColorArgb = 0xFFDC2626.toInt(), strokeColorArgb = 0xFFFFFFFF.toInt(), strokeWidthFactor = 0.13f, shadowEnabled = true, autoContrast = false)
                    }
                    appliedLabels += "✓ #92 Đỏ/Trắng"
                }
                EditorTool.PRESET_GOLD_SYSTEM -> {
                    updateOverrideForIds(ids) {
                        it.copy(textColorArgb = 0xFFFACC15.toInt(), strokeColorArgb = 0xFF101010.toInt(), strokeWidthFactor = 0.11f, shadowEnabled = true, autoContrast = false)
                    }
                    appliedLabels += "✓ #93 Vàng/Đen"
                }
                EditorTool.SWAP_TEXT_STROKE_COLOR -> {
                    updateOverrideForIds(ids) { ov ->
                        val t = ov.textColorArgb ?: 0xFF101010.toInt()
                        val s = ov.strokeColorArgb ?: 0xFFFFFFFF.toInt()
                        ov.copy(textColorArgb = s, strokeColorArgb = t, autoContrast = false)
                    }
                    appliedLabels += "✓ #94 Đảo màu"
                }
                EditorTool.NO_STROKE_QUICK -> {
                    updateOverrideForIds(ids) { it.copy(strokeWidthFactor = 0f) }
                    appliedLabels += "✓ #95 Tắt viền"
                }
                EditorTool.THICK_STROKE_QUICK -> {
                    updateOverrideForIds(ids) { it.copy(strokeWidthFactor = 0.16f) }
                    appliedLabels += "✓ #96 Viền dày"
                }
                EditorTool.RESET_REGION_STYLE -> {
                    val set = ids.toSet()
                    regions = regions.map { if (it.id in set && it.styleOverride?.locked != true) it.copy(styleOverride = null) else it }
                    appliedLabels += "✓ #99 Reset Style"
                }

                EditorTool.PRESET_FONT_DIALOGUE -> {
                    updateOverrideForIds(ids) {
                        it.copy(fontFamily = FontFamilyKind.SANS, fontWeight = FontWeightLevel.BOLD, italic = false, alignment = TextAlignment.CENTER, opacity = 1f, strokeWidthFactor = 0.09f)
                    }
                    appliedLabels += "✓ #85 Kiểu Thoại"
                }
                EditorTool.PRESET_FONT_SHOUT -> {
                    updateOverrideForIds(ids) {
                        it.copy(fontFamily = FontFamilyKind.CONDENSED, fontWeight = FontWeightLevel.BLACK, alignment = TextAlignment.CENTER, strokeWidthFactor = 0.14f, shadowEnabled = true)
                    }
                    ids.forEach { id -> upsertText(id, TextEditOperations.toUpperCase(translationOf(id))) }
                    appliedLabels += "✓ #86 Kiểu Hét"
                }
                EditorTool.PRESET_FONT_THOUGHT, EditorTool.WHISPER_STYLE_PRESET -> {
                    val alpha = if (tool == EditorTool.WHISPER_STYLE_PRESET) 0.72f else 0.86f
                    updateOverrideForIds(ids) {
                        it.copy(italic = true, fontWeight = FontWeightLevel.REGULAR, opacity = alpha, shadowEnabled = false)
                    }
                    appliedLabels += "✓ #${tool.number} ${tool.shortLabel}"
                }
                EditorTool.PRESET_FONT_NARRATION, EditorTool.NARRATOR_BOX_PRESET -> {
                    updateOverrideForIds(ids) {
                        it.copy(fontFamily = FontFamilyKind.SERIF, fontWeight = FontWeightLevel.MEDIUM, italic = false, backgroundColorArgb = 0xF2FFFFFF.toInt(), plateShape = PlateShape.RECTANGLE, platePaddingPx = 10f, textColorArgb = 0xFF101010.toInt(), autoContrast = false)
                    }
                    appliedLabels += "✓ #${tool.number} Dẫn chuyện"
                }
                EditorTool.SFX_STYLE_PRESET -> {
                    val targetSet = ids.toSet()
                    regions = regions.map { r ->
                        if (r.id in targetSet && r.styleOverride?.locked != true) {
                            val ov = (r.styleOverride ?: RegionStyleOverride.Empty).copy(
                                fontFamily = FontFamilyKind.CONDENSED,
                                fontWeight = FontWeightLevel.BLACK,
                                strokeWidthFactor = 0.16f,
                                shadowEnabled = true,
                                shadowSpreadPx = 6f,
                            )
                            r.copy(rotationDegrees = -10f, styleOverride = ov)
                        } else r
                    }
                    appliedLabels += "✓ #133 Preset SFX"
                }
                EditorTool.SYSTEM_WINDOW_PRESET -> {
                    updateOverrideForIds(ids) {
                        it.copy(fontFamily = FontFamilyKind.MONOSPACE, fontWeight = FontWeightLevel.BOLD, textColorArgb = 0xFF38BDF8.toInt(), strokeColorArgb = 0xFF0F172A.toInt(), strokeWidthFactor = 0.12f, backgroundColorArgb = 0xE60F172A.toInt(), plateShape = PlateShape.RECTANGLE, platePaddingPx = 10f, shadowEnabled = true, autoContrast = false)
                    }
                    appliedLabels += "✓ #135 Preset Hệ thống"
                }
                EditorTool.FLASHBACK_TEXT_PRESET -> {
                    updateOverrideForIds(ids) {
                        it.copy(fontFamily = FontFamilyKind.SERIF, italic = true, textColorArgb = 0xFFFFFFFF.toInt(), strokeColorArgb = 0xFF1E1E24.toInt(), strokeWidthFactor = 0.12f, autoContrast = false)
                    }
                    appliedLabels += "✓ #136 Preset Hồi tưởng"
                }

                EditorTool.APPLY_STYLE_ALL -> {
                    val srcId = currentSelectedId ?: regions.firstOrNull()?.id ?: return
                    val template = regions.firstOrNull { it.id == srcId }?.styleOverride ?: RegionStyleOverride.Empty
                    updateOverrideForIds(regions.map { it.id }) { template.copy(locked = it.locked, hidden = it.hidden) }
                    appliedLabels += "✓ #50 Đồng bộ Style cả trang"
                }

                EditorTool.BRIGHTNESS_UP -> { applyFxRect(ImageFxKind.BRIGHTNESS_UP, ids.firstOrNull()?.let { id -> regions.firstOrNull { it.id == id }?.box }); appliedLabels += "✓ #111 Sáng +" }
                EditorTool.BRIGHTNESS_DOWN -> { applyFxRect(ImageFxKind.BRIGHTNESS_DOWN, ids.firstOrNull()?.let { id -> regions.firstOrNull { it.id == id }?.box }); appliedLabels += "✓ #112 Sáng -" }
                EditorTool.CONTRAST_BOOST -> { applyFxRect(ImageFxKind.CONTRAST, ids.firstOrNull()?.let { id -> regions.firstOrNull { it.id == id }?.box }); appliedLabels += "✓ #113 Tương phản" }
                EditorTool.SHARPEN_CLEAN -> { applyFxRect(ImageFxKind.SHARPEN, ids.firstOrNull()?.let { id -> regions.firstOrNull { it.id == id }?.box }); appliedLabels += "✓ #114 Sắc nét" }
                EditorTool.DENOISE_CLEAN -> { applyFxRect(ImageFxKind.DENOISE, ids.firstOrNull()?.let { id -> regions.firstOrNull { it.id == id }?.box }); appliedLabels += "✓ #115 Khử nhiễu" }
                EditorTool.WHITES_LEVEL_CLEAN -> { applyFxRect(ImageFxKind.WHITEN_PAPER, ids.firstOrNull()?.let { id -> regions.firstOrNull { it.id == id }?.box }); appliedLabels += "✓ #116 Trắng giấy" }
                EditorTool.GRAYSCALE_PAGE -> { applyFxRect(ImageFxKind.GRAYSCALE, null); appliedLabels += "✓ #117 Trắng-Đen" }
                EditorTool.SEPIA_FLASHBACK -> { applyFxRect(ImageFxKind.SEPIA, null); appliedLabels += "✓ #118 Sepia" }
                EditorTool.INVERT_RECT_COLORS -> { applyFxRect(ImageFxKind.INVERT, ids.firstOrNull()?.let { id -> regions.firstOrNull { it.id == id }?.box }); appliedLabels += "✓ #119 Đảo màu" }
                EditorTool.REVERT_CLEANED_ALL -> {
                    val img = cleaned ?: return
                    val backup = source ?: initialCleanedBackup ?: return
                    ensurePixelSnapshot()
                    expandDirty(CanvasRetouch.restoreRectFromSource(img, backup, RectI(0, 0, img.width, img.height), 0)?.rect)
                    appliedLabels += "✓ #120 Khôi phục nền 100%"
                }

                EditorTool.ZOOM_IN -> { zoomActions += "IN"; appliedLabels += "✓ Phóng to" }
                EditorTool.ZOOM_OUT -> { zoomActions += "OUT"; appliedLabels += "✓ Thu nhỏ" }
                EditorTool.ZOOM_100_PIXEL -> { zoomActions += "100"; appliedLabels += "✓ Zoom 100%" }
                EditorTool.ZOOM_200 -> { zoomActions += "200"; appliedLabels += "✓ Zoom 200%" }
                EditorTool.ZOOM_TO_SELECTED -> { zoomActions += "SELECTED"; appliedLabels += "✓ Zoom tới khung" }
                EditorTool.FIT_TO_SCREEN -> { zoomActions += "FIT"; appliedLabels += "✓ Vừa màn hình" }

                EditorTool.RETRANSLATE_AI -> retranslateRequests += (ids.takeIf { it.isNotEmpty() } to null)
                EditorTool.TRANSLATE_ALL_FAILED -> {
                    val missing = regions.filter { r ->
                        val tr = translations.firstOrNull { it.regionId == r.id }
                        r.styleOverride?.locked != true && (
                            tr == null ||
                                tr.translatedText.isBlank() ||
                                tr.status == TranslationStatus.FAILED ||
                                tr.status == TranslationStatus.SKIPPED ||
                                tr.translatedText.trim().equals(r.text.trim(), ignoreCase = true)
                            )
                    }.map { it.id }
                    if (missing.isNotEmpty()) retranslateRequests += (missing to null)
                }
                EditorTool.RETRANSLATE_ALL_PAGE -> retranslateRequests += (regions.map { it.id } to null)

                EditorTool.TOGGLE_CANVAS_MAX -> { dockCollapsed = true; appliedLabels += "✓ Mở rộng Canvas" }
                EditorTool.TOGGLE_GRID_OVERLAY -> { showGrid = true; appliedLabels += "✓ Bật lưới" }
                EditorTool.TOGGLE_BOXES_OVERLAY -> { showBoxes = false; appliedLabels += "✓ Ẩn/Hiện khung" }

                EditorTool.SELECT_PREV_REGION -> {
                    if (regions.isNotEmpty()) {
                        val idx = regions.indexOfFirst { it.id == currentSelectedId }
                        selectOnly(regions[if (idx <= 0) regions.lastIndex else idx - 1].id)
                        appliedLabels += "✓ Chọn khung trước"
                    }
                }
                EditorTool.SELECT_NEXT_REGION -> {
                    if (regions.isNotEmpty()) {
                        val idx = regions.indexOfFirst { it.id == currentSelectedId }
                        selectOnly(regions[(idx + 1) % regions.size].id)
                        appliedLabels += "✓ Chọn khung kế"
                    }
                }

                EditorTool.AUTO_REDRAW_STROKES -> {
                    val img = cleaned
                    val src = source
                    if (img != null && src != null) {
                        ensurePixelSnapshot()
                        val area = ids
                            .mapNotNull { id -> regions.firstOrNull { it.id == id }?.box }
                            .reduceOrNull { a, b -> a.union(b) }
                        val patch = InkRedraw.redrawErasedStrokes(img, src, area)
                        expandDirty(patch?.rect)
                        appliedLabels += if (patch != null) "✓ Vẽ lại nét bị xoá" else "• Không thấy nét nào bị xoá"
                    }
                }

                EditorTool.SELECT_ALL_REGIONS -> {
                    currentSelection = regions.map { it.id }
                    if (currentSelectedId == null || regions.none { it.id == currentSelectedId }) {
                        currentSelectedId = currentSelection.firstOrNull()
                    }
                    appliedLabels += "✓ Chọn tất cả ${regions.size} khung"
                }

                // The additive marquee is a reader mode, not page content: the assistant cannot know
                // whether it is currently on, so it only says where the switch lives.
                EditorTool.MARQUEE_ADDITIVE -> {
                    appliedLabels += "• #153 Cộng dồn vùng chọn nằm trong bảng công cụ"
                }

                // These open a canvas panel; they only change pixels once the reader drags on the page.
                EditorTool.CROP_TRANSFORM,
                EditorTool.ROTATE_CROP_LEFT,
                EditorTool.ROTATE_CROP_RIGHT,
                EditorTool.FLIP_CROP_HORIZONTAL,
                EditorTool.FLIP_CROP_VERTICAL,
                EditorTool.RESTORE_BRUSH_IN_SELECTION,
                EditorTool.CROP_REGION_FRAME,
                -> {
                    sideEffectTools += tool
                    appliedLabels += "• Chuyển công cụ #${tool.number} ${tool.shortLabel}"
                }

                EditorTool.COMPARE_ORIGINAL_TOGGLE,
                EditorTool.PEEK_CLEANED_ONLY,
                EditorTool.LOCK_PAN_SINGLE_FINGER,
                EditorTool.ADD_TRANSLATION_NOTE,
                EditorTool.EXPORT_CLEAN_NO_TEXT,
                EditorTool.EXPORT_PNG_HQ,
                EditorTool.SHARE_PAGE,
                EditorTool.PREV_PAGE,
                EditorTool.NEXT_PAGE,
                EditorTool.RE_OCR_SELECTED,
                -> sideEffectTools += tool

                else -> {
                    nextActiveTool = tool
                    appliedLabels += "✓ Bật #${tool.number} ${tool.shortLabel}"
                }
            }
        }

        for (action in plan.actions) {
            when (action) {
                is AiCommandAction.SelectRegion -> {
                    selectOnly(action.regionId?.takeIf { id -> regions.any { r -> r.id == id } })
                    appliedLabels += action.regionId?.let { "✓ Chọn #${it + 1}" } ?: "✓ Bỏ chọn khung"
                }
                is AiCommandAction.RunTool -> runSingleTool(action.tool, action.regionIds)
                is AiCommandAction.SetText -> {
                    if (regions.any { it.id == action.regionId }) {
                        upsertText(action.regionId, action.text)
                        currentSelectedId = action.regionId
                        appliedLabels += "✓ Sửa chữ #${action.regionId + 1}"
                    }
                }
                is AiCommandAction.SetStyle -> {
                    val targets = resolveTargets(action.regionIds, defaultAllIfNoSelection = true)
                    var changed = updateOverrideForIds(targets, respectLock = true) { ov ->
                        var next = ov
                        action.fontFamily?.let { next = next.copy(fontFamily = it) }
                        action.weight?.let { next = next.copy(fontWeight = it) }
                        action.italic?.let { next = next.copy(italic = it) }
                        if (action.autoFitSize) next = next.copy(fontSizePx = null)
                        else action.fontSizePx?.let { next = next.copy(fontSizePx = it.coerceIn(8f, 120f)) }
                        action.lineSpacing?.let { next = next.copy(lineSpacing = it.coerceIn(0.85f, 1.8f)) }
                        action.letterSpacing?.let { next = next.copy(letterSpacingEm = it.coerceIn(-0.1f, 0.25f)) }
                        action.alignment?.let { next = next.copy(alignment = it) }
                        action.textColorArgb?.let { next = next.copy(textColorArgb = it) }
                        action.strokeColorArgb?.let { next = next.copy(strokeColorArgb = it) }
                        action.strokeWidthFactor?.let { next = next.copy(strokeWidthFactor = it.coerceIn(0f, 0.25f)) }
                        action.shadowEnabled?.let { next = next.copy(shadowEnabled = it) }
                        action.shadowColorArgb?.let { next = next.copy(shadowColorArgb = it) }
                        action.shadowOffsetX?.let { next = next.copy(shadowOffsetX = it.coerceIn(-20f, 20f)) }
                        action.shadowOffsetY?.let { next = next.copy(shadowOffsetY = it.coerceIn(-20f, 20f)) }
                        action.shadowSpreadPx?.let { next = next.copy(shadowSpreadPx = it.coerceIn(0f, 16f)) }
                        action.opacity?.let { next = next.copy(opacity = it.coerceIn(0.15f, 1f)) }
                        if (action.clearPlateBg) next = next.copy(backgroundColorArgb = null)
                        else action.plateBgColorArgb?.let { next = next.copy(backgroundColorArgb = it) }
                        action.plateShape?.let { next = next.copy(plateShape = it) }
                        action.platePaddingPx?.let { next = next.copy(platePaddingPx = it.toFloat().coerceIn(2f, 32f)) }
                        action.autoContrast?.let { next = next.copy(autoContrast = it) }
                        action.autoWrap?.let { next = next.copy(autoWrap = it) }
                        action.hidden?.let { next = next.copy(hidden = it) }
                        action.locked?.let { next = next.copy(locked = it) }
                        action.zOrder?.let { next = next.copy(zOrder = it) }
                        next
                    }
                    action.rotationDeg?.let { deg ->
                        val clampedDeg = deg.coerceIn(-45f, 45f)
                        val tSet = targets.toSet()
                        regions = regions.map { r ->
                            if (r.id in tSet && r.styleOverride?.locked != true) {
                                changed = true
                                r.copy(rotationDegrees = clampedDeg)
                            } else r
                        }
                    }
                    if (changed) appliedLabels += "✓ Kiểu chữ & màu (${targets.size} khung)"
                }
                is AiCommandAction.MoveResize -> {
                    val targetId = action.regionId ?: currentSelectedId
                    val region = regions.firstOrNull { it.id == targetId }
                    if (region != null && region.styleOverride?.locked != true) {
                        var updated = region
                        if (action.expandPx != null && action.expandPx != 0) {
                            updated = TextEditOperations.expandOrShrinkRegion(updated, action.expandPx!!, page.width, page.height)
                        }
                        if (action.dx != 0 || action.dy != 0) {
                            updated = TextEditOperations.moveRegion(updated, action.dx, action.dy, page.width, page.height)
                        }
                        if (action.x != null || action.y != null || action.width != null || action.height != null) {
                            val nx = action.x ?: updated.box.left
                            val ny = action.y ?: updated.box.top
                            val nw = action.width ?: updated.box.width
                            val nh = action.height ?: updated.box.height
                            updated = TextEditOperations.resizeRegion(updated, RectI(nx, ny, nx + nw, ny + nh), page.width, page.height)
                        }
                        regions = regions.map { if (it.id == updated.id) updated else it }
                        appliedLabels += "✓ Vị trí/Cỡ #${updated.id + 1}"
                    }
                }
                is AiCommandAction.AddRegion -> {
                    val nextId = (regions.maxOfOrNull { it.id } ?: -1) + 1
                    val (newR, newTr) = TextEditOperations.addManualRegion(action.box, action.text, nextId, page.width, page.height)
                    regions = regions + newR
                    translations = translations + newTr
                    selectOnly(nextId)
                    appliedLabels += "✓ Thêm khung #${nextId + 1}"
                }
                is AiCommandAction.DeleteRegions -> {
                    val delIds = resolveTargets(action.regionIds, defaultAllIfNoSelection = false)
                        .filter { id -> regions.firstOrNull { it.id == id }?.styleOverride?.locked != true }
                        .toSet()
                    if (delIds.isNotEmpty()) {
                        regions = regions.filterNot { it.id in delIds }
                        translations = translations.filterNot { it.regionId in delIds }
                        currentSelection = currentSelection.filterNot { it in delIds }
                        if (currentSelectedId in delIds) currentSelectedId = currentSelection.firstOrNull() ?: regions.firstOrNull()?.id
                        appliedLabels += "✓ Xóa ${delIds.size} khung"
                    }
                }
                is AiCommandAction.MergeRegions -> {
                    val a = regions.firstOrNull { it.id == action.firstId }
                    val b = regions.firstOrNull { it.id == action.secondId }
                    if (a != null && b != null) {
                        val (merged, mergedTr) = TextEditOperations.mergeRegions(
                            a,
                            b,
                            translations.firstOrNull { it.regionId == a.id },
                            translations.firstOrNull { it.regionId == b.id },
                        )
                        regions = regions.filterNot { it.id == b.id }.map { if (it.id == a.id) merged else it }
                        translations = translations.filterNot { it.regionId == a.id || it.regionId == b.id } + mergedTr
                        selectOnly(merged.id)
                        appliedLabels += "✓ Gộp #${a.id + 1} + #${b.id + 1}"
                    }
                }
                is AiCommandAction.SplitRegion -> {
                    runSingleTool(EditorTool.SPLIT_REGION, listOf(action.regionId))
                }
                is AiCommandAction.RestoreOriginalRegions -> {
                    val img = cleaned
                    val src = source
                    if (img != null && src != null) {
                        ensurePixelSnapshot()
                        if (action.wholePage) {
                            expandDirty(CanvasRetouch.restoreRectFromSource(img, src, RectI(0, 0, img.width, img.height), 0)?.rect)
                            updateOverrideForIds(regions.map { it.id }, respectLock = false) { it.copy(hidden = true) }
                            appliedLabels += "✓ Khôi phục toàn trang về bản gốc"
                        } else {
                            val explicitOrSelected = action.regionIds?.takeIf { it.isNotEmpty() }
                                ?: currentSelectedId?.let(::listOf)
                                ?: selectedRegionId?.let(::listOf)
                                ?: emptyList()
                            for (id in explicitOrSelected) {
                                val r = regions.firstOrNull { it.id == id } ?: initialRegionMap[id] ?: continue
                                expandDirty(CanvasRetouch.restoreRectFromSource(img, src, r.box, paddingPx = action.paddingPx)?.rect)
                            }
                            updateOverrideForIds(explicitOrSelected, respectLock = false) { it.copy(hidden = true) }
                            if (explicitOrSelected.isNotEmpty()) appliedLabels += "✓ Khôi phục gốc ${explicitOrSelected.size} vùng"
                        }
                    }
                }
                is AiCommandAction.RetranslateRegions -> {
                    val targets = action.regionIds?.takeIf { it.isNotEmpty() }
                        ?: currentSelectedId?.let(::listOf)
                        ?: regions.map { it.id }
                    retranslateRequests += (targets to action.customInstruction)
                    appliedLabels += "↻ Gửi dịch lại ${targets.size} khung"
                }
                is AiCommandAction.FindReplace -> {
                    val res = TextEditOperations.findAndReplaceAll(translations, action.find, action.replace, action.ignoreCase)
                    translations = res.translations
                    appliedLabels += "✓ Thay \"${action.find}\" → \"${action.replace}\" (${res.replacedOccurrences} chỗ)"
                }
                is AiCommandAction.ApplyImageFx -> {
                    if (action.wholePage || (action.regionIds.isNullOrEmpty() && currentSelectedId == null)) {
                        applyFxRect(action.fx, null)
                        appliedLabels += "✓ Lọc ảnh toàn trang (${action.fx.name})"
                    } else {
                        val targets = resolveTargets(action.regionIds, defaultAllIfNoSelection = false)
                        for (id in targets) {
                            val box = regions.firstOrNull { it.id == id }?.box ?: continue
                            applyFxRect(action.fx, box)
                        }
                        if (targets.isNotEmpty()) appliedLabels += "✓ Lọc ảnh ${targets.size} vùng"
                    }
                }
                is AiCommandAction.DrawRetouchShape -> {
                    val img = cleaned
                    if (img != null) {
                        ensurePixelSnapshot()
                        val fill = action.fillArgb ?: Colors.opaque(255, 255, 255)
                        val border = action.borderArgb ?: Colors.opaque(16, 16, 20)
                        val patch = when (action.shape) {
                            RetouchShapeKind.FILL_RECT -> CanvasRetouch.fillRect(img, action.box, action.fillArgb)
                            RetouchShapeKind.RECT_BOX -> CanvasRetouch.drawBoxClean(img, action.box, rounded = false, fill, border, action.borderWidthPx.toInt())
                            RetouchShapeKind.ROUNDED_BOX -> CanvasRetouch.drawBoxClean(img, action.box, rounded = true, fill, border, action.borderWidthPx.toInt())
                            RetouchShapeKind.OVAL_BUBBLE -> CanvasRetouch.drawSpeechBubble(img, action.box, fill, border, action.borderWidthPx)
                        }
                        expandDirty(patch?.rect)
                        appliedLabels += "✓ Vẽ ${action.shape.name}"
                    }
                }
                is AiCommandAction.ApplyPronouns -> {
                    val targets = if (action.wholePage || currentSelectedId == null) {
                        regions.map { it.id }
                    } else {
                        listOf(currentSelectedId!!)
                    }
                    targets.forEach { id ->
                        upsertText(id, TextEditOperations.applyPronounPairs(translationOf(id), action.pairs))
                    }
                    appliedLabels += "✓ Đổi xưng hô (${targets.size} khung)"
                }
                is AiCommandAction.UpdateEditorOption -> {
                    action.comicStyle?.let { updatedComicStyle = it; appliedLabels += "✓ Style ${it.shortLabel}" }
                    action.showBoxes?.let { showBoxes = it }
                    action.showGrid?.let { showGrid = it }
                    action.dockCollapsed?.let { dockCollapsed = it }
                    action.activeTool?.let { nextActiveTool = it }
                }
                is AiCommandAction.Zoom -> {
                    zoomActions += action.action.uppercase()
                    appliedLabels += "✓ Zoom ${action.action}"
                }
                is AiCommandAction.HistoryStep -> {
                    historySteps += (action.redo to action.steps)
                }
            }
        }

        currentSelection = currentSelection.filter { id -> regions.any { it.id == id } }.distinct()
        if (currentSelectedId == null || regions.none { it.id == currentSelectedId }) {
            currentSelectedId = currentSelection.firstOrNull() ?: regions.firstOrNull()?.id
        }

        val finalPatch = if (cleaned != null && cleanedSnapshotBefore != null && dirtyRect != null && !dirtyRect!!.isEmpty) {
            buildImagePatch(cleanedSnapshotBefore!!, cleaned, dirtyRect!!)
        } else null

        val pageChanged = regions != page.regions || translations != page.translations || finalPatch != null
        val pageAfter = if (pageChanged) {
            page.copy(regions = regions, translations = translations, edited = true)
        } else page

        return AiBatchExecutionResult(
            pageBefore = page,
            pageAfter = pageAfter,
            pageChanged = pageChanged,
            imagePatch = finalPatch,
            selectedRegionId = currentSelectedId,
            selectedRegionIds = currentSelection,
            appliedLabels = appliedLabels.distinct(),
            zoomActions = zoomActions,
            historySteps = historySteps,
            sideEffectTools = sideEffectTools.distinct(),
            retranslateRequests = retranslateRequests,
            updatedComicStyle = updatedComicStyle,
            showBoxes = showBoxes,
            showGrid = showGrid,
            dockCollapsed = dockCollapsed,
            activeTool = nextActiveTool,
        )
    }

    private fun buildImagePatch(beforeImg: ArgbImage, afterImg: ArgbImage, rect: RectI): ImagePatch? {
        val clamped = rect.clamped(afterImg.width, afterImg.height) ?: return null
        if (clamped.isEmpty) return null
        val w = clamped.width
        val h = clamped.height
        val beforePx = IntArray(w * h)
        val afterPx = IntArray(w * h)
        for (y in 0 until h) {
            val iy = clamped.top + y
            for (x in 0 until w) {
                val ix = clamped.left + x
                beforePx[y * w + x] = beforeImg.get(ix, iy)
                afterPx[y * w + x] = afterImg.get(ix, iy)
            }
        }
        return ImagePatch(clamped, beforePx, afterPx)
    }
}
