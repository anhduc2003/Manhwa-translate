package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.TextAlignment
import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.PlateShape
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import java.util.Locale

data class AiRegionSnapshot(
    val id: Int,
    val box: RectI,
    val originalText: String,
    val translatedText: String,
    val fontSizePx: Float?,
    val locked: Boolean,
    val hidden: Boolean,
    val rotationDeg: Float,
    val isSfx: Boolean,
)

data class AiPageSnapshot(
    val pageWidth: Int,
    val pageHeight: Int,
    val selectedRegionId: Int?,
    val activeTool: EditorTool,
    val comicStyle: ComicTranslationStyle,
    val targetLanguageLabel: String,
    val regions: List<AiRegionSnapshot>,
    /** Every block the reader has marquee-selected; commands without a target act on all of them. */
    val selectedRegionIds: List<Int> = emptyList(),
) {
    /** The marquee when it has more than the tapped block, else just that block. */
    val effectiveSelectionIds: List<Int>
        get() = if (selectedRegionIds.isNotEmpty()) selectedRegionIds else listOfNotNull(selectedRegionId)
}

enum class ImageFxKind {
    BRIGHTNESS_UP,
    BRIGHTNESS_DOWN,
    CONTRAST,
    SHARPEN,
    DENOISE,
    WHITEN_PAPER,
    GRAYSCALE,
    SEPIA,
    INVERT,
    MOSAIC,
    BLUR,
    CLEAN_FILL,
    SMART_INPAINT,
}

enum class RetouchShapeKind {
    FILL_RECT,
    RECT_BOX,
    ROUNDED_BOX,
    OVAL_BUBBLE,
}

sealed interface AiCommandAction {
    data class SelectRegion(val regionId: Int?) : AiCommandAction
    data class RunTool(val tool: EditorTool, val regionIds: List<Int>? = null) : AiCommandAction
    data class SetText(val regionId: Int, val text: String) : AiCommandAction
    data class SetStyle(
        val regionIds: List<Int>? = null,
        val fontFamily: FontFamilyKind? = null,
        val weight: FontWeightLevel? = null,
        val italic: Boolean? = null,
        val fontSizePx: Float? = null,
        val autoFitSize: Boolean = false,
        val lineSpacing: Float? = null,
        val letterSpacing: Float? = null,
        val rotationDeg: Float? = null,
        val alignment: TextAlignment? = null,
        val textColorArgb: Int? = null,
        val strokeColorArgb: Int? = null,
        val strokeWidthFactor: Float? = null,
        val shadowEnabled: Boolean? = null,
        val shadowColorArgb: Int? = null,
        val shadowOffsetX: Float? = null,
        val shadowOffsetY: Float? = null,
        val shadowSpreadPx: Float? = null,
        val opacity: Float? = null,
        val plateBgColorArgb: Int? = null,
        val clearPlateBg: Boolean = false,
        val plateShape: PlateShape? = null,
        val platePaddingPx: Int? = null,
        val autoContrast: Boolean? = null,
        val autoWrap: Boolean? = null,
        val hidden: Boolean? = null,
        val locked: Boolean? = null,
        val zOrder: Int? = null,
    ) : AiCommandAction

    data class MoveResize(
        val regionId: Int? = null,
        val dx: Int = 0,
        val dy: Int = 0,
        val x: Int? = null,
        val y: Int? = null,
        val width: Int? = null,
        val height: Int? = null,
        val expandPx: Int? = null,
    ) : AiCommandAction

    data class AddRegion(val box: RectI, val text: String) : AiCommandAction
    data class DeleteRegions(val regionIds: List<Int>? = null) : AiCommandAction
    data class MergeRegions(val firstId: Int, val secondId: Int) : AiCommandAction
    data class SplitRegion(val regionId: Int) : AiCommandAction
    data class RestoreOriginalRegions(
        val regionIds: List<Int>? = null,
        val paddingPx: Int = 4,
        val wholePage: Boolean = false,
    ) : AiCommandAction

    data class RetranslateRegions(
        val regionIds: List<Int>? = null,
        val customInstruction: String? = null,
    ) : AiCommandAction

    data class FindReplace(
        val find: String,
        val replace: String,
        val ignoreCase: Boolean = true,
    ) : AiCommandAction

    data class ApplyImageFx(
        val fx: ImageFxKind,
        val regionIds: List<Int>? = null,
        val wholePage: Boolean = false,
    ) : AiCommandAction

    data class DrawRetouchShape(
        val shape: RetouchShapeKind,
        val box: RectI,
        val fillArgb: Int? = null,
        val borderArgb: Int? = null,
        val borderWidthPx: Float = 3f,
    ) : AiCommandAction

    data class ApplyPronouns(
        val pairs: List<Pair<String, String>>,
        val wholePage: Boolean = true,
    ) : AiCommandAction

    data class UpdateEditorOption(
        val comicStyle: ComicTranslationStyle? = null,
        val showBoxes: Boolean? = null,
        val showGrid: Boolean? = null,
        val dockCollapsed: Boolean? = null,
        val activeTool: EditorTool? = null,
    ) : AiCommandAction

    data class Zoom(val action: String) : AiCommandAction
    data class HistoryStep(val redo: Boolean = false, val steps: Int = 1) : AiCommandAction
}

data class AiAssistantPlan(
    val reply: String,
    val actions: List<AiCommandAction>,
    val thinking: String = "",
    val sourceLabel: String = "AI",
)

object AiAssistantPromptBuilder {

    /** Most regions the box-only index lists; bounds the prompt on a page with hundreds of boxes. */
    const val INDEX_LIMIT = 120

    fun systemPrompt(compact: Boolean, deepThinking: Boolean = false): String {
        if (compact) {
            val thinkHint = if (deepThinking) {
                "Trước tiên phân tích ngắn gọn trong <think>...</think> (chọn id nào, tránh khung khóa, kiểm tra kích thước), sau đó CHỈ xuất 1 JSON:"
            } else {
                "Manhwa AI. ONLY 1 valid JSON:"
            }
            return """
$thinkHint {"thinking":"lý do ngắn","reply":"tiếng Việt chi tiết","actions":[...]}
Actions:
{"type":"set_text","regionId":0,"text":"..."}
{"type":"set_style","regions":[0],"fontSizePx":26,"textColor":"#101010","strokeColor":"#FFFFFF","alignment":"CENTER","weight":"BOLD","italic":false}
{"type":"delete_regions","regions":[0]}
{"type":"restore_original","regions":[0],"wholePage":false}
{"type":"retranslate","regions":"all","instruction":"..."}
{"type":"move_resize","regionId":0,"dx":0,"dy":0,"expandPx":8}
{"type":"find_replace","find":"a","replace":"b"}
{"type":"image_fx","fx":"BRIGHTNESS_UP|CONTRAST|SHARPEN|DENOISE|WHITEN_PAPER|GRAYSCALE|SEPIA","wholePage":true}
{"type":"run_tool","tool":51,"regions":[0]}
Ex: {"thinking":"Khung 1 hơi chật","reply":"Đã nới khung 1","actions":[{"type":"move_resize","regionId":0,"expandPx":8}]}
""".trim()
        }
        val toolIndex = EditorTool.entries.joinToString(",") { "${it.number}:${it.name}" }
        val deepGuide = if (deepThinking) {
            """
CHẾ ĐỘ SUY LUẬN SÂU & TỰ KIỂM CHỨNG:
1. Đọc kỹ báo cáo [KIỂM TRA TRANG] và từng khung (id, box, [LOCK]/[HIDDEN], gốc/dịch).
2. Suy luận từng bước: xác định mục tiêu, phát hiện vấn đề (tràn chữ, lệch khung, sót dịch, sai xưng hô, dấu câu, khóa khung) và chọn chuỗi công cụ tối ưu nhất trong ${EditorTool.entries.size} công cụ.
3. Điền rõ lý do & đánh giá vào `"thinking"` (hoặc `<think>...</think>`), giải thích cụ thể từng thay đổi trong `"reply"`, tuyệt đối không trả lời qua loa.
"""
        } else ""
        return """
Bạn là Trợ lý AI Biên tập Manhwa quản lý ${EditorTool.entries.size} công cụ Canvas (#1..#${EditorTool.entries.size}).
$deepGuide
Trả về JSON hợp lệ theo mẫu (nếu chỉ trò chuyện/hỏi đáp thì đặt `"actions":[]`):
{"thinking":"Phân tích từng bước & kiểm tra chéo","reply":"Trả lời đầy đủ, rõ ràng bằng tiếng Việt","actions":[...]}

Các action hỗ trợ:
- {"type":"run_tool","tool":51 hoặc "ENUM","regions":[0] hoặc "all"} (bỏ qua regions = toàn bộ khung đang chọn, kể cả vùng khoanh nhiều khung)
- {"type":"set_text","regionId":0,"text":"Lời thoại mới"}
- {"type":"set_style","regions":[0] hoặc "all","fontFamily":"SANS|SERIF|CONDENSED|MONOSPACE","weight":"THIN|REGULAR|MEDIUM|BOLD|BLACK","italic":false,"fontSizePx":26,"autoFitSize":false,"lineSpacing":1.15,"rotationDeg":0,"alignment":"LEFT|CENTER|RIGHT","textColor":"#101010","strokeColor":"#FFFFFF","strokeWidthFactor":0.1,"shadowEnabled":true,"opacity":1.0,"plateBg":"#FFFFFF","clearPlateBg":false,"plateShape":"ROUNDED|RECTANGLE|OVAL","autoContrast":true,"hidden":false,"locked":false}
- {"type":"move_resize","regionId":0,"dx":0,"dy":0,"expandPx":8}
- {"type":"add_region","x":100,"y":200,"width":220,"height":90,"text":"Thoại mới"}
- {"type":"delete_regions","regions":[0]}
- {"type":"merge_regions","firstId":0,"secondId":1} / {"type":"split_region","regionId":0}
- {"type":"restore_original","regions":[0],"wholePage":false,"paddingPx":4} (khôi phục ảnh gốc ban đầu trước khi dịch)
- {"type":"retranslate","regions":[0] hoặc "all","instruction":"phong cách dịch..."}
- {"type":"find_replace","find":"cậu","replace":"ngươi"}
- {"type":"image_fx","fx":"BRIGHTNESS_UP|BRIGHTNESS_DOWN|CONTRAST|SHARPEN|DENOISE|WHITEN_PAPER|GRAYSCALE|SEPIA|INVERT|MOSAIC|BLUR|CLEAN_FILL|SMART_INPAINT","regions":[0],"wholePage":false}
- {"type":"apply_pronouns","pairs":[["tôi","ta"],["cậu","ngươi"]],"wholePage":true}
- {"type":"zoom","action":"IN|OUT|100|200|SELECTED|FIT"} / {"type":"history","redo":false,"steps":1}

${EditorTool.entries.size} công cụ: $toolIndex
""".trim()
    }

