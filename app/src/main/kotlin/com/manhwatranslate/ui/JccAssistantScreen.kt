package com.manhwatranslate.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.di.AppContainer
import com.manhwatranslate.jcc.JccAdvice
import com.manhwatranslate.jcc.JccAssistantService
import com.manhwatranslate.jcc.JccAutomationService
import com.manhwatranslate.jcc.JccAssistantState
import com.manhwatranslate.jcc.JccBoard
import com.manhwatranslate.jcc.JccComp
import com.manhwatranslate.jcc.JccCompUnit
import com.manhwatranslate.jcc.JccMetaPhase
import com.manhwatranslate.jcc.JccMetaSnapshot
import com.manhwatranslate.jcc.JccMetaState
import com.manhwatranslate.jcc.JccText
import com.manhwatranslate.ui.components.AccentPill
import com.manhwatranslate.ui.components.AppBackdrop
import com.manhwatranslate.ui.components.AppTopBar
import com.manhwatranslate.ui.components.GroupCard
import com.manhwatranslate.ui.components.IconTile
import com.manhwatranslate.ui.components.ResponsiveContentFrame
import com.manhwatranslate.ui.components.SectionTitle
import com.manhwatranslate.ui.components.StatusBadge
import com.manhwatranslate.ui.theme.LocalAccents

