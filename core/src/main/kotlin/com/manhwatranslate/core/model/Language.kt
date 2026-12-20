package com.manhwatranslate.core.model

import kotlinx.serialization.Serializable

/**
 * The kind of comic the page comes from. Manhwa/webtoon is read top to bottom in wide panels;
 * manga is read right to left and Japanese lettering is often set in vertical columns. The mode
 * is persisted with the other settings so a reader can switch between the two without losing the
 * language they picked for either.
 */
@Serializable
enum class ComicMode(
    val label: String,
    val shortLabel: String,
    val description: String,
    val defaultSourceLanguage: SourceLanguage,
) {
    MANHWA(
        "Manhwa / Webtoon",
        "Manhwa",
        "Truyện Hàn/Trung, khung ngang, đọc trên xuống. Ưu tiên nhận diện chữ Latinh/Hàn.",
        SourceLanguage.AUTO,
    ),
    MANGA(
        "Manga / Truyện Nhật",
        "Manga",
        "Truyện Nhật, đọc phải sang trái, thoại thường xếp cột dọc. Ưu tiên nhận diện tiếng Nhật.",
        SourceLanguage.JAPANESE,
    ),
    ;

    val isManga: Boolean get() = this == MANGA
}

/** Writing system the detector should look for on the page. */
@Serializable
enum class SourceScript(val bcp47: String, val label: String, val shortLabel: String) {
    AUTO("und", "Tự động nhận diện", "Tự động"),
    LATIN("en", "Latinh (Anh, Tây Ban Nha…)", "Latinh"),
    KOREAN("ko", "Tiếng Hàn", "Hàn"),
    CHINESE("zh", "Tiếng Trung", "Trung"),
    JAPANESE("ja", "Tiếng Nhật", "Nhật"),
    ;

    val isAuto: Boolean get() = this == AUTO
}

/**
 * The language actually printed on the page. A Latin page used to be assumed English, so a Spanish
 * or Indonesian manhwa was sent to Google as English and to the model as "read the English
 * translation of a manhwa" — the reason those sources came back worse than English.
 */
