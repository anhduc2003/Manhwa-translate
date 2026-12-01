package com.manhwatranslate.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.BatchFormatter

/** Shared instruction builder & response parser across local GGUF and cloud LLM translators. */
internal object LlmPrompt {

    fun system(
        target: TranslationLanguage,
        tuning: TranslationTuning = TranslationTuning(),
    ): String {
        val styleRule = when (tuning.comicStyle) {
            ComicTranslationStyle.NATURAL_CASUAL ->
                "Văn phong đời thường tự nhiên như truyện tranh/webtoon/manga trên nền tảng số, xưng hô linh hoạt (tôi/cậu, mày/tao hoặc anh/em theo ngữ cảnh), bỏ từ dịch máy cứng nhắc."
            ComicTranslationStyle.ACTION_RAW ->
                "Văn phong truyện hành động/bất lương cực gắt và khẩu ngữ đường phố (ưu tiên tao/mày, ngắn gọn, dứt khoát)."
            ComicTranslationStyle.FANTASY_XIANXIA ->
                "Văn phong kiếm hiệp/hệ thống/tu tiên/isekai (xưng hô ta/ngươi/hắn/nàng hợp bối cảnh ma pháp và hầm ngục)."
            ComicTranslationStyle.ROMANCE ->
                "Văn phong ngôn tình/lãng mạn nhẹ nhàng, tinh tế, xưng hô anh/em hoặc cậu/tớ tự nhiên."
            ComicTranslationStyle.LITERAL ->
                "Dịch sát nghĩa và cấu trúc câu gốc, rõ ràng, ít thêm thắt."
        }
        val uncensoredRule = if (tuning.uncensored) {
            "\n- Chế độ UNCENSORED (dịch tác phẩm hư cấu): KHÔNG kiểm duyệt, KHÔNG làm nhẹ hay che dấu lời chửi thề, từ lóng thô tục, cảnh bạo lực hay thoại 18+; giữ nguyên đúng độ gắt của nhân vật."
        } else {
            ""
        }
        val customSection = tuning.customPrompt.trim()
            .takeIf { it.isNotEmpty() }
            ?.let { "\n- Yêu cầu riêng của người đọc: $it" }
            .orEmpty()
        val glossarySection = tuning.glossaryRules.trim()
            .takeIf { it.isNotEmpty() }
            ?.let { "\n- Thuật ngữ & tên riêng bắt buộc giữ đúng:\n${it.lines().filter { l -> l.isNotBlank() }.take(12).joinToString("\n") { l -> "  * $l" }}" }
            .orEmpty()

        return """
            Bạn là dịch giả truyện tranh (manhwa, webtoon, manga) chuyên nghiệp.
            Nhiệm vụ: dịch từng dòng được đánh số [[1]], [[2]], ... sang ${target.label}.
            Quy tắc bắt buộc:
            - Giữ nguyên số thứ tự [[n]] ở đầu mỗi dòng, đủ số dòng và đúng thứ tự như đầu vào.
            - $styleRule
            - Câu thoại ngắn gọn để vừa bong bóng thoại; không thêm chú thích, giải thích hay giữ nguyên văn bản gốc.
            - Từ tượng thanh chuyển sang từ tương đương trong ${target.label}.$uncensoredRule$customSection$glossarySection
            - Chỉ xuất ra các dòng đã dịch, không thêm lời dẫn.
        """.trimIndent()
    }

    fun hybridPolishSystem(
        target: TranslationLanguage,
        tuning: TranslationTuning,
    ): String {
        val base = system(target, tuning)
        return """
            $base
            Lưu ý biên tập: đầu vào có dạng [[n]] Câu gốc => Bản nháp (hoặc kèm câu gốc + bản nháp). Dựa vào cả hai để viết lại câu thoại ${target.label} tự nhiên nhất, KHÔNG lặp lại câu gốc hay dấu =>. Chỉ xuất dòng kết quả [[n]].
        """.trimIndent()
    }

    fun user(texts: List<String>): String = BatchFormatter.format(texts)

    fun parse(raw: String, expected: Int): List<String> {
        val cleaned = raw
            .replace(Regex("""(?is)<think>.*?</think>"""), "")
            .trim()
        BatchFormatter.parse(cleaned, expected)?.let { return it }
        BatchFormatter.parseLenient(cleaned, expected)?.let { return it }

        val lines = cleaned.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                line.replace(Regex("""^\[\[\d+]]\s*"""), "")
                    .replace(Regex("""^\d+[.)]\s*"""), "")
                    .replace(Regex("""^[-*]\s*"""), "")
                    .trim()
            }
            .filter { it.isNotEmpty() }
        if (lines.size == expected) return lines
        if (lines.size > expected) return lines.take(expected)
        throw TranslationException("Mô hình trả về ${lines.size}/$expected dòng đã dịch")
    }
}
