package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning

/** Shared instruction builder & response parser across local GGUF and cloud LLM translators. */
object LlmPrompt {

    fun system(
        target: TranslationLanguage,
        tuning: TranslationTuning = TranslationTuning(),
        compact: Boolean = false,
    ): String {
        val vietnamese = target == TranslationLanguage.VIETNAMESE
        val styleRule = if (!vietnamese) {
            "Giữ văn phong tự nhiên, đúng vai vế và mức độ trang trọng của ngôn ngữ đích."
        } else when (tuning.comicStyle) {
            ComicTranslationStyle.NATURAL_CASUAL ->
                "Ưu tiên tôi–cậu cho quan hệ ngang hàng/thân thiết; em–anh cho yêu đương; " +
                    "con–mẹ/bố/cô/chú/bác/ông/bà cho gia đình. Không dùng tao–mày trừ khi " +
                    "nguyên văn thật sự thô lỗ hoặc thách thức."
            ComicTranslationStyle.ACTION_RAW ->
                "Ưu tiên tao–mày cho quan hệ ngang hàng đối kháng/đường phố; nhưng vẫn giữ " +
                    "vai vế với người lớn, người lạ và gia đình (con/cháu/tôi – cô/chú/anh/chị). " +
                    "Không dùng tao–mày cho lời dẫn hay quan hệ thân mật bình thường."
            ComicTranslationStyle.FANTASY_XIANXIA ->
                "Ưu tiên ta–ngươi cho quan hệ cổ trang/uy quyền; gia đình và người thân dùng " +
                    "con–mẹ/cha, ta–con. Không dùng ta–ngươi cho isekai hiện đại nếu thoại đời thường."
            ComicTranslationStyle.ROMANCE ->
                "Ưu tiên em–anh cho cặp yêu đương; nữ lớn tuổi hơn có thể dùng chị–em. " +
                    "Ngoài cặp chính vẫn theo vai vế, không biến mọi 'tôi' thành 'em'."
            ComicTranslationStyle.LITERAL ->
                "Giữ đại từ sát nguyên văn, không tự đổi sang khẩu ngữ; vẫn phải nhất quán."
        }
        val continuityRule =
            "\n- Đây là MỘT CHƯƠNG nhiều trang dịch nối tiếp: câu mở đầu trang phải tiếp mạch câu " +
                "cuối của các trang trước, không lặp lại lời dẫn, không tóm tắt lại chuyện đã xảy ra.\n" +
                "- Nếu có phần CÁC CÂU ĐÃ DỊCH TRƯỚC ĐÓ TRONG CHƯƠNG, hãy đọc và giữ đúng tên riêng, cách gọi " +
                "và cặp đại từ đã dùng (ví dụ đã chốt em–anh thì không tự đổi sang tôi–cậu), trừ khi " +
                "cảnh đổi vai vế rõ ràng.\n" +
                "- Nếu có TÍN HIỆU XƯNG HÔ (오빠, 형, さん, 先輩, 您, 陛下…), hãy chọn cặp đại từ theo " +
                "đúng quan hệ và sắc thái mà tín hiệu đó nói, đừng đoán máy móc theo đại từ gốc."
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

        if (!vietnamese) {
            val genericRules = """
                Bạn là dịch giả truyện tranh (manhwa, webtoon, manga) chuyên nghiệp.
                Nhiệm vụ: dịch từng dòng được đánh số [[1]], [[2]], ... sang ${target.label}.
                Quy tắc bắt buộc:
                - Giữ nguyên số thứ tự [[n]] ở đầu mỗi dòng, đủ số dòng và đúng thứ tự như đầu vào.
                - $styleRule
                - Giữ nhất quán cách xưng hô, tên riêng và thuật ngữ trong cả trang.
                - Câu thoại ngắn gọn để vừa bong bóng thoại; không thêm chú thích, giải thích hay giữ nguyên văn bản gốc.$continuityRule
                - Từ tượng thanh chuyển sang từ tương đương trong ${target.label}.$uncensoredRule$customSection$glossarySection
                - Chỉ xuất ra các dòng đã dịch, không thêm lời dẫn.
            """.trimIndent()
            return genericRules
        }

        if (compact) {
            return """
                Bạn là dịch giả truyện tranh Hàn Quốc/Nhật Bản sang tiếng Việt.
                Dịch từng dòng [[1]], [[2]], ... giữ đủ số dòng và đúng thứ tự; chỉ xuất các dòng đã dịch.
                Xưng hô: mỗi cặp quan hệ dùng MỘT cặp đại từ nhất quán trong cảnh; chỉ đổi một lần khi cảnh đổi rõ rệt. Mặc định ngang hàng/thân: tôi–cậu; yêu đương: em–anh; gia đình: con–mẹ/bố/cô/chú/bác/ông/bà; người lạ/trang trọng: tôi–anh/chị. Chỉ dùng tao–mày khi nguyên văn thô lỗ/thách thức; chỉ dùng ta–ngươi khi cổ trang/kỳ ảo. Không trộn đại từ. Lời dẫn dùng cậu ấy/anh ấy/cô ấy/hắn.
                Nối mạch chương: câu mở đầu phải tiếp câu cuối trang trước; nếu có CÁC CÂU ĐÃ DỊCH TRƯỚC ĐÓ hoặc TÍN HIỆU XƯNG HÔ thì giữ đúng cặp đại từ và tên đã dùng.
                $styleRule
                Câu thoại ngắn, tự nhiên như truyện tranh; giữ tên riêng; không thêm giải thích, không giữ câu gốc.$uncensoredRule$customSection$glossarySection
            """.trimIndent()
        }

        return """
            Bạn là biên tập viên dịch truyện tranh Hàn Quốc/Nhật Bản sang tiếng Việt, chuyên webtoon/manhwa/manga.
            Nhiệm vụ: dịch từng dòng được đánh số [[1]], [[2]], ... của MỘT TRANG, giữ đủ số dòng và đúng thứ tự.
            Viết như bản dịch xuất bản: câu thoại tự nhiên đúng ngữ cảnh, KHÔNG dịch word-by-word; giữ nguyên tên riêng dạng Latinh và thuật ngữ đã có trong mục bối cảnh; từ tượng thanh chuyển sang từ tương đương tiếng Việt; không thêm chú thích hay lời dẫn.

            TRƯỚC KHI DỊCH — đọc hết phần "BỐI CẢNH TRANG" (nếu có) để xác định:
            - ai đang nói với ai, vai vế/quan hệ (ngang hàng, thân, yêu đương, gia đình, cấp trên, người lạ, kẻ thù);
            - không khí cảnh (đời thường, hành động, cổ trang, kinh dị, hài);
            - nhân vật nào xưng gì với ai.

            QUY TẮC XƯNG HÔ (bắt buộc):
            - Mỗi cặp quan hệ dùng MỘT cặp đại từ nhất quán trong cùng một cảnh (mặc định cả trang). Không đổi giữa tôi/cậu/tao/mày/anh/em/cô/chị tùy tiện từng dòng.
            - Chỉ đổi cặp khi cảnh đổi rõ rệt (xa cách → thân mật, bình thường → cãi vã, hoặc vai vế đổi); đổi một lần rồi giữ tiếp, không quay lại cặp cũ giữa cảnh.
            - Mặc định quan hệ ngang hàng/thân thiết: tôi – cậu. Ví dụ: nhân vật nữ AI xưng "tôi", gọi nam chính là "cậu"; nam chính xưng "tôi", gọi cô ấy là "cậu".
            - Yêu đương/thân mật: em – anh (nếu vai vế nữ lớn hơn: chị – em). Gia đình: con – mẹ/bố/cô/chú/bác/ông/bà; cháu – ông/bà/cô/chú. Trang trọng/người lạ: tôi – anh/chị. Bạn bè thân: tôi – cậu hoặc mình – cậu.
            - Chỉ dùng tao – mày khi nguyên văn thể hiện rõ sự thô lỗ, chửi thề, thách thức hoặc quan hệ đường phố; không dùng chỉ vì câu ngắn, câu cảm thán hay lời độc thoại.
            - Chỉ dùng ta – ngươi khi bối cảnh cổ trang/kỳ ảo/uy quyền và nguyên văn có đại từ cổ; không dùng cho isekai hiện đại nếu thoại đời thường.
            - Khi nhân vật nói với nhiều người, đổi cặp theo người nghe; với cùng một người thì giữ nguyên.
            - Lời dẫn, độc thoại, chú thích: dùng "cậu ấy/anh ấy/cô ấy/hắn" nhất quán; không dùng đại từ thoại trong lời dẫn.
            - Có thể lược bỏ đại từ nếu tiếng Việt tự nhiên hơn; nhưng khi đã chọn cặp thì không trộn.
            - Giữ tên riêng, biệt danh; không thay tên bằng đại từ.

            VĂN PHONG:
            - Dịch nghĩa và sắc thái, không dịch từng từ; câu thoại ngắn, nhịp tự nhiên như truyện tranh.
            - Dùng quán ngữ thoại Việt Nam (đấy, thế, chứ, đâu, rồi, mà, nhé) vừa phải; ưu tiên từ thuần Việt/đời thường, tránh từ Hán-Việt nặng và cấu trúc văn viết.
            - Đừng thêm "hãy", "bạn", "tôi" máy móc; có thể bỏ chủ ngữ khi câu vẫn rõ.
            - $styleRule
            - Giữ đúng mức độ chửi thề/thô tục của nguyên văn; không làm nhẹ hay nặng hơn.
            - Từ tượng thanh chuyển thành từ tương đương tiếng Việt.
            - Không thêm chú thích, giải thích, không giữ nguyên câu gốc.
            - Câu thoại phải vừa bong bóng; không lan man.

            NỐI MẠCH CHƯƠNG (đây là MỘT CHƯƠNG nhiều trang dịch nối tiếp):
            - Câu mở đầu trang phải tiếp đúng mạch câu cuối của trang trước (đọc phần CÁC CÂU ĐÃ DỊCH TRƯỚC ĐÓ TRONG CHƯƠNG nếu có); không lặp lại lời dẫn, không kể lại chuyện cũ, không tóm tắt lại đoạn vừa rồi.
            - Giữ đúng tên riêng, biệt danh và cặp đại từ đã chốt trong chương; nếu thấy trong phần ĐÃ CHỐT một cặp đang dùng thì không tự đổi.
            - Khi có TÍN HIỆU XƯNG HÔ của trang, chọn đại từ theo đúng quan hệ và sắc thái mà tín hiệu nêu (오빠/형/누나/언니/선배/씨/님, さん/くん/ちゃん/先輩/先生/お前/君, 您/师兄/师姐/师父/陛下…), không đoán theo đại từ gốc.
            - Không thêm câu dẫn kiểu "Trang trước…", "Tiếp theo…"; chỉ dịch thoại.

            TỰ KIỂM TRA trước khi xuất: cùng một cặp nhân vật phải dùng cùng một cặp đại từ trong mọi dòng; nếu thấy đổi, sửa lại. Chỉ xuất các dòng [[n]] đã dịch, không xuất lại bối cảnh hay lời dẫn.

            ĐỊNH DẠNG:
            - Giữ nguyên [[n]] ở đầu mỗi dòng, đủ số dòng, đúng thứ tự như đầu vào.
            - Chỉ xuất ra các dòng đã dịch, không thêm lời dẫn.$uncensoredRule$customSection$glossarySection
        """.trimIndent()
    }

