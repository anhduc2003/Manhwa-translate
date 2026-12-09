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
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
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
import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.OcrProviderType
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationProviderType
import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.scan.SfxSensitivity
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.translate.DownloadProgress
import com.manhwatranslate.ui.components.ManhwaModalBottomSheet
import com.manhwatranslate.ui.components.ResponsiveContentFrame
import com.manhwatranslate.ui.theme.LocalAccents
import com.manhwatranslate.ui.theme.Motion
import java.util.Locale

// --- Bảng màu tinh chỉnh cho màn hình Cài đặt tối giản ---
private data class SettingsPalette(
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
private fun rememberSettingsPalette(): SettingsPalette {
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
    LLM_URL,
    API_KEY,
    LIBRE_SERVER,
    TYPOGRAPHY,
    FONT_LIBRARY,
    TRANSLATION_TUNING,
    ADVANCED,
    OFFLINE_DIAGNOSTICS,
    ABOUT,
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onPickFont: () -> Unit,
    onPickLlmModel: () -> Unit,
    onPickOnnxFile: (com.manhwatranslate.vision.OnnxOcrModelStore.FileKind) -> Unit = {},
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
        onPickLlmModel = onPickLlmModel,
        downloadingModel = state.downloadingModel,
        partialModelBytes = state.partialModelBytes,
        modelUrlProblem = state.modelUrlProblem,
        downloadProgress = state.downloadProgress,
        onDownloadLlmModel = { url -> viewModel.downloadLlmModel(url) },
        onTestLocalLlm = { viewModel.testLocalLlm() },
        diagnosticsReport = state.offlineDiagnostics,
        diagnosticsRunning = state.diagnosticsRunning,
        onRunDiagnostics = { viewModel.runOfflineDiagnostics() },
        installedOnnxNmtPacks = state.installedOnnxNmtPacks,
        downloadingOnnxNmtPackId = state.downloadingOnnxNmtPackId,
        onnxNmtDownloadStage = state.onnxNmtDownloadStage,
        onnxNmtDownloadProgress = state.onnxNmtDownloadProgress,
        onDownloadOnnxNmtPack = { packId -> viewModel.downloadOnnxNmtPack(packId) },
        onTestOnnxNmt = { viewModel.testOnnxNmt() },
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
    onPickLlmModel: () -> Unit,
    downloadingModel: Boolean,
    partialModelBytes: Long,
    modelUrlProblem: String?,
    downloadProgress: DownloadProgress,
    onDownloadLlmModel: (String) -> Unit,
    onTestLocalLlm: () -> Unit = {},
    diagnosticsReport: String = "",
    diagnosticsRunning: Boolean = false,
    onRunDiagnostics: () -> Unit = {},
    installedOnnxNmtPacks: Set<String> = emptySet(),
    downloadingOnnxNmtPackId: String? = null,
    onnxNmtDownloadStage: String = "",
    onnxNmtDownloadProgress: DownloadProgress = DownloadProgress(),
    onDownloadOnnxNmtPack: (String) -> Unit = {},
    onTestOnnxNmt: () -> Unit = {},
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
) {
    val palette = rememberSettingsPalette()
    var activeSheet by remember { mutableStateOf<SettingsSheet?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        // Ánh sáng tím dịu rất nhẹ phía đỉnh màn hình
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            palette.accentPurple.copy(alpha = 0.14f),
                            Color.Transparent,
                        ),
                        center = Offset(420f, 0f),
                        radius = 650f,
                    ),
                ),
        )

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
                // 1. Cặp ngôn ngữ Bento đối xứng
                item {
                    BentoLanguageSelector(
                        palette = palette,
                        sourceLabel = settings.sourceScript.shortLabel,
                        targetLabel = settings.target.label,
                        onSourceClick = { activeSheet = SettingsSheet.SOURCE_LANG },
                        onTargetClick = { activeSheet = SettingsSheet.TARGET_LANG },
                    )
                }

                // 2. Thẻ trọng tâm duy nhất: Cấu hình động cho Bộ dịch đang dùng
                item {
                    ActiveProviderHeroCard(
                        palette = palette,
                        settings = settings,
                        hasApiKey = settings.provider in configuredKeys,
                        downloadingModel = downloadingModel,
                        partialModelBytes = partialModelBytes,
                        modelUrlProblem = modelUrlProblem,
                        downloadProgress = downloadProgress,
                        onDownloadLlm = {
                            if (settings.localLlmModelUrl.isBlank()) {
                                activeSheet = SettingsSheet.LLM_URL
                            } else {
                                onDownloadLlmModel(settings.localLlmModelUrl)
                            }
                        },
                        onEditLlmUrl = { activeSheet = SettingsSheet.LLM_URL },
                        onPickLlmModel = onPickLlmModel,
                        onTestLocalLlm = onTestLocalLlm,
                        onOpenDiagnostics = { activeSheet = SettingsSheet.OFFLINE_DIAGNOSTICS },
                        installedOnnxNmtPacks = installedOnnxNmtPacks,
                        downloadingOnnxNmtPackId = downloadingOnnxNmtPackId,
                        onnxNmtDownloadStage = onnxNmtDownloadStage,
                        onnxNmtDownloadProgress = onnxNmtDownloadProgress,
                        onSelectOnnxNmtPack = { packId -> onUpdate { it.copy(onnxNmtPackId = packId) } },
                        onDownloadOnnxNmtPack = onDownloadOnnxNmtPack,
                        onTestOnnxNmt = onTestOnnxNmt,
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

                // 3. Động cơ & nhận diện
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
                                    if (settings.hybridNmtLlmEdit && settings.provider == TranslationProviderType.ONNX_NMT) {
                                        append(" · +LLM")
                                    }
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

                // 4. Trình bày & nâng cao
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingsSectionLabel("Trình bày & nâng cao", palette)
                        MinimalSettingsCard(palette) {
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
                    title = "Chữ trên ảnh",
                    options = SourceScript.entries.map { it to it.label },
                    selected = settings.sourceScript,
                    onSelect = { script ->
                        onUpdate { it.copy(sourceScript = script) }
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

                SettingsSheet.OFFLINE_DIAGNOSTICS -> OfflineDiagnosticsSheet(
                    palette = palette,
                    report = diagnosticsReport,
                    running = diagnosticsRunning,
                    onRun = onRunDiagnostics,
                    onClose = { activeSheet = null },
                )

                SettingsSheet.LLM_URL -> LlmUrlSheet(
                    palette = palette,
                    currentUrl = settings.localLlmModelUrl,
                    downloading = downloadingModel,
                    partialBytes = partialModelBytes,
                    onSaveUrl = { url -> onUpdate { it.copy(localLlmModelUrl = url) } },
                    onSaveAndDownload = { url ->
                        onUpdate { it.copy(localLlmModelUrl = url) }
                        activeSheet = null
                        onDownloadLlmModel(url)
                    },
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
                    palette = palette,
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

                SettingsSheet.ADVANCED -> AdvancedTuningSheet(
                    palette = palette,
                    settings = settings,
                    onUpdate = onUpdate,
                    onClose = { activeSheet = null },
                )

                SettingsSheet.ABOUT -> AboutSheet(
                    palette = palette,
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
        Text(
            text = "Cài đặt",
            color = palette.textPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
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
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.textSecondary,
            modifier = Modifier.size(20.dp),
        )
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
    downloadingModel: Boolean,
    partialModelBytes: Long,
    modelUrlProblem: String?,
    downloadProgress: DownloadProgress,
    onDownloadLlm: () -> Unit,
    onEditLlmUrl: () -> Unit,
    onPickLlmModel: () -> Unit,
    onTestLocalLlm: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    installedOnnxNmtPacks: Set<String>,
    downloadingOnnxNmtPackId: String?,
    onnxNmtDownloadStage: String,
    onnxNmtDownloadProgress: DownloadProgress,
    onSelectOnnxNmtPack: (String) -> Unit,
    onDownloadOnnxNmtPack: (String) -> Unit,
    onTestOnnxNmt: () -> Unit,
    onConfigureApiKey: () -> Unit,
    onTestApiKey: () -> Unit,
    onTestFreeSources: () -> Unit,
    onConfigureLibre: () -> Unit,
    onOpenTuning: () -> Unit,
    onChangeProvider: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(palette.heroStart, palette.heroMid, palette.heroEnd),
                    start = Offset(0f, 0f),
                    end = Offset(Float.POSITIVE_INFINITY, 360f),
                ),
            )
            .border(1.dp, palette.heroBorder, shape),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
        ) {
            when {
                settings.provider == TranslationProviderType.LOCAL_LLM -> {
                    val modelFileLabel = settings.localLlmModelName.ifBlank {
                        settings.localLlmModelUrl
                            .substringAfterLast('/')
                            .substringBefore('?')
                            .ifBlank { "Chưa chọn file .gguf" }
                    }
                    val rightMetric = when {
                        downloadingModel && downloadProgress.total > 0 ->
                            "${formatMegabytes(downloadProgress.bytes)} / ${formatMegabytes(downloadProgress.total)}"
                        downloadingModel -> formatMegabytes(downloadProgress.bytes)
                        partialModelBytes > 0 -> "dở ${formatMegabytes(partialModelBytes)}"
                        settings.localLlmModelPath.isNotBlank() -> "Sẵn sàng"
                        else -> "Chưa có"
                    }
                    // Only a running transfer or a finished model has a real fraction behind it;
                    // a half-downloaded file alone does not, so the bar stays at zero for it
                    // instead of showing a made-up number.
                    val barProgress = when {
                        downloadingModel && downloadProgress.total > 0 ->
                            downloadProgress.fraction.coerceIn(0f, 1f)
                        settings.localLlmModelPath.isNotBlank() && !downloadingModel -> 1f
                        else -> 0f
                    }

                    HeroCardHeader(
                        palette = palette,
                        icon = Icons.Outlined.Memory,
                        title = "LLM trên máy (GGUF)",
                        badgeText = if (settings.localLlmModelPath.isNotBlank()) "Đang chọn" else "Cần tải",
                        badgePositive = settings.localLlmModelPath.isNotBlank(),
                    )

                    Spacer(Modifier.height(14.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onEditLlmUrl)
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = modelFileLabel,
                            color = Color.White.copy(alpha = 0.80f),
                            fontSize = 13.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = rightMetric,
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    if (modelUrlProblem != null && !downloadingModel) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = modelUrlProblem,
                            color = Color(0xFFFCA5A5),
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    LinearProgressIndicator(
                        progress = { barProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(CircleShape),
                        color = Color(0xFFC084FC),
                        trackColor = Color.White.copy(alpha = 0.14f),
                        strokeCap = StrokeCap.Round,
                    )

                    Spacer(Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        HeroPrimaryButton(
                            palette = palette,
                            text = when {
                                downloadingModel -> "Đang tải…"
                                partialModelBytes > 0 -> "Tải tiếp"
                                settings.localLlmModelUrl.isBlank() -> "Nhập link tải"
                                modelUrlProblem != null -> "Link chưa đúng"
                                else -> "Tải mô hình"
                            },
                            enabled = !downloadingModel,
                            onClick = onDownloadLlm,
                            modifier = Modifier.weight(1f),
                        )
                        HeroGlassButton(
                            palette = palette,
                            text = if (settings.localLlmModelPath.isBlank()) "Chọn file" else "Đổi mô hình",
                            onClick = onPickLlmModel,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (settings.localLlmModelPath.isNotBlank() && !downloadingModel) {
                        Spacer(Modifier.height(10.dp))
                        HeroGlassButton(
                            palette = palette,
                            text = "Kiểm tra nạp & dịch thử",
                            onClick = onTestLocalLlm,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        HeroGlassButton(
                            palette = palette,
                            text = "Chẩn đoán AI trên máy",
                            onClick = onOpenDiagnostics,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    HeroGlassButton(
                        palette = palette,
                        text = "Tốc độ · Prompt lệnh · Uncensored",
                        onClick = onOpenTuning,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                settings.provider == TranslationProviderType.ONNX_NMT -> {
                    val activePack = com.manhwatranslate.translate.OnnxNmtModelStore.PRESETS
                        .firstOrNull { it.id == settings.onnxNmtPackId }
                        ?: com.manhwatranslate.translate.OnnxNmtModelStore.PRESETS.first()
                    val isInstalled = activePack.id in installedOnnxNmtPacks
                    val isDownloadingThis = downloadingOnnxNmtPackId == activePack.id
                    HeroCardHeader(
                        palette = palette,
                        icon = Icons.Outlined.AutoAwesome,
                        title = "AI Dịch ONNX (Mã nguồn mở)",
                        badgeText = if (isInstalled) "Sẵn sàng" else "Cần tải",
                        badgePositive = isInstalled,
                    )
                    Spacer(Modifier.height(10.dp))
                    com.manhwatranslate.translate.OnnxNmtModelStore.PRESETS.forEach { pack ->
                        val selectedPack = pack.id == activePack.id
                        val packReady = pack.id in installedOnnxNmtPacks
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selectedPack) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                                )
                                .border(
                                    1.dp,
                                    if (selectedPack) Color(0xFFC084FC) else Color.White.copy(alpha = 0.12f),
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable { onSelectOnnxNmtPack(pack.id) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = pack.label,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = if (selectedPack) FontWeight.Bold else FontWeight.Medium,
                                )
                                Text(
                                    text = pack.hint,
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                )
                            }
                            if (packReady) {
                                Text(
                                    text = "✓ Đã tải",
                                    color = Color(0xFF4ADE80),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    if (downloadingOnnxNmtPackId != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = onnxNmtDownloadStage,
                            color = Color(0xFFE9D5FF),
                            fontSize = 12.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { onnxNmtDownloadProgress.fraction.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape),
                            color = Color(0xFFC084FC),
                            trackColor = Color.White.copy(alpha = 0.14f),
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        HeroPrimaryButton(
                            palette = palette,
                            text = when {
                                isDownloadingThis -> "Đang tải…"
                                isInstalled -> "Tải lại gói"
                                else -> "Tải (~${activePack.approxSizeMb} MB)"
                            },
                            enabled = downloadingOnnxNmtPackId == null,
                            onClick = { onDownloadOnnxNmtPack(activePack.id) },
                            modifier = Modifier.weight(1f),
                        )
                        HeroGlassButton(
                            palette = palette,
                            text = if (isInstalled) "Dịch thử" else "Đổi bộ dịch",
                            onClick = if (isInstalled) onTestOnnxNmt else onChangeProvider,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    HeroGlassButton(
                        palette = palette,
                        text = buildString {
                            append("Tuỳ chỉnh: ")
                            append(settings.translationSpeed.shortLabel)
                            append(" · ")
                            append(settings.comicStyle.shortLabel)
                            if (settings.uncensoredTranslation) append(" · Uncensored")
                        },
                        onClick = onOpenTuning,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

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
                .background(Color.White.copy(alpha = 0.12f))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp)),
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
    Text(
        text = text,
        color = palette.textSecondary,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
    )
}

@Composable
private fun MinimalSettingsCard(
    palette: SettingsPalette,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.cardBg)
            .border(1.dp, palette.cardBorder, shape),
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
        TranslationProviderType.ONNX_NMT,
        TranslationProviderType.LOCAL_LLM,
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
private fun OfflineDiagnosticsSheet(
    palette: SettingsPalette,
    report: String,
    running: Boolean,
    onRun: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(palette, "Chẩn đoán AI trên máy", onClose)
        Text(
            text = "Kiểm tra máy này có chạy được model đang chọn hay không: RAM so với file, header GGUF, thời gian nạp và lỗi thật nếu có. Bấm chạy rồi gửi tôi nội dung bên dưới nếu vẫn không dịch được.",
            color = palette.textSecondary,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
        )
        HeroPrimaryButton(
            palette = palette,
            text = if (running) "Đang chạy…" else "Chạy kiểm tra",
            enabled = !running,
            onClick = onRun,
            modifier = Modifier.fillMaxWidth(),
        )
        if (report.isNotBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.cardBg)
                    .border(1.dp, palette.cardBorder, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = report,
                    color = palette.textPrimary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }
            HeroGlassButton(
                palette = palette,
                text = "Sao chép kết quả",
                onClick = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(
                        android.content.ClipData.newPlainText("Chẩn đoán AI", report),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LlmUrlSheet(
    palette: SettingsPalette,
    currentUrl: String,
    downloading: Boolean,
    partialBytes: Long,
    onSaveUrl: (String) -> Unit,
    onSaveAndDownload: (String) -> Unit,
    onClose: () -> Unit,
) {
    var url by remember(currentUrl) { mutableStateOf(currentUrl) }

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
        SheetHeader(palette, "Tải mô hình GGUF", onClose)
        Text(
            text = "Chọn theo máy: 1.5B–3B (1–2 GB) nhanh trên mọi điện thoại; 7B (4,7 GB) chuẩn hơn, cần RAM ≥ 12 GB; Gemma 3 12B (7,3 GB) hoặc Qwen 14B (9 GB) cho câu thoại tự nhiên nhất, cần RAM ≥ 16 GB và chậm hơn 2–4 lần.\n\nTrang tiếng Anh: dùng Gemma 3 12B (tự nhiên) hoặc Qwen 14B (sát nghĩa). Model 1.5B–3B để lại chữ tiếng Anh giữa câu, còn 7B thỉnh thoảng lẫn tiếng Trung.",
            color = palette.textSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        (com.manhwatranslate.ai.CuratedOfflineModels.presets.map {
            Triple(it.title, "${it.speedBadge} • ${it.subtitle}", it.url)
        } + listOf(
            Triple(
                "Gemma 2 2B Instruct (Q4_K_M · ~1.63 GB)",
                "Google (Open Weights): văn phong dịch hội thoại tự nhiên.",
                "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf",
            ),
            Triple(
                "Qwen 2.5 3B Uncensored · Abliterated (Q4_K_M · ~1.84 GB)",
                "Không kiểm duyệt (abliterated): dịch thẳng lời thô, hành động gắt & 18+ không né.",
                "https://huggingface.co/mradermacher/Qwen2.5-3B-Instruct-abliterated-GGUF/resolve/main/Qwen2.5-3B-Instruct-abliterated.Q4_K_M.gguf",
            ),
        )).forEach { (title, subtitle, presetUrl) ->
            val shape = RoundedCornerShape(14.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(if (url == presetUrl) palette.accentPurple.copy(alpha = 0.14f) else palette.cardBg)
                    .border(
                        1.dp,
                        if (url == presetUrl) palette.accentPurple.copy(alpha = 0.6f) else palette.cardBorder,
                        shape,
                    )
                    .clickable(enabled = !downloading) { url = presetUrl }
                    .padding(12.dp),
            ) {
                Text(title, color = palette.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = palette.textSecondary, fontSize = 11.5.sp)
            }
        }
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("URL mô hình") },
            placeholder = { Text("https://huggingface.co/.../model.Q4_K_M.gguf") },
            leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
            singleLine = true,
            enabled = !downloading,
            shape = RoundedCornerShape(14.dp),
        )
        if (!downloading && partialBytes > 0) {
            Text(
                text = "Đã tải ${formatMegabytes(partialBytes)} từ lần trước — bấm Tải tiếp để nối tiếp.",
                color = palette.accentPurple,
                fontSize = 12.5.sp,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = {
                    onSaveUrl(url.trim())
                    onClose()
                },
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = CircleShape,
            ) {
                Text("Chỉ lưu link")
            }
            Button(
                onClick = { onSaveAndDownload(url.trim()) },
                enabled = !downloading && url.isNotBlank(),
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
                shape = CircleShape,
            ) {
                Text(if (partialBytes > 0) "Tải tiếp" else "Tải ngay", fontWeight = FontWeight.Bold)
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
            OutlinedTextField(
                value = settings.openAiModel,
                onValueChange = { value -> onUpdate { it.copy(openAiModel = value) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Model") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
        }

        if (settings.provider == TranslationProviderType.GEMINI) {
            OutlinedTextField(
                value = settings.geminiModel,
                onValueChange = { value -> onUpdate { it.copy(geminiModel = value) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Model") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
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
private fun TypographySheet(
    palette: SettingsPalette,
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onPickFont: () -> Unit,
    onClearFont: () -> Unit,
    onOpenLibrary: () -> Unit,
    onClose: () -> Unit,
) {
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
            text = "Bộ font truyện tranh có sẵn trong app: mỗi bong bóng tự lấy kiểu chữ khớp với " +
                "chữ gốc — nét mảnh hay đậm, nghiêng, hay kiểu hét trên tiêu đề.",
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
    val sampleFamily = samplePath
        ?.let { path -> runCatching { FontFamily(Font(path, assets)) }.getOrNull() }
        ?: FontFamily.Default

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
            Text(
                text = "Đừng động vào cô ấy! Ế ộ ữ ợ",
                color = palette.textPrimary,
                fontFamily = sampleFamily,
                fontSize = 20.sp,
                lineHeight = 26.sp,
            )
            if (mode == FontMode.AUTO) {
                Text(
                    text = "Đang chạy: ${ManhwaFonts.label(FontFamilyKind.SANS)}",
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                )
            }
        }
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
    var promptDraft by remember(settings.customTranslationPrompt) {
        mutableStateOf(settings.customTranslationPrompt)
    }
    var glossaryDraft by remember(settings.translationGlossary) {
        mutableStateOf(settings.translationGlossary)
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
        SheetHeader(palette, "Tuỳ chỉnh AI dịch & Văn phong", onClose)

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
            CardHairlineDivider(palette)
            val hasGguf = settings.localLlmModelPath.isNotBlank()
            SheetToggleRow(
                palette = palette,
                title = "Biên tập NLLB-200 bằng LLM trên máy",
                subtitle = if (hasGguf) {
                    "NLLB-200 dịch chuẩn Hàn/Nhật/Trung/Anh rồi ${settings.localLlmModelName.ifBlank { "GGUF" }} viết lại theo Prompt & Uncensored."
                } else {
                    "Chưa có model GGUF trên máy — tải Qwen 2.5 / Sailor2 trong mục LLM để bật chế độ kết hợp."
                },
                checked = settings.hybridNmtLlmEdit && hasGguf,
                onCheckedChange = { v ->
                    if (hasGguf) onUpdate { it.copy(hybridNmtLlmEdit = v) }
                },
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("Prompt lệnh tuỳ chỉnh (LLM / Gemini / OpenAI / +LLM)", palette)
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
                text = "Lưu ý: NLLB-200 là mô hình dịch Seq2Seq nên đọc Tuỳ chỉnh Tốc độ + Văn phong + Từ điển bên dưới; nếu muốn NLLB làm theo Prompt chữ tự do, hãy bật mục \"Biên tập NLLB-200 bằng LLM\" ở trên.",
                color = palette.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("Từ điển & Tên riêng bắt buộc (chạy trực tiếp trên NLLB-200)", palette)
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
                    onUpdate {
                        it.copy(
                            customTranslationPrompt = promptDraft.trim(),
                            translationGlossary = glossaryDraft.trim(),
                        )
                    }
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
            CardHairlineDivider(palette)
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Số luồng CPU cho LLM GGUF", color = palette.textPrimary, fontSize = 14.5.sp)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    val threadOpts = listOf(0 to "Tự động", 2 to "2", 4 to "4", 6 to "6")
                    threadOpts.forEachIndexed { index, (threads, label) ->
                        SegmentedButton(
                            selected = settings.llmThreads == threads,
                            onClick = { onUpdate { it.copy(llmThreads = threads) } },
                            shape = SegmentedButtonDefaults.itemShape(index, threadOpts.size),
                            label = { Text(label, maxLines = 1) },
                        )
                    }
                }
            }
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
                    EraseMode.MODEL to "AI (MI-GAN)",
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
private fun AboutSheet(
    palette: SettingsPalette,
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
                Text(
                    text = "Ứng dụng dịch & biên tập truyện tranh chuyên sâu tối ưu hiệu năng đa luồng và tăng tốc phần cứng trên thiết bị Android.",
                    color = palette.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                Text(
                    text = "• AI & OCR đa chế độ: Hỗ trợ ML Kit, Paddle ONNX, Paddle Server, NMT nội bộ, LLM Offline (Qwen / GGUF với chế độ suy luận kiểm chứng) cùng các API đám mây (Gemini, OpenAI, DeepL, Google Cloud...).\n" +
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
    TranslationProviderType.ONNX_NMT -> "AI ONNX"
    TranslationProviderType.LOCAL_LLM -> "LLM máy"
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
