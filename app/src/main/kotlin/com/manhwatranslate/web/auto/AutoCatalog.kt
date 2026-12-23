package com.manhwatranslate.web.auto

/** The six stages of the rewritten web auto-translate flow. */
enum class AutoSkill(val number: Int, val title: String, val summary: String) {
    PAGE_SCAN(
        1,
        "Quét ảnh truyện",
        "Chỉ nhận ảnh chương thật, bỏ logo, avatar, bình luận, biểu tượng và quảng cáo.",
    ),
    IMAGE_FETCH(
        2,
        "Tải ảnh an toàn",
        "Tải kèm cookie và referer, thử lại khi hotlink hoặc máy chủ trả 429/403.",
    ),
    MEMORY_DECODE(
        3,
        "Đọc ảnh tiết kiệm RAM",
        "Chia dải ảnh dài ở chiều rộng gốc và giữ ngân sách bộ nhớ của máy.",
    ),
    TEXT_TRANSLATE(
        4,
        "Dịch chữ trong ảnh",
        "OCR, xoá chữ gốc, vá nền và vẽ bản dịch theo phong cách trang.",
    ),
    PAGE_PUBLISH(
        5,
        "Áp dụng & khôi phục",
        "Thay ảnh đã dịch vào trang, giữ ảnh gốc khi lỗi và khôi phục khi cần.",
    ),
    CHAPTER_CACHE(
        6,
        "Lưu chương & dịch trước",
        "Lưu ảnh đã dịch vào lịch sử và dịch trước chương tiếp theo.",
    ),
}

/** One switchable capability inside a stage. */
enum class AutoTool(val skill: AutoSkill, val title: String, val description: String) {
    DOM_IMAGE_SCAN(AutoSkill.PAGE_SCAN, "Quét ảnh DOM", "Đọc mọi ảnh trong trang và xếp theo vị trí đọc."),
    LAZY_SOURCE_RESCUE(AutoSkill.PAGE_SCAN, "Đọc ảnh lazy/srcset", "Lấy đúng URL từ data-src, srcset và picture."),
    CHROME_FILTER(AutoSkill.PAGE_SCAN, "Lọc logo/avatar/bình luận", "Loại ảnh giao diện và ảnh bình luận khỏi chương."),
    AD_SLOT_FILTER(AutoSkill.PAGE_SCAN, "Lọc quảng cáo/banner", "Bỏ ảnh quảng cáo, banner và biểu tượng trang trí."),
    STABLE_URL_KEY(AutoSkill.PAGE_SCAN, "Khoá ảnh theo URL gốc", "Bỏ query/fragment để ảnh CDN đổi link không bị trùng."),

    COOKIE_FETCH(AutoSkill.IMAGE_FETCH, "Tải kèm cookie", "Dùng cookie của WebView khi tải ảnh."),
    REFERER_FETCH(AutoSkill.IMAGE_FETCH, "Tải kèm referer", "Gửi referer đúng trang chương để qua hotlink."),
    HOTLINK_RETRY(AutoSkill.IMAGE_FETCH, "Thử lại hotlink", "Thử lại với referer và user-agent khác khi bị chặn."),
    RATE_LIMIT_BACKOFF(AutoSkill.IMAGE_FETCH, "Chờ khi 429/403", "Tạm giãn nhịp tải khi máy chủ giới hạn."),
    CONTENT_TYPE_CHECK(AutoSkill.IMAGE_FETCH, "Kiểm tra định dạng ảnh", "Từ chối trang HTML hoặc dữ liệu không phải ảnh."),

    NATIVE_SLICE(AutoSkill.MEMORY_DECODE, "Chia dải giữ chiều rộng gốc", "Cắt ảnh dài ở dòng trống để không phải thu nhỏ."),
    REGION_DECODE(AutoSkill.MEMORY_DECODE, "Giải mã theo vùng", "Đọc từng dải bằng BitmapRegionDecoder."),
    PIXEL_BUDGET(AutoSkill.MEMORY_DECODE, "Giới hạn điểm ảnh", "Không vượt quá số điểm ảnh người dùng cho phép."),
    MEMORY_GATE(AutoSkill.MEMORY_DECODE, "Cổng ngân sách RAM", "Giữ tổng bộ đệm trang trong ngân sách heap."),
    OOM_RETRY(AutoSkill.MEMORY_DECODE, "Thử lại khi thiếu RAM", "Giảm ngân sách và thử lại thay vì làm sập ứng dụng."),

    ONNX_OCR(AutoSkill.TEXT_TRANSLATE, "OCR trên thiết bị", "Đọc chữ bằng mô hình nhận diện trên máy."),
    MLKIT_OCR(AutoSkill.TEXT_TRANSLATE, "OCR ML Kit dự phòng", "Dùng ML Kit khi mô hình trên máy không khả dụng."),
    TEXT_ERASE(AutoSkill.TEXT_TRANSLATE, "Xoá chữ gốc", "Xoá sạch chữ và viền chữ trước khi vẽ bản dịch."),
    BACKGROUND_FILL(AutoSkill.TEXT_TRANSLATE, "Vá nền thông minh", "Vá nền theo màu giấy, gradient hoặc mô hình LaMa."),
    STYLE_RENDER(AutoSkill.TEXT_TRANSLATE, "Vẽ theo phong cách trang", "Giữ cỡ chữ, độ nghiêng, màu mực và bóng đổ gốc."),

