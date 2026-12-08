package com.manhwatranslate.core.model

import kotlinx.serialization.Serializable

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
    ONNX_NMT(
        label = "AI Dịch ONNX (NLLB / OPUS)",
        requiresApiKey = false,
        hint = "Model AI dịch thuật mã nguồn mở (NLLB-200 600M / OPUS-MT) chạy trực tiếp trên máy bằng CPU/GPU, " +
            "hỗ trợ Tiếng Việt, không cần server, API hay prompt.",
        runsOnDevice = true,
    ),
    LOCAL_LLM(
        label = "LLM Truyện Tranh (GGUF)",
        requiresApiKey = false,
        hint = "Chạy mô hình AI mã nguồn mở chuyên Tiếng Việt (Sailor2 1B, SeaLLMs 1.5B, Qwen2.5) trực tiếp trên máy, " +
            "đọc cả trang để giữ xưng hô, kiểm tra và dịch lại câu lỗi — không cần mạng hay API.",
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

    companion object {
        private val BUILT_IN_FREE = setOf(FREE_AUTO, GOOGLE_FREE, MYMEMORY, LIBRE_TRANSLATE)
    }
}

/** Speed vs beam-width / coverage quality preset for on-device translation models. */
@Serializable
enum class TranslationSpeedPreset(
    val label: String,
    val shortLabel: String,
    val hint: String,
    val beamWidth: Int,
    val lengthPenalty: Float,
    val minCoverageRatio: Float,
    val llmPredictMultiplier: Float,
    val llmCtxSize: Int,
) {
    FAST(
        label = "Nhanh (Beam 1)",
        shortLabel = "Nhanh",
        hint = "Ưu tiên tốc độ (Greedy 1 luồng), ít tốn pin, hợp đọc lướt.",
        beamWidth = 1,
        lengthPenalty = 0.95f,
        minCoverageRatio = 0.50f,
        llmPredictMultiplier = 1.8f,
        llmCtxSize = 768,
    ),
    BALANCED(
        label = "Cân bằng (Beam 3)",
        shortLabel = "Cân bằng",
        hint = "Cân bằng tốc độ và độ bám cấu trúc câu (khuyên dùng).",
        beamWidth = 3,
        lengthPenalty = 1.05f,
        minCoverageRatio = 0.65f,
        llmPredictMultiplier = 2.4f,
        llmCtxSize = 1024,
    ),
    QUALITY(
        label = "Chuẩn sâu (Beam 5)",
        shortLabel = "Chuẩn sâu",
        hint = "Chùm 5 nhánh + giữ đủ mọi vế câu, câu dài mượt và sát nghĩa nhất.",
        beamWidth = 5,
        lengthPenalty = 1.15f,
        minCoverageRatio = 0.72f,
        llmPredictMultiplier = 3.0f,
        llmCtxSize = 1536,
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
    val uncensored: Boolean = false,
    val customPrompt: String = "",
    val glossaryRules: String = "",
    val hybridNmtLlmEdit: Boolean = false,
    val llmTemperature: Float = 0.22f,
    val llmThreads: Int = 0,
)