    private fun selectionSummary(snapshot: AiPageSnapshot): String {
        val ids = snapshot.effectiveSelectionIds
        return when (ids.size) {
            0 -> "Chọn: chưa"
            1 -> "Chọn: id=${ids.first()} (#${ids.first() + 1})"
            else -> "Chọn: ${ids.size} khung (ids=${ids.joinToString(",")}) — lệnh không nêu vùng sẽ áp cho cả vùng chọn"
        }
    }

    fun userPrompt(
        snapshot: AiPageSnapshot,
        recentHistory: List<Pair<String, String>>,
        userCommand: String,
        maxRegionsInPrompt: Int = 40,
        compact: Boolean = false,
        includeDiagnostics: Boolean = true,
    ): String {
        val sb = StringBuilder()
        sb.appendLine(
            "Trang ${snapshot.pageWidth}x${snapshot.pageHeight} | " +
                selectionSummary(snapshot) + " | " +
                "Tổng: ${snapshot.regions.size} khung",
        )
        if (includeDiagnostics && snapshot.regions.isNotEmpty()) {
            sb.appendLine("[KIỂM TRA TRANG] ${CanvasPageInspector.inspect(snapshot).toPromptSummary()}")
        }
        if (snapshot.regions.isNotEmpty()) {
            val selectedFirst = snapshot.selectedRegionId?.let { selId ->
                snapshot.regions.sortedBy { if (it.id == selId) 0 else 1 }
            } ?: snapshot.regions
            val textCap = if (compact) 36 else 72
            val detailed = selectedFirst.take(maxRegionsInPrompt)
            val rest = selectedFirst.drop(maxRegionsInPrompt)
            detailed.forEach { r ->
                val flags = buildString {
                    if (r.locked) append("[K]")
                    if (r.hidden) append("[Ẩn]")
                }
                sb.appendLine(
                    "id=${r.id} [${r.box.left},${r.box.top},${r.box.width}x${r.box.height}]$flags " +
                        "gốc=\"${r.originalText.replace('\n', ' ').take(textCap)}\" " +
                        "dịch=\"${r.translatedText.replace('\n', ' ').take(textCap)}\"",
                )
            }
            // The detailed lines stop at [maxRegionsInPrompt] to bound the prompt, but a page with
            // more boxes still has to be fully known: the assistant addresses regions by id, and an
            // id it never saw reads as a region that does not exist. The rest go out as one
            // box-only index, a few characters each.
            if (rest.isNotEmpty()) {
                val index = rest.take(INDEX_LIMIT).joinToString("; ") { r ->
                    "id=${r.id}[${r.box.left},${r.box.top},${r.box.width}x${r.box.height}]"
                }
                val more = if (rest.size > INDEX_LIMIT) " (+${rest.size - INDEX_LIMIT} nữa)" else ""
                sb.appendLine("[CÒN LẠI ${rest.size} khung, chỉ vị trí]$more: $index")
            }
        }
        if (!compact && recentHistory.isNotEmpty()) {
            recentHistory.takeLast(4).forEach { (role, text) ->
                sb.appendLine("$role: ${text.replace('\n', ' ').take(120)}")
            }
        }
        sb.append("Lệnh: ").append(userCommand.trim())
        return sb.toString()
    }

    fun verificationPrompt(
        userCommand: String,
        verification: PostVerificationResult,
        afterSnapshot: AiPageSnapshot,
    ): String = buildString {
        appendLine("Lệnh ban đầu: \"$userCommand\"")
        appendLine(verification.formatAuditBlock())
        if (verification.followUpHint.isNotBlank()) {
            appendLine("Gợi ý tự kiểm tra: ${verification.followUpHint}")
        }
        appendLine("Trạng thái hiện tại: ${CanvasPageInspector.inspect(afterSnapshot).toPromptSummary()}")
        append("Nếu mọi thứ đã ổn hãy trả actions=[], hoặc trả danh sách actions sửa nốt lỗi còn sót theo JSON {\"thinking\":\"...\",\"reply\":\"...\",\"actions\":[...]}.")
    }
}

object AiAssistantPlanParser {

    /**
     * The reply as far as a still-arriving plan has written it, so the chat can show the sentence
     * forming instead of a spinner. An unterminated string is fine: everything read so far is the
     * answer, and the escapes a JSON string can carry are decoded as they come.
     */
    fun partialReply(raw: String): String {
        val marker = Regex("(?is)\"reply\"\\s*:\\s*").find(raw) ?: return ""
        val sb = StringBuilder()
        var index = marker.range.last + 1
        if (index >= raw.length || raw[index] != '"') return ""
        index++
        while (index < raw.length) {
            val ch = raw[index]
            when {
                ch == '"' -> return sb.toString()
                ch == '\\' && index + 1 < raw.length -> {
                    when (val escaped = raw[index + 1]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'u' -> {
                            // A half-written \uXXXX is simply not shown yet.
                            val end = (index + 6).coerceAtMost(raw.length)
                            val hex = raw.substring(index + 2, end)
                            if (hex.length == 4) {
                                hex.toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                index += 4
                            }
                        }
                        else -> sb.append(escaped)
                    }
                    index += 2
                }
                else -> {
                    sb.append(ch)
                    index++
                }
            }
        }
        return sb.toString()
    }

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(
        rawOutput: String,
        snapshot: AiPageSnapshot,
        externalReasoning: String = "",
    ): AiAssistantPlan? {
        val thinkRegex = Regex("""(?is)<think>(.*?)</think>""")
        val inlineThinks = thinkRegex.findAll(rawOutput)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .toList()
        val cleaned = rawOutput
            .replace(thinkRegex, "")
            .trim()
        val jsonPayload = extractJsonObject(cleaned) ?: return null
        val root = runCatching { lenientJson.parseToJsonElement(jsonPayload) as? JsonObject }.getOrNull()
            ?: return null

        val jsonThinking = root.stringOrNull("thinking") ?: root.stringOrNull("reasoning").orEmpty()
        val combinedThinking = listOf(externalReasoning.trim(), inlineThinks.joinToString("\n"), jsonThinking.trim())
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n\n")

        val reply = root.stringOrNull("reply")
            ?: root.stringOrNull("message")
            ?: root.stringOrNull("answer")
            ?: "Đã thực hiện theo yêu cầu."
        val actionsArray = root["actions"] as? JsonArray ?: root["commands"] as? JsonArray
        val actions = actionsArray.orEmpty().mapNotNull { element ->
            (element as? JsonObject)?.let { parseAction(it, snapshot) }
        }
        return AiAssistantPlan(
            reply = reply,
            actions = actions,
            thinking = combinedThinking,
            sourceLabel = "LLM",
        )
    }

