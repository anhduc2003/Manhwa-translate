package com.manhwatranslate.core.model

/** Where the lettering boxes come from. */
enum class OcrProviderType(
    val label: String,
    val hint: String,
) {
    ML_KIT(
        label = "ML Kit trên máy",
        hint = "Chạy offline, không cần server. Kết hợp comic-detector.onnx + ctd-seg-1024.onnx tích hợp sẵn.",
    ),
    EASY_OCR(
        label = "EasyOCR trên máy (ONNX)",
        hint = "Bộ dò CTD-1024 + nhận dạng EasyOCR Gen2: Latin/Tiếng Việt tích hợp sẵn, Anh/Hàn/Nhật/Trung tải thêm. Không cần server.",
    ),
}
