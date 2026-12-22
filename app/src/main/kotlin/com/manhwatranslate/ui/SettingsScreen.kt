package com.manhwatranslate.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontMode
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.FaceCoverage
import com.manhwatranslate.core.layout.FontLibrary
import com.manhwatranslate.core.layout.LetteringCoverage
import com.manhwatranslate.core.layout.ManhwaFonts
import com.manhwatranslate.core.model.ComicModePreference
import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.OcrProviderType
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.ThemeMode
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationProviderType
import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.scan.SfxSensitivity
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.translate.DownloadProgress
import com.manhwatranslate.ui.components.AppBackdrop
import com.manhwatranslate.ui.components.IconTile
import com.manhwatranslate.ui.components.ManhwaModalBottomSheet
import com.manhwatranslate.ui.components.ResponsiveContentFrame
import com.manhwatranslate.ui.theme.LocalAccents
import com.manhwatranslate.update.UpdatePhase
import com.manhwatranslate.update.UpdateState
import com.manhwatranslate.ui.theme.Motion
import java.util.Locale
import com.manhwatranslate.translate.ModelCatalog

// --- Bảng màu tinh chỉnh cho màn hình Cài đặt tối giản ---
internal data class SettingsPalette(
    val background: Color,
    val cardBg: Color,
    val cardBorder: Color,
    val divider: Color,
    val iconTileBg: Color,
    val iconTint: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val heroStart: Color,
    val heroMid: Color,
    val heroEnd: Color,
    val heroBorder: Color,
    val heroPrimaryBg: Color,
    val heroPrimaryText: Color,
    val heroSecondaryBg: Color,
    val heroSecondaryBorder: Color,
    val accentPurple: Color,
    val accentPink: Color,
    val successBg: Color,
    val successText: Color,
    val warningBg: Color,
    val warningText: Color,
    val sheetBg: Color,
)

@Composable
internal fun rememberSettingsPalette(): SettingsPalette {
    val scheme = MaterialTheme.colorScheme
    val accents = LocalAccents.current
    val dark = scheme.background.luminance() < 0.5f
    return remember(dark, scheme, accents) {
        SettingsPalette(
            background = scheme.background,
            cardBg = scheme.surface,
            cardBorder = scheme.outlineVariant,
            divider = accents.hairline,
            iconTileBg = accents.iconTileBg,
            iconTint = accents.iconTint,
            textPrimary = scheme.onBackground,
            textSecondary = scheme.onSurfaceVariant,
            heroStart = accents.heroStart,
            heroMid = accents.heroMiddle,
            heroEnd = accents.heroEnd,
            heroBorder = if (dark) accents.glowStart else Color(0x44FFFFFF),
            heroPrimaryBg = accents.heroButton,
            heroPrimaryText = accents.onHeroButton,
            heroSecondaryBg = if (dark) Color(0x22FFFFFF) else Color(0x26FFFFFF),
            heroSecondaryBorder = if (dark) Color(0x45FFFFFF) else Color(0x66FFFFFF),
            accentPurple = accents.accentStart,
            accentPink = accents.accentPink,
            successBg = accents.statusSuccessBg,
            successText = accents.statusSuccessText,
            warningBg = accents.statusWarningBg,
            warningText = accents.statusWarningText,
            sheetBg = accents.sheetBg,
        )
    }
}