@Serializable
enum class SourceLanguage(
    val bcp47: String,
    val label: String,
    val shortLabel: String,
    val promptName: String,
    val script: SourceScript,
) {
    AUTO("", "Tự động nhận diện", "Tự động", "", SourceScript.AUTO),
    ENGLISH("en", "Tiếng Anh", "Anh", "tiếng Anh", SourceScript.LATIN),
    SPANISH("es", "Tiếng Tây Ban Nha", "T.Ban Nha", "tiếng Tây Ban Nha", SourceScript.LATIN),
    INDONESIAN("id", "Tiếng Indonesia", "Indonesia", "tiếng Indonesia", SourceScript.LATIN),
    PORTUGUESE("pt", "Tiếng Bồ Đào Nha", "B.Đào Nha", "tiếng Bồ Đào Nha", SourceScript.LATIN),
    FRENCH("fr", "Tiếng Pháp", "Pháp", "tiếng Pháp", SourceScript.LATIN),
    KOREAN("ko", "Tiếng Hàn", "Hàn", "tiếng Hàn", SourceScript.KOREAN),
    CHINESE_SIMPLIFIED("zh-CN", "Tiếng Trung (giản thể)", "Trung giản thể", "tiếng Trung giản thể", SourceScript.CHINESE),
    CHINESE_TRADITIONAL("zh-TW", "Tiếng Trung (phồn thể)", "Trung phồn thể", "tiếng Trung phồn thể", SourceScript.CHINESE),
    JAPANESE("ja", "Tiếng Nhật", "Nhật", "tiếng Nhật", SourceScript.JAPANESE),
    THAI("th", "Tiếng Thái", "Thái", "tiếng Thái", SourceScript.AUTO),
    ;

    val isAuto: Boolean get() = this == AUTO

    /**
     * Marks that only this language prints. One inverted question mark or one tilde over an n is
     * already a decision, and a page of short shouts often holds nothing else — which is how a
     * Spanish raw was read as English and announced to the model as English.
     */
    private val strongMarks: List<String> get() = when (this) {
        SPANISH -> listOf("¿", "¡", "ñ", "ción")
        PORTUGUESE -> listOf("ã", "õ", "ção")
        else -> emptyList()
    }

    /**
     * Words that separate this language from the other Latin ones: "ahora" against "agora",
     * "también" against "também". They are worth two, so one is enough to name the page.
     */
    private val strongHints: List<String> get() = when (this) {
        SPANISH -> listOf(
            "usted", "ustedes", "vosotros", "vosotras", "está", "estás", "estoy", "estamos",
            "quiero", "tengo", "puedo", "hacer", "ahora", "también", "después", "entonces",
            "aquí", "quién", "cómo", "dónde", "cuándo", "muy", "más", "así", "gracias",
            "trabajo", "dinero", "chico", "chica", "señor", "señora", "tío", "tía", "verdad",
            "oiga", "deporte", "deportes", "entrenador", "entrenadora", "voleibol", "baloncesto",
            "fútbol", "continuará", "dije", "dijo", "hice", "hizo", "eres", "soy", "tienes",
            "sabes", "quieres", "puedes", "tiene",
        )
        PORTUGUESE -> listOf(
            "não", "você", "vocês", "uma", "isso", "obrigado", "obrigada", "muito",
            "também", "depois", "então", "agora", "trabalho", "dinheiro", "nós", "eles", "elas",
        )
        FRENCH -> listOf(
            "vous", "nous", "avec", "dans", "très", "être", "beaucoup", "toujours",
            "merci", "bonjour", "monsieur", "madame", "est", "pas", "une",
        )
        INDONESIAN -> listOf(
            "yang", "tidak", "aku", "kamu", "dengan", "untuk", "saya", "kita", "kami", "sudah",
            "belum", "tapi", "karena", "mereka", "banget", "kepada",
        )
        else -> emptyList()
    }

    /** Ordinary words that are common but not unique to this language. */
    private val hints: List<String> get() = when (this) {
        SPANISH -> listOf("el", "la", "los", "las", "que", "de", "del", "un", "una", "es", "en")
        INDONESIAN -> listOf("dan", "ini", "itu")
        PORTUGUESE -> listOf("para", "mas", "mais", "como", "com")
        FRENCH -> listOf("que", "qui", "quoi", "ce", "cette", "mon", "ton", "son", "pour", "les", "des")
        else -> emptyList()
    }

    companion object {
        /**
         * Guesses the Latin language from the words on the page. Wrong guesses cost quality, so
         * only clear evidence counts and everything else stays English, the most common source.
         */
        /** The language a batch is really in: the picked one, else read off the script and words. */
        fun forPage(script: SourceScript, texts: List<String>): SourceLanguage = when (script) {
            SourceScript.KOREAN -> KOREAN
            SourceScript.CHINESE -> CHINESE_SIMPLIFIED
            SourceScript.JAPANESE -> JAPANESE
            SourceScript.LATIN -> sniffLatin(texts)
            SourceScript.AUTO -> detect(texts)
        }

        /** Auto mode: the script first, then the Latin words. */
        fun detect(texts: List<String>): SourceLanguage {
            val sample = texts.joinToString(" ")
            return when {
                sample.any { it in '\uAC00'..'\uD7A3' || it in '\u1100'..'\u11FF' } -> KOREAN
                sample.any { it in '\u3040'..'\u30FF' } -> JAPANESE
                sample.any { it in '\u4E00'..'\u9FFF' } -> CHINESE_SIMPLIFIED
                else -> sniffLatin(texts)
            }
        }

        fun sniffLatin(texts: List<String>): SourceLanguage {
            val joined = texts.joinToString(" ").lowercase().replace(WHITESPACE, " ")
            if (joined.isBlank()) return ENGLISH
            // Punctuation stays in one sample so the inverted marks survive; words are read from a
            // second sample with punctuation turned into spaces, so "¿Qué," still counts "qué".
            val marks = " $joined "
            val words = " " + joined.replace(NON_WORD, " ").replace(WHITESPACE, " ").trim() + " "
            val ranked = listOf(SPANISH, INDONESIAN, PORTUGUESE, FRENCH).map { language ->
                language to language.evidence(marks, words)
            }
            val best = ranked.maxByOrNull { it.second.score } ?: return ENGLISH
            // Ordinary function words ("que", "les", "com") are shared by several of these
            // languages; on their own they say nothing. Only a marker of the language's own can
            // name the page.
            return if (best.second.score >= 2 && best.second.strong > 0) best.first else ENGLISH
        }

        private val WHITESPACE = Regex("""\s+""")
        private val NON_WORD = Regex("""[^\p{L}\p{M}\s]+""")

        private data class Evidence(val score: Int, val strong: Int)

        /**
         * One inverted mark or one language-only word is already a decision; ordinary function
         * words only add up to one, so a page of English cannot be talked into another language
         * by a stray "la" or "de". [Evidence.strong] is kept apart because a language with only
         * shared words must not win.
         */
        private fun SourceLanguage.evidence(marks: String, words: String): Evidence {
            val strong = strongMarks.count { marks.contains(it) } +
                strongHints.count { words.contains(" $it ") }
            val weak = hints.count { words.contains(" $it ") }
            return Evidence(score = strong * 2 + weak, strong = strong)
        }
    }
}

