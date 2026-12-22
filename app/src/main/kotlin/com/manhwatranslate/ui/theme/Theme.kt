package com.manhwatranslate.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Terracotta = Color(0xFFB54166)
val TerracottaDeep = Color(0xFF7A285B)
val Violet = Color(0xFF8B46FF)
val Gold = Color(0xFFE0A458)
val Paper = Color(0xFFFAF6F3)
val Ink = Color(0xFF221C1A)
val MutedInk = Color(0xFF6F625C)

/**
 * Hệ thống token màu mở rộng dùng chung trên toàn bộ Home, WebReader, Cài đặt, Canvas Studio & AI
 * để tất cả màn hình hiển thị đồng nhất tuyệt đối trên cả Light Mode và Dark Mode.
 */
@Immutable
data class AccentColors(
    // --- Hero section ---
    val heroStart: Color,
    val heroMiddle: Color,
    val heroEnd: Color,
    val onHero: Color,
    val onHeroMuted: Color,
    // --- Buttons / interactive ---
    val heroButton: Color,
    val onHeroButton: Color,
    // --- Selection / highlights ---
    val selection: Color,
    // --- Image overlays ---
    val imageScrim: Color,
    // --- Glow effects ---
    val glowStart: Color,
    val glowEnd: Color,
    // --- Accent pills ---
    val accentStart: Color,
    val accentEnd: Color,
    val accentPink: Color,
    // --- Status badges ---
    val statusSuccessBg: Color,
    val statusSuccessText: Color,
    val statusWarningBg: Color,
    val statusWarningText: Color,
    // --- Navigation ---
    val navBarBg: Color,
    val navIndicator: Color,
    // --- Sheets / bottom panels ---
    val sheetBg: Color,
    val hairline: Color,
    // --- Icon tiles ---
    val iconTileBg: Color,
    val iconTint: Color,
    // --- Backdrop: the gradient every screen sits on ---
    val backdropTop: Color,
    val backdropBottom: Color,
    // --- Card surfaces ---
    val cardTopHighlight: Color,
    // --- Chips ---
    val chipBg: Color,
    val chipSelected: Color,
    val onChipSelected: Color,
    // --- Navigation glow ---
    val navGlow: Color,
)

private val LightAccents = AccentColors(
    // Hero
    heroStart = Color(0xFF4E2D87),
    heroMiddle = Color(0xFF7B2C66),
    heroEnd = Color(0xFFA93C66),
    onHero = Color(0xFFFFFFFF),
    onHeroMuted = Color(0xE8FFFFFF),
    heroButton = Color(0xFFFFF5F8),
    onHeroButton = Color(0xFF4A152E),
    selection = Color(0xFFE0A458),
    imageScrim = Color(0x00000000),
    glowStart = Color(0x668B46FF),
    glowEnd = Color(0x55EC4899),
    accentStart = Color(0xFF7C3AED),
    accentEnd = Color(0xFFA855F7),
    accentPink = Color(0xFFDB2777),
    // Status
    statusSuccessBg = Color(0xFFDCFCE7),
    statusSuccessText = Color(0xFF15803D),
    statusWarningBg = Color(0xFFFEF3C7),
    statusWarningText = Color(0xFFB45309),
    // Nav
    navBarBg = Color(0xFAFFFDFB),
    navIndicator = Color(0xFFEDE2FF),
    // Sheets
    sheetBg = Color(0xFFFFFDFB),
    hairline = Color(0xFFEEE6F2),
    // Icons
    iconTileBg = Color(0xFFF3ECFA),
    iconTint = Color(0xFF4A2574),
    // Backdrop
    backdropTop = Color(0xFFFFFBF8),
    backdropBottom = Color(0xFFF5ECF6),
    cardTopHighlight = Color(0xFFFFFFFF),
    chipBg = Color(0xFFF1E9F8),
    chipSelected = Color(0xFF7C3AED),
    onChipSelected = Color(0xFFFFFFFF),
    navGlow = Color(0x55A855F7),
)

