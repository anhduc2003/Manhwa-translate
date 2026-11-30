package com.manhwatranslate.core.model

/** How on-device ONNX models (Detection, OCR, Inpainting) use device hardware. */
enum class AccelerationMode(
    val label: String,
    val hint: String,
) {
    AUTO(
        label = "Tự động (CPU + GPU)",
        hint = "Dùng GPU/NPU qua NNAPI cho các mô hình kích thước cố định và XNNPACK đa luồng trên CPU.",
    ),
    GPU_NNAPI(
        label = "Ưu tiên GPU / NPU (NNAPI)",
        hint = "Đẩy tối đa suy luận sang NNAPI (GPU/NPU) khi thiết bị hỗ trợ, tự chuyển CPU nếu cần.",
    ),
    CPU_FAST(
        label = "CPU đa nhân (XNNPACK)",
        hint = "Chạy thuần CPU tối ưu SIMD đa luồng, ổn định trên mọi máy Android.",
    ),
}