/** Languages the app can translate into (and, for cloud providers, from). */
@Serializable
enum class TranslationLanguage(
    val code: String,
    val label: String,
    val englishLabel: String,
    val mlkitSupported: Boolean,
) {
    VIETNAMESE("vi", "Tiếng Việt", "Vietnamese", true),
    ENGLISH("en", "Tiếng Anh", "English", true),
    KOREAN("ko", "Tiếng Hàn", "Korean", true),
    JAPANESE("ja", "Tiếng Nhật", "Japanese", true),
    CHINESE_SIMPLIFIED("zh-Hans", "Tiếng Trung (giản thể)", "Chinese (Simplified)", false),
    CHINESE_TRADITIONAL("zh-Hant", "Tiếng Trung (phồn thể)", "Chinese (Traditional)", false),
    THAI("th", "Tiếng Thái", "Thai", true),
    INDONESIAN("id", "Tiếng Indonesia", "Indonesian", true),
    MALAY("ms", "Tiếng Mã Lai", "Malay", true),
    FILIPINO("tl", "Tiếng Philippines", "Filipino", false),
    SPANISH("es", "Tiếng Tây Ban Nha", "Spanish", true),
    FRENCH("fr", "Tiếng Pháp", "French", true),
    GERMAN("de", "Tiếng Đức", "German", true),
    PORTUGUESE("pt", "Tiếng Bồ Đào Nha", "Portuguese", true),
    RUSSIAN("ru", "Tiếng Nga", "Russian", true),
    ARABIC("ar", "Tiếng Ả Rập", "Arabic", true),
    HINDI("hi", "Tiếng Hindi", "Hindi", true),
    TURKISH("tr", "Tiếng Thổ Nhĩ Kỳ", "Turkish", true),
    ITALIAN("it", "Tiếng Ý", "Italian", true),
    ;

    /** Code the on-device ML Kit model expects (it ignores script subtags). */
    val mlkitCode: String get() = when (this) {
        CHINESE_SIMPLIFIED, CHINESE_TRADITIONAL -> "zh"
        FILIPINO -> "tl"
        else -> code
    }

    /** Flores-200 language tag expected by NLLB-200 ONNX models. */
    val nllbCode: String get() = when (this) {
        VIETNAMESE -> "vie_Latn"
        ENGLISH -> "eng_Latn"
        KOREAN -> "kor_Hang"
        JAPANESE -> "jpn_Jpan"
        CHINESE_SIMPLIFIED -> "zho_Hans"
        CHINESE_TRADITIONAL -> "zho_Hant"
        THAI -> "tha_Thai"
        INDONESIAN -> "ind_Latn"
        MALAY -> "zsm_Latn"
        FILIPINO -> "tgl_Latn"
        SPANISH -> "spa_Latn"
        FRENCH -> "fra_Latn"
        GERMAN -> "deu_Latn"
        PORTUGUESE -> "por_Latn"
        RUSSIAN -> "rus_Cyrl"
        ARABIC -> "arb_Arab"
        HINDI -> "hin_Deva"
        TURKISH -> "tur_Latn"
        ITALIAN -> "ita_Latn"
    }

    companion object {
        val supportedByMlKit: List<TranslationLanguage> = entries.filter { it.mlkitSupported }
        fun fromCode(code: String?): TranslationLanguage? =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) }
    }
}

