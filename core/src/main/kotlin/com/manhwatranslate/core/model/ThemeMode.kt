package com.manhwatranslate.core.model

import kotlinx.serialization.Serializable

/**
 * How the app chooses between the light and the dark palette. Dark stays the default so an
 * install that never touched this setting looks exactly like it did before the option existed,
 * and a settings blob written by an older build decodes to [DARK] instead of failing.
 */
@Serializable
enum class ThemeMode(
    val label: String,
    val description: String,
) {
    DARK(
        "Tối",
        "Nền tím than, hợp đọc truyện ban đêm và tiết kiệm pin trên màn hình OLED.",
    ),
    LIGHT(
        "Sáng",
        "Nền giấy ấm, dễ đọc ở ngoài trời và khi màn hình sáng.",
    ),
    SYSTEM(
        "Theo hệ thống",
        "Đổi theo chế độ Sáng/Tối mà điện thoại đang đặt.",
    ),
    ;

    /** Resolves the choice against the phone's own setting; [isSystemDark] is ignored otherwise. */
    fun isDark(isSystemDark: Boolean): Boolean = when (this) {
        DARK -> true
        LIGHT -> false
        SYSTEM -> isSystemDark
    }
}
