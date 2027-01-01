package com.manhwatranslate.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.TranslationProviderType
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.di.AppContainer
import com.manhwatranslate.live.LiveScreenState
import com.manhwatranslate.live.LiveScreenTranslateService
import com.manhwatranslate.ui.components.AccentPill
import com.manhwatranslate.ui.components.AppBackdrop
import com.manhwatranslate.ui.components.GroupCard
import com.manhwatranslate.ui.components.IconTile
import com.manhwatranslate.ui.components.ResponsiveContentFrame
import com.manhwatranslate.ui.components.SectionTitle
import com.manhwatranslate.ui.components.StatusBadge
import com.manhwatranslate.ui.theme.LocalAccents

private val liveSourceOptions = listOf(
    SourceLanguage.AUTO,
    SourceLanguage.ENGLISH,
    SourceLanguage.KOREAN,
    SourceLanguage.CHINESE_SIMPLIFIED,
    SourceLanguage.JAPANESE,
    SourceLanguage.SPANISH,
    SourceLanguage.INDONESIAN,
    SourceLanguage.PORTUGUESE,
    SourceLanguage.FRENCH,
    SourceLanguage.CHINESE_TRADITIONAL,
)

@Composable
fun LiveScreenTranslateScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val liveState by LiveScreenTranslateService.screenState.collectAsStateWithLifecycle()

    var selectedSourceName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedSource = selectedSourceName?.let { name ->
        runCatching { SourceLanguage.valueOf(name) }.getOrNull()
    }
    val sourceLanguage = selectedSource ?: settings.sourceLanguage

    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var overlayError by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = Settings.canDrawOverlays(context)
                if (hasOverlayPermission) overlayError = null
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val projectionManager = remember {
        context.getSystemService(MediaProjectionManager::class.java)
    }
    val captureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            runCatching {
                LiveScreenTranslateService.start(context, result.resultCode, data, sourceLanguage)
            }.onSuccess {
                notice = null
                (context as? Activity)?.moveTaskToBack(true)
            }.onFailure { error ->
                notice = "Không bắt đầu được dịch màn hình: ${error.message ?: "lỗi không xác định"}"
            }
        } else {
            notice = "Bạn chưa cho phép quay màn hình."
        }
    }
    val launchProjection: () -> Unit = {
        val intent = runCatching { projectionManager.createScreenCaptureIntent() }.getOrNull()
        if (intent == null) {
            notice = "Thiết bị không hỗ trợ quay màn hình."
        } else {
            runCatching { captureLauncher.launch(intent) }.onFailure { error ->
                notice = "Không mở được hộp thoại quay màn hình: ${error.message ?: "lỗi không xác định"}"
            }
        }
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        // The foreground service still works when notifications are denied; the control strip
        // and the screen inside the app remain available, so capture is not blocked here.
        launchProjection()
    }
    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        hasOverlayPermission = Settings.canDrawOverlays(context)
        if (hasOverlayPermission) {
            overlayError = null
        } else {
            overlayError = "Cần quyền hiển thị trên ứng dụng khác để vẽ bản dịch đè lên game."
        }
    }
    val requestOverlayPermission: () -> Unit = {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )
        runCatching { overlayPermissionLauncher.launch(intent) }.onFailure {
            overlayError = "Hãy bật \"Hiển thị trên ứng dụng khác\" trong Cài đặt ứng dụng."
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}"),
                    ),
                )
            }
        }
    }
    val startCapture: () -> Unit = {
        when {
            liveState.running -> LiveScreenTranslateService.stop(context)
            !hasOverlayPermission -> {
                overlayError = "Cần cấp quyền hiển thị trên ứng dụng khác trước khi bắt đầu."
                requestOverlayPermission()
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED -> notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> launchProjection()
        }
    }

    AppBackdrop {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = {
                ResponsiveContentFrame(maxWidth = 820.dp) {
                    LiveScreenTopBar(onBack = onBack)
                }
            },
        ) { padding ->
            ResponsiveContentFrame(maxWidth = 820.dp, modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 28.dp)),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    LiveHeroCard(state = liveState)

                    val message = overlayError ?: notice
                    if (message != null) {
                        GroupCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    SectionTitle("Quyền cần thiết")
                    GroupCard {
                        PermissionRow(
                            icon = Icons.Outlined.Layers,
                            title = "Hiển thị trên ứng dụng khác",
                            subtitle = if (hasOverlayPermission) {
                                "Đã cấp quyền, bản dịch có thể đè lên game."
                            } else {
                                "Bắt buộc để vẽ bản dịch đè lên màn hình game."
                            },
                            granted = hasOverlayPermission,
                            actionLabel = "Cấp quyền",
                            onAction = requestOverlayPermission,
                        )
                    }

                    SectionTitle("Ngôn ngữ trên màn hình game")
                    GroupCard {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                        ) {
                            Text(
                                text = when {
                                    liveState.running ->
                                        "Đang dịch bằng ${sourceLanguage.label}. Dừng dịch để đổi ngôn ngữ nguồn."
                                    sourceLanguage == SourceLanguage.AUTO ->
                                        "Tự động dựa trên bảng chữ đang cài; nếu game dùng chữ Hàn/Trung/Nhật hãy chọn đúng ngôn ngữ."
                                    else ->
                                        "Chọn ngôn ngữ chữ trong game để ML Kit nhận đúng bảng chữ."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(end = 4.dp),
                            ) {
                                items(liveSourceOptions, key = { it.name }) { language ->
                                    SourceChip(
                                        label = language.shortLabel,
                                        selected = sourceLanguage == language,
                                        enabled = !liveState.running,
                                        onClick = { selectedSourceName = language.name },
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Dịch sang",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = settings.target.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                AccentPill(
                                    text = if (settings.provider == TranslationProviderType.ON_DEVICE) {
                                        "Tự động"
                                    } else {
                                        providerShortLabel(settings.provider)
                                    },
                                    maxWidth = 132.dp,
                                )
                            }
                        }
                    }

                    LiveStartButton(
                        running = liveState.running,
                        hasOverlayPermission = hasOverlayPermission,
                        onClick = startCapture,
                    )

                    if (liveState.running) {
                        GroupCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    StatusBadge(
                                        text = if (liveState.paused) "Tạm dừng" else "Đang dịch",
                                        positive = !liveState.paused,
                                    )
                                    Text(
                                        text = liveState.status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (liveState.blockCount > 0) {
                                        Text(
                                            text = "${liveState.blockCount} vùng chữ",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Text(
                                    text = "Mở game của bạn. Thanh điều khiển nhỏ trên màn hình có nút Tạm dừng và Dừng; kéo dấu ⋮⋮ để di chuyển thanh này.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    SectionTitle("Bộ dịch đang dùng")
                    GroupCard(glowBorder = true) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenSettings)
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconTile(icon = Icons.Outlined.Translate)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Ngôn ngữ đích & nhà cung cấp",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "${settings.target.label} • " + if (settings.provider == TranslationProviderType.ON_DEVICE) {
                                        "Tự động (ưu tiên chất lượng)"
                                    } else {
                                        settings.provider.label
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    SectionTitle("Mẹo dịch game chuẩn và nhanh")
                    GroupCard {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TipRow("Chọn đúng ngôn ngữ chữ trong game để ML Kit nhận đúng bảng chữ và tránh đọc sai.")
                            TipRow("OpenAI hoặc Gemini cho câu thoại tự nhiên hơn; ML Kit trên máy nhanh, miễn phí và chạy offline sau khi tải gói ngôn ngữ.")
                            TipRow("Khi có mạng, live tự ưu tiên Google Dịch (hoặc bộ dịch bạn chọn) để câu chữ tự nhiên hơn; ML Kit được dùng khi offline.")
                            TipRow("Giữ màn hình game ít thay đổi một chút để bản dịch ổn định; các câu đã dịch được dùng lại nên khung sau nhanh hơn.")
                            TipRow("Game đã là tiếng Việt sẽ được bỏ qua nếu chữ có dấu, tránh che màn hình bằng bản sao.")
                            TipRow("Một số game chặn chụp màn hình sẽ cho khung hình đen và không thể nhận chữ.")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveScreenTopBar(onBack: () -> Unit) {
    val accents = LocalAccents.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, accents.hairline, CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Quay lại",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "Dịch màn hình trực tiếp",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Dịch game và ứng dụng khác ngay trên màn hình",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LiveHeroCard(state: LiveScreenState) {
    GroupCard(glowBorder = true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(
                    icon = Icons.Outlined.Translate,
                    gradient = true,
                    size = 48.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Dịch màn hình trực tiếp",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Đọc chữ trên game bằng ML Kit và phủ bản dịch lên đúng vị trí.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusBadge(
                    text = when {
                        state.running && state.paused -> "Tạm dừng"
                        state.running -> "Đang chạy"
                        else -> "Chưa bật"
                    },
                    positive = state.running && !state.paused,
                )
                Text(
                    text = state.status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val accents = LocalAccents.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon = icon, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (granted) {
            StatusBadge(text = "Đã cấp", positive = true)
        } else {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd)))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SourceChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val accents = LocalAccents.current
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(
                if (selected) {
                    Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd))
                } else {
                    SolidColor(accents.chipBg)
                },
            )
            .then(if (selected) Modifier else Modifier.border(1.dp, accents.hairline, shape))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.6f)
            .padding(horizontal = 13.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LiveStartButton(
    running: Boolean,
    hasOverlayPermission: Boolean,
    onClick: () -> Unit,
) {
    val accents = LocalAccents.current
    val colors = if (running) {
        listOf(Color(0xFFB4232E), Color(0xFFE5484D))
    } else {
        listOf(accents.accentStart, accents.accentEnd)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.horizontalGradient(colors))
            .clickable(onClick = onClick)
            .padding(vertical = 15.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = when {
                running -> "Dừng dịch màn hình"
                !hasOverlayPermission -> "Cấp quyền hiển thị để bắt đầu"
                else -> "Bắt đầu dịch màn hình"
            },
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun TipRow(text: String) {
    val accents = LocalAccents.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd))),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun providerShortLabel(provider: TranslationProviderType): String = when (provider) {
    TranslationProviderType.FREE_AUTO -> "Miễn phí"
    TranslationProviderType.ON_DEVICE -> "ML Kit"
    TranslationProviderType.GOOGLE_FREE -> "Google"
    TranslationProviderType.MYMEMORY -> "MyMemory"
    TranslationProviderType.LIBRE_TRANSLATE -> "Libre"
    TranslationProviderType.GOOGLE_CLOUD -> "Google Cloud"
    TranslationProviderType.DEEPL -> "DeepL"
    TranslationProviderType.OPENAI_COMPATIBLE -> "OpenAI"
    TranslationProviderType.GEMINI -> "Gemini"
}