/** Where translations come from. */
@Serializable
enum class TranslationProviderType(
    val label: String,
    val requiresApiKey: Boolean,
    val hint: String,
    /** True when the backend computes on this phone instead of waiting on a server. */
    val runsOnDevice: Boolean = false,
) {
    FREE_AUTO(
        label = "Miễn phí tích hợp sẵn",
        requiresApiKey = false,
        hint = "Không cần API key. Tự chuyển giữa Google Dịch và MyMemory khi một nguồn bị chặn " +
            "hoặc hết hạn mức; ML Kit trên máy là chốt cuối nên trang không bị bỏ dở.",
    ),
    ON_DEVICE(
        label = "Trên máy (ML Kit)",
        requiresApiKey = false,
        hint = "Miễn phí, chạy offline sau khi tải gói ngôn ngữ (~30 MB). Chất lượng khá, phù hợp đọc nhanh.",
        runsOnDevice = true,
    ),
    GOOGLE_FREE(
        label = "Google Dịch (miễn phí)",
        requiresApiKey = false,
        hint = "Endpoint công khai của Google Dịch, không cần key. Dịch cả trang trong một lượt, " +
            "chất lượng tốt cho Hàn/Nhật/Trung.",
    ),
    MYMEMORY(
        label = "MyMemory (miễn phí)",
        requiresApiKey = false,
        hint = "Miễn phí, không cần key, hạn mức khoảng 5 000 từ mỗi ngày. Hợp làm nguồn dự phòng.",
    ),
    LIBRE_TRANSLATE(
        label = "LibreTranslate (máy chủ riêng)",
        requiresApiKey = false,
        hint = "Tự dựng server LibreTranslate là có bộ dịch miễn phí, không hạn mức và không phụ " +
            "thuộc bên thứ ba.",
    ),
    GOOGLE_CLOUD(
        label = "Google Cloud Translation",
        requiresApiKey = true,
        hint = "Cần API key Google Cloud Translation (v2). Chất lượng tốt, tính phí theo ký tự.",
    ),
    DEEPL(
        label = "DeepL",
        requiresApiKey = true,
        hint = "Cần API key DeepL. Chất lượng cao cho châu Âu, hỗ trợ tiếng Việt ở gói Pro.",
    ),
    OPENAI_COMPATIBLE(
        label = "OpenAI / tương thích",
        requiresApiKey = true,
        hint = "Dùng được với OpenAI, DeepSeek, Groq, OpenRouter. Chất lượng cao nhất vì dịch theo ngữ cảnh cả trang.",
    ),
    GEMINI(
        label = "Google Gemini",
        requiresApiKey = true,
        hint = "Cần API key Google AI Studio. Chất lượng cao, miễn phí trong hạn mức.",
    ),
    ;

    /** True for the sources that ship with the app and never ask the user for a key. */
    val isBuiltInFree: Boolean get() = this in BUILT_IN_FREE

    /**
     * True when the backend reads the user's own prompt. A machine-translation API has no place
     * for one, so the settings screen says so instead of letting the prompt look broken.
     */
    val acceptsCustomPrompt: Boolean
        get() = this == OPENAI_COMPATIBLE || this == GEMINI

    /**
     * How many batches may be in flight at once. A keyed cloud API is happy to answer several at a
     * time, which is most of the speed-up on a long page; the public endpoints count requests per
     * second and answer the surplus with a block, so they are given a narrower gate.
     */
    val parallelBatches: Int
        get() = when (this) {
            MYMEMORY -> 1
            GOOGLE_FREE, FREE_AUTO, LIBRE_TRANSLATE -> 2
            else -> 4
        }

    companion object {
        private val BUILT_IN_FREE = setOf(FREE_AUTO, GOOGLE_FREE, MYMEMORY, LIBRE_TRANSLATE)
    }
}

