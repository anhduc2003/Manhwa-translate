package com.manhwatranslate.core.web

/**
 * Các giai đoạn phối hợp trong vòng đời dịch truyện tự động trên trình duyệt web.
 */
enum class WebAutoPhase(val title: String) {
    SCAN("Quét DOM & Ảnh"),
    FETCH("Mạng & Tải Ảnh"),
    DECODE("Giải Mã & Bộ Nhớ"),
    PIPELINE("OCR & Xử Lý Ảnh"),
    TRANSLATE("Dịch Thuật AI"),
    APPLY("Áp Dụng & Phản Hồi"),
}

/**
 * 6 nhóm Skill tự động đồng bộ hoàn toàn trong trình đọc web.
 * Mỗi Skill liên kết tín hiệu với các Skill còn lại qua [WebAutoOrchestrator]
 * để tự động giải cứu ảnh, bảo toàn bộ nhớ, tối ưu tốc độ và phục hồi lỗi.
 */
enum class WebAutoSkill(
    val number: Int,
    val title: String,
    val summary: String,
    val primaryPhase: WebAutoPhase,
) {
    DOM_HARVEST_SYNC(
        number = 1,
        title = "Quét DOM & SPA Đồng Bộ",
        summary = "Phát hiện ảnh truyện chính xác, theo dõi chuyển chương SPA/virtual scroll và loại rác giao diện.",
        primaryPhase = WebAutoPhase.SCAN,
    ),
    LAZY_MEDIA_RESCUE(
        number = 2,
        title = "Giải Cứu Ảnh Lazy & Nguồn Ẩn",
        summary = "Khai thác data-src, srcset, thẻ picture, khử placeholder và ép tải chủ động không bỏ sót trang đầu/cuối.",
        primaryPhase = WebAutoPhase.SCAN,
    ),
    NETWORK_THROTTLE_SHIELD(
        number = 3,
        title = "Khiên Mạng, Cookie & Sạch Quảng Cáo",
        summary = "Chặn quảng cáo/tracker, debounce DOM, mang Cookie WebView, xoay Referer/User-Agent và kiểm tra magic bytes.",
        primaryPhase = WebAutoPhase.FETCH,
    ),
    BAND_MEMORY_GUARD(
        number = 4,
        title = "Chia Dải Webtoon & Bảo Toàn RAM",
        summary = "Cấp phát trang theo MB bộ đệm thật và trần heap của máy, nhả đệm sớm khi gọi API, cắt dải theo hàng ít chữ và cache JPEG LRU.",
        primaryPhase = WebAutoPhase.DECODE,
    ),
    OCR_SCRIPT_SYNERGY(
        number = 5,
        title = "Hợp Lực OCR & Khóa Ngôn Ngữ Chương",
        summary = "Tự khóa ngôn ngữ chương sau 3 vùng đầu, kết hợp ML Kit/EasyOCR/ONNX, lọc SFX, xóa nền sạch và co chữ vừa bóng.",
        primaryPhase = WebAutoPhase.PIPELINE,
    ),
    BATCH_LLM_RESILIENCE(
        number = 6,
        title = "Điều Phối Dịch Thuật & Phục Hồi Lỗi",
        summary = "Chạy một lượt theo bộ dịch đã chọn, parser JSON khoan dung, kiểm chứng bản dịch thật và tự thử lại trang lỗi.",
        primaryPhase = WebAutoPhase.TRANSLATE,
    ),
}

/**
 * 50 công cụ hỗ trợ dịch web tự động hoàn toàn (#1..#50).
 * Mỗi công cụ gắn chặt vào một [WebAutoSkill] và tham gia thực thi đồng bộ trong trình đọc web.
 */