    LOCAL_IMAGE_SERVER(AutoSkill.PAGE_PUBLISH, "Phục vụ ảnh đã dịch", "Đưa ảnh đã dịch vào WebView qua máy chủ nội bộ."),
    ATOMIC_APPLY(AutoSkill.PAGE_PUBLISH, "Áp dụng ảnh không nhấp nháy", "Chỉ thay ảnh khi ảnh mới đã sẵn sàng."),
    FAILURE_FALLBACK(AutoSkill.PAGE_PUBLISH, "Giữ ảnh gốc khi lỗi", "Không để ảnh vỡ hoặc chữ gốc bị ghi đè khi lỗi."),
    RESET_RESTORE(AutoSkill.PAGE_PUBLISH, "Khôi phục ảnh gốc", "Trả lại đúng ảnh và thuộc tính gốc của trang."),
    PRIME_CACHE(AutoSkill.PAGE_PUBLISH, "Nạp sẵn ảnh đã lưu", "Thay ảnh đã dịch ngay khi trang vừa dựng."),

    CHAPTER_STORE(AutoSkill.CHAPTER_CACHE, "Lưu chương đã dịch", "Lưu ảnh đã dịch để mở lại không phải dịch lại."),
    JPEG_CACHE(AutoSkill.CHAPTER_CACHE, "Bộ nhớ đệm JPEG", "Giữ ảnh đã mã hoá trong bộ nhớ đệm có giới hạn."),
    PREFETCH_NEXT(AutoSkill.CHAPTER_CACHE, "Dịch trước chương sau", "Dịch ngầm chương kế tiếp khi đang đọc."),
    CHAPTER_LINKS(AutoSkill.CHAPTER_CACHE, "Dò chương tiếp theo", "Đọc link chương từ trang và chọn chương kế tiếp."),
    HISTORY_RESTORE(AutoSkill.CHAPTER_CACHE, "Khôi phục phiên đọc", "Khôi phục vị trí cuộn và ảnh đã dịch của chương.");

    val number: Int get() = ordinal + 1
}

/** The policy the rewritten reader runs with; the UI reads the same object. */
data class AutoPolicy(
    val enabledSkills: Set<AutoSkill>,
    val activeTools: List<AutoTool>,
    val autoStartPauseMs: Long,
    val rescanIntervalMs: Long,
    val slowRescanIntervalMs: Long,
    val maxPagePixels: Int,
    val jpegQuality: Int,
) {
    val activeSkillCount: Int get() = enabledSkills.size
    val activeToolCount: Int get() = activeTools.size
}

data class AutoSkillSummary(
    val skill: AutoSkill,
    val enabled: Boolean,
    val activeToolCount: Int,
    val totalToolCount: Int,
)

object AutoCatalog {

    const val TOTAL_SKILLS = 6
    const val TOTAL_TOOLS = 30

    val ALL_SKILLS: List<AutoSkill> = AutoSkill.entries

    fun toolsForSkill(skill: AutoSkill): List<AutoTool> = AutoTool.entries.filter { it.skill == skill }

    fun buildPolicy(
        autoTranslateEnabled: Boolean,
        adBlockEnabled: Boolean,
        readerModeEnabled: Boolean,
        enabledSkills: Set<AutoSkill>,
        memoryPressureMode: Boolean,
        rateLimitDetected: Boolean,
        preferredMaxPixels: Int,
    ): AutoPolicy {
        val skills = enabledSkills.intersect(AutoSkill.entries.toSet())
        val tools = skills.flatMap { toolsForSkill(it) }.filter { tool ->
            when (tool) {
                AutoTool.AD_SLOT_FILTER -> adBlockEnabled
                else -> true
            }
        }
        val maxPixels = preferredMaxPixels.coerceAtMost(
            when {
                memoryPressureMode -> 6_500_000
                else -> 8_500_000
            },
        )
        return AutoPolicy(
            enabledSkills = skills,
            activeTools = tools,
            autoStartPauseMs = when {
                !autoTranslateEnabled -> 0L
                memoryPressureMode -> 1_400L
                else -> 900L
            },
            rescanIntervalMs = when {
                rateLimitDetected -> 2_600L
                memoryPressureMode -> 2_000L
                else -> 1_500L
            },
            slowRescanIntervalMs = when {
                rateLimitDetected -> 6_000L
                memoryPressureMode -> 5_000L
                else -> 4_000L
            },
            maxPagePixels = maxPixels,
            jpegQuality = if (rateLimitDetected) 88 else 92,
        )
    }

    fun summarizeSkills(policy: AutoPolicy): List<AutoSkillSummary> = ALL_SKILLS.map { skill ->
        val tools = toolsForSkill(skill)
        AutoSkillSummary(
            skill = skill,
            enabled = skill in policy.enabledSkills,
            activeToolCount = tools.count { it in policy.activeTools },
            totalToolCount = tools.size,
        )
    }
}