private enum class SettingsSheet {
    SOURCE_LANG,
    TARGET_LANG,
    PROVIDER,
    OCR,
    API_KEY,
    LIBRE_SERVER,
    TYPOGRAPHY,
    FONT_LIBRARY,
    TRANSLATION_TUNING,
    APPEARANCE,
    ADVANCED,
    ABOUT,
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onPickFont: () -> Unit,
    onPickOnnxFile: (com.manhwatranslate.vision.OnnxOcrModelStore.FileKind) -> Unit = {},
    updateState: UpdateState = UpdateState(),
    onCheckUpdate: () -> Unit = {},
    onOpenUpdate: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    SettingsContent(
        settings = state.settings,
        configuredKeys = state.configuredKeys,
        snackbar = snackbar,
        apiKeyFor = { provider -> viewModel.apiKey(provider) },
        onUpdate = { transform -> viewModel.update(transform) },
        onSaveKey = { provider, key -> viewModel.saveApiKey(provider, key) },
        onTestKey = { provider, key ->
            viewModel.saveApiKey(provider, key)
            viewModel.testApiKey()
        },
        onTestOcr = { viewModel.testOcrServer() },
        onTestFree = { viewModel.testFreeSources() },
        onPickFont = onPickFont,
        installedOnnxPacks = state.installedOnnxPacks,
        downloadingOnnxPackId = state.downloadingOnnxPackId,
        onnxDownloadStage = state.onnxDownloadStage,
        onnxDownloadProgress = state.onnxDownloadProgress,
        hardwareStatus = state.hardwareStatus,
        onDownloadOnnxPack = { packId -> viewModel.downloadOnnxOcrPack(packId) },
        onPickOnnxFile = onPickOnnxFile,
        onClearCustomOnnx = { viewModel.clearCustomOnnxOcr() },
        onClearFont = { viewModel.clearFont() },
        onBack = onBack,
        updateState = updateState,
        onCheckUpdate = onCheckUpdate,
        onOpenUpdate = onOpenUpdate,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsContent(
    settings: AppSettings,
    configuredKeys: Set<TranslationProviderType>,
    snackbar: SnackbarHostState,
    apiKeyFor: (TranslationProviderType) -> String,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onSaveKey: (TranslationProviderType, String) -> Unit,
    onTestKey: (TranslationProviderType, String) -> Unit,
    onTestOcr: () -> Unit,
    onTestFree: () -> Unit,
    onPickFont: () -> Unit,
    installedOnnxPacks: Set<String>,
    downloadingOnnxPackId: String?,
    onnxDownloadStage: String,
    onnxDownloadProgress: DownloadProgress,
    hardwareStatus: String,
    onDownloadOnnxPack: (String) -> Unit,
    onPickOnnxFile: (com.manhwatranslate.vision.OnnxOcrModelStore.FileKind) -> Unit,
    onClearCustomOnnx: () -> Unit,
    onClearFont: () -> Unit,
    onBack: () -> Unit,
    updateState: UpdateState = UpdateState(),
    onCheckUpdate: () -> Unit = {},
    onOpenUpdate: () -> Unit = {},
) {
    val palette = rememberSettingsPalette()
    var activeSheet by remember { mutableStateOf<SettingsSheet?>(null) }

    AppBackdrop {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0),
            topBar = {
                ResponsiveContentFrame(maxWidth = 760.dp) {
                    SettingsTopBar(palette = palette, onBack = onBack)
                }
            },
        ) { padding ->
            ResponsiveContentFrame(
                maxWidth = 760.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                // 0. Cặp ngôn ngữ Bento đối xứng
                item {
                    BentoLanguageSelector(
                        palette = palette,
                        sourceLabel = if (settings.sourceLanguage != SourceLanguage.AUTO) {
                            settings.sourceLanguage.shortLabel
                        } else {
                            settings.sourceScript.shortLabel
                        },
                        targetLabel = settings.target.label,
                        onSourceClick = { activeSheet = SettingsSheet.SOURCE_LANG },
                        onTargetClick = { activeSheet = SettingsSheet.TARGET_LANG },
                    )
                }

                // 1. Thẻ trọng tâm duy nhất: Cấu hình động cho Bộ dịch đang dùng
                item {
                    ActiveProviderHeroCard(
                        palette = palette,
                        settings = settings,
                        hasApiKey = settings.provider in configuredKeys,
                        onConfigureApiKey = { activeSheet = SettingsSheet.API_KEY },
                        onTestApiKey = {
                            val key = apiKeyFor(settings.provider)
                            if (key.isBlank()) {
                                activeSheet = SettingsSheet.API_KEY
                            } else {
                                onTestKey(settings.provider, key)
                            }
                        },
                        onTestFreeSources = onTestFree,
                        onConfigureLibre = { activeSheet = SettingsSheet.LIBRE_SERVER },
                        onOpenTuning = { activeSheet = SettingsSheet.TRANSLATION_TUNING },
                        onChangeProvider = { activeSheet = SettingsSheet.PROVIDER },
                    )
                }

                // 2. Động cơ & nhận diện
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingsSectionLabel("Động cơ & nhận diện", palette)
                        MinimalSettingsCard(palette) {
                            MinimalSettingRow(
                                palette = palette,
                                icon = Icons.Outlined.AutoAwesome,
                                title = "Đổi bộ dịch",
                                value = settings.provider.shortLabel(),
                                boxedIcon = true,
                                onClick = { activeSheet = SettingsSheet.PROVIDER },
                            )
                            CardHairlineDivider(palette)
                            MinimalSettingRow(
                                palette = palette,
                                icon = Icons.Outlined.Tune,
                                title = "Tuỳ chỉnh AI dịch",
                                subtitle = buildString {
                                    append(settings.translationSpeed.shortLabel)
                                    append(" · ")
                                    append(settings.comicStyle.shortLabel)
                                    if (settings.uncensoredTranslation) append(" · Uncensored")
                                },
                                boxedIcon = true,
                                onClick = { activeSheet = SettingsSheet.TRANSLATION_TUNING },
                            )
                            CardHairlineDivider(palette)
                            MinimalSettingRow(
                                palette = palette,
                                icon = Icons.Outlined.DocumentScanner,
                                title = "Nhận diện chữ (OCR)",
                                value = settings.ocrProvider.compactLabel(),
                                boxedIcon = true,
                                onClick = { activeSheet = SettingsSheet.OCR },
                            )
                        }
                    }
                }

                // 3. Chế độ truyện: cách đọc và dựng lại trang, đặt cạnh nhóm trình bày
                item {
                    ComicModeCard(
                        palette = palette,
                        selected = settings.comicModePreference,
                        colorizeManga = settings.colorizeManga,
                        onColorizeManga = { value -> onUpdate { it.copy(colorizeManga = value) } },
                        translateSfx = settings.translateSfx,
                        onTranslateSfx = { value -> onUpdate { it.copy(translateSfx = value) } },
                        onSelect = { preference -> onUpdate { it.withComicModePreference(preference) } },
                    )
                }

                // 4. Trình bày & nâng cao
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingsSectionLabel("Trình bày & nâng cao", palette)
                        MinimalSettingsCard(palette) {
                            MinimalSettingRow(
                                palette = palette,
                                icon = Icons.Outlined.Contrast,
                                title = "Giao diện",
                                subtitle = "Sáng, tối hay theo điện thoại",
                                value = settings.themeMode.label,
                                boxedIcon = false,
                                onClick = { activeSheet = SettingsSheet.APPEARANCE },
                            )
                            CardHairlineDivider(palette)
                            MinimalSettingRow(
                                palette = palette,
                                icon = Icons.Outlined.TextFields,
                                title = "Phông chữ & độ đậm",
                                value = settings.fontMode.label(),
                                boxedIcon = false,
                                onClick = { activeSheet = SettingsSheet.TYPOGRAPHY },
                            )
                            CardHairlineDivider(palette)
                            MinimalToggleRow(
                                palette = palette,
                                icon = Icons.Outlined.FormatSize,
                                title = "Tự cân cỡ chữ",
                                checked = settings.autoSizeFromOriginal,
                                onCheckedChange = { enabled ->
                                    onUpdate { it.copy(autoSizeFromOriginal = enabled) }
                                },
                            )
                            CardHairlineDivider(palette)
                            MinimalSettingRow(
                                palette = palette,
                                icon = Icons.Outlined.Tune,
                                title = "Tinh chỉnh nâng cao",
                                subtitle = "Cỡ chữ, xoá chữ gốc, lọc SFX",
                                boxedIcon = false,
                                onClick = { activeSheet = SettingsSheet.ADVANCED },
                            )
                            CardHairlineDivider(palette)
                            MinimalSettingRow(
                                palette = palette,
                                icon = Icons.Outlined.Info,
                                title = "Về ứng dụng",
                                value = "v${com.manhwatranslate.BuildConfig.VERSION_NAME} · AmodsubVN",
                                boxedIcon = false,
                                onClick = { activeSheet = SettingsSheet.ABOUT },
                            )
                        }
                    }
                }
            }
            }
        }
    }

    // --- Các BottomSheet gọn gàng cho từng nhóm cài đặt ---
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    activeSheet?.let { currentSheet ->
        ManhwaModalBottomSheet(
            onDismissRequest = { activeSheet = null },
            sheetState = sheetState,
        ) {
            AnimatedContent(
                targetState = currentSheet,
                transitionSpec = {
                    Motion.horizontalTabSlide(
                        forward = targetState == SettingsSheet.FONT_LIBRARY || targetState.ordinal >= initialState.ordinal,
                    )
                },
                label = "settingsSheetSlide",
                modifier = Modifier.navigationBarsPadding().imePadding(),
            ) { sheet ->
            when (sheet) {
                SettingsSheet.SOURCE_LANG -> SelectionListSheet(
                    palette = palette,
                    title = "Ngôn ngữ trên ảnh",
                    options = SourceLanguage.entries.map { language ->
                        val note = when (language) {
                            SourceLanguage.AUTO -> "đọc chữ trên ảnh rồi tự chọn, kể cả Tây Ban Nha / Indonesia"
                            else -> "dịch thẳng sang ${settings.target.label}"
                        }
                        language to "${language.label} — $note"
                    },
                    selected = settings.sourceLanguage,
                    onSelect = { language ->
                        // The script the OCR looks for follows the pick, so both stay in step.
                        onUpdate { it.withSourceLanguage(language) }
                        activeSheet = null
                    },
                    onClose = { activeSheet = null },
                )

                SettingsSheet.TARGET_LANG -> SelectionListSheet(
                    palette = palette,
                    title = "Dịch sang ngôn ngữ",
                    options = TranslationLanguage.entries.map { it to it.label },
                    selected = settings.target,
                    onSelect = { lang ->
                        onUpdate { it.copy(target = lang) }
                        activeSheet = null
                    },
                    onClose = { activeSheet = null },
                )

                SettingsSheet.PROVIDER -> ProviderPickerSheet(
                    palette = palette,
                    selected = settings.provider,
                    configuredKeys = configuredKeys,
                    onSelect = { provider ->
                        onUpdate { it.copy(provider = provider) }
                        activeSheet = null
                    },
                    onClose = { activeSheet = null },
                )

                SettingsSheet.OCR -> OcrPickerSheet(
                    palette = palette,
                    settings = settings,
                    installedOnnxPacks = installedOnnxPacks,
                    downloadingOnnxPackId = downloadingOnnxPackId,
                    onnxDownloadStage = onnxDownloadStage,
                    onnxDownloadProgress = onnxDownloadProgress,
                    hardwareStatus = hardwareStatus,
                    onUpdate = onUpdate,
                    onDownloadOnnxPack = onDownloadOnnxPack,
                    onPickOnnxFile = onPickOnnxFile,
                    onClearCustomOnnx = onClearCustomOnnx,
                    onTestOcr = onTestOcr,
                    onClose = { activeSheet = null },
                )

                SettingsSheet.API_KEY -> ApiKeySheet(
                    palette = palette,
                    settings = settings,
                    hasKey = settings.provider in configuredKeys,
                    currentKey = apiKeyFor(settings.provider),
                    onSave = { key ->
                        onSaveKey(settings.provider, key)
                        activeSheet = null
                    },
                    onTest = { key -> onTestKey(settings.provider, key) },
                    onUpdate = onUpdate,
                    onClose = { activeSheet = null },
                )

                SettingsSheet.LIBRE_SERVER -> LibreServerSheet(
                    palette = palette,
                    currentUrl = settings.libreTranslateUrl,
                    onSave = { url ->
                        onUpdate { it.copy(libreTranslateUrl = url) }
                        activeSheet = null
                    },
                    onTest = { url ->
                        onUpdate { it.copy(libreTranslateUrl = url) }
                        onTestFree()
                    },
                    onClose = { activeSheet = null },
                )

                SettingsSheet.TYPOGRAPHY -> TypographySheet(
                    settings = settings,
                    onUpdate = onUpdate,
                    onPickFont = onPickFont,
                    onClearFont = onClearFont,
                    onOpenLibrary = { activeSheet = SettingsSheet.FONT_LIBRARY },
                    onClose = { activeSheet = null },
                )

                SettingsSheet.FONT_LIBRARY -> FontLibrarySheet(
                    palette = palette,
                    selected = settings.bundledFont,
                    onSelect = { file ->
                        onUpdate { it.copy(bundledFont = file, fontMode = FontMode.CUSTOM) }
                        activeSheet = null
                    },
                    onClose = { activeSheet = null },
                )

                SettingsSheet.TRANSLATION_TUNING -> TranslationTuningSheet(
                    palette = palette,
                    settings = settings,
                    onUpdate = onUpdate,
                    onClose = { activeSheet = null },
                )

                SettingsSheet.APPEARANCE -> SelectionListSheet(
                    palette = palette,
                    title = "Giao diện",
                    options = ThemeMode.entries.map { mode -> mode to "${mode.label} — ${mode.description}" },
                    selected = settings.themeMode,
                    onSelect = { mode ->
                        onUpdate { it.copy(themeMode = mode) }
                        activeSheet = null
                    },
                    onClose = { activeSheet = null },
                )

                SettingsSheet.ADVANCED -> AdvancedTuningSheet(
                    palette = palette,
                    settings = settings,
                    onUpdate = onUpdate,
                    onClose = { activeSheet = null },
                )

                SettingsSheet.ABOUT -> AboutSheet(
                    palette = palette,
                    updateState = updateState,
                    onCheckUpdate = onCheckUpdate,
                    onOpenUpdate = onOpenUpdate,
                    onClose = { activeSheet = null },
                )
            }
            }
        }
    }
}

// ============================================================================
// TOP BAR & BENTO LANGUAGE SELECTOR
// ============================================================================