enum class WebAutoTool(
    val number: Int,
    val skill: WebAutoSkill,
    val phase: WebAutoPhase,
    val title: String,
    val description: String,
    val requiresAdBlock: Boolean = false,
) {
    // --- Skill 1: DOM_HARVEST_SYNC (#1..#9) ---
    DOM_IMAGE_SELECTOR(
        1, WebAutoSkill.DOM_HARVEST_SYNC, WebAutoPhase.SCAN,
        "Quét ảnh toàn DOM", "Quét toàn bộ phần tử <img> mới xuất hiện trong tài liệu trang truyện.",
    ),
    SPA_HISTORY_SYNC(
        2, WebAutoSkill.DOM_HARVEST_SYNC, WebAutoPhase.SCAN,
        "Đồng bộ SPA chuyển chương", "Bắt sự kiện doUpdateVisitedHistory để reset và quét lại chương mới không cần tải lại.",
    ),
    VIEWPORT_COLUMN_CHECK(
        3, WebAutoSkill.DOM_HARVEST_SYNC, WebAutoPhase.SCAN,
        "Đo bề rộng cột đọc", "Đối chiếu kích thước thẻ <img> và khung cha nhằm nhận đúng khung tranh đầu chương.",
    ),
    UI_ASSET_EXCLUSION(
        4, WebAutoSkill.DOM_HARVEST_SYNC, WebAutoPhase.SCAN,
        "Lọc rác logo & avatar", "Loại bỏ icon, avatar, emoji, badge dựa trên tên lớp, alt và đường dẫn.",
    ),
    BANNER_ASPECT_FILTER(
        5, WebAutoSkill.DOM_HARVEST_SYNC, WebAutoPhase.SCAN,
        "Lọc banner ngang dẹt", "Bỏ qua ảnh quá nhỏ hoặc banner ngang tỉ lệ lệch lớn để tập trung vào trang truyện.",
    ),
    AREA_THRESHOLD_GUARD(
        6, WebAutoSkill.DOM_HARVEST_SYNC, WebAutoPhase.SCAN,
        "Ngưỡng diện tích hiển thị", "Kiểm tra diện tích tối thiểu tránh nhận nhầm nút điều hướng thành trang truyện.",
    ),
    DEDUP_SRC_REGISTRY(
        7, WebAutoSkill.DOM_HARVEST_SYNC, WebAutoPhase.APPLY,
        "Sổ nhớ URL đã dịch", "Áp dụng ngay ảnh đã dịch từ __mtDoneSrc khi site tái tạo nút DOM.",
    ),
    CONNECTED_DOM_REBIND(
        8, WebAutoSkill.DOM_HARVEST_SYNC, WebAutoPhase.APPLY,
        "Tái liên kết nút DOM", "Tìm lại <img> tương ứng theo URL gốc nếu virtual scroll thay thế nút cũ.",
    ),
    ADAPTIVE_RESCAN_CADENCE(
        9, WebAutoSkill.DOM_HARVEST_SYNC, WebAutoPhase.SCAN,
        "Nhịp quét thích ứng", "Tự rút ngắn chu kỳ dò ảnh mới khi đang tải và giãn nhịp khi chương đã ổn định.",
    ),

    // --- Skill 2: LAZY_MEDIA_RESCUE (#10..#17) ---
    DATA_SRC_EXTRACTOR(
        10, WebAutoSkill.LAZY_MEDIA_RESCUE, WebAutoPhase.SCAN,
        "Đọc data-src / data-original", "Ưu tiên trích URL thật từ thuộc tính lazy thay cho ảnh giữ chỗ.",
    ),
    LAZY_ATTR_HARVESTER(
        11, WebAutoSkill.LAZY_MEDIA_RESCUE, WebAutoPhase.SCAN,
        "Thu hoạch lazy nâng cao", "Đọc data-lazy-src, data-url và data-cfsrc từ các theme truyện phổ biến.",
    ),
    SRCSET_HIGHRES_PICKER(
        12, WebAutoSkill.LAZY_MEDIA_RESCUE, WebAutoPhase.SCAN,
        "Chọn URL srcset sắc nét", "Phân tách data-srcset/srcset để lấy ảnh độ phân giải chuẩn.",
    ),
    PICTURE_SOURCE_PROBE(
        13, WebAutoSkill.LAZY_MEDIA_RESCUE, WebAutoPhase.SCAN,
        "Quét thẻ <picture>", "Truy xuất <source> bên trong <picture> cho định dạng WebP/AVIF hiện đại.",
    ),
    PLACEHOLDER_GIF_FILTER(
        14, WebAutoSkill.LAZY_MEDIA_RESCUE, WebAutoPhase.SCAN,
        "Khử ảnh chờ loading GIF", "Nhận diện và bỏ qua placeholder GIF, SVG hoặc ảnh spinner đang tải.",
    ),
    RELATIVE_URL_RESOLVER(
        15, WebAutoSkill.LAZY_MEDIA_RESCUE, WebAutoPhase.SCAN,
        "Chuẩn hóa URL tương đối", "Giải phân giải URL tương đối hoặc thiếu scheme thành liên kết HTTP(S) hợp lệ.",
    ),
    EAGER_LOADING_PROMOTER(
        16, WebAutoSkill.LAZY_MEDIA_RESCUE, WebAutoPhase.APPLY,
        "Ép tải chủ động eager", "Chuyển loading=\"eager\" và gỡ data-* cũ để trình duyệt không ghi đè ảnh đã dịch.",
    ),
    SMOOTH_OPACITY_REVEAL(
        17, WebAutoSkill.LAZY_MEDIA_RESCUE, WebAutoPhase.APPLY,
        "Hiện ảnh mượt & hoàn gốc", "Chuyển độ mờ mượt mà khi ảnh dịch nạp xong và hoàn ảnh gốc nếu lỗi.",
    ),

    // --- Skill 3: NETWORK_THROTTLE_SHIELD (#18..#25) ---
    AD_HOST_INTERCEPTOR(
        18, WebAutoSkill.NETWORK_THROTTLE_SHIELD, WebAutoPhase.FETCH,
        "Chặn tên miền quảng cáo", "Chặn request tới EasyList, EasyPrivacy, Peter Lowe và danh sách nội bộ.",
        requiresAdBlock = true,
    ),
    CSS_SLOT_HIDING(
        19, WebAutoSkill.NETWORK_THROTTLE_SHIELD, WebAutoPhase.SCAN,
        "CSS ẩn slot quảng cáo", "Chèn CSS ẩn tức thì khung quảng cáo, Taboola, Outbrain và banner cookie.",
        requiresAdBlock = true,
    ),
    DEBOUNCED_DOM_CLEANER(
        20, WebAutoSkill.NETWORK_THROTTLE_SHIELD, WebAutoPhase.SCAN,
        "Dọn DOM mượt theo nhịp", "Debounce MutationObserver khi quét quảng cáo/overlay để WebView cuộn mượt 60fps.",
        requiresAdBlock = true,
    ),
    COOKIE_SESSION_BRIDGE(
        21, WebAutoSkill.NETWORK_THROTTLE_SHIELD, WebAutoPhase.FETCH,
        "Đồng bộ Cookie phiên đọc", "Chuyển tiếp Cookie của WebView vào yêu cầu tải ảnh native.",
    ),
    REFERER_HOTLINK_ROTATOR(
        22, WebAutoSkill.NETWORK_THROTTLE_SHIELD, WebAutoPhase.FETCH,
        "Xoay Referer vượt hotlink", "Thử tải có Referer rồi tự bỏ Referer khi CDN chặn hotlink chéo miền.",
    ),
    AGENT_SWAP_RETRY(
        23, WebAutoSkill.NETWORK_THROTTLE_SHIELD, WebAutoPhase.FETCH,
        "Xoay vòng User-Agent", "Tự động thử lại giữa Chrome Mobile và Chrome Desktop khi bị từ chối.",
    ),
    MIME_MAGIC_SNIFFER(
        24, WebAutoSkill.NETWORK_THROTTLE_SHIELD, WebAutoPhase.FETCH,
        "Kiểm tra định dạng ảnh", "Đọc header magic bytes (JPEG/PNG/WebP/AVIF) phân biệt trang HTML báo lỗi.",
    ),
    DOWNLOAD_SEMAPHORE_CAP(
        25, WebAutoSkill.NETWORK_THROTTLE_SHIELD, WebAutoPhase.FETCH,
        "Điều tiết luồng tải ảnh", "Giới hạn song song hợp lý chống nghẽn băng thông và 429 Too Many Requests.",
    ),

    // --- Skill 4: BAND_MEMORY_GUARD (#26..#33) ---
    BOUNDS_PRE_SAMPLER(
        26, WebAutoSkill.BAND_MEMORY_GUARD, WebAutoPhase.DECODE,
        "Đo khung inJustDecodeBounds", "Tính tỷ lệ thu mẫu trước khi nạp pixel vào RAM để tránh cấp phát thừa.",
    ),
    PIXEL_BUDGET_ALLOCATOR(
        27, WebAutoSkill.BAND_MEMORY_GUARD, WebAutoPhase.DECODE,
        "Ngân sách bộ nhớ theo heap", "Ước lượng bộ đệm thật của mỗi trang (~24 byte/điểm ảnh) để trang dài chạy một mình thay vì tràn RAM.",
    ),
    READING_BUFFER_RELEASE(
        28, WebAutoSkill.BAND_MEMORY_GUARD, WebAutoPhase.DECODE,
        "Nhả RAM khi chờ mạng", "Giải phóng phần lớn buffer đọc ngay khi chuyển sang pha chờ API dịch.",
    ),
    ADAPTIVE_WEBTOON_SLICER(
        29, WebAutoSkill.BAND_MEMORY_GUARD, WebAutoPhase.DECODE,
        "Phân dải webtoon siêu dài", "Tự động chia nhỏ trang dài thành từng băng xử lý độc lập ổn định.",
    ),
    QUIETEST_ROW_SEAM_FINDER(
        30, WebAutoSkill.BAND_MEMORY_GUARD, WebAutoPhase.PIPELINE,
        "Tìm hàng rảnh cắt an toàn", "Chọn hàng pixel ít chi tiết nhất gần biên để không cắt ngang dòng thoại.",
    ),
    OVERLAP_SEAM_PATCHER(
        31, WebAutoSkill.BAND_MEMORY_GUARD, WebAutoPhase.PIPELINE,
        "Vá đè mép dải liền mạch", "Chồng vùng biên khi xóa chữ và vẽ thoại để triệt tiêu vết nối giữa các dải.",
    ),
    FAST_JPEG_CACHE_ENCODER(
        32, WebAutoSkill.BAND_MEMORY_GUARD, WebAutoPhase.APPLY,
        "Nén JPEG tốc độ cao", "Xuất trang hoàn chỉnh dạng JPEG sắc nét để WebView nạp tức thì.",
    ),
    LRU_CHAPTER_MEMORY_TRIM(
        33, WebAutoSkill.BAND_MEMORY_GUARD, WebAutoPhase.APPLY,
        "Dọn cache ảnh theo heap", "Tự cắt cache JPEG đã dịch theo tỉ lệ heap (tối đa 64MB) để đọc liên tục nhiều chương không giật.",
    ),

    // --- Skill 5: OCR_SCRIPT_SYNERGY (#34..#41) ---
    CHAPTER_SCRIPT_LOCK(
        34, WebAutoSkill.OCR_SCRIPT_SYNERGY, WebAutoPhase.PIPELINE,
        "Khóa ngôn ngữ theo chương", "Tự nhận diện ngôn ngữ chung từ 3 vùng đầu để tăng tốc OCR cả chương.",
    ),
    MULTI_ENGINE_OCR_FUSION(
        35, WebAutoSkill.OCR_SCRIPT_SYNERGY, WebAutoPhase.PIPELINE,
        "Hợp lực bộ OCR đa hệ", "Phối hợp ML Kit và EasyOCR Gen2 (CTD-1024 + EasyOCR) mượt mà theo cài đặt.",
    ),
    ONNX_HARDWARE_DISPATCH(
        36, WebAutoSkill.OCR_SCRIPT_SYNERGY, WebAutoPhase.PIPELINE,
        "Tăng tốc phần cứng & luồng nền", "Chạy ONNX NNAPI/XNNPACK và xử lý ảnh trên Dispatchers.Default tách UI.",
    ),
    DIALOGUE_REGION_GROUPER(
        37, WebAutoSkill.OCR_SCRIPT_SYNERGY, WebAutoPhase.PIPELINE,
        "Gom bóng thoại & chống nghiêng", "Nhóm các dòng rời thành khung thoại hợp lý và khử góc nghiêng vô cớ.",
    ),
    SFX_NOISE_FILTER(
        38, WebAutoSkill.OCR_SCRIPT_SYNERGY, WebAutoPhase.PIPELINE,
        "Tách hiệu ứng âm thanh SFX", "Phân loại chữ tượng thanh nghệ thuật để giữ nguyên nét vẽ gốc của họa sĩ.",
    ),
    CLEAN_PLATE_TEXT_ERASER(
        39, WebAutoSkill.OCR_SCRIPT_SYNERGY, WebAutoPhase.PIPELINE,
        "Xóa chữ & phục hồi nền sạch", "Tạo mặt nạ đến từng nét chữ; vùng không xoá được thì phục hồi nguyên bản và báo lại thay vì vẽ đè.",
    ),
    BUBBLE_AUTO_FIT_LAYOUT(
        40, WebAutoSkill.OCR_SCRIPT_SYNERGY, WebAutoPhase.PIPELINE,
        "Tự cân cỡ chữ bóng thoại", "Đo vùng trống bóng thoại để tự xuống dòng và chọn cỡ chữ; khung thu nhỏ hơn hộp chữ gốc sẽ bị bỏ.",
    ),
    AUTO_COLOR_ENHANCER(
        41, WebAutoSkill.OCR_SCRIPT_SYNERGY, WebAutoPhase.PIPELINE,
        "Tự động tô màu trang xám", "Áp dụng model tô màu tích hợp cho trang truyện đen trắng khi kích hoạt.",
    ),

    // --- Skill 6: BATCH_LLM_RESILIENCE (#42..#50) ---
    SINGLE_PASS_PROVIDER_ROUTER(
        42, WebAutoSkill.BATCH_LLM_RESILIENCE, WebAutoPhase.TRANSLATE,
        "Định tuyến 1 lượt bộ dịch chuẩn", "Dịch thẳng bằng API AI hoặc model đã chọn, tuyệt đối không dịch local đè lên.",
    ),
    CONTEXT_BATCH_PACKER(
        43, WebAutoSkill.BATCH_LLM_RESILIENCE, WebAutoPhase.TRANSLATE,
        "Gom ngữ cảnh theo trang", "Gửi toàn bộ thoại trên cùng một trang theo trình tự đọc để dịch mạch lạc.",
    ),
    THINKING_REASONING_PROMPT(
        44, WebAutoSkill.BATCH_LLM_RESILIENCE, WebAutoPhase.TRANSLATE,
        "Nhắc suy luận & kiểm chứng", "Áp dụng prompt phân tích đại từ, ngữ cảnh và tự rà soát cho mô hình AI/LLM.",
    ),
    LENIENT_JSON_PARSER(
        45, WebAutoSkill.BATCH_LLM_RESILIENCE, WebAutoPhase.TRANSLATE,
        "Parser JSON khoan dung", "Bóc tách kết quả dịch an toàn ngay cả khi LLM trả về markdown hoặc thiếu ngoặc.",
    ),
    REAL_TRANSLATION_VALIDATOR(
        46, WebAutoSkill.BATCH_LLM_RESILIENCE, WebAutoPhase.TRANSLATE,
        "Kiểm định bản dịch thật", "Xác minh văn bản sau dịch không trống và không lặp nguyên văn gốc.",
    ),
    SAFE_ORIGINAL_PRESERVER(
        47, WebAutoSkill.BATCH_LLM_RESILIENCE, WebAutoPhase.APPLY,
        "Bảo toàn gốc khi không có dịch", "Không bao giờ ghi đè ảnh bị xóa trắng nếu số vùng dịch thành công bằng 0.",
    ),
    FAILED_PAGE_REQUEUER(
        48, WebAutoSkill.BATCH_LLM_RESILIENCE, WebAutoPhase.APPLY,
        "Thử lại trang lỗi có giới hạn", "Trang lỗi được thử lại tối đa 2 lần rồi giữ ảnh gốc; nút Dịch ảnh mở khoá thử lại.",
    ),
    STAGE_TIMING_PROFILER(
        49, WebAutoSkill.BATCH_LLM_RESILIENCE, WebAutoPhase.APPLY,
        "Đo hiệu năng từng pha", "Tách bạch thời gian xử lý ảnh nội bộ và thời gian chờ API dịch đám mây.",
    ),
    CHAPTER_HEALTH_REPORTER(
        50, WebAutoSkill.BATCH_LLM_RESILIENCE, WebAutoPhase.APPLY,
        "Báo cáo sức khỏe cả chương", "Thống kê lỗi tải, trang thiếu chữ, trang SFX và cảnh báo chi tiết cho người đọc.",
    ),
    ;

    init {
        require(number in 1..50) { "Tool number must be 1..50, got $number" }
    }
}