@Composable
fun JccAssistantScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val metaState by container.jccMetaRepository.state.collectAsStateWithLifecycle()
    val selectedCompId by container.jccMetaRepository.selectedCompId.collectAsStateWithLifecycle()
    val assistantState by JccAssistantService.assistantState.collectAsStateWithLifecycle()
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val snapshot = metaState.snapshot
    val selectedComp = snapshot?.comp(selectedCompId) ?: snapshot?.comps?.firstOrNull()

    var translatedComp by remember(selectedComp?.id) { mutableStateOf<JccComp?>(null) }
    var translating by remember(selectedComp?.id) { mutableStateOf(false) }
    LaunchedEffect(selectedComp?.id, selectedComp?.tips, snapshot?.fetchedAt) {
        val comp = selectedComp ?: return@LaunchedEffect
        translatedComp = null
        val needsTranslation = comp.tips.any { it.textVi.isBlank() }
        if (!needsTranslation) return@LaunchedEffect
        translating = true
        translatedComp = runCatching { container.jccTextTranslator.translateComp(comp) }.getOrNull()
        translating = false
    }
    val displayComp = translatedComp?.takeIf { it.id == selectedComp?.id } ?: selectedComp

    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasAccessibilityPermission by remember { mutableStateOf(JccAutomationService.isEnabled(context)) }
    var overlayError by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = Settings.canDrawOverlays(context)
                hasAccessibilityPermission = JccAutomationService.isEnabled(context)
                if (hasOverlayPermission) overlayError = null
                container.jccMetaRepository.refreshIfStale()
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
                JccAssistantService.start(context, result.resultCode, data)
            }.onSuccess {
                notice = null
                (context as? Activity)?.moveTaskToBack(true)
            }.onFailure { error ->
                notice = "Không bắt đầu được trợ lý: ${error.message ?: "lỗi không xác định"}"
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
        launchProjection()
    }
    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        hasOverlayPermission = Settings.canDrawOverlays(context)
        if (hasOverlayPermission) {
            overlayError = null
        } else {
            overlayError = "Cần quyền hiển thị trên ứng dụng khác để vẽ bảng trợ lý đè lên game."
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
    val startAssistant: () -> Unit = {
        when {
            assistantState.running -> JccAssistantService.stop(context)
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
                    AppTopBar(
                        title = "Trợ lý 金铲铲之战",
                        subtitle = "Meta tự cập nhật • Đặt bài • Gợi ý lõi trong trận",
                        onBack = onBack,
                    )
                }
            },
        ) { padding ->
            ResponsiveContentFrame(maxWidth = 820.dp, modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 28.dp)),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    JccHeroCard(state = assistantState)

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

                    SectionTitle("Meta tự động")
                    JccMetaCard(
                        state = metaState,
                        snapshot = snapshot,
                        onRefresh = { container.jccMetaRepository.refreshNow() },
                    )

                    if (snapshot != null && snapshot.comps.isNotEmpty()) {
                        SectionTitle("Đội hình đang chọn", trailing = "${snapshot.comps.size} đội hình")
                        GroupCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                ) {
                                    items(snapshot.comps, key = { it.id }) { comp ->
                                        JccCompChip(
                                            comp = comp,
                                            selected = comp.id == displayComp?.id,
                                            onClick = { container.jccMetaRepository.selectComp(comp.id) },
                                        )
                                    }
                                }
                                if (displayComp != null) {
                                    JccCompHeader(comp = displayComp)
                                    JccBoardGrid(comp = displayComp)
                                    JccLegend()
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        JccBoard.positioningLines(displayComp).forEach { line ->
                                            JccBullet(line)
                                        }
                                        val recipeLines = remember(displayComp) { JccBoard.itemRecipeLines(displayComp) }
                                        if (recipeLines.isNotEmpty()) {
                                            Text(
                                                text = "Ghép đồ cho tướng (nguyên liệu):",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color(0xFF93C5FD),
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(top = 2.dp),
                                            )
                                            recipeLines.forEach { line ->
                                                JccBullet(line)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (displayComp != null) {
                            SectionTitle("Lõi / nâng cấp gợi ý")
                            GroupCard {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    JccAdvice.augmentAdvice(
                                        displayComp,
                                        snapshot,
                                        limit = displayComp.augments.size.coerceAtLeast(5),
                                    ).forEachIndexed { index, advice ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.Top,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(24.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        Brush.linearGradient(
                                                            listOf(
                                                                Color(0xFFFFC857),
                                                                Color(0xFFF59E0B),
                                                            ),
                                                        ),
                                                    ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = "${index + 1}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = Color(0xFF1F1300),
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                            Spacer(Modifier.width(10.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = advice.display + if (advice.nameVi.isNotBlank() && advice.nameVi != advice.name) " (${advice.name})" else "",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                                Text(
                                                    text = buildString {
                                                        append(advice.reason)
                                                        if (advice.globalAvg != null) {
                                                            append(" • Meta TB hạng ")
                                                            append(String.format(java.util.Locale.US, "%.2f", advice.globalAvg))
                                                        }
                                                        if (advice.globalTop4 != null) {
                                                            append(" • Top4 ")
                                                            append(String.format(java.util.Locale.US, "%.1f", advice.globalTop4))
                                                            append('%')
                                                        }
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            SectionTitle("Chiến thuật theo giai đoạn")
                            GroupCard {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (displayComp.tips.isEmpty()) {
                                        Text(
                                            text = "Chưa có hướng dẫn chi tiết cho đội hình này; sơ đồ đặt bài và lõi gợi ý ở trên vẫn dùng được.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    } else {
                                        if (translating) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(14.dp),
                                                    strokeWidth = 2.dp,
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    text = "Đang dịch chiến thuật sang tiếng Việt…",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        for (tip in displayComp.tips) {
                                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                AccentPill(text = tip.stage, maxWidth = 120.dp)
                                                Text(
                                                    text = tip.textVi.ifBlank { tip.text },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (metaState.phase == JccMetaPhase.LOADING) {
                        GroupCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Đang tải dữ liệu meta 金铲铲之战…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    SectionTitle("Trợ lý trong trận")
                    GroupCard(glowBorder = true) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Bật trợ lý rồi mở 金铲铲之战. Bảng nổi hiển thị đội hình đang chọn, sơ đồ 4×7, toàn bộ lõi gợi ý, tướng đội hình đang có trong shop để mua, gợi ý ghép đồ cho tướng; badge ƯU TIÊN / ỔN / CÂN NHẮC phủ lên từng lựa chọn lõi và badge MUA phủ lên tướng cần mua trong shop.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (assistantState.running) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    StatusBadge(
                                        text = if (assistantState.paused) "Tạm dừng" else "Đang chạy",
                                        positive = !assistantState.paused,
                                    )
                                    Text(
                                        text = assistantState.status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (assistantState.detectedUnits > 0 || assistantState.augmentChoices > 0 || assistantState.shopMatches > 0) {
                                    Text(
                                        text = "Thấy ${assistantState.detectedUnits} tướng trong đội hình" +
                                            if (assistantState.augmentChoices > 0) " • ${assistantState.augmentChoices} lựa chọn lõi" else "" +
                                            if (assistantState.shopMatches > 0) " • ${assistantState.shopMatches} tướng đội hình trong shop" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            JccStartButton(
                                running = assistantState.running,
                                hasOverlayPermission = hasOverlayPermission,
                                onClick = startAssistant,
                            )
                            if (assistantState.running) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    JccSmallAction(
                                        label = if (assistantState.paused) "Tiếp tục" else "Tạm dừng",
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            if (assistantState.paused) JccAssistantService.resume(context)
                                            else JccAssistantService.pause(context)
                                        },
                                    )
                                    JccSmallAction(
                                        label = "Dừng trợ lý",
                                        modifier = Modifier.weight(1f),
                                        destructive = true,
                                        onClick = { JccAssistantService.stop(context) },
                                    )
                                }
                            }
                            if (assistantState.running) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = "Tự roll & tự mua tướng đội hình: " + if (assistantState.autoRoll) "BẬT" else "TẮT",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        if (assistantState.autoStatus.isNotBlank()) {
                                            Text(
                                                text = assistantState.autoStatus,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    JccSmallAction(
                                        label = if (assistantState.autoRoll) "Tắt AUTO" else "Bật AUTO",
                                        onClick = { JccAssistantService.toggleAuto(context) },
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                IconTile(icon = Icons.Outlined.Layers, size = 36.dp)
                                Text(
                                    text = "Quyền hiển thị trên ứng dụng khác: " + if (hasOverlayPermission) "đã cấp" else "chưa cấp",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!hasOverlayPermission) {
                                    JccSmallAction(label = "Cấp quyền", onClick = requestOverlayPermission)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                IconTile(icon = Icons.Outlined.Layers, size = 36.dp)
                                Text(
                                    text = "Quyền Trợ năng (tự roll/mua): " + if (hasAccessibilityPermission) "đã bật" else "chưa bật",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                JccSmallAction(
                                    label = if (hasAccessibilityPermission) "Cài đặt" else "Bật quyền",
                                    onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                        }
                                    },
                                )
                            }
                        }
                    }

                    SectionTitle("Lưu ý")
                    GroupCard {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            JccBullet("Game 金铲铲之战 dùng giao diện tiếng Trung; trợ lý nhận chữ bằng ML Kit Trung và đối chiếu với tên tướng/lõi trong meta.")
                            JccBullet("Meta lấy từ dataj.cc và jcc.datatft.com, tự làm mới mỗi 30 phút khi app đang mở; dữ liệu mẫu có sẵn offline và bản mới nhất được lưu lại.")
                            JccBullet("Bảng trợ lý có thể kéo bằng dấu ⋮⋮, thu gọn bằng ▾, đổi đội hình bằng ◀ ▶ và tạm dừng bằng ⏸.")
                            JccBullet("Tự roll & tự mua chỉ hoạt động khi bạn bật quyền Trợ năng cho ứng dụng và bấm AUTO. Trợ lý sẽ bấm làm mới đến khi shop có tướng đội hình, tự mua tướng đó rồi dừng; bạn có thể tắt bất cứ lúc nào bằng nút AUTO hoặc Dừng. Hãy tự cân nhắc quy định của game khi dùng tính năng tự động.")
                            JccBullet("Khi đang mở app này, bảng trợ lý tự ẩn để không che giao diện; quay lại game bảng sẽ hiện lại.")
                            JccBullet("Một số game chặn chụp màn hình sẽ cho khung hình đen; khi đó trợ lý không đọc được màn hình.")
                            JccBullet("Tên tướng/lõi tiếng Việt lấy từ bộ từ điển TFT chính thức; mục chưa có bản dịch sẽ hiển thị nguyên tiếng Trung để bạn đối chiếu trong game.")
                        }
                    }

                    Text(
                        text = "Cài đặt dịch: ${settings.target.label} • ${settings.provider.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenSettings)
                            .padding(vertical = 6.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun JccHeroCard(state: JccAssistantState) {
    GroupCard(glowBorder = true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(
                    icon = Icons.Outlined.SportsEsports,
                    gradient = true,
                    size = 48.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Trợ lý 金铲铲之战",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Meta tự cập nhật, cách đặt bài và gợi ý lõi theo đội hình đang chọn khi trong trận.",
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
private fun JccMetaCard(
    state: JccMetaState,
    snapshot: JccMetaSnapshot?,
    onRefresh: () -> Unit,
) {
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
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = buildString {
                            append("Meta S").append(snapshot?.season ?: 19)
                            snapshot?.patch?.takeIf { it.isNotBlank() }?.let { append(" • ").append(it) }
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = buildString {
                            val updated = formatJccTime(snapshot?.updatedAt)
                            append("Cập nhật: ").append(updated)
                            val fetched = formatJccEpoch(snapshot?.fetchedAt)
                            if (fetched != null) append(" • Đã tải: ").append(fetched)
                            if (snapshot != null) {
                                append(" • ").append(snapshot.comps.size).append(" đội hình • ")
                                append(snapshot.augments.size).append(" lõi")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!snapshot?.source.isNullOrBlank()) {
                        Text(
                            text = "Nguồn: ${snapshot?.source}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(enabled = !state.refreshing, onClick = onRefresh)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.refreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Cập nhật meta",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (state.refreshing) "Đang cập nhật" else "Cập nhật",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }
            Text(
                text = "Tự động kiểm tra meta mới mỗi 30 phút khi app đang mở; offline dùng bản đã lưu hoặc dữ liệu mẫu trong app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.error?.takeIf { it.isNotBlank() }?.let { error ->
                Text(
                    text = "Lần cập nhật gần nhất lỗi: $error",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun JccCompChip(
    comp: JccComp,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val accents = LocalAccents.current
    val shape = RoundedCornerShape(50)
    Row(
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
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = comp.tier,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) Color.White else Color(0xFFFFC857),
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = comp.displayName,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(112.dp),
        )
    }
}

@Composable
private fun JccCompHeader(comp: JccComp) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = comp.displayName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            AccentPill(text = comp.tier, maxWidth = 48.dp)
        }
        if (comp.nameVi.isNotBlank() && comp.nameVi != comp.name) {
            Text(
                text = "Tên trong game: ${comp.name}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = JccText.statLine(comp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val carries = comp.units.filter { it.isCarry || it.isSubCarry }.joinToString(", ") { it.display }
        if (carries.isNotBlank()) {
            Text(
                text = "Chủ lực: $carries",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (comp.traits.isNotEmpty()) {
            Text(
                text = "Hệ: " + comp.traits.take(6).joinToString(", ") { it.display },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun JccBoardGrid(comp: JccComp) {
    val grid = remember(comp) { JccBoard.grid(comp) }
    val accents = LocalAccents.current
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (row in 0 until JccBoard.ROWS) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = if (row <= 1) "Trước" else "Sau",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(32.dp),
                )
                for (col in 0 until JccBoard.COLS) {
                    val unit = grid[row][col]
                    val assetBitmap = remember(unit?.iconAsset) {
                        val asset = unit?.iconAsset?.takeIf { it.isNotBlank() }
                        if (asset == null) {
                            null
                        } else {
                            runCatching {
                                context.assets.open(asset).use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
                            }.getOrNull()
                        }
                    }
                    val cellColor = when {
                        unit == null -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        unit.isCarry || unit.isSubCarry -> Color(0xFF5C4314)
                        row <= 1 -> Color(0xFF1E3A5F)
                        else -> Color(0xFF2A3242)
                    }
                    val borderColor = when {
                        unit == null -> accents.hairline.copy(alpha = 0.5f)
                        unit.isCarry || unit.isSubCarry -> Color(0xFFFFC857)
                        row <= 1 -> Color(0xFF60A5FA)
                        else -> accents.hairline
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(cellColor)
                            .border(1.dp, borderColor, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (unit != null) {
                            val networkImage = assetBitmap == null &&
                                unit.iconAsset.isBlank() &&
                                unit.iconUrl.isNotBlank()
                            if (assetBitmap != null) {
                                Image(
                                    bitmap = assetBitmap,
                                    contentDescription = unit.display,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else if (networkImage) {
                                AsyncImage(
                                    model = unit.iconUrl,
                                    contentDescription = unit.display,
                                    contentScale = ContentScale.Crop,
                                    placeholder = ColorPainter(Color(0xFF1E293B)),
                                    error = ColorPainter(cellColor),
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            if (assetBitmap != null || networkImage) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .align(Alignment.BottomCenter)
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f)),
                                            ),
                                        )
                                        .padding(horizontal = 1.dp, vertical = 1.dp),
                                ) {
                                    Text(
                                        text = shortUnitName(unit),
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 7.sp),
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            } else {
                                Text(
                                    text = shortUnitName(unit),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun shortUnitName(unit: JccCompUnit): String {
    val display = unit.display
    return if (display.length <= 11) display else display.take(10) + "…"
}

@Composable
private fun JccLegend() {
    Row(
        modifier = Modifier.padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        JccLegendItem(color = Color(0xFFFFC857), label = "Chủ lực")
        JccLegendItem(color = Color(0xFF60A5FA), label = "Tuyến trước")
        JccLegendItem(color = Color(0xFF94A3B8), label = "Bổ sung")
    }
}

@Composable
private fun JccLegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun JccBullet(text: String) {
    val accents = LocalAccents.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(5.dp)
                .clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd))),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun JccStartButton(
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
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(colors))
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = when {
                running -> "Dừng trợ lý"
                !hasOverlayPermission -> "Cấp quyền hiển thị để bắt đầu"
                else -> "Bắt đầu trợ lý trong trận"
            },
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun JccSmallAction(
    label: String,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val accents = LocalAccents.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (destructive) Color(0xFF7F1D1D).copy(alpha = 0.75f) else accents.chipBg,
            )
            .border(1.dp, if (destructive) Color(0xFFEF4444).copy(alpha = 0.6f) else accents.hairline, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (destructive) Color(0xFFFECACA) else MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

private fun formatJccTime(raw: String?): String {
    if (raw.isNullOrBlank()) return "chưa rõ"
    return raw.replace('T', ' ').take(16)
}

private fun formatJccEpoch(epochMs: Long?): String? {
    if (epochMs == null || epochMs <= 0L) return null
    return java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.US).format(java.util.Date(epochMs))
}
