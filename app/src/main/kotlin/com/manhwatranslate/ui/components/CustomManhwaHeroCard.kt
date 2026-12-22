package com.manhwatranslate.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/**
 * Bộ thông số tuỳ biến riêng cho Hero Card.
 * Có thể tạo nhiều preset (Tím-San hô, Xanh-Tím, Đỏ-Đen...) rồi truyền vào CustomManhwaHeroCard.
 */
@Immutable
data class HeroStyleConfig(
    val cornerRadius: Dp = 28.dp,
    val gradientColors: List<Color> = listOf(
        Color(0xFF351078), // Tím neon đậm
        Color(0xFF8A19B5), // Tím magenta
        Color(0xFFE52D9B), // Hồng neon
    ),
    val borderColors: List<Color> = listOf(
        Color(0xCCB66CFF),
        Color(0xCCDE45E8),
        Color(0xCCFF75CB),
    ),
    val titleColor: Color = Color(0xFFFFFFFF),
    val subtitleColor: Color = Color(0xFFF6E9FF),
    val primaryBtnBg: Color = Color(0xFFF2DFFF),
    val primaryBtnContent: Color = Color(0xFF32105B),
    val secondaryBtnBg: Color = Color(0x663B1768),
    val secondaryBtnBorder: Color = Color(0x99E8C9FF),
    val secondaryBtnContent: Color = Color(0xFFFFFFFF),
    /** Độ rõ của ảnh truyện nền bên phải (0f = ẩn, 0.35f..0.55f = đẹp nhất). */
    val artAlpha: Float = 0.42f,
    /** Chuyển ảnh truyện về đơn sắc trước khi phủ màu để không bị chỏi màu nền. */
    val monochromeArt: Boolean = true,
    /** Chiếm tỷ lệ chiều ngang bên phải của thẻ (0.55f..0.75f). */
    val artWidthFraction: Float = 0.65f,
    /** Cụm từ cuối của tiêu đề được tô gradient neon, như "một chạm" trong bản thiết kế. */
    val titleHighlight: String = "một chạm",
    val titleHighlightColors: List<Color> = listOf(Color(0xFFFFE8FB), Color(0xFFFF63E0)),
)