/**
 * Thông số điều phối động do các Skill hợp lực tạo ra cho mỗi phiên đọc web.
 */
data class WebAutoExecutionPolicy(
    val autoTranslateEnabled: Boolean,
    val adBlockEnabled: Boolean,
    val readerModeEnabled: Boolean,
    val enabledSkills: Set<WebAutoSkill>,
    val activeTools: List<WebAutoTool>,
    val rescanIntervalMs: Long,
    val slowRescanIntervalMs: Long,
    val autoStartPauseMs: Long,
    val domCleanerDebounceMs: Long,
    val maxConcurrentDownloads: Int,
    val maxPagePixels: Int,
    /** Megabytes of page buffers the reader may hold at once; [PageMemory] says what one page costs. */
    val pixelBudgetUnits: Int,
    val jpegQuality: Int,
    val lockChapterScriptThreshold: Int,
    val retryAttempts: List<DownloadRetryStep>,
    val enableDomLazyRescue: Boolean,
    val enableSpaSync: Boolean,
    val enableMagicSniffer: Boolean,
    val enableSafeOriginalPreserve: Boolean,
) {
    data class DownloadRetryStep(
        val includeReferer: Boolean,
        val useDesktopAgent: Boolean,
        val delayMs: Long,
    )

    val activeSkillCount: Int get() = enabledSkills.size
    val activeToolCount: Int get() = activeTools.size

    /** Cấu hình JSON đồng bộ để tiêm trực tiếp vào WebView cho lớp JS (`Skill 1 + 2 + 3`). */
    fun toDomConfigJson(): String {
        return """{"domSync":${WebAutoSkill.DOM_HARVEST_SYNC in enabledSkills},"lazyRescue":$enableDomLazyRescue,"spaSync":$enableSpaSync,"adClean":$adBlockEnabled,"cleanerDebounceMs":$domCleanerDebounceMs,"minColWidth":220,"minArea":55000,"revealDelayMs":600}"""
    }
}

