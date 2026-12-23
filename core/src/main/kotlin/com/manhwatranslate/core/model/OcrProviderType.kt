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
    PADDLE_ONNX(
        label = "PaddleOCR trên máy (ONNX)",
        hint = "Chạy trực tiếp trong ứng dụng bằng tiny_det / tiny_rec / small_rec.onnx tích hợp sẵn, không cần server.",
    ),
    PADDLE_OCR(
        label = "PaddleOCR (server)",
        hint = "Gửi ảnh tới server PaddleOCR Hub Serving bạn tự chạy (Docker). Cần mạng tới server.",
    ),
}
