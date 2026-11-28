package com.manhwatranslate.core.model

/** Where the lettering boxes come from. */
enum class OcrProviderType(
    val label: String,
    val hint: String,
) {
    ML_KIT(
        label = "ML Kit trên máy",
        hint = "Chạy offline, không cần server. Kết hợp cùng mô hình dò chữ textnet.onnx trên máy.",
    ),
    PADDLE_ONNX(
        label = "PaddleOCR trên máy (ONNX)",
        hint = "Chạy PP-OCR trực tiếp trên điện thoại bằng ONNX Runtime (CPU/GPU), không cần server.",
    ),
    PADDLE_OCR(
        label = "PaddleOCR (server)",
        hint = "Gửi ảnh tới server PaddleOCR Hub Serving bạn tự chạy (Docker). Cần mạng tới server.",
    ),
}