    fun hybridPolishSystem(
        target: TranslationLanguage,
        tuning: TranslationTuning,
    ): String {
        // Hybrid rewriting runs on the same small local GGUF context as normal batch
        // translation, so it gets the compact rules rather than the full cloud prompt.
        val base = system(target, tuning, compact = true)
        return """
            $base
            Lưu ý biên tập: đầu vào có dạng [[n]] Câu gốc => Bản nháp (hoặc kèm câu gốc + bản nháp). Dựa vào cả hai để viết lại câu thoại ${target.label} tự nhiên nhất, KHÔNG lặp lại câu gốc hay dấu =>. Chỉ xuất dòng kết quả [[n]].
        """.trimIndent()
    }

    /**
     * The batch plus the rest of the page. A model that sees only its 24-line chunk cannot know
     * that the same two people have been addressing each other as "tôi/cậu" for the previous
     * three bubbles, so every batch carries the whole page as read-only context.
     */
    fun user(texts: List<String>, context: TranslationContext? = null): String = buildString {
        val page = buildString {
            if (context != null && context.pageIndex > 0) {
                append("Trang ").append(context.pageIndex)
                if (context.pageCount > 0) append('/').append(context.pageCount)
                append(". ")
            }
            if (!context?.chapterTitle.isNullOrBlank()) {
                append("Truyện/chương: ").append(context!!.chapterTitle.trim().take(120)).append(". ")
            }
            if (!context?.pageUrl.isNullOrBlank()) {
                append("Nguồn: ").append(context!!.pageUrl.trim().take(180))
            }
        }.trim()
        if (page.isNotEmpty()) {
            append("Bối cảnh: ").append(page).append('\n')
        }
        val earlier = context?.previousLines.orEmpty()
            .map { it.replace('\n', ' ').trim() }
            .filter { it.isNotEmpty() }
            .takeLast(40)
        if (earlier.isNotEmpty()) {
            append("CÁC CÂU ĐÃ DỊCH TRƯỚC ĐÓ TRONG CHƯƠNG (nguyên văn -> bản dịch; giữ đúng tên riêng, thuật ngữ và cách xưng hô đã dùng ở đây):\n")
            earlier.forEach { line -> append("- ").append(line).append('\n') }
            append('\n')
        }
        // The address terms the page uses are the only hard evidence of who is talking to whom;
        // naming them is what keeps a model from re-inventing the relationship per strip.
        val signals = context?.addressSignals.orEmpty()
        if (signals.isNotEmpty()) {
            append("TÍN HIỆU XƯNG HÔ TRONG TRANG (dùng để chọn đúng vai vế trước khi dịch):\n")
            signals.forEach { signal -> append("- ").append(signal.note()).append('\n') }
            append('\n')
        }
            append('\n')
        }
        val allLines = context?.sourceLines.orEmpty()
            .map { it.replace('\n', ' ').trim() }
            .filter { it.isNotEmpty() }
            .take(120)
        if (allLines.isNotEmpty() && allLines != texts) {
            append("BỐI CẢNH TRANG (toàn bộ thoại theo thứ tự, chỉ để hiểu ai nói với ai — KHÔNG dịch phần này):\n")
            allLines.forEachIndexed { index, line ->
                append(index + 1).append(". ").append(line).append('\n')
            }
            append('\n')
        } else if (allLines.size > 1) {
            append("Danh sách dưới đây là toàn bộ thoại của trang; hãy đọc hết để giữ đúng quan hệ và xưng hô trước khi dịch.\n\n")
        }
        append("CÁC DÒNG CẦN DỊCH (giữ nguyên [[n]], chỉ xuất phần này):\n")
        append(BatchFormatter.format(texts))
    }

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
        throw TranslationFailure("Mô hình trả về ${lines.size}/$expected dòng đã dịch", transient = false)
    }
}
