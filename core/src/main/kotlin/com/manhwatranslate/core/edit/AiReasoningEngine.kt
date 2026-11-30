package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import kotlin.math.max
import kotlin.math.min

data class PageDiagnosticReport(
    val totalRegions: Int,
    val translatedCount: Int,
    val untranslatedIds: List<Int>,
    val emptyGarbageIds: List<Int>,
    val punctuationDefectIds: List<Int>,
    val overflowRiskIds: List<Int>,
    val outOfBoundsIds: List<Int>,
    val overlappingPairs: List<Pair<Int, Int>>,
    val lockedIds: List<Int>,
    val hiddenIds: List<Int>,
    val sfxIds: List<Int>,
) {
    val totalDefectCount: Int
        get() = untranslatedIds.size + emptyGarbageIds.size + punctuationDefectIds.size +
            overflowRiskIds.size + outOfBoundsIds.size + overlappingPairs.size

    fun toPromptSummary(): String {
        val sb = StringBuilder()
        sb.append("Kiểm tra trang (${totalRegions} khung, đã dịch $translatedCount): ")
        val issues = buildList {
            if (untranslatedIds.isNotEmpty()) add("chưa dịch id=${untranslatedIds.joinToString(",")}")
            if (emptyGarbageIds.isNotEmpty()) add("khung rỗng id=${emptyGarbageIds.joinToString(",")}")
            if (punctuationDefectIds.isNotEmpty()) add("lỗi dấu câu id=${punctuationDefectIds.joinToString(",")}")
            if (overflowRiskIds.isNotEmpty()) add("có nguy cơ tràn chữ id=${overflowRiskIds.joinToString(",")}")
            if (outOfBoundsIds.isNotEmpty()) add("lệch mép trang id=${outOfBoundsIds.joinToString(",")}")
            if (overlappingPairs.isNotEmpty()) add("chồng chéo ${overlappingPairs.joinToString(",") { "${it.first}&${it.second}" }}")
            if (lockedIds.isNotEmpty()) add("đang khóa id=${lockedIds.joinToString(",")}")
            if (hiddenIds.isNotEmpty()) add("đang ẩn id=${hiddenIds.joinToString(",")}")
        }
        sb.append(if (issues.isEmpty()) "Không phát hiện lỗi bố cục/dấu câu rõ rệt." else issues.joinToString("; "))
        return sb.toString()
    }

    fun toDetailedChecklist(): List<String> = buildList {
        add("Tổng khung: $totalRegions · Đã dịch: $translatedCount · SFX/nghiêng: ${sfxIds.size}")
        if (untranslatedIds.isNotEmpty()) add("⚠ ${untranslatedIds.size} khung còn sót/chưa dịch (${untranslatedIds.joinToString { "#${it + 1}" }})")
        if (emptyGarbageIds.isNotEmpty()) add("⚠ ${emptyGarbageIds.size} khung rác trống (${emptyGarbageIds.joinToString { "#${it + 1}" }})")
        if (punctuationDefectIds.isNotEmpty()) add("⚠ ${punctuationDefectIds.size} khung cần chuẩn hóa dấu câu (${punctuationDefectIds.joinToString { "#${it + 1}" }})")
        if (overflowRiskIds.isNotEmpty()) add("⚠ ${overflowRiskIds.size} khung thoại quá dài so với bóng (${overflowRiskIds.joinToString { "#${it + 1}" }})")
        if (outOfBoundsIds.isNotEmpty()) add("⚠ ${outOfBoundsIds.size} khung vượt biên trang (${outOfBoundsIds.joinToString { "#${it + 1}" }})")
        if (overlappingPairs.isNotEmpty()) add("⚠ ${overlappingPairs.size} cặp khung đè nhau (${overlappingPairs.joinToString { "#${it.first + 1}&${it.second + 1}" }})")
        if (lockedIds.isNotEmpty()) add("🔒 Đang khóa: ${lockedIds.joinToString { "#${it + 1}" }}")
        if (hiddenIds.isNotEmpty()) add("👁 Đang ẩn: ${hiddenIds.joinToString { "#${it + 1}" }}")
        if (totalDefectCount == 0) add("✓ Không phát hiện lỗi hình học, dấu câu hay khung sót.")
    }
}

data class PostVerificationResult(
    val verifiedOk: Boolean,
    val changesSummary: List<String>,
    val remainingWarnings: List<String>,
    val needsFollowUpRefinement: Boolean,
    val followUpHint: String,
    val verifiedBadges: List<String>,
) {
    fun formatAuditBlock(): String = buildString {
        if (changesSummary.isNotEmpty()) {
            appendLine("🔎 Kiểm chứng sau thực thi:")
            changesSummary.forEach { appendLine("  • $it") }
        }
        if (remainingWarnings.isNotEmpty()) {
            appendLine("⚠️ Lưu ý kiểm chứng:")
            remainingWarnings.forEach { appendLine("  • $it") }
        }
        if (changesSummary.isEmpty() && remainingWarnings.isEmpty()) {
            append("🔎 Kiểm chứng: Trạng thái trang không thay đổi.")
        }
    }.trim()
}

object CanvasPageInspector {

    fun inspect(snapshot: AiPageSnapshot): PageDiagnosticReport {
        val untranslated = mutableListOf<Int>()
        val emptyGarbage = mutableListOf<Int>()
        val punctuationDefects = mutableListOf<Int>()
        val overflowRisk = mutableListOf<Int>()
        val outOfBounds = mutableListOf<Int>()
        val locked = mutableListOf<Int>()
        val hidden = mutableListOf<Int>()
        val sfx = mutableListOf<Int>()
        var translatedCount = 0

        for (r in snapshot.regions) {
            if (r.locked) locked += r.id
            if (r.hidden) hidden += r.id
            if (r.isSfx) sfx += r.id

            if (r.originalText.isBlank() && r.translatedText.isBlank()) {
                emptyGarbage += r.id
                continue
            }
            if (r.originalText.isNotBlank() && r.translatedText.isBlank()) {
                untranslated += r.id
            } else if (r.translatedText.isNotBlank()) {
                translatedCount++
            }

            if (r.translatedText.isNotBlank()) {
                val fixed = TextEditOperations.cleanManhwaPunctuation(r.translatedText)
                if (fixed != r.translatedText.trim()) {
                    punctuationDefects += r.id
                }
                val approxFont = r.fontSizePx ?: 20f
                val charW = approxFont * 0.56f
                val lineH = approxFont * 1.2f
                val cols = (r.box.width / charW).coerceAtLeast(3f)
                val rows = (r.box.height / lineH).coerceAtLeast(1f)
                val capacity = cols * rows
                if (r.translatedText.length > capacity * 1.25f && r.translatedText.length > 24) {
                    overflowRisk += r.id
                }
            }

            if (r.box.left < 0 || r.box.top < 0 || r.box.right > snapshot.pageWidth || r.box.bottom > snapshot.pageHeight) {
                outOfBounds += r.id
            }
        }

        val visible = snapshot.regions.filterNot { it.hidden }
        val overlaps = mutableListOf<Pair<Int, Int>>()
        for (i in visible.indices) {
            for (j in i + 1 until visible.size) {
                val a = visible[i]
                val b = visible[j]
                val inter = a.box.intersection(b.box)?.area ?: 0L
                val minArea = min(a.box.area, b.box.area).coerceAtLeast(1L)
                if (inter.toFloat() / minArea.toFloat() > 0.28f) {
                    overlaps += (a.id to b.id)
                }
            }
        }

        return PageDiagnosticReport(
            totalRegions = snapshot.regions.size,
            translatedCount = translatedCount,
            untranslatedIds = untranslated,
            emptyGarbageIds = emptyGarbage,
            punctuationDefectIds = punctuationDefects,
            overflowRiskIds = overflowRisk,
            outOfBoundsIds = outOfBounds,
            overlappingPairs = overlaps,
            lockedIds = locked,
            hiddenIds = hidden,
            sfxIds = sfx,
        )
    }
}

object CanvasPostVerifier {

    fun verify(
        before: AiPageSnapshot,
        after: AiPageSnapshot,
        userCommand: String,
        plannedActions: List<AiCommandAction>,
        appliedLabels: List<String>,
        pixelsModified: Boolean,
    ): PostVerificationResult {
        val beforeMap = before.regions.associateBy { it.id }
        val afterMap = after.regions.associateBy { it.id }
        val afterDiag = CanvasPageInspector.inspect(after)

        val deleted = beforeMap.keys - afterMap.keys
        val added = afterMap.keys - beforeMap.keys
        val textChanged = mutableListOf<Int>()
        val geometryChanged = mutableListOf<Int>()
        val hiddenChanged = mutableListOf<Int>()
        val lockedChanged = mutableListOf<Int>()

        for ((id, b) in beforeMap) {
            val a = afterMap[id] ?: continue
            if (a.translatedText != b.translatedText) textChanged += id
            if (a.box != b.box || a.rotationDeg != b.rotationDeg) geometryChanged += id
            if (a.hidden != b.hidden) hiddenChanged += id
            if (a.locked != b.locked) lockedChanged += id
        }

        val changesSummary = buildList {
            if (deleted.isNotEmpty()) add("Đã xóa ${deleted.size} khung (${deleted.joinToString { "#${it + 1}" }})")
            if (added.isNotEmpty()) add("Đã thêm ${added.size} khung (${added.joinToString { "#${it + 1}" }})")
            if (textChanged.isNotEmpty()) add("Đã cập nhật chữ ở ${textChanged.size} khung (${textChanged.joinToString { "#${it + 1}" }})")
            if (geometryChanged.isNotEmpty()) add("Đã chỉnh vị trí/cỡ/góc ${geometryChanged.size} khung (${geometryChanged.joinToString { "#${it + 1}" }})")
            if (hiddenChanged.isNotEmpty()) add("Đã ẩn/hiện ${hiddenChanged.size} khung (${hiddenChanged.joinToString { "#${it + 1}" }})")
            if (lockedChanged.isNotEmpty()) add("Đã thay đổi trạng thái khóa ${lockedChanged.size} khung")
            if (pixelsModified) add("Đã xác minh pixel ảnh nền thay đổi thực tế")
            if (isEmpty() && appliedLabels.isNotEmpty()) add("Đã áp dụng: ${appliedLabels.joinToString(", ")}")
        }

        val warnings = mutableListOf<String>()
        var needsFollowUp = false
        var followUpHint = ""

        val requestedRestore = plannedActions.any {
            it is AiCommandAction.RestoreOriginalRegions ||
                (it is AiCommandAction.RunTool && (it.tool == EditorTool.RESTORE_REGION_ORIGINAL || it.tool == EditorTool.REVERT_CLEANED_ALL))
        }
        if (requestedRestore && !pixelsModified) {
            warnings += "Không thấy pixel ảnh gốc được ghi lại (kiểm tra xem đã chọn vùng hợp lệ hoặc có ảnh gốc chưa)."
        }

        val blockedByLock = plannedActions.filterIsInstance<AiCommandAction.DeleteRegions>()
            .flatMap { it.regionIds.orEmpty() }
            .filter { beforeMap[it]?.locked == true && it in afterMap }
        if (blockedByLock.isNotEmpty()) {
            warnings += "Khung ${blockedByLock.joinToString { "#${it + 1}" }} bị khóa nên chưa được sửa/xóa."
        }

        if (afterDiag.outOfBoundsIds.isNotEmpty()) {
            warnings += "Còn ${afterDiag.outOfBoundsIds.size} khung vượt mép trang (${afterDiag.outOfBoundsIds.joinToString { "#${it + 1}" }})."
        }
        if (afterDiag.overflowRiskIds.isNotEmpty() &&
            (userCommand.contains("tối ưu", true) || userCommand.contains("làm đẹp", true) || userCommand.contains("cân", true))
        ) {
            warnings += "Còn ${afterDiag.overflowRiskIds.size} khung thoại khá dài (${afterDiag.overflowRiskIds.joinToString { "#${it + 1}" }})."
            needsFollowUp = true
            followUpHint = "Các khung ${afterDiag.overflowRiskIds.joinToString { "id=$it" }} vẫn có nguy cơ chật chữ; có thể tự co giãn fontSizePx hoặc chia 2 dòng (#74) / mở rộng hộp nhẹ."
        }
        if (afterDiag.emptyGarbageIds.isNotEmpty() &&
            (userCommand.contains("kiểm tra", true) || userCommand.contains("lỗi", true) || userCommand.contains("tối ưu", true))
        ) {
            needsFollowUp = true
            followUpHint = listOf(followUpHint, "Vẫn còn ${afterDiag.emptyGarbageIds.size} khung trống rỗng (chạy tool #67 DELETE_EMPTY_REGIONS).")
                .filter { it.isNotBlank() }.joinToString(" ")
        }

        val verifiedOk = warnings.isEmpty() && (plannedActions.isEmpty() || changesSummary.isNotEmpty())
        val badges = buildList {
            if (verifiedOk && plannedActions.isNotEmpty()) add("✓ Đã kiểm chứng kết quả")
            else if (warnings.isNotEmpty()) add("⚠ Cần chú ý (${warnings.size})")
            if (afterDiag.totalDefectCount == 0 && after.regions.isNotEmpty()) add("✓ Trang sạch lỗi")
        }

        return PostVerificationResult(
            verifiedOk = verifiedOk,
            changesSummary = changesSummary,
            remainingWarnings = warnings,
            needsFollowUpRefinement = needsFollowUp,
            followUpHint = followUpHint,
            verifiedBadges = badges,
        )
    }
}