    /**
     * Checks whether a streaming model output contains a complete final JSON object outside any
     * open `<think>...</think>` reasoning block, preventing premature stream cancellation mid-thought.
     */
    fun extractCompletePlanJson(rawOutput: String): String? {
        val lastOpen = rawOutput.lastIndexOf("<think>", ignoreCase = true)
        val lastClose = rawOutput.lastIndexOf("</think>", ignoreCase = true)
        if (lastOpen >= 0 && lastClose < lastOpen) return null
        val cleaned = rawOutput.replace(Regex("""(?is)<think>.*?</think>"""), "")
        return extractJsonObject(cleaned)
    }

    fun extractJsonObject(text: String): String? {
        // Strip markdown code-fence labels without regex braces so Android ICU Regex never fails.
        val normalized = text
            .replace("```json", "", ignoreCase = true)
            .replace("```", "")
        val start = normalized.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until normalized.length) {
            val ch = normalized[i]
            if (escape) {
                escape = false
                continue
            }
            if (ch == '\\' && inString) {
                escape = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return normalized.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /** Extracts clean Vietnamese prose if an offline/small LLM truncated mid-JSON after writing `"reply"`. */
    fun extractReplyFallback(rawOutput: String): String? {
        val cleaned = rawOutput.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
        val m = Regex(""""reply"\s*:\s*"([^"]+)"""").find(cleaned)
        if (m != null) return m.groupValues[1].trim()
        val noFences = cleaned.replace("```json", "", ignoreCase = true).replace("```", "").trim()
        if (noFences.startsWith("{") && !noFences.endsWith("}")) return null
        return noFences.takeIf { it.isNotBlank() }
    }

    private val editVerbHints = listOf(
        "xóa", "xoá", "bỏ", "sửa", "đổi", "chỉnh", "căn", "phóng", "thu", "xoay", "làm",
        "khôi phục", "gốc", "dịch", "tìm", "thay", "khóa", "mở khóa", "ẩn", "hiện",
        "gộp", "tách", "thêm", "nhân đôi", "in hoa", "viết hoa", "đậm", "nghiêng",
        "cỡ", "màu", "viền", "bóng", "nền", "font", "vẽ", "tô", "tẩy", "lưu", "xuất",
        "zoom", "undo", "redo", "hoàn tác", "sfx", "kiếm hiệp", "ngôn tình", "học đường",
    )

    fun looksLikeConversationalQuery(command: String): Boolean {
        val lower = command.trim().lowercase(Locale.ROOT)
        if (lower.isBlank()) return false
        return editVerbHints.none { lower.contains(it) }
    }

    private fun parseAction(obj: JsonObject, snapshot: AiPageSnapshot): AiCommandAction? {
        val type = (obj.stringOrNull("type") ?: obj.stringOrNull("action") ?: "").lowercase(Locale.ROOT)
        return when (type) {
            "select", "select_region" -> AiCommandAction.SelectRegion(obj.intOrNull("regionId"))
            "run_tool", "tool" -> {
                val tool = resolveTool(obj["tool"]) ?: resolveTool(obj["id"]) ?: return null
                AiCommandAction.RunTool(
                    tool = tool,
                    regionIds = resolveTargetRegions(obj["regions"] ?: obj["target"], snapshot),
                )
            }
            "set_text", "edit_text" -> {
                val regionId = obj.intOrNull("regionId") ?: snapshot.selectedRegionId ?: return null
                val text = obj.stringOrNull("text") ?: return null
                AiCommandAction.SetText(regionId, text)
            }
            "set_style", "style" -> AiCommandAction.SetStyle(
                regionIds = resolveTargetRegions(obj["regions"] ?: obj["target"], snapshot),
                fontFamily = obj.stringOrNull("fontFamily")?.let { parseEnum<FontFamilyKind>(it) },
                weight = obj.stringOrNull("weight")?.let { parseEnum<FontWeightLevel>(it) },
                italic = obj.booleanOrNull("italic"),
                fontSizePx = obj.floatOrNull("fontSizePx"),
                autoFitSize = obj.booleanOrNull("autoFitSize") ?: false,
                lineSpacing = obj.floatOrNull("lineSpacing"),
                letterSpacing = obj.floatOrNull("letterSpacing"),
                rotationDeg = obj.floatOrNull("rotationDeg"),
                alignment = obj.stringOrNull("alignment")?.let { parseEnum<TextAlignment>(it) },
                textColorArgb = obj.stringOrNull("textColor")?.let(::parseColor),
                strokeColorArgb = obj.stringOrNull("strokeColor")?.let(::parseColor),
                strokeWidthFactor = obj.floatOrNull("strokeWidthFactor"),
                shadowEnabled = obj.booleanOrNull("shadowEnabled"),
                shadowColorArgb = obj.stringOrNull("shadowColor")?.let(::parseColor),
                shadowOffsetX = obj.floatOrNull("shadowOffsetX"),
                shadowOffsetY = obj.floatOrNull("shadowOffsetY"),
                shadowSpreadPx = obj.floatOrNull("shadowSpreadPx"),
                opacity = obj.floatOrNull("opacity"),
                plateBgColorArgb = obj.stringOrNull("plateBg")?.let(::parseColor),
                clearPlateBg = obj.booleanOrNull("clearPlateBg") ?: false,
                plateShape = obj.stringOrNull("plateShape")?.let { parseEnum<PlateShape>(it) },
                platePaddingPx = obj.intOrNull("platePaddingPx"),
                autoContrast = obj.booleanOrNull("autoContrast"),
                autoWrap = obj.booleanOrNull("autoWrap"),
                hidden = obj.booleanOrNull("hidden"),
                locked = obj.booleanOrNull("locked"),
                zOrder = obj.intOrNull("zOrder"),
            )
            "move_resize", "move", "resize" -> AiCommandAction.MoveResize(
                regionId = obj.intOrNull("regionId") ?: snapshot.selectedRegionId,
                dx = obj.intOrNull("dx") ?: 0,
                dy = obj.intOrNull("dy") ?: 0,
                x = obj.intOrNull("x"),
                y = obj.intOrNull("y"),
                width = obj.intOrNull("width"),
                height = obj.intOrNull("height"),
                expandPx = obj.intOrNull("expandPx"),
            )
            "add_region", "add_box" -> {
                val x = obj.intOrNull("x") ?: (snapshot.pageWidth / 4)
                val y = obj.intOrNull("y") ?: (snapshot.pageHeight / 4)
                val w = (obj.intOrNull("width") ?: 220).coerceAtLeast(32)
                val h = (obj.intOrNull("height") ?: 90).coerceAtLeast(24)
                AiCommandAction.AddRegion(
                    box = RectI(x, y, x + w, y + h),
                    text = obj.stringOrNull("text") ?: "Thoại mới",
                )
            }
            "delete_regions", "delete" -> AiCommandAction.DeleteRegions(
                regionIds = resolveTargetRegions(obj["regions"] ?: obj["target"], snapshot),
            )
            "merge_regions", "merge" -> {
                val first = obj.intOrNull("firstId") ?: return null
                val second = obj.intOrNull("secondId") ?: return null
                AiCommandAction.MergeRegions(first, second)
            }
            "split_region", "split" -> {
                val id = obj.intOrNull("regionId") ?: snapshot.selectedRegionId ?: return null
                AiCommandAction.SplitRegion(id)
            }
            "restore_original", "restore" -> AiCommandAction.RestoreOriginalRegions(
                regionIds = resolveTargetRegions(obj["regions"] ?: obj["target"], snapshot),
                paddingPx = obj.intOrNull("paddingPx") ?: 4,
                wholePage = obj.booleanOrNull("wholePage") ?: false,
            )
            "retranslate", "translate" -> AiCommandAction.RetranslateRegions(
                regionIds = resolveTargetRegions(obj["regions"] ?: obj["target"], snapshot),
                customInstruction = obj.stringOrNull("instruction"),
            )
            "find_replace", "replace" -> {
                val find = obj.stringOrNull("find") ?: return null
                val replace = obj.stringOrNull("replace") ?: ""
                AiCommandAction.FindReplace(find, replace, obj.booleanOrNull("ignoreCase") ?: true)
            }
            "image_fx", "fx" -> {
                val fx = obj.stringOrNull("fx")?.let { parseEnum<ImageFxKind>(it) } ?: return null
                AiCommandAction.ApplyImageFx(
                    fx = fx,
                    regionIds = resolveTargetRegions(obj["regions"] ?: obj["target"], snapshot),
                    wholePage = obj.booleanOrNull("wholePage") ?: false,
                )
            }
            "draw_shape", "shape" -> {
                val shape = obj.stringOrNull("shape")?.let { parseEnum<RetouchShapeKind>(it) } ?: RetouchShapeKind.ROUNDED_BOX
                val x = obj.intOrNull("x") ?: return null
                val y = obj.intOrNull("y") ?: return null
                val w = (obj.intOrNull("width") ?: 200).coerceAtLeast(24)
                val h = (obj.intOrNull("height") ?: 100).coerceAtLeast(24)
                AiCommandAction.DrawRetouchShape(
                    shape = shape,
                    box = RectI(x, y, x + w, y + h),
                    fillArgb = obj.stringOrNull("fill")?.let(::parseColor),
                    borderArgb = obj.stringOrNull("border")?.let(::parseColor),
                    borderWidthPx = obj.floatOrNull("borderWidth") ?: 3f,
                )
            }
            "apply_pronouns", "pronouns" -> {
                val pairsEl = obj["pairs"] as? JsonArray ?: return null
                val pairs = pairsEl.mapNotNull { item ->
                    val arr = item as? JsonArray ?: return@mapNotNull null
                    if (arr.size < 2) null
                    else (arr[0] as? JsonPrimitive)?.content.orEmpty() to (arr[1] as? JsonPrimitive)?.content.orEmpty()
                }
                if (pairs.isEmpty()) null
                else AiCommandAction.ApplyPronouns(pairs, obj.booleanOrNull("wholePage") ?: true)
            }
            "editor_option", "option", "settings" -> AiCommandAction.UpdateEditorOption(
                comicStyle = obj.stringOrNull("comicStyle")?.let { parseEnum<ComicTranslationStyle>(it) },
                showBoxes = obj.booleanOrNull("showBoxes"),
                showGrid = obj.booleanOrNull("showGrid"),
                dockCollapsed = obj.booleanOrNull("dockCollapsed"),
                activeTool = resolveTool(obj["activeTool"]),
            )
            "zoom" -> AiCommandAction.Zoom(obj.stringOrNull("action") ?: "FIT")
            "history", "undo", "redo" -> AiCommandAction.HistoryStep(
                redo = type == "redo" || (obj.booleanOrNull("redo") ?: false),
                steps = (obj.intOrNull("steps") ?: 1).coerceIn(1, 20),
            )
            else -> {
                val maybeTool = resolveTool(JsonPrimitive(type))
                maybeTool?.let {
                    AiCommandAction.RunTool(
                        tool = it,
                        regionIds = resolveTargetRegions(obj["regions"] ?: obj["target"], snapshot),
                    )
                }
            }
        }
    }

    private fun resolveTool(element: JsonElement?): EditorTool? {
        val prim = element as? JsonPrimitive ?: return null
        prim.intOrNull?.let { num -> return EditorTool.entries.firstOrNull { it.number == num } }
        val clean = prim.content.trim().uppercase(Locale.ROOT)
        if (clean.isBlank()) return null
        clean.toIntOrNull()?.let { num -> return EditorTool.entries.firstOrNull { it.number == num } }
        return EditorTool.entries.firstOrNull { it.name == clean }
            ?: EditorTool.entries.firstOrNull { it.title.equals(prim.content.trim(), ignoreCase = true) }
            ?: EditorTool.entries.firstOrNull { it.shortLabel.equals(prim.content.trim(), ignoreCase = true) }
    }

    private fun resolveTargetRegions(element: JsonElement?, snapshot: AiPageSnapshot): List<Int>? {
        when (element) {
            // Omitted targets stay unresolved: the executor follows the selection as it stands when
            // each action runs, so an earlier select_region in the same plan retargets later tools.
            null -> return null
            is JsonArray -> {
                val ids = element.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
                    .filter { id -> snapshot.regions.any { it.id == id } }
                return ids.takeIf { it.isNotEmpty() }
            }
            is JsonPrimitive -> {
                val txt = element.content.trim().lowercase(Locale.ROOT)
                return when (txt) {
                    "all", "tất cả", "cả trang", "page" -> snapshot.regions.map { it.id }
                    "empty", "rỗng", "trống" -> snapshot.regions.filter { it.translatedText.isBlank() }.map { it.id }
                    "hidden", "ẩn" -> snapshot.regions.filter { it.hidden }.map { it.id }
                    "locked", "khóa" -> snapshot.regions.filter { it.locked }.map { it.id }
                    "unlocked" -> snapshot.regions.filterNot { it.locked }.map { it.id }
                    "sfx" -> snapshot.regions.filter { it.isSfx }.map { it.id }
                    "selected", "chọn", "vùng chọn", "hiện tại" -> snapshot.effectiveSelectionIds.takeIf { it.isNotEmpty() }
                    else -> txt.toIntOrNull()?.let { num ->
                        val match = if (snapshot.regions.any { it.id == num }) num else num - 1
                        if (snapshot.regions.any { it.id == match }) listOf(match) else null
                    }
                }
            }
            else -> return null
        }
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String): T? =
        enumValues<T>().firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }

    fun parseColor(raw: String): Int? {
        val t = raw.trim().lowercase(Locale.ROOT)
        return when (t) {
            "đen", "black" -> 0xFF101010.toInt()
            "trắng", "white" -> 0xFFFFFFFF.toInt()
            "đỏ", "red" -> 0xFFDC2626.toInt()
            "vàng", "gold", "yellow" -> 0xFFFACC15.toInt()
            "xanh dương", "xanh", "blue" -> 0xFF2563EB.toInt()
            "xanh lá", "green" -> 0xFF16A34A.toInt()
            "tím", "purple" -> 0xFF9333EA.toInt()
            "hồng", "pink" -> 0xFFEC4899.toInt()
            "cam", "orange" -> 0xFFF97316.toInt()
            "xám", "gray", "grey" -> 0xFF6B7280.toInt()
            else -> {
                val hex = t.removePrefix("#")
                when (hex.length) {
                    6 -> hex.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() }
                    8 -> hex.toLongOrNull(16)?.toInt()
                    else -> null
                }
            }
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString || !it.content.equals("null", true) }?.content

    private fun JsonObject.intOrNull(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.floatOrNull(key: String): Float? =
        (this[key] as? JsonPrimitive)?.floatOrNull

    private fun JsonObject.booleanOrNull(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull
}

/**
 * Deterministic instant on-device Vietnamese/English NLU command engine (< 5 ms on CPU).
 * Executes single or compound 160-tool instructions offline without waiting for network or large LLMs.
 */
object OfflineRuleAiPlanner {

    fun plan(command: String, snapshot: AiPageSnapshot, deepThinking: Boolean = true): AiAssistantPlan? {
        val raw = command.trim()
        if (raw.isEmpty()) return null
        val lower = normalizeVietnameseTone(raw.lowercase(Locale.ROOT))
        val diag = CanvasPageInspector.inspect(snapshot)

        // Instant greetings / status queries with real page telemetry
        if (isGreeting(lower)) {
            val sel = snapshot.selectedRegionId?.let { "Đang chọn khung #${it + 1}." } ?: "Chưa chọn khung nào."
            val think = if (deepThinking) {
                "1. Quét trang ${snapshot.pageWidth}x${snapshot.pageHeight}px (${snapshot.regions.size} khung).\n" +
                    "2. ${diag.toPromptSummary()}"
            } else ""
            val reply = buildString {
                append("Chào bạn! Tôi đã phân tích nhanh trang này: ${snapshot.regions.size} khung chữ ($sel")
                append(" ${diag.translatedCount} khung đã có bản dịch")
                if (diag.totalDefectCount > 0) append(", phát hiện ${diag.totalDefectCount} điểm có thể tối ưu")
                append("). Bạn có thể ra lệnh \"kiểm tra và tự sửa hết lỗi\" hoặc bất kỳ thao tác nào trong ${EditorTool.entries.size} công cụ!")
            }
            return AiAssistantPlan(
                reply = reply,
                actions = emptyList(),
                thinking = think,
                sourceLabel = "Offline Reasoner (0ms)",
            )
        }

        // Deep Audit / Page Analysis / Self-Repair
        if (isAuditOrOptimizeRequest(lower)) {
            return buildDeepAuditPlan(lower, snapshot, diag)
        }

        // Split compound directives cleanly unless quote/find-replace spans delimiters
        val clauses = if (containsFindReplace(lower)) listOf(raw) else splitClauses(raw)
        val allActions = mutableListOf<AiCommandAction>()
        val stepSummaries = mutableListOf<String>()

        for (clause in clauses) {
            val parsed = parseSingleClause(clause, snapshot)
            if (parsed != null) {
                allActions += parsed.first
                stepSummaries += parsed.second
            }
        }

        if (allActions.isEmpty()) return null
        val think = if (deepThinking) {
            buildString {
                appendLine("1. Quét trạng thái ban đầu: ${diag.toPromptSummary()}")
                appendLine("2. Tách ${clauses.size} mệnh đề lệnh -> Lập kế hoạch ${allActions.size} thao tác:")
                stepSummaries.distinct().forEachIndexed { i, s -> appendLine("   - Bước ${i + 1}: $s") }
                append("3. Chuẩn bị thực thi và kiểm chứng diff sau cập nhật.")
            }.trim()
        } else ""
        val reply = "Đã lập kế hoạch và thực thi ${allActions.size} thao tác: ${stepSummaries.distinct().joinToString(" • ")}."
        return AiAssistantPlan(
            reply = reply,
            actions = allActions,
            thinking = think,
            sourceLabel = "Offline Reasoner",
        )
    }

    private fun isGreeting(lower: String): Boolean {
        val trimmed = lower.trim('!', '.', '?', ' ')
        return trimmed in setOf("hello", "hi", "hey", "xin chào", "chào", "chào bạn", "ok", "test", "cảm ơn", "thanks", "bạn là ai")
    }

    private fun isAuditOrOptimizeRequest(lower: String): Boolean =
        lower.contains("thống kê") || lower.contains("bao nhiêu khung") || lower.contains("có những công cụ") ||
            lower.contains("lệnh mẫu") || lower == "help" || lower == "trợ giúp" ||
            lower.contains("kiểm tra") || lower.contains("soi lỗi") || lower.contains("có lỗi gì") ||
            lower.contains("phân tích") || lower.contains("tư vấn") || lower.contains("tự sửa") ||
            lower.contains("tối ưu trang")

    private fun buildDeepAuditPlan(
        lower: String,
        snapshot: AiPageSnapshot,
        diag: PageDiagnosticReport,
    ): AiAssistantPlan {
        val shouldFix = lower.contains("sửa") || lower.contains("tối ưu") || lower.contains("làm đẹp") || lower.contains("dọn")
        val actions = mutableListOf<AiCommandAction>()
        val think = buildString {
            appendLine("1. Đã rà soát toàn bộ ${snapshot.regions.size} khung trên trang ${snapshot.pageWidth}×${snapshot.pageHeight}px:")
            diag.toDetailedChecklist().forEach { appendLine("   $it") }
            if (shouldFix) {
                appendLine("2. Lập chuỗi sửa chữa tự động theo các lỗi phát hiện:")
            } else {
                appendLine("2. Đây là chế độ kiểm tra — liệt kê chẩn đoán và gợi ý hành động.")
            }
        }
        val planNotes = mutableListOf<String>()
        if (shouldFix) {
            if (diag.emptyGarbageIds.isNotEmpty()) {
                actions += AiCommandAction.RunTool(EditorTool.DELETE_EMPTY_REGIONS)
                planNotes += "xóa ${diag.emptyGarbageIds.size} khung rỗng (#67)"
            }
            if (diag.punctuationDefectIds.isNotEmpty() || snapshot.regions.isNotEmpty()) {
                actions += AiCommandAction.RunTool(EditorTool.AUTO_CLEAN_PAGE_TEXT)
                planNotes += "chuẩn hóa dấu câu toàn trang (#138)"
            }
            if (diag.untranslatedIds.isNotEmpty()) {
                actions += AiCommandAction.RunTool(EditorTool.TRANSLATE_ALL_FAILED)
                planNotes += "gửi dịch bù ${diag.untranslatedIds.size} khung sót (#81)"
            }
            if (diag.overflowRiskIds.isNotEmpty()) {
                actions += AiCommandAction.SetStyle(regionIds = diag.overflowRiskIds, autoWrap = true, autoFitSize = true)
                planNotes += "tự co giãn ${diag.overflowRiskIds.size} khung chật chữ"
            }
            actions += AiCommandAction.RunTool(EditorTool.SORT_READING_ORDER)
            planNotes += "sắp xếp thứ tự đọc chuẩn (#70)"
        }

        val info = buildString {
            appendLine("Kết quả phân tích trang (${snapshot.pageWidth}×${snapshot.pageHeight}px):")
            diag.toDetailedChecklist().forEach { appendLine(it) }
            if (actions.isNotEmpty()) {
                append("\nĐã tự động sửa: ${planNotes.joinToString(", ")}.")
            } else if (lower.contains("công cụ") || lower.contains("lệnh") || lower == "help" || lower == "trợ giúp") {
                append("\nGợi ý: thử lệnh \"kiểm tra và tự sửa hết lỗi trang này\", \"tất cả khung cỡ 24 căn giữa\", hoặc \"phục hồi vùng 2 về gốc\".")
            }
        }.trim()

        return AiAssistantPlan(
            reply = info,
            actions = actions,
            thinking = (think + if (planNotes.isNotEmpty()) "\n   → Chọn: ${planNotes.joinToString(", ")}" else "").trim(),
            sourceLabel = "Offline Reasoner",
        )
    }

    private fun containsFindReplace(lower: String): Boolean =
        Regex("""(tìm|đổi chữ|thay thế|replace)\s+['"“].+['"”]""").containsMatchIn(lower)

    private fun splitClauses(raw: String): List<String> =
        raw.split(Regex("""(?i)\s*(?:;|(?<=^|\s)(?:rồi|sau đó|tiếp theo|và)(?=\s|$))\s*"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun parseSingleClause(clause: String, snapshot: AiPageSnapshot): Pair<List<AiCommandAction>, String>? {
        val lower = normalizeVietnameseTone(clause.lowercase(Locale.ROOT))
        val actions = mutableListOf<AiCommandAction>()
        val notes = mutableListOf<String>()

        val targetRegions = detectTargetRegions(lower, snapshot)

        // 1. Find & replace OR direct text rewrite ("đổi chữ khung 1 thành ...", "sửa thành ...")
        Regex("""(?:tìm|find)\s+['"“]([^'"”]+)['"”]\s+(?:thay(?:\s+bằng)?|đổi\s+thành|replace(?:\s+with)?|->)\s+['"“]([^'"”]*)['"”]""", RegexOption.IGNORE_CASE)
            .find(clause)?.let { m ->
                val f = m.groupValues[1]
                val r = m.groupValues[2]
                actions += AiCommandAction.FindReplace(f, r, ignoreCase = true)
                notes += "Thay \"$f\" → \"$r\""
                return actions to notes.joinToString(", ")
            }
        Regex("""(?:đổi chữ|sửa chữ|sửa thoại|viết lại|đặt chữ)(?:\s+khung\s*#?\d+)?\s+(?:thành|là|:)\s+['"“]?(.+?)['"”]?$""", RegexOption.IGNORE_CASE)
            .find(clause)?.let { m ->
                val targetId = targetRegions?.firstOrNull() ?: snapshot.selectedRegionId
                val newText = m.groupValues[1].trim()
                if (targetId != null && newText.isNotEmpty()) {
                    actions += AiCommandAction.SetText(targetId, newText)
                    notes += "Đổi chữ khung #${targetId + 1}"
                    return actions to notes.joinToString(", ")
                }
            }

        // 2. Restore region(s) or whole page back to original
        if (lower.contains("bản gốc") || lower.contains("ảnh gốc") || lower.contains("về gốc") ||
            lower.contains("khôi phục vùng") || lower.contains("hoàn nguyên") || lower.contains("restore original")
        ) {
            if (lower.contains("toàn bộ trang") || lower.contains("toàn trang gốc") || lower.contains("100%")) {
                actions += AiCommandAction.RunTool(EditorTool.REVERT_CLEANED_ALL)
                notes += "Khôi phục toàn bộ nền gốc"
            } else {
                val whole = targetRegions != null && targetRegions.size == snapshot.regions.size && snapshot.regions.isNotEmpty()
                actions += AiCommandAction.RestoreOriginalRegions(
                    regionIds = targetRegions ?: snapshot.selectedRegionId?.let(::listOf),
                    wholePage = whole,
                )
                notes += if (whole) "Khôi phục tất cả vùng về gốc" else "Khôi phục vùng về bản gốc"
            }
            return actions to notes.joinToString(", ")
        }

        // 3. Undo / Redo
        if (lower.contains("hoàn tác") || lower == "undo") {
            actions += AiCommandAction.HistoryStep(redo = false, steps = extractFirstInt(lower)?.coerceIn(1, 10) ?: 1)
            notes += "Hoàn tác"
            return actions to notes.joinToString(", ")
        }
        if (lower.contains("làm lại") || lower == "redo") {
            actions += AiCommandAction.HistoryStep(redo = true, steps = extractFirstInt(lower)?.coerceIn(1, 10) ?: 1)
            notes += "Làm lại"
            return actions to notes.joinToString(", ")
        }

        // 4. Retranslate
        if (lower.contains("dịch lại")) {
            val explicitTarget = if (lower.contains("cả trang") || lower.contains("toàn trang") || lower.contains("tất cả")) {
                snapshot.regions.map { it.id }
            } else if (lower.contains("lỗi") || lower.contains("sót") || lower.contains("trống")) {
                null // uses TRANSLATE_ALL_FAILED
            } else {
                targetRegions ?: snapshot.selectedRegionId?.let(::listOf)
            }
            if (lower.contains("lỗi") || lower.contains("sót") || lower.contains("trống")) {
                actions += AiCommandAction.RunTool(EditorTool.TRANSLATE_ALL_FAILED)
                notes += "Dịch khung sót/lỗi"
            } else {
                actions += AiCommandAction.RetranslateRegions(explicitTarget, customInstruction = clause)
                notes += "Dịch lại AI"
            }
            return actions to notes.joinToString(", ")
        }

        // 5. Merge / Split / Delete / Duplicate / Export / Navigate / Zoom
        Regex("""gộp\s+(?:khung\s*)?#?(\d+)\s+(?:và|với|\+|,)\s*#?(\d+)""").find(lower)?.let { m ->
            val a = resolveUserRegionNumber(m.groupValues[1].toInt(), snapshot)
            val b = resolveUserRegionNumber(m.groupValues[2].toInt(), snapshot)
            if (a != null && b != null && a != b) {
                actions += AiCommandAction.MergeRegions(a, b)
                notes += "Gộp khung #${a + 1} & #${b + 1}"
                return actions to notes.joinToString(", ")
            }
        }
        if (lower.contains("tách khung")) {
            val id = targetRegions?.firstOrNull() ?: snapshot.selectedRegionId
            if (id != null) {
                actions += AiCommandAction.SplitRegion(id)
                notes += "Tách khung #${id + 1}"
                return actions to notes.joinToString(", ")
            }
        }
        if (lower.contains("xóa khung rỗng") || lower.contains("dọn khung rỗng") || lower.contains("xóa trống")) {
            actions += AiCommandAction.RunTool(EditorTool.DELETE_EMPTY_REGIONS)
            notes += "Xóa khung rỗng"
        } else if (
            lower.contains("xóa khung") ||
            lower.contains("xóa bỏ khung") ||
            lower.contains("bỏ khung") ||
            lower.contains("xóa vùng") ||
            lower.contains("xóa bỏ vùng")
        ) {
            actions += AiCommandAction.DeleteRegions(targetRegions)
            notes += "Xóa khung"
        }
        if (lower.contains("nhân đôi")) {
            actions += AiCommandAction.RunTool(EditorTool.DUPLICATE_REGION, targetRegions)
            notes += "Nhân đôi khung"
        }
        if (lower.contains("sắp xếp") && lower.contains("đọc") || lower.contains("thứ tự đọc")) {
            actions += AiCommandAction.RunTool(EditorTool.SORT_READING_ORDER)
            notes += "Sắp thứ tự đọc"
        }
        if (lower.contains("làm đẹp") || lower.contains("tối ưu cả trang")) {
            actions += AiCommandAction.RunTool(EditorTool.DELETE_EMPTY_REGIONS)
            actions += AiCommandAction.RunTool(EditorTool.SORT_READING_ORDER)
            actions += AiCommandAction.RunTool(EditorTool.AUTO_CLEAN_PAGE_TEXT)
            actions += AiCommandAction.RunTool(EditorTool.REFLOW_ALL_BOXES)
            actions += AiCommandAction.ApplyImageFx(ImageFxKind.DENOISE, wholePage = true)
            notes += "Dọn rỗng + Xếp thứ tự + Chuẩn hóa chữ + Cân dòng + Khử nhiễu"
            return actions to notes.joinToString(", ")
        }

        // 6. Comic style / pronouns
        if (lower.contains("kiếm hiệp") || lower.contains("cổ trang") || lower.contains("tu tiên") || lower.contains("ta ngươi") || lower.contains("ta/ngươi")) {
            actions += AiCommandAction.UpdateEditorOption(comicStyle = ComicTranslationStyle.FANTASY_XIANXIA)
            actions += AiCommandAction.ApplyPronouns(listOf("tôi" to "ta", "cậu" to "ngươi", "bạn" to "ngươi", "tao" to "bổn tọa", "mày" to "ngươi"), wholePage = true)
            notes += "Phong cách Cổ trang (Ta/Ngươi)"
        } else if (lower.contains("học đường") || lower.contains("gắt") || lower.contains("tao mày") || lower.contains("tao/mày")) {
            actions += AiCommandAction.UpdateEditorOption(comicStyle = ComicTranslationStyle.ACTION_RAW)
            actions += AiCommandAction.ApplyPronouns(listOf("tôi" to "tao", "bạn" to "mày", "cậu" to "mày"), wholePage = true)
            notes += "Phong cách Hành động (Tao/Mày)"
        } else if (lower.contains("ngôn tình") || lower.contains("lãng mạn") || lower.contains("anh em") || lower.contains("anh/em")) {
            actions += AiCommandAction.UpdateEditorOption(comicStyle = ComicTranslationStyle.ROMANCE)
            actions += AiCommandAction.ApplyPronouns(listOf("tôi" to "em", "cậu" to "anh"), wholePage = true)
            notes += "Phong cách Ngôn tình (Anh/Em)"
        }

        // 7. Presets
        if (lower.contains("sfx") || lower.contains("hiệu ứng âm thanh")) {
            actions += AiCommandAction.RunTool(EditorTool.SFX_STYLE_PRESET, targetRegions)
            notes += "Preset SFX"
        }
        if (lower.contains("thì thầm") || lower.contains("nói nhỏ")) {
            actions += AiCommandAction.RunTool(EditorTool.WHISPER_STYLE_PRESET, targetRegions)
            notes += "Preset Thì thầm"
        }
        if (lower.contains("hệ thống") || lower.contains("game ui") || lower.contains("bảng skill")) {
            actions += AiCommandAction.RunTool(EditorTool.SYSTEM_WINDOW_PRESET, targetRegions)
            notes += "Preset Hệ thống"
        }
        if (lower.contains("hồi tưởng")) {
            actions += AiCommandAction.RunTool(EditorTool.FLASHBACK_TEXT_PRESET, targetRegions)
            notes += "Preset Hồi tưởng"
        }
        if (lower.contains("dẫn chuyện")) {
            actions += AiCommandAction.RunTool(EditorTool.NARRATOR_BOX_PRESET, targetRegions)
            notes += "Preset Dẫn chuyện"
        }

        // 8. Text transforms
        if (lower.contains("in hoa")) {
            val all = isWholePageTarget(lower)
            actions += AiCommandAction.RunTool(if (all) EditorTool.ALL_CAPS_PAGE else EditorTool.CASE_UPPER, targetRegions)
            notes += if (all) "IN HOA cả trang" else "IN HOA"
        } else if (lower.contains("chữ thường")) {
            actions += AiCommandAction.RunTool(EditorTool.CASE_LOWER, targetRegions)
            notes += "Chữ thường"
        } else if (lower.contains("đầu câu")) {
            val all = isWholePageTarget(lower)
            actions += AiCommandAction.RunTool(if (all) EditorTool.SENTENCE_CASE_PAGE else EditorTool.CASE_SENTENCE, targetRegions)
            notes += "Hoa đầu câu"
        }
        if (lower.contains("dọn dấu") || lower.contains("chuẩn hóa dấu")) {
            val all = isWholePageTarget(lower)
            actions += AiCommandAction.RunTool(if (all) EditorTool.AUTO_CLEAN_PAGE_TEXT else EditorTool.CLEAN_PUNCTUATION, targetRegions)
            notes += "Chuẩn hóa dấu câu"
        }

        // Relative font-size actions ("tăng cỡ chữ", "chữ to lên", "giảm cỡ chữ", "chữ nhỏ đi")
        if (lower.contains("tăng cỡ") || lower.contains("chữ to lên") || lower.contains("chữ lớn hơn") || lower.contains("to chữ")) {
            actions += AiCommandAction.RunTool(EditorTool.FONT_SIZE_STEP_UP, targetRegions)
            notes += "Tăng cỡ chữ"
        } else if (lower.contains("giảm cỡ") || lower.contains("chữ nhỏ đi") || lower.contains("chữ nhỏ hơn") || lower.contains("nhỏ chữ")) {
            actions += AiCommandAction.RunTool(EditorTool.FONT_SIZE_STEP_DOWN, targetRegions)
            notes += "Giảm cỡ chữ"
        }

        // 9. Detailed style changes
        val styleColor = detectColorsAndTypography(lower, targetRegions)
        if (styleColor != null) {
            actions += styleColor.first
            notes += styleColor.second
        }

        // 10. Lock / unlock / show / hide
        if (lower.contains("mở khóa tất cả") || lower.contains("mở khóa hết")) {
            actions += AiCommandAction.RunTool(EditorTool.UNLOCK_ALL_REGIONS)
            notes += "Mở khóa tất cả"
        } else if (lower.contains("khóa")) {
            actions += AiCommandAction.RunTool(EditorTool.LOCK_REGION, targetRegions)
            notes += "Khóa/Mở khóa khung"
        }
        if (lower.contains("chọn tất cả") || lower.contains("chọn hết") || lower.contains("bôi đen tất cả")) {
            actions += AiCommandAction.RunTool(EditorTool.SELECT_ALL_REGIONS)
            notes += "Chọn tất cả khung trên trang"
        }
        if (lower.contains("vẽ lại nét") || lower.contains("nối nét") || lower.contains("khôi phục nét") ||
            lower.contains("hồi sinh nét") || lower.contains("nét bị xoá")
        ) {
            actions += AiCommandAction.RunTool(EditorTool.AUTO_REDRAW_STROKES, targetRegions)
            notes += "Vẽ lại nét bị xoá khỏi vùng chọn"
        }
        if (lower.contains("hiện tất cả") || lower.contains("hiện hết")) {
            actions += AiCommandAction.RunTool(EditorTool.SHOW_ALL_REGIONS)
            notes += "Hiện lại tất cả khung"
        } else if (lower.contains("ẩn chữ") || lower.contains("ẩn khung")) {
            actions += AiCommandAction.SetStyle(regionIds = targetRegions, hidden = true)
            notes += "Ẩn chữ khung"
        }

        // 11. Move / expand / shrink
        detectMoveOrResize(lower, targetRegions, snapshot)?.let { (act, desc) ->
            actions += act
            notes += desc
        }

        // 12. Image FX
        val wholeFx = isWholePageTarget(lower) || targetRegions == null
        when {
            lower.contains("tăng sáng") || lower.contains("sáng hơn") -> {
                actions += AiCommandAction.ApplyImageFx(ImageFxKind.BRIGHTNESS_UP, targetRegions, wholePage = wholeFx)
                notes += "Tăng sáng"
            }
            lower.contains("giảm sáng") || lower.contains("tối hơn") -> {
                actions += AiCommandAction.ApplyImageFx(ImageFxKind.BRIGHTNESS_DOWN, targetRegions, wholePage = wholeFx)
                notes += "Giảm sáng"
            }
            lower.contains("tương phản") && !lower.contains("chữ") -> {
                actions += AiCommandAction.ApplyImageFx(ImageFxKind.CONTRAST, targetRegions, wholePage = wholeFx)
                notes += "Tăng tương phản"
            }
            lower.contains("làm nét") || lower.contains("sắc nét") -> {
                actions += AiCommandAction.ApplyImageFx(ImageFxKind.SHARPEN, targetRegions, wholePage = wholeFx)
                notes += "Làm sắc nét"
            }
            lower.contains("khử nhiễu") -> {
                actions += AiCommandAction.ApplyImageFx(ImageFxKind.DENOISE, targetRegions, wholePage = wholeFx)
                notes += "Khử nhiễu"
            }
            lower.contains("trắng giấy") || lower.contains("sạch giấy") -> {
                actions += AiCommandAction.ApplyImageFx(ImageFxKind.WHITEN_PAPER, targetRegions, wholePage = wholeFx)
                notes += "Làm trắng giấy"
            }
            lower.contains("trắng đen") || lower.contains("manga") -> {
                actions += AiCommandAction.ApplyImageFx(ImageFxKind.GRAYSCALE, targetRegions, wholePage = wholeFx)
                notes += "Nền Trắng-Đen"
            }
            lower.contains("sepia") || lower.contains("màu hồi ức") -> {
                actions += AiCommandAction.ApplyImageFx(ImageFxKind.SEPIA, targetRegions, wholePage = wholeFx)
                notes += "Tông Sepia"
            }
            lower.contains("tẩy sạch") || lower.contains("xóa chữ nền") || lower.contains("inpaint") -> {
                actions += AiCommandAction.ApplyImageFx(ImageFxKind.SMART_INPAINT, targetRegions, wholePage = false)
                notes += "Tẩy thông minh vùng"
            }
            lower.contains("che mờ") || lower.contains("mosaic") -> {
                actions += AiCommandAction.ApplyImageFx(ImageFxKind.MOSAIC, targetRegions, wholePage = false)
                notes += "Che mờ Mosaic"
            }
        }

        // 13. Zoom & Export
        when {
            lower.contains("phóng to") || lower.contains("zoom in") -> {
                actions += AiCommandAction.Zoom("IN"); notes += "Phóng to"
            }
            lower.contains("thu nhỏ") || lower.contains("zoom out") -> {
                actions += AiCommandAction.Zoom("OUT"); notes += "Thu nhỏ"
            }
            lower.contains("vừa màn hình") || lower.contains("fit") -> {
                actions += AiCommandAction.Zoom("FIT"); notes += "Thu phóng vừa màn hình"
            }
            lower.contains("lưu nền sạch") -> {
                actions += AiCommandAction.RunTool(EditorTool.EXPORT_CLEAN_NO_TEXT); notes += "Xuất ảnh nền sạch"
            }
            lower.contains("lưu ảnh") || lower.contains("xuất ảnh") -> {
                actions += AiCommandAction.RunTool(EditorTool.EXPORT_PNG_HQ); notes += "Lưu ảnh PNG"
            }
        }

        // 14. Direct tool number invocation ("công cụ #51", "tool 85", "#135")
        if (actions.isEmpty()) {
            Regex("""(?:công cụ|tool|#)\s*#?(\d{1,3})\b""").find(lower)?.let { m ->
                val toolNum = m.groupValues[1].toIntOrNull()
                val tool = EditorTool.entries.firstOrNull { it.number == toolNum }
                if (tool != null) {
                    actions += AiCommandAction.RunTool(tool, targetRegions)
                    notes += "#${tool.number} ${tool.title}"
                }
            }
        }

        if (actions.isEmpty()) return null
        return actions to notes.joinToString(", ")
    }

    private fun detectTargetRegions(lower: String, snapshot: AiPageSnapshot): List<Int>? {
        if (isWholePageTarget(lower)) return snapshot.regions.map { it.id }
        val explicit = Regex("""(?:khung|vùng|ô|region)\s*#?(\d+)""").findAll(lower)
            .mapNotNull { m -> resolveUserRegionNumber(m.groupValues[1].toIntOrNull() ?: return@mapNotNull null, snapshot) }
            .distinct()
            .toList()
        return explicit.takeIf { it.isNotEmpty() }
    }

    private fun isWholePageTarget(lower: String): Boolean =
        lower.contains("tất cả") || lower.contains("toàn bộ") || lower.contains("toàn trang") ||
            lower.contains("cả trang") || lower.contains("mọi khung")

    private fun resolveUserRegionNumber(oneBased: Int, snapshot: AiPageSnapshot): Int? {
        val byOneBased = snapshot.regions.firstOrNull { it.id == oneBased - 1 }
        if (byOneBased != null) return byOneBased.id
        return snapshot.regions.firstOrNull { it.id == oneBased }?.id
    }

    private fun detectColorsAndTypography(lower: String, targetRegions: List<Int>?): Pair<AiCommandAction.SetStyle, String>? {
        var fontFamily: FontFamilyKind? = null
        var weight: FontWeightLevel? = null
        var italic: Boolean? = null
        var fontSizePx: Float? = null
        var autoFit = false
        var rotationDeg: Float? = null
        var alignment: TextAlignment? = null
        var textColor: Int? = null
        var strokeColor: Int? = null
        var strokeWidth: Float? = null
        var shadowEnabled: Boolean? = null
        var plateBg: Int? = null
        var clearPlate = false
        var plateShape: PlateShape? = null
        var opacity: Float? = null
        var autoContrast: Boolean? = null
        val tags = mutableListOf<String>()

        if (lower.contains("nền đen chữ trắng") || lower.contains("chữ trắng viền đen")) {
            textColor = 0xFFFFFFFF.toInt(); strokeColor = 0xFF101010.toInt(); strokeWidth = 0.12f; autoContrast = false
            tags += "Trắng/Đen"
        } else if (lower.contains("nền trắng chữ đen") || lower.contains("chữ đen viền trắng")) {
            textColor = 0xFF101010.toInt(); strokeColor = 0xFFFFFFFF.toInt(); strokeWidth = 0.10f; autoContrast = false
            tags += "Đen/Trắng"
        }

        Regex("""cỡ\s*(?:chữ)?\s*(\d+(?:\.\d+)?)\s*(?:px)?""").find(lower)?.let { m ->
            fontSizePx = m.groupValues[1].toFloatOrNull()?.coerceIn(8f, 120f)
            if (fontSizePx != null) tags += "Cỡ ${fontSizePx!!.toInt()}px"
        }
        if (lower.contains("tự co giãn") || lower.contains("tự vừa bóng")) {
            autoFit = true; tags += "Tự động vừa bóng"
        }
        if (lower.contains("in đậm") || lower.contains("chữ đậm")) {
            weight = FontWeightLevel.BOLD; tags += "Đậm"
        }
        if (lower.contains("siêu đậm") || lower.contains("chữ cực đậm") || lower.contains("black")) {
            weight = FontWeightLevel.BLACK; tags += "Siêu đậm"
        }
        if (lower.contains("in nghiêng") || lower.contains("chữ nghiêng")) {
            italic = true; tags += "Nghiêng"
        } else if (lower.contains("chữ thẳng") || lower.contains("bỏ nghiêng")) {
            italic = false; rotationDeg = 0f; tags += "Chữ thẳng"
        }
        if (lower.contains("căn giữa")) {
            alignment = TextAlignment.CENTER; tags += "Căn giữa"
        } else if (lower.contains("căn trái")) {
            alignment = TextAlignment.LEFT; tags += "Căn trái"
        } else if (lower.contains("căn phải")) {
            alignment = TextAlignment.RIGHT; tags += "Căn phải"
        }

        Regex("""chữ\s*(?:màu\s*)?(đỏ|trắng|đen|vàng|xanh dương|xanh lá|xanh|tím|hồng|cam|#[0-9a-f]{6,8})""").find(lower)?.let { m ->
            AiAssistantPlanParser.parseColor(m.groupValues[1])?.let {
                textColor = it; autoContrast = false; tags += "Chữ ${m.groupValues[1]}"
            }
        }
        Regex("""viền\s*(?:màu\s*)?(đỏ|trắng|đen|vàng|xanh dương|xanh lá|xanh|tím|hồng|cam|#[0-9a-f]{6,8})""").find(lower)?.let { m ->
            AiAssistantPlanParser.parseColor(m.groupValues[1])?.let {
                strokeColor = it; tags += "Viền ${m.groupValues[1]}"
            }
        }
        if (lower.contains("tắt viền") || lower.contains("bỏ viền")) {
            strokeWidth = 0f; tags += "Tắt viền"
        } else if (lower.contains("viền dày")) {
            strokeWidth = 0.16f; tags += "Viền dày"
        }
        if (lower.contains("đổ bóng") || lower.contains("bật bóng")) {
            shadowEnabled = true; tags += "Đổ bóng"
        } else if (lower.contains("tắt bóng") || lower.contains("bỏ bóng")) {
            shadowEnabled = false; tags += "Tắt bóng"
        }
        Regex("""hộp nền\s*(đỏ|trắng|đen|vàng|xanh|tím|#[0-9a-f]{6,8})""").find(lower)?.let { m ->
            AiAssistantPlanParser.parseColor(m.groupValues[1])?.let {
                plateBg = it; plateShape = PlateShape.ROUNDED; tags += "Hộp nền ${m.groupValues[1]}"
            }
        }
        if (lower.contains("xóa hộp nền") || lower.contains("bỏ hộp nền")) {
            clearPlate = true; tags += "Xóa hộp nền"
        }
        if (lower.contains("hình elip") || lower.contains("nền oval")) {
            plateShape = PlateShape.OVAL; tags += "Nền Oval"
        } else if (lower.contains("hình chữ nhật") || lower.contains("nền vuông")) {
            plateShape = PlateShape.RECTANGLE; tags += "Nền Chữ nhật"
        }
        if (lower.contains("font serif") || lower.contains("chữ có chân")) {
            fontFamily = FontFamilyKind.SERIF; tags += "Font Serif"
        } else if (lower.contains("monospace") || lower.contains("máy đánh chữ")) {
            fontFamily = FontFamilyKind.MONOSPACE; tags += "Font Mono"
        } else if (lower.contains("condensed") || lower.contains("chữ hẹp")) {
            fontFamily = FontFamilyKind.CONDENSED; tags += "Font Hẹp"
        }
        Regex("""xoay\s*(-?\d+(?:\.\d+)?)\s*(?:độ|deg|°)?""").find(lower)?.let { m ->
            rotationDeg = m.groupValues[1].toFloatOrNull()?.coerceIn(-45f, 45f)
            if (rotationDeg != null) tags += "Xoay ${rotationDeg!!.toInt()}°"
        }
        Regex("""độ mờ\s*(\d+)\s*%?""").find(lower)?.let { m ->
            opacity = m.groupValues[1].toFloatOrNull()?.div(100f)?.coerceIn(0.15f, 1f)
            if (opacity != null) tags += "Mờ ${m.groupValues[1]}%"
        }

        if (tags.isEmpty()) return null
        return AiCommandAction.SetStyle(
            regionIds = targetRegions,
            fontFamily = fontFamily,
            weight = weight,
            italic = italic,
            fontSizePx = fontSizePx,
            autoFitSize = autoFit,
            rotationDeg = rotationDeg,
            alignment = alignment,
            textColorArgb = textColor,
            strokeColorArgb = strokeColor,
            strokeWidthFactor = strokeWidth,
            shadowEnabled = shadowEnabled,
            plateBgColorArgb = plateBg,
            clearPlateBg = clearPlate,
            plateShape = plateShape,
            opacity = opacity,
            autoContrast = autoContrast,
        ) to tags.joinToString(", ")
    }

    private fun detectMoveOrResize(
        lower: String,
        targetRegions: List<Int>?,
        snapshot: AiPageSnapshot,
    ): Pair<AiCommandAction.MoveResize, String>? {
        val targetId = targetRegions?.firstOrNull() ?: snapshot.selectedRegionId
        val step = extractFirstInt(lower)?.coerceIn(1, 200) ?: 8
        return when {
            lower.contains("nới rộng") || lower.contains("mở rộng khung") ->
                AiCommandAction.MoveResize(regionId = targetId, expandPx = step) to "Nới khung +${step}px"
            lower.contains("thu gọn khung") || lower.contains("thu nhỏ khung") ->
                AiCommandAction.MoveResize(regionId = targetId, expandPx = -step) to "Thu khung -${step}px"
            lower.contains("nhích lên") || lower.contains("dịch lên") ->
                AiCommandAction.MoveResize(regionId = targetId, dy = -step) to "Dịch lên ${step}px"
            lower.contains("nhích xuống") || lower.contains("dịch xuống") ->
                AiCommandAction.MoveResize(regionId = targetId, dy = step) to "Dịch xuống ${step}px"
            lower.contains("nhích trái") || lower.contains("sang trái") ->
                AiCommandAction.MoveResize(regionId = targetId, dx = -step) to "Sang trái ${step}px"
            lower.contains("nhích phải") || lower.contains("sang phải") ->
                AiCommandAction.MoveResize(regionId = targetId, dx = step) to "Sang phải ${step}px"
            else -> null
        }
    }

    private fun extractFirstInt(lower: String): Int? =
        Regex("""\b(\d+)\b""").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()

    /** Normalizes classic vs modern Vietnamese tone-mark placement (e.g. xoá→xóa, hoà→hòa, thuỷ→thủy). */
    private fun normalizeVietnameseTone(text: String): String = text
        .replace("oà", "òa").replace("oá", "óa").replace("oả", "ỏa").replace("oã", "õa").replace("oạ", "ọa")
        .replace("oè", "òe").replace("oé", "óe").replace("oẻ", "ỏe").replace("oẽ", "õe").replace("oẹ", "ọe")
        .replace("uỳ", "ùy").replace("uý", "úy").replace("uỷ", "ủy").replace("uỹ", "ũy").replace("uỵ", "ụy")
}
