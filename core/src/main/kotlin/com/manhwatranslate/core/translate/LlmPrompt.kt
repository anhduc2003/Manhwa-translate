package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning

/** Shared instruction builder & response parser across local GGUF and cloud LLM translators. */
object LlmPrompt {

    /** A whole page for a cloud model; on-device ceilings are lower and the provider caps them. */
    const val DEFAULT_CONTEXT_LINES = 120
    const val DEFAULT_CONTEXT_CHARS = Int.MAX_VALUE

    fun system(
        target: TranslationLanguage,
        tuning: TranslationTuning = TranslationTuning(),
        compact: Boolean = false,
        source: SourceScript = SourceScript.AUTO,
        language: SourceLanguage = SourceLanguage.AUTO,
    ): String {
        val vietnamese = target == TranslationLanguage.VIETNAMESE
        val styleRule = if (!vietnamese) {
            "Giữ văn phong tự nhiên, đúng vai vế và mức độ trang trọng của ngôn ngữ đích."
        } else when (tuning.comicStyle) {
            ComicTranslationStyle.NATURAL_CASUAL ->
                "Ưu tiên tôi–cậu cho quan hệ ngang hàng/thân thiết; em–anh cho yêu đương; " +
                    "con–mẹ/bố/cô/chú/bác/ông/bà cho gia đình. Với quan hệ chủ–tớ, đe dọa, " +
                    "sở hữu hoặc thoại 18+ áp đặt, dùng tao–mày/ta–ngươi nếu nguyên văn thể " +
                    "hiện rõ; không mặc định tôi–cậu cho mọi cảnh."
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
        // Manga and manhwa read on different axes. Naming the medium keeps the model from
        // flattening Japanese honorifics into webtoon slang (or the reverse) and tells it that a
        // vertical column is one sentence, not one line per column. An English scanlation of a
        // manga is still right-to-left, but its lettering is horizontal: claiming tategaki there
        // makes the model join unrelated lines into one sentence.
        val mangaTategaki = tuning.comicMode == ComicMode.MANGA && when {
            language == SourceLanguage.JAPANESE -> true
            language != SourceLanguage.AUTO -> false
            source == SourceScript.JAPANESE -> true
            source == SourceScript.LATIN || source == SourceScript.KOREAN ||
                source == SourceScript.CHINESE -> false
            else -> true
        }
        val modeRule = when {
            tuning.comicMode == ComicMode.MANGA && mangaTategaki ->
                "\n- Đây là manga Nhật: đọc từ phải sang trái, thoại thường xếp thành cột dọc. " +
                    "Dịch mỗi cụm cột thành câu xuôi chiều, giữ kính ngữ và sắc thái nhân vật; " +
                    "không thêm furigana hay chú thích."
            tuning.comicMode == ComicMode.MANGA ->
                "\n- Đây là manga Nhật: các panel đọc từ phải sang trái, nhưng chữ trên trang " +
                    "là chữ ngang (bản scanlation). Dịch từng dòng thành câu xuôi chiều, giữ " +
                    "kính ngữ và tên riêng; không thêm chú thích."
            else ->
                "\n- Đây là manhwa/webtoon: đọc từ trên xuống, thoại ngắn và nhịp nhanh; " +
                    "giữ giọng hiện đại, không thêm chú thích."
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

        // Scan lettering is set in full caps far more often than it is shouted, and a model told
        // nothing mirrors the source and answers a Spanish raw with VIETNAMESE IN ALL CAPS. The
        // rule only applies where the source can be written in Latin capitals.
        val capsRule = capsNote(language, source)

        // A Korean page needs the Korean rules; an English scanlation read off a Latin page
        // needs to be told so, or the model keeps looking for particles that are not there.
        // An explicitly picked language wins: a Spanish or Indonesian page told it is English
        // gets an English-shaped translation, which is what made those sources read worse.
        val sourceRule = if (language != SourceLanguage.AUTO) {
            val via = if (language == SourceLanguage.ENGLISH) "" else " không qua tiếng Anh"
            val pronounNote = if (vietnamese) {
                " và chọn đại từ xưng hô tiếng Việt theo đúng vai vế của từ xưng hô gốc"
            } else {
                ""
            }
            "\nNgôn ngữ nguồn: ${language.promptName}. Dịch thẳng từ ${language.promptName} sang " +
                "${target.label}$via; giữ nguyên tên riêng$pronounNote." +
                registerNote(language)
        } else when (source) {
            SourceScript.LATIN -> "\nNgôn ngữ nguồn: tiếng Anh (Latinh). Dịch tự nhiên, đúng nghĩa và sắc thái sang ${target.label}, giữ tên riêng."
            SourceScript.CHINESE -> "\nNgôn ngữ nguồn: tiếng Trung. Dịch tự nhiên, đúng nghĩa và sắc thái sang ${target.label}."
            SourceScript.JAPANESE -> "\nNgôn ngữ nguồn: tiếng Nhật. Dịch tự nhiên, đúng nghĩa và sắc thái sang ${target.label}."
            SourceScript.KOREAN -> "\nNgôn ngữ nguồn: tiếng Hàn. Dịch tự nhiên, đúng nghĩa và sắc thái sang ${target.label}."
            SourceScript.AUTO -> ""
        }

        if (!vietnamese) {
            val genericRules = """
                Bạn là dịch giả truyện tranh (manhwa, webtoon, manga) chuyên nghiệp.
                Nhiệm vụ: dịch từng dòng được đánh số [[1]], [[2]], ... sang ${target.label}.
                Quy tắc bắt buộc:
                - Giữ nguyên số thứ tự [[n]] ở đầu mỗi dòng, đủ số dòng và đúng thứ tự như đầu vào.
                - $styleRule
                - Giữ nhất quán cách xưng hô, tên riêng và thuật ngữ trong cả trang.
                - Câu thoại ngắn gọn để vừa bong bóng thoại; không thêm chú thích, giải thích hay giữ nguyên văn bản gốc.
                - Từ tượng thanh chuyển sang từ tương đương trong ${target.label}.$modeRule$capsRule$uncensoredRule$customSection$glossarySection
                - Chỉ xuất ra các dòng đã dịch, không thêm lời dẫn.
            """.trimIndent()
            return genericRules
        }

        // Told it is translating Korean, a model reading an English scanlation keeps looking for
        // Korean particles; naming the real source keeps it on the words in front of it.
        val role = if (language != SourceLanguage.AUTO && language != SourceLanguage.ENGLISH) {
            "Bạn là biên tập viên Việt hóa truyện tranh, đọc bản ${language.promptName} của một trang manhwa/webtoon."
        } else if (source == SourceScript.LATIN) {
            "Bạn là biên tập viên Việt hóa truyện tranh, đọc bản tiếng Anh của một trang manhwa/webtoon."
        } else {
            "Bạn là dịch giả truyện tranh Hàn Quốc/Nhật Bản sang tiếng Việt."
        }

        if (compact) {
            return """
                $role
                Dịch từng dòng [[1]], [[2]], ... giữ đủ số dòng và đúng thứ tự; chỉ xuất các dòng đã dịch.$sourceRule
                Xưng hô: mỗi cặp quan hệ dùng MỘT cặp đại từ nhất quán trong cảnh; chỉ đổi một lần khi cảnh đổi rõ rệt. Mặc định ngang hàng/thân: tôi–cậu; yêu đương: em–anh; gia đình: con–mẹ/bố/cô/chú/bác/ông/bà; người lạ/trang trọng: tôi–anh/chị. Chỉ dùng tao–mày khi nguyên văn thô lỗ/thách thức; chỉ dùng ta–ngươi khi cổ trang/kỳ ảo. Không trộn đại từ. Lời dẫn dùng cậu ấy/anh ấy/cô ấy/hắn.
                $styleRule$modeRule
                Câu thoại ngắn, tự nhiên như truyện tranh; giữ tên riêng; không thêm giải thích, không giữ câu gốc.$capsRule$uncensoredRule$customSection$glossarySection
            """.trimIndent()
        }

        return """
            $role
            Nhiệm vụ: dịch từng dòng được đánh số [[1]], [[2]], ... của MỘT TRANG, giữ đủ số dòng và đúng thứ tự.$sourceRule$modeRule

            TRƯỚC KHI DỊCH — đọc hết phần "BỐI CẢNH TRANG" (nếu có) để xác định:
            - ai đang nói với ai, vai vế/quan hệ (ngang hàng, thân, yêu đương, gia đình, cấp trên, người lạ, kẻ thù);
            - không khí cảnh (đời thường, hành động, cổ trang, kinh dị, hài);
            - nhân vật nào xưng gì với ai.

            QUY TẮC XƯNG HÔ (bắt buộc):
            - Mỗi cặp quan hệ dùng MỘT cặp đại từ nhất quán trong cùng một cảnh (mặc định cả trang). Không đổi giữa tôi/cậu/tao/mày/anh/em/cô/chị tùy tiện từng dòng.
            - Chỉ đổi cặp khi cảnh đổi rõ rệt (xa cách → thân mật, bình thường → cãi vã, hoặc vai vế đổi); đổi một lần rồi giữ tiếp, không quay lại cặp cũ giữa cảnh.
            - Mặc định quan hệ ngang hàng/thân thiết: tôi – cậu. Nếu nguyên văn cho thấy vai vế rõ rệt (chủ–tớ, cấp trên–cấp dưới, đe dọa, sở hữu, 18+ áp đặt), chọn cặp đại từ phù hợp với vai vế đó thay vì máy móc dùng tôi – cậu.
            - Yêu đương/thân mật: em – anh (nếu vai vế nữ lớn hơn: chị – em). Gia đình: con – mẹ/bố/cô/chú/bác/ông/bà; cháu – ông/bà/cô/chú. Trang trọng/người lạ: tôi – anh/chị. Bạn bè thân: tôi – cậu hoặc mình – cậu.
            - Chỉ dùng tao – mày khi nguyên văn thể hiện rõ sự thô lỗ, chửi thề, thách thức, đe dọa, sở hữu hoặc quan hệ chủ–tớ/đường phố; không dùng chỉ vì câu ngắn, câu cảm thán hay lời độc thoại.
            - Chỉ dùng ta – ngươi khi bối cảnh cổ trang/kỳ ảo/uy quyền và nguyên văn có đại từ cổ; không dùng cho isekai hiện đại nếu thoại đời thường.
            - Khi nhân vật nói với nhiều người, đổi cặp theo người nghe; với cùng một người thì giữ nguyên.
            - Lời dẫn, độc thoại, chú thích: dùng "cậu ấy/anh ấy/cô ấy/hắn" nhất quán; không dùng đại từ thoại trong lời dẫn.
            - Có thể lược bỏ đại từ nếu tiếng Việt tự nhiên hơn; nhưng khi đã chọn cặp thì không trộn.
            - Giữ tên riêng, biệt danh; không thay tên bằng đại từ.

            VĂN PHONG:
            - Dịch nghĩa và sắc thái, không dịch từng từ; câu thoại ngắn, nhịp tự nhiên như truyện tranh.
            - Dùng quán ngữ thoại Việt Nam (đấy, thế, chứ, đâu, rồi, mà, nhé) vừa phải; ưu tiên từ thuần Việt/đời thường, tránh từ Hán-Việt nặng và cấu trúc văn viết.
            - Tránh giữ cấu trúc danh từ tiếng Anh kiểu "cơ thể của X", "việc làm của X" khi tiếng Việt có cách nói gọn và tự nhiên hơn.
            - Đừng thêm "hãy", "bạn", "tôi" máy móc; có thể bỏ chủ ngữ khi câu vẫn rõ.
            - $styleRule
            - Giữ đúng mức độ chửi thề/thô tục của nguyên văn; không làm nhẹ hay nặng hơn.
            - Từ tượng thanh chuyển thành từ tương đương tiếng Việt. Tiếng rên/thở ngắn (Haa, Hnnng, Hng...) giữ âm tự nhiên tương đương, không dịch thành từ có nghĩa khác.
            - Không thêm chú thích, giải thích, không giữ nguyên câu gốc.
            - Câu thoại phải vừa bong bóng; không lan man.$capsRule

            TỰ KIỂM TRA trước khi xuất: cùng một cặp nhân vật phải dùng cùng một cặp đại từ trong mọi dòng; nếu thấy đổi, sửa lại. Chỉ xuất các dòng [[n]] đã dịch, không xuất lại bối cảnh hay lời dẫn.

            ĐỊNH DẠNG:
            - Giữ nguyên [[n]] ở đầu mỗi dòng, đủ số dòng, đúng thứ tự như đầu vào.
            - Chỉ xuất ra các dòng đã dịch, không thêm lời dẫn.$uncensoredRule$customSection$glossarySection
        """.trimIndent()
    }

    /**
     * How a source language marks politeness, which Vietnamese has to carry with pronouns. A
     * Spanish "tú" and an Indonesian "kamu" mean different things under the same translation.
     */
    private fun registerNote(language: SourceLanguage): String = when (language) {
        SourceLanguage.SPANISH ->
            "\n  * Tiếng Tây Ban Nha: tú/vos là thân mật, usted là lễ phép — chọn đại từ Việt theo đó. " +
                "\"tío/tía\" thường là cách gọi thân mật, không phải chú ruột; giữ ¡…! và ¿…? thành câu cảm thán/câu hỏi."
        SourceLanguage.INDONESIAN ->
            "\n  * Tiếng Indonesia: aku/kamu thân mật, saya/Anda lễ phép; thì và thể nằm ở trợ từ " +
                "(sudah, sedang, akan, belum) chứ không chia động từ. 'kakak' là anh/chị, 'adik' là em."
        SourceLanguage.PORTUGUESE ->
            "\n  * Tiếng Bồ Đào Nha: você thân mật, o senhor/a senhora lễ phép; phân biệt 'ser' và 'estar' khi chọn sắc thái."
        SourceLanguage.FRENCH ->
            "\n  * Tiếng Pháp: tu thân mật, vous lễ phép (hoặc số nhiều); chọn đại từ Việt theo đó."
        SourceLanguage.KOREAN ->
            "\n  * Tiếng Hàn: giữ đúng kính ngữ -요/-습니다 và cách gọi 형/오빠/누나/언니 thành anh/chị phù hợp giới tính người nói."
        SourceLanguage.CHINESE_SIMPLIFIED, SourceLanguage.CHINESE_TRADITIONAL ->
            "\n  * Tiếng Trung: 你 thân mật, 您 lễ phép; 哥/姐/弟/妹 là vai vế anh/chị/em, giữ đúng người nói."
        SourceLanguage.JAPANESE ->
            "\n  * Tiếng Nhật: kính ngữ さん/様/先輩 quyết định vai vế; chọn đại từ Việt theo đó."
        SourceLanguage.ENGLISH, SourceLanguage.THAI, SourceLanguage.AUTO -> ""
    }

    /**
     * Scan lettering is usually set in full caps whether or not anyone is shouting, and a model
     * reading it mirrors the case: a Spanish raw came back as "VẪN CHƯA QUYẾT ĐỊNH~" in every
     * bubble. The translation has to be cased the way the target language is written, whatever
     * the artwork did to the source.
     */
    private fun capsNote(language: SourceLanguage, source: SourceScript): String {
        val latin = (language != SourceLanguage.AUTO && language.script == SourceScript.LATIN) ||
            (language == SourceLanguage.AUTO && source == SourceScript.LATIN)
        if (!latin) return ""
        return "\n- Chữ trên ảnh scan thường in HOA toàn bộ (kể cả khi nhân vật không hét). Hãy viết " +
            "bản dịch bằng chữ hoa/thường đúng chuẩn, chỉ viết hoa đầu câu và tên riêng; tuyệt đối " +
            "không giữ kiểu in hoa cả câu."
    }

    /**
     * A single line the quality gate refused, re-asked with the reason. Small models fix a bad
     * line far more reliably when the sentence says what is wrong than when the whole page is
     * translated again.
     */
    fun repairUser(
        source: String,
        draft: String,
        issues: List<DialogueIssue>,
        target: TranslationLanguage = TranslationLanguage.VIETNAMESE,
    ): String = """
        Câu gốc: "$source"
        Bản dịch hiện tại: "$draft"
        Lỗi: ${DialogueQuality.describe(issues)}
        Dịch lại câu gốc thành MỘT câu thoại ${target.label} ngắn, đúng nghĩa, tự nhiên như truyện tranh.
        Không giữ nguyên câu gốc, không lặp từ, không thêm lời dẫn hay giải thích.
        Chỉ dùng chữ Quốc ngữ cho tiếng Việt (không viết chữ Hàn, Nhật hay Trung).
        Chỉ xuất đúng câu đã dịch.
    """.trimIndent()

    /**
     * The batch plus the rest of the page. A model that sees only its 24-line chunk cannot know
     * that the same two people have been addressing each other as "tôi/cậu" for the previous
     * three bubbles, so every batch carries the whole page as read-only context.
     */
    fun user(
        texts: List<String>,
        context: TranslationContext? = null,
        maxContextLines: Int = DEFAULT_CONTEXT_LINES,
        maxContextChars: Int = DEFAULT_CONTEXT_CHARS,
    ): String = buildString {
        val block = contextBlock(context, texts, maxContextLines, maxContextChars)
        if (block.isNotEmpty()) append(block).append('\n')
        append("CÁC DÒNG CẦN DỊCH (giữ nguyên [[n]], chỉ xuất phần này):\n")
        append(BatchFormatter.format(texts))
    }

    /**
     * Everything the model should know about the page before reading [texts]: where it is in the
     * chapter, and the whole page's dialogue in order. Read-only for the generator; a hybrid pass
     * that rewrites its own numbered input can prepend the same block.
     */
    fun contextBlock(
        context: TranslationContext?,
        texts: List<String> = emptyList(),
        maxLines: Int = DEFAULT_CONTEXT_LINES,
        maxChars: Int = DEFAULT_CONTEXT_CHARS,
    ): String = buildString {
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
        val allLines = context?.sourceLines.orEmpty()
            .map { it.replace('\n', ' ').trim() }
            .filter { it.isNotEmpty() }
            .budgeted(maxLines.coerceAtLeast(0), maxChars.coerceAtLeast(0))
        if (allLines.isNotEmpty() && allLines != texts) {
            append("BỐI CẢNH TRANG (toàn bộ thoại theo thứ tự, chỉ để hiểu ai nói với ai — KHÔNG dịch phần này):\n")
            allLines.forEachIndexed { index, line ->
                append(index + 1).append(". ").append(line).append('\n')
            }
        } else if (allLines.size > 1) {
            append("Danh sách dưới đây là toàn bộ thoại của trang; hãy đọc hết để giữ đúng quan hệ và xưng hô trước khi dịch.\n")
        }
    }

    /** Keeps the page's opening dialogue: the part that names the speakers and sets the scene. */
    private fun List<String>.budgeted(maxLines: Int, maxChars: Int): List<String> {
        if (isEmpty()) return this
        val kept = ArrayList<String>(size)
        var chars = 0
        for (line in this) {
            if (kept.size >= maxLines) break
            if (kept.isNotEmpty() && chars + line.length > maxChars) break
            kept += line
            chars += line.length
        }
        return kept
    }

    private fun looksLikePreamble(line: String): Boolean {
        val lower = line.lowercase()
        return lower.startsWith("dưới đây") ||
            lower.startsWith("sau đây") ||
            lower.startsWith("bản dịch") ||
            lower.startsWith("here is") ||
            lower.startsWith("here are") ||
            lower.startsWith("sure,") ||
            lower.startsWith("certainly")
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
        if (lines.size > expected) {
            // A chatty model opens with "Dưới đây là bản dịch:"; counted as a line it shifts every
            // translation by one, which is the page the user reads as "the prompt made it worse".
            val trimmed = lines.dropWhile { line -> looksLikePreamble(line) || line.endsWith(':') }
            if (trimmed.size == expected) return trimmed
            return (trimmed.takeIf { it.size > expected } ?: lines).take(expected)
        }
        throw TranslationException("Mô hình trả về ${lines.size}/$expected dòng đã dịch")
    }
}