/**
 * Trạng thái tóm tắt của một Skill cùng số lượng công cụ đang hoạt động.
 */
data class WebAutoSkillSummary(
    val skill: WebAutoSkill,
    val enabled: Boolean,
    val activeToolCount: Int,
    val totalToolCount: Int,
)

/**
 * Bộ điều phối đồng bộ 6 Skill & 50 Công cụ dịch web tự động.
 * Khi một thông số hoặc tình trạng tải thay đổi, cả 6 Skill tự hiệu chỉnh phối hợp với nhau:
 * - Tắt AdBlock -> tự tắt các công cụ phụ thuộc mạng/DOM trong Skill 3 nhưng vẫn giữ Cookie/Hotlink shield.
 * - Có lỗi OOM -> Skill 6 báo tín hiệu về Skill 4 để siết chặt ngưỡng pixel & ưu tiên nhả bộ đệm sớm.
 * - Trang nhiều ảnh lỗi mạng -> Skill 6 báo về Skill 3 giảm luồng tải song song tránh bị giới hạn tốc độ.
 */
object WebAutoTools {

    const val TOTAL_TOOLS = 50
    const val TOTAL_SKILLS = 6

    val ALL_SKILLS: List<WebAutoSkill> = WebAutoSkill.entries
    val ALL_TOOLS: List<WebAutoTool> = WebAutoTool.entries