@Composable
fun CustomManhwaHeroCard(
    onPickImages: () -> Unit,
    onCapture: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Dịch truyện\ntrong một chạm",
    subtitle: String = "Bản dịch được vẽ thẳng vào bong bóng thoại.",
    /**
     * Truyền R.drawable.bg_manhwa_collage, File, Uri hoặc URL ảnh.
     * Nếu null, thẻ sẽ tự vẽ họa tiết khung truyện mờ mặc định.
     */
    artModel: Any? = null,
    style: HeroStyleConfig = HeroStyleConfig(),
) {
    val shape = RoundedCornerShape(style.cornerRadius)
    val grayscaleFilter = remember(style.monochromeArt) {
        if (style.monochromeArt) {
            ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
        } else {
            null
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = style.gradientColors,
                    start = Offset(0f, 0f),
                    end = Offset(Float.POSITIVE_INFINITY, 220f),
                ),
            )
            .border(
                width = 1.2.dp,
                brush = Brush.horizontalGradient(style.borderColors),
                shape = shape,
            ),
    ) {
        // 1. Lớp ảnh nền Manhwa bên phải (hòa mờ dần từ trái sang phải)
        if (artModel != null) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithCache {
                        // One fade brush per size, built outside the draw pass: this box is redrawn
                        // whenever the hero scrolls, and a new gradient per frame allocated on the
                        // way to the GPU was pure garbage.
                        val fade = Brush.horizontalGradient(
                            0.0f to Color.Transparent,
                            0.34f to Color.Transparent,
                            0.62f to Color.Black.copy(alpha = 0.65f),
                            1.0f to Color.Black,
                        )
                        onDrawWithContent {
                            drawContent()
                            // Mặt nạ fade mượt từ trong suốt (bên trái) sang hiện rõ (bên phải)
                            drawRect(brush = fade, blendMode = BlendMode.DstIn)
                        }
                    },
            ) {
                AsyncImage(
                    model = artModel,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.CenterEnd,
                    colorFilter = grayscaleFilter,
                    alpha = style.artAlpha,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .fillMaxWidth(style.artWidthFraction),
                )
            }

            // Lớp phủ tint ấm đồng bộ ảnh truyện với nền hồng san hô
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to Color.Transparent,
                            0.50f to Color(0x287A22B8),
                            1.0f to Color(0x52F04CB8),
                        ),
                    ),
            )
        } else {
            FallbackManhwaPanels(modifier = Modifier.matchParentSize())
        }

        // 2. Ánh sáng ấm nhẹ góc phải trên (tạo chiều sâu như bản mẫu)
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0x55E879D4), Color.Transparent),
                        center = Offset(900f, 80f),
                        radius = 520f,
                    ),
                ),
        )

        // 3. Nội dung chữ & 2 nút bấm
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 22.dp),
        ) {
            // A small glass badge above the headline: a first-time user learns the app needs no
            // account before reading anything else.
            Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = Color(0xFFFFE8FB),
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Miễn phí · Không cần tài khoản",
                        color = Color(0xFFFFF0FC),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = buildAnnotatedString {
                    val highlightStart = title.indexOf(style.titleHighlight)
                    if (highlightStart >= 0) {
                        append(title.substring(0, highlightStart))
                        withStyle(
                            SpanStyle(
                                brush = Brush.linearGradient(style.titleHighlightColors),
                            ),
                        ) {
                            append(style.titleHighlight)
                        }
                    } else {
                        append(title)
                    }
                },
                color = style.titleColor,
                fontSize = 31.sp,
                lineHeight = 37.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.5).sp,
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = subtitle,
                color = style.subtitleColor,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Normal,
            )

            Spacer(Modifier.height(22.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Nút trái: Chọn ảnh (nền kem hồng nổi bật)
                Button(
                    onClick = onPickImages,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = style.primaryBtnBg,
                        contentColor = style.primaryBtnContent,
                    ),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = 2.dp,
                        pressedElevation = 0.dp,
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PhotoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Chọn ảnh",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Nút phải: Chụp ảnh (kính mờ + viền sáng)
                OutlinedButton(
                    onClick = onCapture,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.2.dp, style.secondaryBtnBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = style.secondaryBtnBg,
                        contentColor = style.secondaryBtnContent,
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PhotoCamera,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Chụp ảnh",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Họa tiết khung truyện dự phòng khi chưa gắn ảnh drawable/thư viện. */
@Composable
private fun FallbackManhwaPanels(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Color.White.copy(alpha = 0.14f)
        val fill = Color.White.copy(alpha = 0.06f)
        drawRoundRect(
            color = fill,
            topLeft = Offset(size.width * 0.56f, -16f),
            size = Size(size.width * 0.24f, size.height * 0.56f),
            cornerRadius = CornerRadius(18f, 18f),
        )
        drawRoundRect(
            color = stroke,
            topLeft = Offset(size.width * 0.56f, -16f),
            size = Size(size.width * 0.24f, size.height * 0.56f),
            cornerRadius = CornerRadius(18f, 18f),
            style = Stroke(width = 2.5f),
        )
        drawRoundRect(
            color = fill,
            topLeft = Offset(size.width * 0.82f, 18f),
            size = Size(size.width * 0.24f, size.height * 0.44f),
            cornerRadius = CornerRadius(16f, 16f),
        )
        drawOval(
            color = Color.White.copy(alpha = 0.12f),
            topLeft = Offset(size.width * 0.68f, size.height * 0.18f),
            size = Size(size.width * 0.16f, size.height * 0.22f),
        )
    }
}