/** How much work the reader spends on finding every letter before translating it. */
@Serializable
enum class TranslationSpeedPreset(
    val label: String,
    val shortLabel: String,
    val hint: String,
) {
    FAST(
        label = "Nhanh",
        shortLabel = "Nhanh",
        hint = "Một lượt đọc thẳng, bỏ dò chữ phụ và bỏ đọc lại ở góc nghiêng — nhanh nhất, " +
            "đổi lại có thể sót chữ nhỏ hoặc chữ trong khung nghiêng.",
    ),
    BALANCED(
        label = "Cân bằng",
        shortLabel = "Cân bằng",
        hint = "Đọc thẳng rồi đọc lại hai góc nghiêng và dò thêm chữ bị sót — cân bằng giữa tốc độ và độ phủ.",
    ),
    QUALITY(
        label = "Chuẩn sâu",
        shortLabel = "Chuẩn sâu",
        hint = "Đọc mỗi dải ảnh ở độ phân giải cao hơn, luôn bật dò chữ bị sót và đọc lại mọi góc " +
            "nghiêng, vá nền ở độ chi tiết cao hơn; chậm hơn nhưng phủ chữ và giữ nền tốt nhất.",
    ),
}

/** Vietnamese manhwa/manga localization tone & pronoun register. */
@Serializable
enum class ComicTranslationStyle(
    val label: String,
    val shortLabel: String,
    val hint: String,
    val selfPronoun: String,
    val otherPronoun: String,
) {
    NATURAL_CASUAL(
        label = "Manhwa / Manga Casual",
        shortLabel = "Casual",
        hint = "Giọng khẩu ngữ tự nhiên kiểu truyện tranh webtoon/manga (Tôi / Cậu).",
        selfPronoun = "tôi",
        otherPronoun = "cậu",
    ),
    ACTION_RAW(
        label = "Hành động / Học đường (Gắt)",
        shortLabel = "Tao / Mày",
        hint = "Khẩu ngữ gắt, trực diện kiểu truyện hành động / bất lương (Tao / Mày).",
        selfPronoun = "tao",
        otherPronoun = "mày",
    ),
    FANTASY_XIANXIA(
        label = "Kiếm hiệp / Hệ thống / Isekai",
        shortLabel = "Ta / Ngươi",
        hint = "Văn phong cổ trang, tu tiên, hầm ngục, chuyển sinh (Ta / Ngươi).",
        selfPronoun = "ta",
        otherPronoun = "ngươi",
    ),
    ROMANCE(
        label = "Ngôn tình / Lãng mạn",
        shortLabel = "Anh / Em",
        hint = "Giọng thoại mềm mại, tình cảm (Em / Anh).",
        selfPronoun = "em",
        otherPronoun = "anh",
    ),
    LITERAL(
        label = "Nguyên bản / Chuẩn sách",
        shortLabel = "Nguyên bản",
        hint = "Giữ nguyên văn phong đầu ra của mô hình, không đổi xưng hô.",
        selfPronoun = "",
        otherPronoun = "",
    ),
}

/** Customizable decoding, prompt, style, and uncensored preferences shared across translators. */
@Serializable
data class TranslationTuning(
    val speedPreset: TranslationSpeedPreset = TranslationSpeedPreset.BALANCED,
    val comicStyle: ComicTranslationStyle = ComicTranslationStyle.NATURAL_CASUAL,
    val comicMode: ComicMode = ComicMode.MANHWA,
    val uncensored: Boolean = false,
    val customPrompt: String = "",
    val glossaryRules: String = "",
    val llmTemperature: Float = 0.22f,
)

