package com.manhwatranslate.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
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
 */
object Motion {
    /** Thời lượng chuyển màn hình chính. */
    const val Screen = 300

    /** Thời lượng chuyển bảng, tab, danh mục, hộp thoại. */
    const val Panel = 240

    /** Thời lượng chuyển màu, icon, toggle. */
    const val Fast = 160

    /** Thời lượng thêm/xoá item trong danh sách. */
    const val Item = 220

    /** Đường cong giảm tốc mượt cho thành phần đi vào hoặc trượt trên màn hình. */
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Đường cong chuẩn cho độ mờ và màu sắc. */
    val Standard = FastOutSlowInEasing

    fun enter(durationMillis: Int = Panel) = tween<Float>(durationMillis, easing = Emphasized)

    fun fade(durationMillis: Int = Fast) = tween<Float>(durationMillis, easing = Standard)

    fun screenEnter(): EnterTransition =
        slideInHorizontally(tween(Screen, easing = Emphasized)) { it / 3 } +
            fadeIn(tween(Panel, easing = Standard))

    fun screenExit(): ExitTransition =
        slideOutHorizontally(tween(Screen, easing = Emphasized)) { -it / 5 } +
            fadeOut(tween(Fast, easing = Standard))

    fun screenPopEnter(): EnterTransition =
        slideInHorizontally(tween(Screen, easing = Emphasized)) { -it / 5 } +
            fadeIn(tween(Panel, easing = Standard))

    fun screenPopExit(): ExitTransition =
        slideOutHorizontally(tween(Screen, easing = Emphasized)) { it / 3 } +
            fadeOut(tween(Fast, easing = Standard))

    fun horizontalTabSlide(forward: Boolean): ContentTransform =
        if (forward) {
            (slideInHorizontally(tween(Panel, easing = Emphasized)) { it / 4 } +
                fadeIn(tween(Panel, easing = Standard))) togetherWith
                (slideOutHorizontally(tween(Panel, easing = Emphasized)) { -it / 6 } +
                    fadeOut(tween(Fast, easing = Standard)))
        } else {
            (slideInHorizontally(tween(Panel, easing = Emphasized)) { -it / 4 } +
                fadeIn(tween(Panel, easing = Standard))) togetherWith
                (slideOutHorizontally(tween(Panel, easing = Emphasized)) { it / 6 } +
                    fadeOut(tween(Fast, easing = Standard)))
        }

    fun panelVerticalEnter(): EnterTransition =
        slideInVertically(tween(Panel, easing = Emphasized)) { it / 5 } +
            fadeIn(tween(Panel, easing = Standard))

    fun panelVerticalExit(): ExitTransition =
        slideOutVertically(tween(Fast, easing = Standard)) { it / 5 } +
            fadeOut(tween(Fast, easing = Standard))

    fun dialogEnter(): EnterTransition =
        fadeIn(tween(Panel, easing = Standard)) +
            scaleIn(tween(Panel, easing = Emphasized), initialScale = 0.94f)

    fun dialogExit(): ExitTransition =
        fadeOut(tween(Fast, easing = Standard)) +
            scaleOut(tween(Fast, easing = Standard), targetScale = 0.96f)
}
