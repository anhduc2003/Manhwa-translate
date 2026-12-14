package com.manhwatranslate.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.manhwatranslate.ui.theme.Motion

/**
 * Nhấn xuống thì co nhẹ. Dùng `graphicsLayer` chứ không đổi kích thước: scale không
 * kích hoạt đo lại layout nên frame trong lúc nhấn không bị rơi.
 */
@Composable
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.965f,
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = tween(Motion.Fast, easing = Motion.Standard),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Ảnh thumbnail trong lưới đi qua đây để có sẵn một lớp nền trong lúc ảnh đang giải mã.
 * Không có lớp nền này thì mỗi thumbnail hiện ra từ trắng, và khi cuộn nhanh cả lưới nháy.
 */
@Composable
fun ThumbnailFrame(
    modifier: Modifier = Modifier,
    corner: Dp = 14.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = remember(corner) { RoundedCornerShape(corner) }
    Surface(
        modifier = modifier.clip(shape),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        content = { Box(content = content) },
    )
}

/**
 * Chấm báo trạng thái nhỏ, dùng chung cho badge trong thẻ và trong danh sách.
 * Vẽ bằng Surface tròn thay vì Canvas để không tạo thêm draw scope mỗi item.
 */
@Composable
fun StatusDot(
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color,
    diameter: Dp = 8.dp,
) {
    Surface(
        modifier = modifier.size(diameter),
        shape = RoundedCornerShape(percent = 50),
        color = color,
        content = {},
    )
}