@Composable
private fun SettingsTopBar(
    palette: SettingsPalette,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(palette.iconTileBg)
                .border(1.dp, palette.cardBorder, CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Quay lại",
                tint = palette.textPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "Cài đặt",
                color = palette.textPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Bộ dịch, giao diện và hiệu năng",
                color = palette.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ComicModeCard(
    palette: SettingsPalette,
    selected: ComicModePreference,
    colorizeManga: Boolean,
    onColorizeManga: (Boolean) -> Unit,
    translateSfx: Boolean,
    onTranslateSfx: (Boolean) -> Unit,
    onSelect: (ComicModePreference) -> Unit,
) {
    val hintColor = if (selected == ComicModePreference.MANGA) palette.accentPink else palette.accentPurple
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionLabel("Chế độ truyện", palette)
        MinimalSettingsCard(palette) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ComicModePreference.entries.forEach { preference ->
                        ComicModeTile(
                            palette = palette,
                            preference = preference,
                            selected = selected == preference,
                            onClick = { onSelect(preference) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Text(
                    text = selected.description,
                    color = palette.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                )
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = hintColor,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when (selected) {
                            ComicModePreference.AUTO ->
                                "Đọc màu và bố cục trang để chọn · có thể đổi cho từng chương"
                            ComicModePreference.MANGA ->
                                "Nguồn mặc định: Tiếng Nhật · Cột dọc đọc phải sang trái · giữ đen trắng"
                            ComicModePreference.MANHWA ->
                                "Nguồn mặc định: Tự động · Khung ngang đọc trên xuống · giữ màu gốc"
                        },
                        color = hintColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 16.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(palette.divider),
                )
                ComicModeToggleRow(
                    palette = palette,
                    icon = Icons.Outlined.Palette,
                    title = "Tô màu trang manga",
                    subtitle = "Tắt mặc định để giữ nét mực đen trắng của bản gốc.",
                    checked = colorizeManga,
                    onCheckedChange = onColorizeManga,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(palette.divider),
                )
                ComicModeToggleRow(
                    palette = palette,
                    icon = Icons.Outlined.GraphicEq,
                    title = "Dịch hiệu ứng âm thanh (SFX)",
                    subtitle = "Tắt để giữ chữ tượng thanh nằm trong tranh.",
                    checked = translateSfx,
                    onCheckedChange = onTranslateSfx,
                )
            }
        }
    }
}

@Composable
private fun ComicModeTile(
    palette: SettingsPalette,
    preference: ComicModePreference,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) {
                    Brush.linearGradient(
                        listOf(
                            palette.accentPurple.copy(alpha = 0.30f),
                            palette.accentPink.copy(alpha = 0.22f),
                        ),
                    )
                } else {
                    SolidColor(palette.iconTileBg.copy(alpha = 0.55f))
                },
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                brush = if (selected) {
                    Brush.linearGradient(listOf(palette.accentPurple, palette.accentPink))
                } else {
                    SolidColor(palette.cardBorder)
                },
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    if (selected) {
                        Brush.linearGradient(listOf(palette.accentPurple, palette.accentPink))
                    } else {
                        SolidColor(palette.cardBg)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when (preference) {
                    ComicModePreference.AUTO -> Icons.Outlined.AutoAwesome
                    ComicModePreference.MANHWA -> Icons.Outlined.ViewAgenda
                    ComicModePreference.MANGA -> Icons.Outlined.MenuBook
                },
                contentDescription = null,
                tint = if (selected) Color.White else palette.textSecondary,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = preference.shortLabel,
            color = if (selected) palette.textPrimary else palette.textSecondary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ComicModeToggleRow(
    palette: SettingsPalette,
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(palette.iconTileBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.iconTint,
                modifier = Modifier.size(17.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = subtitle,
                color = palette.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFFFDF2F8),
                checkedTrackColor = palette.accentPurple,
                uncheckedThumbColor = palette.textSecondary,
                uncheckedTrackColor = palette.iconTileBg,
                uncheckedBorderColor = palette.cardBorder,
            ),
        )
    }
}

@Composable
private fun BentoLanguageSelector(
    palette: SettingsPalette,
    sourceLabel: String,
    targetLabel: String,
    onSourceClick: () -> Unit,
    onTargetClick: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BentoLangTile(
                palette = palette,
                icon = Icons.Outlined.Image,
                caption = "Chữ trên ảnh",
                value = sourceLabel,
                endExtraPadding = 16.dp,
                startExtraPadding = 0.dp,
                onClick = onSourceClick,
                modifier = Modifier.weight(1f),
            )
            BentoLangTile(
                palette = palette,
                icon = Icons.Outlined.Translate,
                caption = "Dịch sang",
                value = targetLabel,
                endExtraPadding = 0.dp,
                startExtraPadding = 16.dp,
                onClick = onTargetClick,
                modifier = Modifier.weight(1f),
            )
        }

        // Nút mũi tên tròn chuyển sắc đặt giữa 2 thẻ Bento
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(listOf(palette.accentPurple, palette.accentPink)),
                )
                .border(2.5.dp, palette.background, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun BentoLangTile(
    palette: SettingsPalette,
    icon: ImageVector,
    caption: String,
    value: String,
    startExtraPadding: androidx.compose.ui.unit.Dp,
    endExtraPadding: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(palette.cardBg)
            .border(1.dp, palette.cardBorder, shape)
            .clickable(onClick = onClick)
            .padding(
                start = 14.dp + startExtraPadding,
                end = 14.dp + endExtraPadding,
                top = 14.dp,
                bottom = 14.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            palette.accentPurple.copy(alpha = 0.24f),
                            palette.accentPink.copy(alpha = 0.18f),
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.accentPurple,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = caption,
                color = palette.textSecondary,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                color = palette.textPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ============================================================================
// FOCAL ACTIVE PROVIDER CARD (ĐIỂM NHẤN CHÍNH CỦA MÀN HÌNH)
// ============================================================================

@Composable
private fun ActiveProviderHeroCard(
    palette: SettingsPalette,
    settings: AppSettings,
    hasApiKey: Boolean,
    onConfigureApiKey: () -> Unit,
    onTestApiKey: () -> Unit,
    onTestFreeSources: () -> Unit,
    onConfigureLibre: () -> Unit,
    onOpenTuning: () -> Unit,
    onChangeProvider: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    val accents = LocalAccents.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 14.dp,
                shape = shape,
                ambientColor = palette.accentPurple.copy(alpha = 0.45f),
                spotColor = palette.accentPink.copy(alpha = 0.35f),
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(palette.heroStart, palette.heroMid, palette.heroEnd),
                    start = Offset(0f, 0f),
                    end = Offset(Float.POSITIVE_INFINITY, 360f),
                ),
            )
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.18f), Color.Transparent),
                        startY = 0f,
                        endY = 64.dp.toPx(),
                    ),
                )
            }
            .border(1.dp, palette.heroBorder, shape),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
        ) {
            when {
                settings.provider.requiresApiKey -> {
                    HeroCardHeader(
                        palette = palette,
                        icon = Icons.Outlined.Key,
                        title = settings.provider.label,
                        badgeText = if (hasApiKey) "Đã lưu key" else "Cần API key",
                        badgePositive = hasApiKey,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = when (settings.provider) {
                            TranslationProviderType.OPENAI_COMPATIBLE ->
                                "Model: ${settings.openAiModel} · ${settings.openAiBaseUrl}"
                            TranslationProviderType.GEMINI ->
                                "Model: ${settings.geminiModel}"
                            TranslationProviderType.DEEPL ->
                                if (settings.deeplPro) "Đang dùng gói DeepL Pro" else "Đang dùng gói DeepL Free"
                            else -> settings.provider.hint
                        },
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        HeroPrimaryButton(
                            palette = palette,
                            text = if (hasApiKey) "Sửa API key" else "Nhập API key",
                            onClick = onConfigureApiKey,
                            modifier = Modifier.weight(1f),
                        )
                        HeroGlassButton(
                            palette = palette,
                            text = "Kiểm tra",
                            onClick = onTestApiKey,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                else -> {
                    HeroCardHeader(
                        palette = palette,
                        icon = Icons.Outlined.Public,
                        title = settings.provider.label,
                        badgeText = "Miễn phí",
                        badgePositive = true,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = settings.provider.hint,
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        when {
                            settings.provider == TranslationProviderType.LIBRE_TRANSLATE -> {
                                HeroPrimaryButton(
                                    palette = palette,
                                    text = "Địa chỉ server",
                                    onClick = onConfigureLibre,
                                    modifier = Modifier.weight(1f),
                                )
                                HeroGlassButton(
                                    palette = palette,
                                    text = "Kiểm tra",
                                    onClick = onTestFreeSources,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            settings.provider.isBuiltInFree -> {
                                HeroPrimaryButton(
                                    palette = palette,
                                    text = "Kiểm tra nguồn",
                                    onClick = onTestFreeSources,
                                    modifier = Modifier.weight(1f),
                                )
                                HeroGlassButton(
                                    palette = palette,
                                    text = "Đổi bộ dịch",
                                    onClick = onChangeProvider,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            else -> {
                                HeroPrimaryButton(
                                    palette = palette,
                                    text = "Đổi bộ dịch",
                                    onClick = onChangeProvider,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroCardHeader(
    palette: SettingsPalette,
    icon: ImageVector,
    title: String,
    badgeText: String,
    badgePositive: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.26f),
                            Color.White.copy(alpha = 0.10f),
                        ),
                    ),
                )
                .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color(0xFFE9D5FF),
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = CircleShape,
            color = if (badgePositive) palette.successBg else palette.warningBg,
        ) {
            Text(
                text = badgeText,
                color = if (badgePositive) palette.successText else palette.warningText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun HeroPrimaryButton(
    palette: SettingsPalette,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(46.dp),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.heroPrimaryBg,
            contentColor = palette.heroPrimaryText,
            disabledContainerColor = palette.heroPrimaryBg.copy(alpha = 0.45f),
            disabledContentColor = palette.heroPrimaryText.copy(alpha = 0.6f),
        ),
        contentPadding = PaddingValues(horizontal = 14.dp),
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HeroGlassButton(
    palette: SettingsPalette,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(46.dp),
        shape = CircleShape,
        border = BorderStroke(1.dp, palette.heroSecondaryBorder),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = palette.heroSecondaryBg,
            contentColor = Color.White,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp),
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ============================================================================
// MINIMAL GROUP CARDS & ROWS
// ============================================================================

@Composable
private fun SettingsSectionLabel(text: String, palette: SettingsPalette) {
    Row(
        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .padding(end = 8.dp)
                .size(width = 4.dp, height = 15.dp)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(listOf(palette.accentPurple, palette.accentPink)),
                ),
        )
        Text(
            text = text,
            color = palette.textSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun MinimalSettingsCard(
    palette: SettingsPalette,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val accents = LocalAccents.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 8.dp,
                shape = shape,
                ambientColor = palette.accentPurple.copy(alpha = 0.22f),
                spotColor = palette.accentPink.copy(alpha = 0.16f),
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        palette.cardBg,
                        palette.heroStart.copy(alpha = 0.13f),
                        palette.cardBg,
                    ),
                ),
            )
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(accents.cardTopHighlight, Color.Transparent),
                        startY = 0f,
                        endY = 26.dp.toPx(),
                    ),
                )
            }
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        palette.heroStart.copy(alpha = 0.78f),
                        palette.accentPink.copy(alpha = 0.52f),
                        palette.cardBorder,
                    ),
                ),
                shape,
            ),
        content = content,
    )
}

@Composable
private fun CardHairlineDivider(palette: SettingsPalette) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(1.dp)
            .background(palette.divider),
    )
}

@Composable
private fun MinimalSettingRow(
    palette: SettingsPalette,
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    value: String? = null,
    boxedIcon: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (boxedIcon) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.iconTileBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = palette.iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.textSecondary,
                modifier = Modifier.size(21.dp),
            )
            Spacer(Modifier.width(14.dp))
        }

        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.textPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (!value.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = value,
                color = palette.textSecondary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = palette.textSecondary.copy(alpha = 0.7f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun MinimalToggleRow(
    palette: SettingsPalette,
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.textSecondary,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            color = palette.textPrimary,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFFFDF2F8),
                checkedTrackColor = palette.accentPurple,
                uncheckedThumbColor = palette.textSecondary,
                uncheckedTrackColor = palette.iconTileBg,
                uncheckedBorderColor = palette.cardBorder,
            ),
        )
    }
}

