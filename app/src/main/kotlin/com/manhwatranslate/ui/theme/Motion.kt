package com.manhwatranslate.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith

/**
 * Hệ thống chuyển động (Motion) dùng chung cho toàn bộ ứng dụng:
 * - Chuyển màn hình NavHost dùng shared-axis slide đồng nhất.
 * - Chuyển tab, danh mục công cụ và sub-sheet dùng [horizontalTabSlide] theo hướng tiến/lùi.
 * - Dock, thanh thông báo, panel dùng [panelVerticalEnter] / [panelVerticalExit].
 *
 * Mọi thời lượng đi qua object này để một màn hình mới không tự đặt nhịp riêng và làm
 * cảm giác chuyển cảnh bị lệch.
 */
object Motion {
    /** Thời lượng chuyển màn hình chính (đi tới). */
    const val Screen = 320

    /** Thời lượng chuyển màn hình khi quay lại; pop ngắn hơn vì người dùng đã biết đích. */
    const val ScreenPop = 260

    /** Thời lượng chuyển bảng, tab, danh mục, hộp thoại. */
    const val Panel = 220

    /** Thời lượng chuyển màu, icon, toggle. */
    const val Fast = 140

    /** Thời lượng cho một thay đổi kích thước hoặc vị trí nhỏ (viên chọn tab, chip). */
    const val Normal = 180

    /** Thời lượng thêm/xoá item trong danh sách. */
    const val Item = 200

    /**
     * Đường cong giảm tốc mạnh: thành phần vào màn nhanh rồi chậm dần.
     * Dùng cho mọi thứ di chuyển vào từ ngoài.
     */
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /**
     * Đường cong cho thành phần rời màn: rời nhanh, không kéo lê.
     * Ngắn hơn [Emphasized] ở phần đầu nên exit cảm giác dứt khoát.
     */
    val Decelerate = FastOutLinearInEasing

    /** Đường cong chuẩn cho độ mờ và màu sắc. */
    val Standard = FastOutSlowInEasing

    fun enter(durationMillis: Int = Panel) = tween<Float>(durationMillis, easing = Emphasized)

    fun fade(durationMillis: Int = Fast) = tween<Float>(durationMillis, easing = Standard)

    /**
     * Shared-axis X with a touch of depth: the incoming screen travels a third of the width while
     * the outgoing one drifts a short way the other side and shrinks slightly, so the two read as
     * one surface sliding over another instead of two cards swapping places. The fade is delayed a
     * few frames so the incoming screen is already moving when it appears.
     */
    fun screenEnter(): EnterTransition =
        slideInHorizontally(tween(Screen, easing = Emphasized)) { it / 3 } +
            fadeIn(tween(Screen, easing = Standard, delayMillis = 48)) +
            scaleIn(tween(Screen, easing = Emphasized), initialScale = 0.94f)

    fun screenExit(): ExitTransition =
        slideOutHorizontally(tween(Screen, easing = Emphasized)) { -it / 8 } +
            fadeOut(tween(Screen / 2, easing = Standard)) +
            scaleOut(tween(Screen, easing = Emphasized), targetScale = 0.96f)

    fun screenPopEnter(): EnterTransition =
        slideInHorizontally(tween(ScreenPop, easing = Emphasized)) { -it / 8 } +
            fadeIn(tween(ScreenPop, easing = Standard, delayMillis = 32)) +
            scaleIn(tween(ScreenPop, easing = Emphasized), initialScale = 0.96f)

    fun screenPopExit(): ExitTransition =
        slideOutHorizontally(tween(ScreenPop, easing = Emphasized)) { it / 3 } +
            fadeOut(tween(ScreenPop / 2, easing = Standard)) +
            scaleOut(tween(ScreenPop, easing = Emphasized), targetScale = 0.94f)

    fun horizontalTabSlide(forward: Boolean): ContentTransform {
        val direction = if (forward) 1 else -1
        val enter = slideInHorizontally(tween(Panel, easing = Emphasized)) { direction * it / 4 } +
            fadeIn(tween(Panel, easing = Standard)) +
            scaleIn(tween(Panel, easing = Emphasized), initialScale = 0.97f)
        val exit = slideOutHorizontally(tween(Panel, easing = Emphasized)) { -direction * it / 10 } +
            fadeOut(tween(Fast, easing = Standard)) +
            scaleOut(tween(Panel, easing = Emphasized), targetScale = 0.97f)
        return enter togetherWith exit
    }

    fun panelVerticalEnter(): EnterTransition =
        slideInVertically(tween(Panel, easing = Emphasized)) { it / 5 } +
            fadeIn(tween(Panel, easing = Standard))

    fun panelVerticalExit(): ExitTransition =
        slideOutVertically(tween(Fast, easing = Decelerate)) { it / 5 } +
            fadeOut(tween(Fast, easing = Standard))

    fun dialogEnter(): EnterTransition =
        fadeIn(tween(Panel, easing = Standard)) +
            scaleIn(tween(Panel, easing = Emphasized), initialScale = 0.94f)

    fun dialogExit(): ExitTransition =
        fadeOut(tween(Fast, easing = Standard)) +
            scaleOut(tween(Fast, easing = Decelerate), targetScale = 0.96f)
}