    fun toolsForSkill(skill: WebAutoSkill): List<WebAutoTool> =
        ALL_TOOLS.filter { it.skill == skill }

    fun buildPolicy(
        autoTranslateEnabled: Boolean = true,
        adBlockEnabled: Boolean = true,
        readerModeEnabled: Boolean = true,
        enabledSkills: Set<WebAutoSkill> = WebAutoSkill.entries.toSet(),
        memoryPressureMode: Boolean = false,
        rateLimitDetected: Boolean = false,
        preferredMaxPixels: Int = 12_000_000,
    ): WebAutoExecutionPolicy {
        val effectiveSkills = if (autoTranslateEnabled) enabledSkills else emptySet()
        val domSync = WebAutoSkill.DOM_HARVEST_SYNC in effectiveSkills
        val lazyRescue = WebAutoSkill.LAZY_MEDIA_RESCUE in effectiveSkills
        val networkShield = WebAutoSkill.NETWORK_THROTTLE_SHIELD in effectiveSkills
        val memoryGuard = WebAutoSkill.BAND_MEMORY_GUARD in effectiveSkills
        val ocrSynergy = WebAutoSkill.OCR_SCRIPT_SYNERGY in effectiveSkills
        val llmResilience = WebAutoSkill.BATCH_LLM_RESILIENCE in effectiveSkills

        val activeTools = ALL_TOOLS.filter { tool ->
            tool.skill in effectiveSkills && (!tool.requiresAdBlock || adBlockEnabled)
        }

        val cappedPixels = when {
            !memoryGuard -> preferredMaxPixels.coerceAtMost(6_500_000)
            memoryPressureMode -> preferredMaxPixels.coerceAtMost(6_000_000)
            else -> preferredMaxPixels.coerceAtMost(8_500_000)
        }

        val downloads = when {
            !networkShield -> 3
            rateLimitDetected -> 3
            memoryPressureMode -> 4
            else -> 6
        }

        val retryPlan = if (networkShield) {
            listOf(
                WebAutoExecutionPolicy.DownloadRetryStep(includeReferer = true, useDesktopAgent = false, delayMs = 0L),
                WebAutoExecutionPolicy.DownloadRetryStep(includeReferer = false, useDesktopAgent = false, delayMs = 80L),
                WebAutoExecutionPolicy.DownloadRetryStep(includeReferer = true, useDesktopAgent = true, delayMs = 180L),
            )
        } else {
            listOf(
                WebAutoExecutionPolicy.DownloadRetryStep(includeReferer = true, useDesktopAgent = false, delayMs = 0L),
            )
        }

        return WebAutoExecutionPolicy(
            autoTranslateEnabled = autoTranslateEnabled,
            adBlockEnabled = adBlockEnabled,
            readerModeEnabled = readerModeEnabled,
            enabledSkills = effectiveSkills,
            activeTools = activeTools,
            rescanIntervalMs = if (domSync) 850L else 1_400L,
            slowRescanIntervalMs = if (domSync) 2_200L else 3_000L,
            autoStartPauseMs = if (lazyRescue) 350L else 600L,
            domCleanerDebounceMs = if (networkShield) 240L else 400L,
            maxConcurrentDownloads = downloads,
            maxPagePixels = cappedPixels,
            // Megabytes of page buffers. One 8.5 MP strip peaks at ~260 MB of heap, so this holds
            // one tall strip plus a smaller page beside it and never two strips, and PageMemory
            // cuts it further on a device whose heap is smaller than that.
            pixelBudgetUnits = if (memoryPressureMode) 96 else 192,
            // The translated page is stretched over the reading column by the WebView, so JPEG
            // ringing around lettering is magnified. 92 keeps glyph edges crisp and costs a few
            // hundred KB more per strip than 85; under memory pressure 88 keeps more pages cached
            // instead.
            jpegQuality = if (memoryPressureMode) 88 else 92,
            lockChapterScriptThreshold = if (ocrSynergy) 2 else 999,
            retryAttempts = retryPlan,
            enableDomLazyRescue = lazyRescue,
            enableSpaSync = domSync,
            enableMagicSniffer = networkShield,
            enableSafeOriginalPreserve = llmResilience,
        )
    }

    fun summarizeSkills(policy: WebAutoExecutionPolicy): List<WebAutoSkillSummary> =
        ALL_SKILLS.map { skill ->
            val allInSkill = toolsForSkill(skill)
            val activeInSkill = policy.activeTools.count { it.skill == skill }
            WebAutoSkillSummary(
                skill = skill,
                enabled = skill in policy.enabledSkills,
                activeToolCount = activeInSkill,
                totalToolCount = allInSkill.size,
            )
        }
}