// ============================================================================
// BOTTOM SHEETS
// ============================================================================

@Composable
private fun SheetHeader(
    palette: SettingsPalette,
    title: String,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = palette.textPrimary,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Đóng",
                tint = palette.textSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun <T> SelectionListSheet(
    palette: SettingsPalette,
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
    ) {
        SheetHeader(palette, title, onClose)
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, label) ->
                val isSelected = value == selected
                val shape = RoundedCornerShape(16.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(
                            if (isSelected) palette.accentPurple.copy(alpha = 0.16f) else palette.cardBg,
                        )
                        .border(
                            1.dp,
                            if (isSelected) palette.accentPurple.copy(alpha = 0.6f) else palette.cardBorder,
                            shape,
                        )
                        .clickable { onSelect(value) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.weight(1f),
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = palette.accentPurple,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderPickerSheet(
    palette: SettingsPalette,
    selected: TranslationProviderType,
    configuredKeys: Set<TranslationProviderType>,
    onSelect: (TranslationProviderType) -> Unit,
    onClose: () -> Unit,
) {
    val onDeviceProviders = listOf(
        TranslationProviderType.ON_DEVICE,
    )
    val freeOnlineProviders = listOf(
        TranslationProviderType.FREE_AUTO,
        TranslationProviderType.GOOGLE_FREE,
        TranslationProviderType.MYMEMORY,
        TranslationProviderType.LIBRE_TRANSLATE,
    )
    val cloudKeyProviders = listOf(
        TranslationProviderType.GEMINI,
        TranslationProviderType.OPENAI_COMPATIBLE,
        TranslationProviderType.DEEPL,
        TranslationProviderType.GOOGLE_CLOUD,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(palette, "Chọn bộ dịch", onClose)

        ProviderGroup(
            palette = palette,
            header = "Chạy trên máy (Offline)",
            providers = onDeviceProviders,
            selected = selected,
            configuredKeys = configuredKeys,
            onSelect = onSelect,
        )
        ProviderGroup(
            palette = palette,
            header = "Miễn phí (Online)",
            providers = freeOnlineProviders,
            selected = selected,
            configuredKeys = configuredKeys,
            onSelect = onSelect,
        )
        ProviderGroup(
            palette = palette,
            header = "API Key (Chất lượng cao)",
            providers = cloudKeyProviders,
            selected = selected,
            configuredKeys = configuredKeys,
            onSelect = onSelect,
        )
    }
}

@Composable
private fun ProviderGroup(
    palette: SettingsPalette,
    header: String,
    providers: List<TranslationProviderType>,
    selected: TranslationProviderType,
    configuredKeys: Set<TranslationProviderType>,
    onSelect: (TranslationProviderType) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionLabel(header, palette)
        providers.forEach { provider ->
            val isSelected = provider == selected
            val shape = RoundedCornerShape(16.dp)
            val badgeText = when {
                !provider.requiresApiKey -> "Miễn phí"
                provider in configuredKeys -> "Đã có key"
                else -> "Cần key"
            }
            val badgePositive = !provider.requiresApiKey || provider in configuredKeys

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(
                        if (isSelected) palette.accentPurple.copy(alpha = 0.16f) else palette.cardBg,
                    )
                    .border(
                        1.dp,
                        if (isSelected) palette.accentPurple.copy(alpha = 0.65f) else palette.cardBorder,
                        shape,
                    )
                    .clickable { onSelect(provider) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = provider.label,
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        shape = CircleShape,
                        color = if (badgePositive) palette.successBg else palette.warningBg,
                    ) {
                        Text(
                            text = badgeText,
                            color = if (badgePositive) palette.successText else palette.warningText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
                if (isSelected) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = provider.hint,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun OcrPickerSheet(
    palette: SettingsPalette,
    settings: AppSettings,
    installedOnnxPacks: Set<String>,
    downloadingOnnxPackId: String?,
    onnxDownloadStage: String,
    onnxDownloadProgress: DownloadProgress,
    hardwareStatus: String,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onDownloadOnnxPack: (String) -> Unit,
    onPickOnnxFile: (com.manhwatranslate.vision.OnnxOcrModelStore.FileKind) -> Unit,
    onClearCustomOnnx: () -> Unit,
    onTestOcr: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SheetHeader(palette, "Nhận diện chữ & mô hình trên máy", onClose)

        MinimalSettingsCard(palette) {
            SheetToggleRow(
                palette = palette,
                title = "Dò bóng thoại & chữ bằng AI (Comic + CTD)",
                subtitle = "CTD-1024 chạy sẵn trên máy; comic-detector tải thêm một lần để dò bong thoại tốt hơn",
                checked = settings.useTextDetector,
                onCheckedChange = { enabled -> onUpdate { it.copy(useTextDetector = enabled) } },
            )
        }

        OcrProviderType.entries.forEach { provider ->
            val isSelected = settings.ocrProvider == provider
            val shape = RoundedCornerShape(16.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(
                        if (isSelected) palette.accentPurple.copy(alpha = 0.16f) else palette.cardBg,
                    )
                    .border(
                        1.dp,
                        if (isSelected) palette.accentPurple.copy(alpha = 0.65f) else palette.cardBorder,
                        shape,
                    )
                    .clickable { onUpdate { it.copy(ocrProvider = provider) } }
                    .padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = provider.label,
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = palette.accentPurple,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = provider.hint,
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }

        if (settings.ocrProvider == OcrProviderType.PADDLE_ONNX) {
            Spacer(Modifier.height(2.dp))
            SettingsSectionLabel("Gói mô hình PaddleOCR ONNX (ngoại tuyến)", palette)
            com.manhwatranslate.vision.OnnxOcrModelStore.PRESETS.forEach { pack ->
                val isSelectedPack = settings.onnxOcrPackId == pack.id
                val isInstalled = pack.id in installedOnnxPacks
                val isDownloadingThis = downloadingOnnxPackId == pack.id
                val shape = RoundedCornerShape(16.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(
                            if (isSelectedPack) palette.accentPurple.copy(alpha = 0.12f) else palette.cardBg,
                        )
                        .border(
                            1.dp,
                            if (isSelectedPack) palette.accentPurple.copy(alpha = 0.55f) else palette.cardBorder,
                            shape,
                        )
                        .clickable { onUpdate { it.copy(onnxOcrPackId = pack.id) } }
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = pack.label,
                                color = palette.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = pack.hint,
                                color = palette.textSecondary,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                if (pack.isBuiltIn) {
                                    onUpdate { it.copy(onnxOcrPackId = pack.id) }
                                } else {
                                    onDownloadOnnxPack(pack.id)
                                }
                            },
                            enabled = downloadingOnnxPackId == null,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = CircleShape,
                        ) {
                            Text(
                                text = when {
                                    pack.isBuiltIn -> if (isSelectedPack) "Đang dùng" else "Có sẵn"
                                    isDownloadingThis -> "Đang tải"
                                    isInstalled -> "Đã cài"
                                    else -> "Tải (~${pack.approxSizeMb} MB)"
                                },
                                fontSize = 12.sp,
                            )
                        }
                    }
                    if (isDownloadingThis) {
                        Text(
                            text = onnxDownloadStage,
                            color = palette.accentPurple,
                            fontSize = 11.5.sp,
                        )
                        LinearProgressIndicator(
                            progress = { onnxDownloadProgress.fraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            MinimalSettingsCard(palette) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Nạp file ONNX/Dict tuỳ chỉnh từ máy",
                        color = palette.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { onPickOnnxFile(com.manhwatranslate.vision.OnnxOcrModelStore.FileKind.DET) },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = if (settings.onnxOcrDetPath.isNotBlank()) "det ✓" else "det.onnx",
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }
                        OutlinedButton(
                            onClick = { onPickOnnxFile(com.manhwatranslate.vision.OnnxOcrModelStore.FileKind.REC) },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = if (settings.onnxOcrRecPath.isNotBlank()) "rec ✓" else "rec.onnx",
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }
                        OutlinedButton(
                            onClick = { onPickOnnxFile(com.manhwatranslate.vision.OnnxOcrModelStore.FileKind.DICT) },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = if (settings.onnxOcrDictPath.isNotBlank()) "dict ✓" else "dict.txt",
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }
                    }
                    if (settings.onnxOcrDetPath.isNotBlank() ||
                        settings.onnxOcrRecPath.isNotBlank() ||
                        settings.onnxOcrDictPath.isNotBlank()
                    ) {
                        TextButton(onClick = onClearCustomOnnx) {
                            Text("Xoá file tuỳ chỉnh, dùng lại gói cài sẵn", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (settings.ocrProvider == OcrProviderType.PADDLE_OCR) {
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = settings.paddleOcrUrl,
                onValueChange = { value -> onUpdate { it.copy(paddleOcrUrl = value) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Địa chỉ server PaddleOCR") },
                placeholder = { Text("http://192.168.1.10:8866") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
            OutlinedTextField(
                value = settings.paddleOcrToken,
                onValueChange = { value -> onUpdate { it.copy(paddleOcrToken = value) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Token (nếu cần)") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
            Button(
                onClick = onTestOcr,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = CircleShape,
            ) {
                Text("Kiểm tra server", fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("Tăng tốc phần cứng (CPU / GPU)", palette)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val modes = listOf(
                    com.manhwatranslate.core.model.AccelerationMode.AUTO to "CPU + GPU",
                    com.manhwatranslate.core.model.AccelerationMode.GPU_NNAPI to "GPU/NPU",
                    com.manhwatranslate.core.model.AccelerationMode.CPU_FAST to "CPU SIMD",
                )
                modes.forEachIndexed { index, (mode, label) ->
                    SegmentedButton(
                        selected = settings.accelerationMode == mode,
                        onClick = { onUpdate { it.copy(accelerationMode = mode) } },
                        shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
            Text(
                text = settings.accelerationMode.hint,
                color = palette.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
            if (hardwareStatus.isNotBlank()) {
                Text(
                    text = "Trạng thái thực thi: $hardwareStatus",
                    color = palette.accentPurple,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

@Composable
private fun ApiKeySheet(
    palette: SettingsPalette,
    settings: AppSettings,
    hasKey: Boolean,
    currentKey: String,
    onSave: (String) -> Unit,
    onTest: (String) -> Unit,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onClose: () -> Unit,
) {
    var key by remember(settings.provider, currentKey) { mutableStateOf(currentKey) }
    var visible by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(palette, "Cấu hình ${settings.provider.label}", onClose)

        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("API key") },
            placeholder = { Text("Dán key cho ${settings.provider.label}") },
            singleLine = true,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = null,
                    )
                }
            },
            shape = RoundedCornerShape(14.dp),
        )

        if (settings.provider == TranslationProviderType.OPENAI_COMPATIBLE) {
            val apiPresets = listOf(
                Triple("Kilo Free", "https://api.kilo.ai/api/gateway", "kilo-auto/free"),
                Triple("OpenRouter", "https://openrouter.ai/api/v1", "openrouter/free"),
                Triple("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
                Triple("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
                Triple("xAI Grok", "https://api.x.ai/v1", "grok-4-fast-non-reasoning"),
                Triple("Zhipu GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4.5-flash"),
                Triple("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
                Triple("Ollama/Local", "http://127.0.0.1:11434/v1", "qwen2.5:7b"),
            )
            androidx.compose.foundation.lazy.LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(apiPresets.size) { idx ->
                    val (label, pUrl, pModel) = apiPresets[idx]
                    val selectedPreset = settings.openAiBaseUrl.trimEnd('/') == pUrl.trimEnd('/')
                    OutlinedButton(
                        onClick = { onUpdate { it.copy(openAiBaseUrl = pUrl, openAiModel = pModel) } },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = CircleShape,
                        border = BorderStroke(
                            1.dp,
                            if (selectedPreset) palette.accentPurple else palette.cardBorder,
                        ),
                    ) {
                        Text(
                            label,
                            fontSize = 11.5.sp,
                            color = if (selectedPreset) palette.accentPurple else palette.textPrimary,
                        )
                    }
                }
            }
            OutlinedTextField(
                value = settings.openAiBaseUrl,
                onValueChange = { value -> onUpdate { it.copy(openAiBaseUrl = value) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Base URL (OpenAI / Kilo / DeepSeek / Grok / GLM / Custom)") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
            Text(
                text = "Model trên máy tính qua magpie: bật Settings → Network and sharing → Share on " +
                    "local network trong magpie, rồi nhập Base URL http://<IP-máy-tính>:3425/v1, API key là " +
                    "khoá gateway (dạng magpie-ten), sau đó bấm Dò model để chọn model mcloud/...",
                color = palette.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
            ModelFinder(
                palette = palette,
                value = settings.openAiModel,
                apiKey = key,
                baseUrl = settings.openAiBaseUrl,
                gemini = false,
                onValueChange = { value -> onUpdate { it.copy(openAiModel = value) } },
                onPick = { value -> onUpdate { it.copy(openAiModel = value) } },
            )
        }

        if (settings.provider == TranslationProviderType.GEMINI) {
            ModelFinder(
                palette = palette,
                value = settings.geminiModel,
                apiKey = key,
                baseUrl = null,
                gemini = true,
                onValueChange = { value -> onUpdate { it.copy(geminiModel = value) } },
                onPick = { value -> onUpdate { it.copy(geminiModel = value) } },
            )
        }

        if (settings.provider == TranslationProviderType.DEEPL) {
            MinimalSettingsCard(palette) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUpdate { it.copy(deeplPro = !it.deeplPro) } }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Gói DeepL Pro", color = palette.textPrimary, fontSize = 15.sp)
                        Text("Tắt nếu đang dùng key miễn phí", color = palette.textSecondary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = settings.deeplPro,
                        onCheckedChange = { v -> onUpdate { it.copy(deeplPro = v) } },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { onSave(key) },
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = CircleShape,
            ) {
                Text("Lưu", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { onTest(key) },
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = CircleShape,
            ) {
                Text("Kiểm tra")
            }
        }
        if (hasKey) {
            TextButton(
                onClick = {
                    key = ""
                    onSave("")
                },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text("Xoá API key đã lưu", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * The Model field plus "Dò model": an endpoint that speaks the OpenAI protocol lists what it
 * serves, so the id does not have to be remembered by heart. Gemini's list needs the key in the
 * query instead, and only the entries that can answer a prompt are offered.
 */
@Composable
private fun ModelFinder(
    palette: SettingsPalette,
    value: String,
    apiKey: String,
    baseUrl: String?,
    gemini: Boolean,
    onValueChange: (String) -> Unit,
    onPick: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var probing by remember { mutableStateOf(false) }
    var options by remember(gemini, baseUrl) { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var autoTried by remember(gemini, baseUrl) { mutableStateOf(false) }

    val discover: () -> Unit = {
        scope.launch {
            probing = true
            error = null
            runCatching {
                if (gemini) ModelCatalog.geminiModels(apiKey) else ModelCatalog.openAiModels(baseUrl.orEmpty(), apiKey)
            }.onSuccess { list ->
                options = list
                if (list.size == 1) onPick(list.first())
            }.onFailure { failure ->
                error = failure.message ?: failure.javaClass.simpleName
                options = emptyList()
            }
            probing = false
        }
    }

    // Opening the sheet on a blank model should already offer the list instead of an empty box.
    LaunchedEffect(gemini, baseUrl, apiKey.isNotBlank(), value.isNotBlank()) {
        if (value.isBlank() && apiKey.isNotBlank() && !autoTried) {
            autoTried = true
            discover()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f),
                label = { Text("Model") },
                placeholder = { Text(if (gemini) "gemini-2.0-flash" else "deepseek-chat, grok-4…") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
            OutlinedButton(
                onClick = { if (!probing) discover() },
                enabled = !probing,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(if (probing) "Đang dò…" else "Dò model", fontSize = 12.5.sp)
            }
        }
        error?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        if (options.isNotEmpty()) {
            MinimalSettingsCard(palette) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    options.forEach { id ->
                        val selected = id.equals(value, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(id) }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = id,
                                color = if (selected) palette.accentPurple else palette.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (selected) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = palette.accentPurple,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibreServerSheet(
    palette: SettingsPalette,
    currentUrl: String,
    onSave: (String) -> Unit,
    onTest: (String) -> Unit,
    onClose: () -> Unit,
) {
    var url by remember(currentUrl) { mutableStateOf(currentUrl) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(palette, "Máy chủ LibreTranslate", onClose)
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Địa chỉ server") },
            placeholder = { Text("http://192.168.1.10:5000") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )
        Text(
            text = "docker run -p 5000:5000 libretranslate/libretranslate",
            color = palette.textSecondary,
            fontSize = 12.sp,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { onSave(url.trim()) },
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = CircleShape,
            ) {
                Text("Lưu", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { onTest(url.trim()) },
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = CircleShape,
            ) {
                Text("Kiểm tra")
            }
        }
    }
}

@Composable
internal fun TypographySheet(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onPickFont: () -> Unit,
    onClearFont: () -> Unit,
    onOpenLibrary: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = rememberSettingsPalette()
    val fontModes = listOf(
        FontMode.AUTO to "Theo tranh",
        FontMode.SANS to "Thoại",
        FontMode.SERIF to "Kể chuyện",
        FontMode.CONDENSED to "Hét",
        FontMode.MONOSPACE to "Máy chữ",
        FontMode.CUSTOM to "Font của bạn",
    )
    val weights = listOf(
        (null as FontWeightLevel?) to "Tự động",
        FontWeightLevel.THIN to "Mảnh",
        FontWeightLevel.REGULAR to "Thường",
        FontWeightLevel.MEDIUM to "Vừa",
        FontWeightLevel.BOLD to "Đậm",
        FontWeightLevel.BLACK to "Rất đậm",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SheetHeader(palette, "Phông chữ & độ đậm", onClose)

        SettingsSectionLabel("Kiểu chữ", palette)
        ChipOptionGrid(
            palette = palette,
            options = fontModes,
            selected = settings.fontMode,
            onSelect = { mode -> onUpdate { it.copy(fontMode = mode) } },
        )
        FontSampleCard(palette = palette, mode = settings.fontMode, bundledFont = settings.bundledFont)
        Text(
            text = "Bộ font truyện tranh có sẵn trong app: ở chế độ “Theo tranh”, mỗi bong bóng tự " +
                "lấy nét mảnh hay đậm và độ nghiêng theo chữ gốc. Chọn một kiểu bên trên nếu muốn " +
                "cả trang dùng chung một mặt chữ.",
            color = palette.textSecondary,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
        )

        if (settings.fontMode == FontMode.CUSTOM) {
            MinimalSettingsCard(palette) {
                MinimalSettingRow(
                    palette = palette,
                    icon = Icons.Outlined.AutoAwesome,
                    title = "Bộ font có sẵn trong app",
                    value = settings.bundledFont
                        .takeIf { it.isNotBlank() }
                        ?.let { file -> FontLibrary.face(file)?.displayName ?: file }
                        ?: "Chưa chọn font nào",
                    boxedIcon = false,
                    onClick = onOpenLibrary,
                )
                CardHairlineDivider(palette)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Hoặc tải font của bạn (.ttf / .otf)", color = palette.textPrimary, fontSize = 14.5.sp)
                        Text(
                            text = settings.customFontName.ifBlank { "Chưa tải font nào" },
                            color = palette.textSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = onPickFont) { Text("Chọn") }
                    if (settings.customFontName.isNotBlank()) {
                        TextButton(onClick = onClearFont) { Text("Xoá") }
                    }
                }
            }
            Text(
                text = "Đang dùng một font cho cả trang: mọi bong bóng, kể cả lời thoại, đều vẽ bằng " +
                    "font này — font nghiêng thì chữ ra nghiêng. Độ đậm vẫn theo nét chữ gốc trừ " +
                    "khi bạn chọn bên dưới. Muốn app tự chọn kiểu chữ theo từng bong bóng thì " +
                    "chọn “Theo tranh”.",
                color = palette.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
            )
        }

        SettingsSectionLabel("Độ đậm nét chữ", palette)
        ChipOptionGrid(
            palette = palette,
            options = weights,
            selected = settings.fontWeight,
            onSelect = { weight -> onUpdate { it.copy(fontWeight = weight) } },
        )
    }
}

/** Shows the chosen lettering on a real Vietnamese sample, so the choice is visible. */
/** Every face that ships with the app, so the pack is browsable instead of hidden. */
@Composable
private fun FontLibrarySheet(
    palette: SettingsPalette,
    selected: String,
    onSelect: (String) -> Unit,
    onClose: () -> Unit,
) {
    // Which faces can draw a Vietnamese page at all, read once from the assets off the main thread.
    val assets = LocalContext.current.assets
    var gaps by remember { mutableStateOf<Map<String, LetteringCoverage.Gap>>(emptyMap()) }
    LaunchedEffect(Unit) {
        gaps = withContext(Dispatchers.IO) {
            val coverage = FaceCoverage.of { path -> runCatching { assets.open(path).readBytes() }.getOrNull() }
            FontLibrary.faces.associate { face -> face.file to LetteringCoverage.check(coverage, face.assetPath) }
        }
    }
    val usable = FontLibrary.faces.filter { face ->
        val gap = gaps[face.file]
        gap == null || gap.usable
    }
    val hidden = FontLibrary.faces.size - usable.size

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 12.dp),
    ) {
        SheetHeader(palette, "Bộ font có sẵn (${usable.size})", onClose)
        Text(
            text = "Chọn một font cho cả trang dịch. Để chế độ “Theo tranh” nếu muốn app tự chọn kiểu chữ theo từng bong bóng.",
            color = palette.textSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(vertical = 10.dp),
        )
        if (hidden > 0) {
            Text(
                text = "Đã ẩn $hidden font không có đủ chữ tiếng Việt.",
                color = palette.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
            items(usable, key = { it.file }) { face ->
                val isSelected = face.file == selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect(face.file) }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = face.displayName,
                            color = if (isSelected) palette.accentPurple else palette.textPrimary,
                            fontSize = 14.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append(face.weightLabel())
                                if (face.italic) append(" · nghiêng")
                                gaps[face.file]?.takeIf { it.needsWarning }?.let { gap ->
                                    append(" · thiếu ").append(gap.warningLabel())
                                }
                            },
                            color = palette.textSecondary,
                            fontSize = 11.5.sp,
                        )
                    }
                    if (isSelected) {
                        Icon(Icons.Outlined.Check, contentDescription = null, tint = palette.accentPurple)
                    }
                }
            }
        }
    }
}

/** What a face is missing, in the reader's words: digits, or the marks themselves. */
private fun LetteringCoverage.Gap.warningLabel(): String = buildList {
    if (missingDigits.isNotEmpty()) add("chữ số")
    if (missingPunctuation.isNotEmpty()) add("dấu $missingPunctuation")
}.joinToString(", ")

private fun com.manhwatranslate.core.layout.FontFace.weightLabel(): String = when {
    weight >= 900 -> "rất đậm"
    weight >= 700 -> "đậm"
    weight <= 300 -> "mảnh"
    else -> "thường"
}

/** The line every sample card draws, in the sentence case a translation comes back in. */
private const val SAMPLE_TEXT = "Đừng động vào cô ấy! Ế ộ ữ ợ"

/**
 * The face the pipeline would draw [SAMPLE_TEXT] in, and the style it would fake on top of it.
 *
 * The bundled dialogue faces draw lowercase as small capitals, so the pipeline swaps a
 * sentence-cased line into the pack's lowercase face — which is the face a reader sees on almost
 * every translated page. Previewing the small-capital file instead showed a face the page never
 * used, and the reader read that as the translation running a different font from the one the
 * settings named.
 */
private data class SampleFace(val path: String?, val weight: FontWeight, val italic: Boolean)

private fun drawnFace(asset: String?, weight: FontWeight, italic: Boolean): SampleFace {
    val drawn = ManhwaFonts.sentenceCaseFace(asset, SAMPLE_TEXT)
    // The lowercase dialogue face ships in one weight and no italic, so the renderer fakes both;
    // a face that already carries the style is drawn as it is.
    return if (drawn == asset) SampleFace(drawn, FontWeight.Normal, false) else SampleFace(drawn, weight, italic)
}

@Composable
private fun FontSampleCard(palette: SettingsPalette, mode: FontMode, bundledFont: String = "") {
    val assets = LocalContext.current.assets
    val family = when (mode) {
        FontMode.AUTO -> FontFamilyKind.SANS
        FontMode.SANS -> FontFamilyKind.SANS
        FontMode.SERIF -> FontFamilyKind.SERIF
        FontMode.CONDENSED -> FontFamilyKind.CONDENSED
        FontMode.MONOSPACE -> FontFamilyKind.MONOSPACE
        FontMode.CUSTOM -> FontFamilyKind.CUSTOM
    }
    val samplePath = FontLibrary.face(bundledFont.takeIf { mode == FontMode.CUSTOM }.orEmpty())
        ?.assetPath
        ?: ManhwaFonts.sampleAsset(family)
    val sample = drawnFace(samplePath, FontWeight.Normal, italic = false)

    MinimalSettingsCard(palette) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Mẫu chữ",
                color = palette.textSecondary,
                fontSize = 11.5.sp,
            )
            if (mode == FontMode.AUTO) {
                // Auto picks per bubble, so the card shows what it picks between instead of one
                // face. Naming a single family here read as "Theo tranh is running Thoại", which is
                // not what the mode does: the same page is set in a plain, a leaning and a heavy
                // line, each following the lettering it replaces.
                AutoSampleRow(palette, assets, "Thường", drawnFace(ManhwaFonts.assetFor(FontFamilyKind.SANS, heavy = false, italic = false), FontWeight.Normal, italic = false))
                AutoSampleRow(palette, assets, "Nghiêng", drawnFace(ManhwaFonts.assetFor(FontFamilyKind.SANS, heavy = false, italic = true), FontWeight.Normal, italic = true))
                AutoSampleRow(palette, assets, "Đậm", drawnFace(ManhwaFonts.assetFor(FontFamilyKind.SANS, heavy = true, italic = false), FontWeight.Bold, italic = false))
                Text(
                    text = "Đang chạy: tự chọn theo từng bong bóng",
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                )
            } else {
                Text(
                    text = SAMPLE_TEXT,
                    color = palette.textPrimary,
                    fontFamily = sampleFamily(assets, sample.path),
                    fontWeight = sample.weight,
                    fontStyle = if (sample.italic) FontStyle.Italic else FontStyle.Normal,
                    fontSize = 20.sp,
                    lineHeight = 26.sp,
                )
            }
        }
    }
}

/** The bundled face at [path], or the platform default when the asset is missing. */
private fun sampleFamily(assets: android.content.res.AssetManager, path: String?): FontFamily =
    path?.let { runCatching { FontFamily(Font(it, assets)) }.getOrNull() } ?: FontFamily.Default

@Composable
private fun AutoSampleRow(
    palette: SettingsPalette,
    assets: android.content.res.AssetManager,
    label: String,
    face: SampleFace,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            color = palette.textSecondary,
            fontSize = 11.5.sp,
            modifier = Modifier.width(52.dp),
        )
        Text(
            text = SAMPLE_TEXT,
            color = palette.textPrimary,
            fontFamily = sampleFamily(assets, face.path),
            fontWeight = face.weight,
            fontStyle = if (face.italic) FontStyle.Italic else FontStyle.Normal,
            fontSize = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun <T> ChipOptionGrid(
    palette: SettingsPalette,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { (value, label) ->
                    val isSelected = value == selected
                    val shape = RoundedCornerShape(14.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(shape)
                            .background(
                                if (isSelected) palette.accentPurple.copy(alpha = 0.2f) else palette.cardBg,
                            )
                            .border(
                                1.dp,
                                if (isSelected) palette.accentPurple else palette.cardBorder,
                                shape,
                            )
                            .clickable { onSelect(value) }
                            .padding(vertical = 12.dp, horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) palette.textPrimary else palette.textSecondary,
                            fontSize = 13.5.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TranslationTuningSheet(
    palette: SettingsPalette,
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onClose: () -> Unit,
) {
    var promptDraft by remember { mutableStateOf(settings.customTranslationPrompt) }
    var glossaryDraft by remember { mutableStateOf(settings.translationGlossary) }
    // Follow the stored value when it changes from somewhere else (a preset chip, or a sync),
    // without re-seeding the field on every keystroke and moving the cursor.
    LaunchedEffect(settings.customTranslationPrompt) {
        if (settings.customTranslationPrompt != promptDraft.trim()) promptDraft = settings.customTranslationPrompt
    }
    LaunchedEffect(settings.translationGlossary) {
        if (settings.translationGlossary != glossaryDraft.trim()) glossaryDraft = settings.translationGlossary
    }
    val saveDrafts: () -> Unit = {
        val prompt = promptDraft.trim()
        val glossary = glossaryDraft.trim()
        if (prompt != settings.customTranslationPrompt.trim() || glossary != settings.translationGlossary.trim()) {
            onUpdate { it.copy(customTranslationPrompt = prompt, translationGlossary = glossary) }
        }
    }
    // Typing a prompt used to be lost unless the user found the save button below the glossary,
    // which read as "the prompt does nothing". Saving follows the typing now.
    LaunchedEffect(promptDraft, glossaryDraft) {
        val prompt = promptDraft.trim()
        val glossary = glossaryDraft.trim()
        if (prompt != settings.customTranslationPrompt.trim() || glossary != settings.translationGlossary.trim()) {
            delay(600)
            onUpdate { it.copy(customTranslationPrompt = prompt, translationGlossary = glossary) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SheetHeader(
            palette = palette,
            title = "Tuỳ chỉnh AI dịch & Văn phong",
            onClose = {
                saveDrafts()
                onClose()
            },
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("Tốc độ dịch & Độ chính xác", palette)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                TranslationSpeedPreset.entries.forEachIndexed { index, preset ->
                    SegmentedButton(
                        selected = settings.translationSpeed == preset,
                        onClick = { onUpdate { it.copy(translationSpeed = preset) } },
                        shape = SegmentedButtonDefaults.itemShape(index, TranslationSpeedPreset.entries.size),
                        label = { Text(preset.shortLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
            Text(
                text = settings.translationSpeed.hint,
                color = palette.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("Văn phong truyện tranh", palette)
            ChipOptionGrid(
                palette = palette,
                options = ComicTranslationStyle.entries.map { it to it.shortLabel },
                selected = settings.comicStyle,
                onSelect = { style -> onUpdate { it.copy(comicStyle = style) } },
            )
            Text(
                text = settings.comicStyle.hint,
                color = palette.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }

        MinimalSettingsCard(palette) {
            SheetToggleRow(
                palette = palette,
                title = "Uncensored · Không kiểm duyệt",
                subtitle = "Giữ nguyên chửi thề, từ lóng thô tục & thoại 18+; không làm nhẹ câu thoại và tắt bộ lọc Gemini.",
                checked = settings.uncensoredTranslation,
                onCheckedChange = { v -> onUpdate { it.copy(uncensoredTranslation = v) } },
            )
        }

        if (!settings.provider.acceptsCustomPrompt) {
            MinimalSettingsCard(palette) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Bộ dịch đang chọn không nhận prompt",
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${settings.provider.label} là máy dịch thuần: Văn phong và Từ điển vẫn được " +
                            "áp sau khi dịch, nhưng prompt chữ tự do chỉ có tác dụng với Gemini hoặc " +
                            "OpenAI / tương thích.",
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel(
                "Prompt lệnh tuỳ chỉnh (áp dụng cho Gemini / OpenAI / tương thích)",
                palette,
            )
            val promptPresets = listOf(
                "Webtoon Casual" to "Dịch tự nhiên như nhóm dịch manhwa mạng, câu ngắn gọn, dùng xưng hô đời thường (tôi/cậu hoặc tao/mày tùy hoàn cảnh), bỏ chữ thừa kiểu dịch máy.",
                "Hành động Gắt" to "Dịch cực gắt, khẩu ngữ đường phố, giữ nguyên thán từ mạnh và nhịp câu nhanh dứt khoát.",
                "Kiếm hiệp / Tu tiên" to "Dịch văn phong kiếm hiệp/tu tiên cổ trang, dùng ta/ngươi/các hạ/huynh đệ và thuật ngữ công pháp chuẩn.",
                "Xoá Prompt" to "",
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                promptPresets.forEach { (chipLabel, chipPrompt) ->
                    OutlinedButton(
                        onClick = {
                            promptDraft = chipPrompt
                            onUpdate { it.copy(customTranslationPrompt = chipPrompt) }
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(chipLabel, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            OutlinedTextField(
                value = promptDraft,
                onValueChange = { promptDraft = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 5,
                label = { Text("Prompt lệnh riêng") },
                placeholder = { Text("Ví dụ: Dịch thật tự nhiên, giữ nguyên tên nhân vật Hàn, xưng hô mày/tao khi đánh nhau...") },
                shape = RoundedCornerShape(14.dp),
            )
            Text(
                text = "Prompt được gửi thẳng tới model đang chọn. Văn phong và Từ điển cũng được áp lại " +
                    "lên câu đã dịch nên có hiệu lực cả với Google Dịch, MyMemory hay ML Kit.",
                color = palette.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("Từ điển & Tên riêng bắt buộc", palette)
            OutlinedTextField(
                value = glossaryDraft,
                onValueChange = { glossaryDraft = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 4,
                label = { Text("Mỗi dòng 1 quy tắc (từ = từ muốn đổi)") },
                placeholder = { Text("Sung-Jin = Tấn Vũ\nHunter = Thợ săn\nHyung = Anh") },
                shape = RoundedCornerShape(14.dp),
            )
            Button(
                onClick = {
                    saveDrafts()
                    onClose()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = CircleShape,
            ) {
                Text("Áp dụng & Lưu Prompt / Từ điển", fontWeight = FontWeight.Bold)
            }
        }

        MinimalSettingsCard(palette) {
            SheetSliderRow(
                palette = palette,
                title = "Độ sáng tạo LLM (Temperature)",
                value = settings.llmTemperature,
                range = 0f..0.85f,
                label = String.format(Locale.US, "%.2f", settings.llmTemperature),
                onChange = { v -> onUpdate { it.copy(llmTemperature = v) } },
            )
        }
    }
}

@Composable
private fun AdvancedTuningSheet(
    palette: SettingsPalette,
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SheetHeader(palette, "Tinh chỉnh nâng cao", onClose)

        MinimalSettingsCard(palette) {
            SheetSliderRow(
                palette = palette,
                title = "Cỡ chữ",
                value = settings.textSizeScale,
                range = 0.6f..1.6f,
                label = "${(settings.textSizeScale * 100).toInt()}%",
                onChange = { v -> onUpdate { it.copy(textSizeScale = v) } },
            )
            CardHairlineDivider(palette)
            SheetSliderRow(
                palette = palette,
                title = "Mở rộng khung chữ",
                value = settings.boxExpansion,
                range = 1f..1.5f,
                label = "${(settings.boxExpansion * 100).toInt()}%",
                onChange = { v -> onUpdate { it.copy(boxExpansion = v) } },
            )
            CardHairlineDivider(palette)
            SheetSliderRow(
                palette = palette,
                title = "Viền chữ",
                value = settings.strokeWidthFactor,
                range = 0f..0.2f,
                label = "${(settings.strokeWidthFactor * 100).toInt()}%",
                onChange = { v -> onUpdate { it.copy(strokeWidthFactor = v) } },
            )
        }

        MinimalSettingsCard(palette) {
            SheetToggleRow(
                palette = palette,
                title = "Tự chỉnh màu chữ",
                subtitle = "Theo màu chữ và viền của bản gốc khi còn đọc được; nền tối tự chuyển sang chữ sáng",
                checked = settings.autoContrast,
                onCheckedChange = { v -> onUpdate { it.copy(autoContrast = v) } },
            )
            CardHairlineDivider(palette)
            SheetToggleRow(
                palette = palette,
                title = "Khớp màu nền",
                subtitle = "Vá chỗ chữ gốc bằng đúng màu bong bóng, kể cả khi bong bóng chuyển màu",
                checked = settings.matchBackgroundColor,
                onCheckedChange = { v -> onUpdate { it.copy(matchBackgroundColor = v) } },
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("Xoá chữ gốc", palette)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val modes = listOf(
                    EraseMode.AUTO to "Tự động",
                    EraseMode.SOLID to "Tô nền",
                    EraseMode.DIFFUSION to "Lan màu",
                    EraseMode.MODEL to "AI (LaMa)",
                )
                modes.forEachIndexed { index, (mode, label) ->
                    SegmentedButton(
                        selected = settings.eraseMode == mode,
                        onClick = { onUpdate { it.copy(eraseMode = mode) } },
                        shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("Bộ lọc hiệu ứng âm thanh (SFX)", palette)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val levels = listOf(
                    SfxSensitivity.OFF to "Tắt",
                    SfxSensitivity.LOW to "Thấp",
                    SfxSensitivity.MEDIUM to "Vừa",
                    SfxSensitivity.HIGH to "Cao",
                )
                levels.forEachIndexed { index, (level, label) ->
                    SegmentedButton(
                        selected = settings.sfxSensitivity == level,
                        onClick = { onUpdate { it.copy(sfxSensitivity = level) } },
                        shape = SegmentedButtonDefaults.itemShape(index, levels.size),
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("Độ phân giải xử lý", palette)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val resolutions = listOf(
                    10_000_000 to "10 MP",
                    24_000_000 to "24 MP",
                    40_000_000 to "40 MP",
                )
                resolutions.forEachIndexed { index, (pixels, label) ->
                    SegmentedButton(
                        selected = settings.maxPagePixels == pixels,
                        onClick = { onUpdate { it.copy(maxPagePixels = pixels) } },
                        shape = SegmentedButtonDefaults.itemShape(index, resolutions.size),
                        label = { Text(label, maxLines = 1) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetSliderRow(
    palette: SettingsPalette,
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    label: String,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = palette.textPrimary, fontSize = 14.5.sp, modifier = Modifier.weight(1f))
            Text(label, color = palette.accentPurple, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun SheetToggleRow(
    palette: SettingsPalette,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = palette.textSecondary, fontSize = 12.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFFFDF2F8),
                checkedTrackColor = palette.accentPurple,
            ),
        )
    }
}

@Composable
internal fun UpdateAboutCard(
    palette: SettingsPalette,
    state: UpdateState,
    onCheckUpdate: () -> Unit,
    onOpenUpdate: () -> Unit,
) {
    val info = state.info
    val status = when (state.phase) {
        UpdatePhase.CHECKING -> "Đang kiểm tra bản phát hành mới trên GitHub…"
        UpdatePhase.UP_TO_DATE -> "Bạn đang dùng bản mới nhất"
        UpdatePhase.AVAILABLE -> "Đã có bản ${info?.versionName.orEmpty()} — chạm để cập nhật"
        UpdatePhase.DOWNLOADING -> "Đang tải bản ${info?.versionName.orEmpty()} · ${(state.progress * 100).toInt()}%"
        UpdatePhase.READY -> "Bản ${info?.versionName.orEmpty()} đã tải xong — chạm để cài đặt"
        UpdatePhase.NEEDS_PERMISSION -> "Cần quyền cài đặt để hoàn tất cập nhật"
        UpdatePhase.FAILED -> state.error ?: "Không kiểm tra được bản cập nhật"
        UpdatePhase.IDLE -> "Kiểm tra bản phát hành mới trên GitHub"
    }
    val hasUpdate = state.hasUpdate
    MinimalSettingsCard(palette) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(
                    icon = Icons.Rounded.SystemUpdate,
                    size = 40.dp,
                    gradient = true,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Cập nhật ứng dụng",
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = status,
                        color = if (state.phase == UpdatePhase.FAILED) palette.accentPink else palette.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
            when {
                hasUpdate -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(listOf(palette.accentPurple, palette.accentPink)),
                            )
                            .clickable(onClick = onOpenUpdate)
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (state.phase == UpdatePhase.READY) {
                                "Cài đặt bản ${info?.versionName.orEmpty()}"
                            } else {
                                "Cập nhật lên ${info?.versionName.orEmpty()}"
                            },
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                state.phase == UpdatePhase.CHECKING -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = palette.accentPurple,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Đang kiểm tra…",
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                        )
                    }
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .border(1.dp, palette.cardBorder, CircleShape)
                            .clickable(onClick = onCheckUpdate)
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Kiểm tra cập nhật",
                            color = palette.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutSheet(
    palette: SettingsPalette,
    updateState: UpdateState,
    onCheckUpdate: () -> Unit,
    onOpenUpdate: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SheetHeader(palette, "Về ứng dụng", onClose)
        UpdateAboutCard(
            palette = palette,
            state = updateState,
            onCheckUpdate = onCheckUpdate,
            onOpenUpdate = onOpenUpdate,
        )
        MinimalSettingsCard(palette) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Manhwa Translate v${com.manhwatranslate.BuildConfig.VERSION_NAME}",
                    color = palette.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Phát triển bởi Developer: AmodsubVN",
                    color = palette.accentPurple,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                // The installer matches the certificate byte for byte, so this is what a reader
                // needs when a new APK refuses to install over the app already on the phone.
                val context = LocalContext.current
                val certificate = remember { com.manhwatranslate.data.AppSignature.certificateSha256(context) }
                if (certificate != null) {
                    Text(
                        text = "Chứng chỉ: $certificate",
                        color = palette.textSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                    Text(
                        text = "Bản cập nhật chỉ cài đè được khi cùng dấu vân tay này. Dấu vân tay của bản phát hành in trong phần ghi chú của release trên GitHub.",
                        color = palette.textSecondary.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
                Text(
                    text = "Ứng dụng dịch & biên tập truyện tranh chuyên sâu tối ưu hiệu năng đa luồng và tăng tốc phần cứng trên thiết bị Android.",
                    color = palette.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                Text(
                    text = "• AI & OCR đa chế độ: Hỗ trợ ML Kit, Paddle ONNX, Paddle Server cùng các API đám mây (Gemini, OpenAI, DeepL, Google Cloud...) và nguồn dịch miễn phí (Google Dịch, MyMemory, LibreTranslate).\n" +
                        "• Xử lý ảnh & chữ sạch sẽ: Tự động khử nghiêng chữ, phân tách bóng thoại / SFX, xóa chữ nền mượt và tự động co giãn bố cục văn bản hợp lý.\n" +
                        "• 150 công cụ Studio & 50 công cụ Dịch Web tự động (6 Skill đồng bộ): Bộ máy đọc web tự động hóa hoàn toàn từ quét DOM, cứu ảnh lazy/SPA, chặn quảng cáo đến bảo toàn bộ nhớ cuộn dài và hợp lực ngữ cảnh AI.",
                    color = palette.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
                Text(
                    text = "Quyền riêng tư: Hình ảnh truyện được lưu và xử lý cục bộ trên thiết bị của bạn; khi dùng bộ dịch API, chỉ văn bản thoại đã trích xuất được gửi đi.",
                    color = palette.textSecondary.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }
    }
}

// ============================================================================
// FORMATTERS & LABELS
// ============================================================================

private fun formatMegabytes(bytes: Long): String =
    String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

private fun TranslationProviderType.shortLabel(): String = when (this) {
    TranslationProviderType.FREE_AUTO -> "Miễn phí"
    TranslationProviderType.ON_DEVICE -> "ML Kit"
    TranslationProviderType.GOOGLE_FREE -> "Google Dịch"
    TranslationProviderType.MYMEMORY -> "MyMemory"
    TranslationProviderType.LIBRE_TRANSLATE -> "LibreTranslate"
    TranslationProviderType.GOOGLE_CLOUD -> "Google Cloud"
    TranslationProviderType.DEEPL -> "DeepL"
    TranslationProviderType.OPENAI_COMPATIBLE -> "OpenAI"
    TranslationProviderType.GEMINI -> "Gemini"
}

private fun OcrProviderType.compactLabel(): String = when (this) {
    OcrProviderType.ML_KIT -> "ML Kit"
    OcrProviderType.PADDLE_ONNX -> "Paddle ONNX"
    OcrProviderType.PADDLE_OCR -> "Paddle Server"
}

private fun FontMode.label(): String = when (this) {
    FontMode.AUTO -> "Tự động"
    FontMode.SANS -> "Không chân"
    FontMode.SERIF -> "Có chân"
    FontMode.CONDENSED -> "Hẹp"
    FontMode.MONOSPACE -> "Đều"
    FontMode.CUSTOM -> "Font tải lên"
}