private val DarkAccents = AccentColors(
    // Hero
    heroStart = Color(0xFF350C99),
    heroMiddle = Color(0xFF4A12A8),
    heroEnd = Color(0xFFF42EE1),
    onHero = Color(0xFFFFFFFF),
    onHeroMuted = Color(0xE6F1E6FF),
    heroButton = Color(0xFFE9DDFF),
    onHeroButton = Color(0xFF2A0B63),
    selection = Color(0xFFF0C68B),
    imageScrim = Color(0x30000000),
    glowStart = Color(0xBFA86BFF),
    glowEnd = Color(0xAAF04CF0),
    accentStart = Color(0xFF6D17E2),
    accentEnd = Color(0xFFC34AF0),
    accentPink = Color(0xFFF42EE1),
    // Status
    statusSuccessBg = Color(0xFF10281F),
    statusSuccessText = Color(0xFF4ADE80),
    statusWarningBg = Color(0xFF2E2013),
    statusWarningText = Color(0xFFFBBF24),
    // Nav
    navBarBg = Color(0xF2150B3A),
    navIndicator = Color(0xFF6D17E2),
    // Sheets
    sheetBg = Color(0xFF0D0824),
    hairline = Color(0x26B98CFF),
    // Icons
    iconTileBg = Color(0xFF1B1250),
    iconTint = Color(0xFFF0E6FF),
    // Backdrop
    backdropTop = Color(0xFF0B0626),
    backdropBottom = Color(0xFF04020F),
    cardTopHighlight = Color(0x1FFFFFFF),
    chipBg = Color(0xFF1A1240),
    chipSelected = Color(0xFF8B4DFF),
    onChipSelected = Color(0xFFFFFFFF),
    navGlow = Color(0x99C34AF0),
)

val LocalAccents = staticCompositionLocalOf { DarkAccents }

private val LightColors = lightColorScheme(
    primary = Color(0xFF7C3AED),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE2FF),
    onPrimaryContainer = Color(0xFF2B0E5C),
    secondary = Color(0xFFDB2777),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF3ECFA),
    onSecondaryContainer = Color(0xFF3B146B),
    tertiary = Color(0xFF9A6A1F),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE7C4),
    onTertiaryContainer = Color(0xFF2C1C00),
    background = Paper,
    onBackground = Ink,
    surface = Color(0xFFFFFFFF),
    onSurface = Ink,
    surfaceVariant = Color(0xFFF3ECFA),
    onSurfaceVariant = MutedInk,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFDFB),
    surfaceContainer = Color(0xFFF8F2F9),
    surfaceContainerHigh = Color(0xFFF0E6F2),
    surfaceContainerHighest = Color(0xFFE6DCEB),
    outline = Color(0xFF9B8A99),
    outlineVariant = Color(0xFFE6DCEB),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    inverseSurface = Color(0xFF2A2130),
    inverseOnSurface = Color(0xFFF9F1FA),
    scrim = Color(0xFF000000),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8B4DFF),
    onPrimary = Color(0xFF1A0540),
    primaryContainer = Color(0xFF3A1D78),
    onPrimaryContainer = Color(0xFFF0E2FF),
    secondary = Color(0xFFF42EE1),
    onSecondary = Color(0xFF47043C),
    secondaryContainer = Color(0xFF2A1038),
    onSecondaryContainer = Color(0xFFF6D9FF),
    tertiary = Color(0xFFF0C68B),
    onTertiary = Color(0xFF3F2B00),
    tertiaryContainer = Color(0xFF5B4000),
    onTertiaryContainer = Color(0xFFFFE3B8),
    background = Color(0xFF050314),
    onBackground = Color(0xFFF6F1FF),
    surface = Color(0xFF0D0726),
    onSurface = Color(0xFFF6F1FF),
    surfaceVariant = Color(0xFF17103A),
    onSurfaceVariant = Color(0xFFAE9BD0),
    surfaceContainerLowest = Color(0xFF030110),
    surfaceContainerLow = Color(0xFF090521),
    surfaceContainer = Color(0xFF110A2E),
    surfaceContainerHigh = Color(0xFF181040),
    surfaceContainerHighest = Color(0xFF221452),
    outline = Color(0xFF8C7BB5),
    outlineVariant = Color(0xFF2A1B54),
    error = Color(0xFFFF6B81),
    onError = Color(0xFF4B0714),
    errorContainer = Color(0xFF6B1020),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFF4ECF7),
    inverseOnSurface = Color(0xFF261E2B),
    scrim = Color(0xFF000000),
)

/**
 * Token góc bo tròn dùng chung cho toàn app.
 * Giá trị nhỏ hơn ban đầu để border/thumbnail nhẹ hơn, ít gây tải layout.
 */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

private val Sans = FontFamily.SansSerif

private val AppTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 21.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.1).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.5.sp,
        lineHeight = 19.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.5.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.3.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 13.sp,
        letterSpacing = 0.3.sp,
    ),
)

@Composable
fun ManhwaTranslateTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalAccents provides if (darkTheme) DarkAccents else LightAccents,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}