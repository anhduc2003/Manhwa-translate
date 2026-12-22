package com.manhwatranslate.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.manhwatranslate.BuildConfig
import com.manhwatranslate.ui.theme.LocalAccents
import com.manhwatranslate.ui.theme.Motion
import com.manhwatranslate.update.UpdatePhase
import com.manhwatranslate.update.UpdateRepository
import com.manhwatranslate.update.UpdateState
import com.manhwatranslate.update.UpdateVersions
import java.util.Locale

/**
 * Hosts the update dialog above whatever screen is showing. The dialog is a separate window, so
 * the reader can keep scrolling the library while a download runs and reopen it from the banner.
 */
@Composable
fun UpdateHost(repository: UpdateRepository) {
    val state by repository.state.collectAsStateWithLifecycle()
    if (state.dialogVisible) {
        UpdateDialog(
            state = state,
            onDismiss = repository::dismissDialog,
            onUpdate = repository::download,
            onInstall = repository::install,
            onRetry = {
                if (state.info != null) repository.download() else repository.checkManually()
            },
            onSkip = repository::skipVersion,
            onOpenPermission = repository::openInstallPermission,
            onCancelDownload = repository::cancelDownload,
        )
    }
}

@Composable
fun UpdateDialog(
    state: UpdateState,
    onDismiss: () -> Unit,
    onUpdate: () -> Unit,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    onSkip: () -> Unit,
    onOpenPermission: () -> Unit,
    onCancelDownload: () -> Unit,
    currentVersion: String = BuildConfig.VERSION_NAME,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        AnimatedVisibility(
            visible = shown,
            enter = fadeIn(tween(Motion.Panel, easing = Motion.Standard)) +
                scaleIn(tween(Motion.Screen, easing = Motion.Emphasized), initialScale = 0.86f) +
                slideInVertically(tween(Motion.Screen, easing = Motion.Emphasized)) { it / 14 },
            exit = fadeOut(tween(Motion.Fast, easing = Motion.Standard)) +
                scaleOut(tween(Motion.Panel, easing = Motion.Decelerate), targetScale = 0.94f),
        ) {
            UpdateDialogContent(
                state = state,
                currentVersion = currentVersion,
                onDismiss = onDismiss,
                onUpdate = onUpdate,
                onInstall = onInstall,
                onRetry = onRetry,
                onSkip = onSkip,
                onOpenPermission = onOpenPermission,
                onCancelDownload = onCancelDownload,
            )
        }
    }
}

@Composable
internal fun UpdateDialogContent(
    state: UpdateState,
    currentVersion: String,
    onDismiss: () -> Unit,
    onUpdate: () -> Unit,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    onSkip: () -> Unit,
    onOpenPermission: () -> Unit,
    onCancelDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accents = LocalAccents.current
    val shape = RoundedCornerShape(30.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .shadow(
                elevation = 24.dp,
                shape = shape,
                ambientColor = accents.accentStart.copy(alpha = 0.55f),
                spotColor = accents.accentEnd.copy(alpha = 0.45f),
            )
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        accents.glowStart.copy(alpha = 0.75f),
                        accents.glowEnd.copy(alpha = 0.55f),
                        accents.hairline,
                    ),
                ),
                shape,
            ),
    ) {
        UpdateHeader(state = state, currentVersion = currentVersion)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 16.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val info = state.info
            if (info != null && state.phase != UpdatePhase.UP_TO_DATE) {
                UpdateNotes(info)
                UpdateMetaRow(info)
            }
            AnimatedContent(
                targetState = state.phase,
                transitionSpec = {
                    (fadeIn(tween(Motion.Panel, easing = Motion.Standard)) +
                        slideInVertically(tween(Motion.Panel, easing = Motion.Emphasized)) { it / 10 }) togetherWith
                        (fadeOut(tween(Motion.Fast, easing = Motion.Standard)) +
                            slideOutVertically(tween(Motion.Fast, easing = Motion.Decelerate)) { -it / 10 })
                },
                label = "updatePhase",
            ) { phase ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (phase) {
                        UpdatePhase.CHECKING -> UpdateCheckingBody()
                        UpdatePhase.UP_TO_DATE -> UpdateUpToDateBody(currentVersion, onDismiss)
                        UpdatePhase.FAILED -> UpdateFailedBody(
                            error = state.error,
                            onRetry = onRetry,
                            onDismiss = onDismiss,
                        )
                        else -> {
                            UpdateProgress(state)
                            UpdateActions(
                                state = state,
                                onUpdate = onUpdate,
                                onInstall = onInstall,
                                onSkip = onSkip,
                                onOpenPermission = onOpenPermission,
                                onCancelDownload = onCancelDownload,
                                onDismiss = onDismiss,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateHeader(state: UpdateState, currentVersion: String) {
    val accents = LocalAccents.current
    val info = state.info
    val title = when (state.phase) {
        UpdatePhase.CHECKING -> "Đang kiểm tra cập nhật"
        UpdatePhase.UP_TO_DATE -> "Bạn đang dùng bản mới nhất"
        UpdatePhase.FAILED -> if (info == null) "Không kiểm tra được" else "Tải bản cập nhật thất bại"
        UpdatePhase.READY -> "Sẵn sàng cài đặt"
        UpdatePhase.NEEDS_PERMISSION -> "Cần quyền cài đặt"
        UpdatePhase.DOWNLOADING -> "Đang tải bản ${info?.versionName.orEmpty()}"
        else -> "Có bản cập nhật mới"
    }
    val icon = when (state.phase) {
        UpdatePhase.READY, UpdatePhase.NEEDS_PERMISSION -> Icons.Rounded.SystemUpdate
        UpdatePhase.UP_TO_DATE -> Icons.Rounded.CheckCircle
        UpdatePhase.FAILED -> Icons.Rounded.ErrorOutline
        else -> Icons.Rounded.RocketLaunch
    }
    val rotation by rememberInfiniteTransition(label = "updateRing").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing)),
        label = "updateRingAngle",
    )
    val pulse by rememberInfiniteTransition(label = "updatePulse").animateFloat(
        initialValue = 0.82f,
        targetValue = 1.16f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = Motion.Standard),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "updatePulseScale",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
            .background(Brush.linearGradient(listOf(accents.accentStart, accents.accentEnd))),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(190.dp)
                .offset(x = 50.dp, y = (-60).dp)
                .background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.30f), Color.Transparent))),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(170.dp)
                .offset(x = (-60).dp, y = 50.dp)
                .background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent))),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 20.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .graphicsLayer {
                            scaleX = pulse
                            scaleY = pulse
                            alpha = 0.4f
                        }
                        .background(
                            Brush.radialGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent)),
                            CircleShape,
                        ),
                )
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .graphicsLayer { rotationZ = rotation }
                        .background(
                            Brush.sweepGradient(
                                listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.85f),
                                    Color.Transparent,
                                ),
                            ),
                            CircleShape,
                        ),
                )
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.20f))
                        .border(1.dp, Color.White.copy(alpha = 0.38f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(33.dp),
                    )
                }
                UpdateSparkle(Modifier.offset(x = 42.dp, y = (-30).dp), delay = 0)
                UpdateSparkle(Modifier.offset(x = (-46).dp, y = (-18).dp), delay = 380)
                UpdateSparkle(Modifier.offset(x = 36.dp, y = 32.dp), delay = 760)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (info != null) {
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.38f)),
                    ) {
                        Text(
                            text = "v${info.versionName}",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = "Bản hiện tại $currentVersion",
                    color = Color.White.copy(alpha = 0.86f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun UpdateSparkle(modifier: Modifier = Modifier, delay: Int) {
    val transition = rememberInfiniteTransition(label = "sparkle$delay")
    val alpha by transition.animateFloat(
        initialValue = 0.15f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, delayMillis = delay, easing = Motion.Standard),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "sparkleAlpha",
    )
    val scale by transition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, delayMillis = delay, easing = Motion.Standard),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "sparkleScale",
    )
    Icon(
        imageVector = Icons.Rounded.AutoAwesome,
        contentDescription = null,
        tint = Color.White.copy(alpha = alpha),
        modifier = modifier
            .size(14.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    )
}

@Composable
private fun UpdateNotes(info: com.manhwatranslate.update.UpdateInfo) {
    val accents = LocalAccents.current
    val notes = remember(info.notes) { UpdateVersions.notes(info.notes) }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(width = 4.dp, height = 15.dp)
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(accents.accentStart, accents.accentPink))),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Có gì mới trong ${info.versionName}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (notes.isEmpty()) {
            Text(
                text = "Bản cập nhật tối ưu hiệu năng và sửa lỗi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 140.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                notes.forEach { note ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(accents.accentStart),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = note.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 17.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateMetaRow(info: com.manhwatranslate.update.UpdateInfo) {
    val accents = LocalAccents.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(accents.chipBg.copy(alpha = 0.6f))
            .border(1.dp, accents.hairline, shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Android,
            contentDescription = null,
            tint = accents.accentStart,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = buildString {
                append(info.abiLabel)
                if (info.apkSize > 0) {
                    append(" · ")
                    append(formatUpdateBytes(info.apkSize))
                }
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (info.sha256Url != null) {
            Icon(
                imageVector = Icons.Outlined.Verified,
                contentDescription = null,
                tint = accents.accentStart,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "SHA-256",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun UpdateProgress(state: UpdateState) {
    val accents = LocalAccents.current
    val progress by animateFloatAsState(
        targetValue = state.progress.coerceIn(0f, 1f),
        animationSpec = tween(Motion.Normal, easing = Motion.Standard),
        label = "updateProgress",
    )
    AnimatedVisibility(
        visible = state.phase == UpdatePhase.DOWNLOADING || state.phase == UpdatePhase.READY,
        enter = expandVertically(tween(Motion.Panel, easing = Motion.Emphasized)) +
            fadeIn(Motion.fade(Motion.Panel)),
        exit = shrinkVertically(tween(Motion.Item, easing = Motion.Standard)) +
            fadeOut(Motion.fade(Motion.Fast)),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (state.phase == UpdatePhase.READY) "Đã tải xong" else "Đang tải bản cập nhật",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${(progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accents.accentStart,
                )
            }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(accents.chipBg),
            ) {
                val barWidth = maxWidth
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd))),
                )
                if (state.phase == UpdatePhase.DOWNLOADING) {
                    val shimmer by rememberInfiniteTransition(label = "shimmer").animateFloat(
                        initialValue = 0f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing)),
                        label = "shimmerX",
                    )
                    val band = 56.dp
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .clip(CircleShape),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(band)
                                .offset(x = (barWidth + band) * shimmer - band)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            Color.Transparent,
                                            Color.White.copy(alpha = 0.55f),
                                            Color.Transparent,
                                        ),
                                    ),
                                ),
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${formatUpdateBytes(state.downloadedBytes)} / ${formatUpdateBytes(state.totalBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (state.phase == UpdatePhase.DOWNLOADING) {
                    Text(
                        text = "Có thể thu nhỏ, tải vẫn tiếp tục",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateActions(
    state: UpdateState,
    onUpdate: () -> Unit,
    onInstall: () -> Unit,
    onSkip: () -> Unit,
    onOpenPermission: () -> Unit,
    onCancelDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state.phase) {
            UpdatePhase.AVAILABLE -> {
                UpdatePrimaryButton(text = "Cập nhật ngay", icon = Icons.Rounded.Download, onClick = onUpdate)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    UpdateGhostButton("Để sau", onDismiss, Modifier.weight(1f))
                    UpdateGhostButton("Bỏ qua bản này", onSkip, Modifier.weight(1f))
                }
            }
            UpdatePhase.DOWNLOADING -> {
                UpdateGhostButton("Huỷ tải", onCancelDownload, Modifier.fillMaxWidth())
            }
            UpdatePhase.READY -> {
                UpdatePrimaryButton(text = "Cài đặt ngay", icon = Icons.Rounded.SystemUpdate, onClick = onInstall)
                UpdateGhostButton("Để sau", onDismiss, Modifier.fillMaxWidth())
            }
            UpdatePhase.NEEDS_PERMISSION -> {
                Text(
                    text = "Bật quyền \"Cài đặt ứng dụng không rõ nguồn gốc\" cho Manhwa Translate để cài đè lên bản cũ. Bản mới dùng cùng chứng chỉ nên dữ liệu của bạn được giữ nguyên.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 17.sp,
                )
                UpdatePrimaryButton(text = "Mở cài đặt quyền", icon = Icons.Rounded.LockOpen, onClick = onOpenPermission)
                UpdateGhostButton("Để sau", onDismiss, Modifier.fillMaxWidth())
            }
            else -> {}
        }
    }
}

@Composable
private fun UpdateCheckingBody() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            text = "Đang kiểm tra bản phát hành mới trên GitHub…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun UpdateUpToDateBody(currentVersion: String, onDismiss: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Manhwa Translate $currentVersion là bản mới nhất hiện có. Bạn sẽ được báo khi có bản kế tiếp.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 18.sp,
        )
        UpdateGhostButton("Đóng", onDismiss, Modifier.fillMaxWidth())
    }
}

@Composable
private fun UpdateFailedBody(error: String?, onRetry: () -> Unit, onDismiss: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = error ?: "Đã xảy ra lỗi khi cập nhật",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            lineHeight = 18.sp,
        )
        UpdatePrimaryButton(text = "Thử lại", icon = Icons.Rounded.Refresh, onClick = onRetry)
        UpdateGhostButton("Đóng", onDismiss, Modifier.fillMaxWidth())
    }
}

@Composable
private fun UpdatePrimaryButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accents = LocalAccents.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = tween(Motion.Fast, easing = Motion.Standard),
        label = "updateButtonScale",
    )
    val shape = CircleShape
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = 12.dp,
                shape = shape,
                ambientColor = accents.accentPink.copy(alpha = 0.55f),
                spotColor = accents.accentPink.copy(alpha = 0.55f),
            )
            .clip(shape)
            .background(Brush.horizontalGradient(listOf(accents.accentStart, accents.accentEnd)))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun UpdateGhostButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * A slim bar for the top of the home tab: after the dialog is dismissed the update stays one tap
 * away instead of disappearing until the next launch.
 */
@Composable
fun UpdateBanner(
    state: UpdateState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val info = state.info ?: return
    if (!state.hasUpdate) return
    val accents = LocalAccents.current
    val shape = RoundedCornerShape(20.dp)
    val pulse by rememberInfiniteTransition(label = "bannerPulse").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = Motion.Standard),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bannerPulseAlpha",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 10.dp,
                shape = shape,
                ambientColor = accents.accentStart.copy(alpha = 0.35f),
                spotColor = accents.accentEnd.copy(alpha = 0.25f),
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        accents.accentStart.copy(alpha = 0.22f),
                        accents.accentEnd.copy(alpha = 0.16f),
                    ),
                ),
            )
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        accents.accentStart.copy(alpha = 0.80f),
                        accents.accentEnd.copy(alpha = 0.60f),
                    ),
                ),
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Brush.linearGradient(listOf(accents.accentStart, accents.accentEnd))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.SystemUpdate,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(19.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = "Bản ${info.versionName} đã sẵn sàng",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = when (state.phase) {
                    UpdatePhase.READY -> "Đã tải xong · chạm để cài đặt"
                    UpdatePhase.DOWNLOADING -> "Đang tải ${(state.progress * 100).toInt()}% · chạm để xem"
                    UpdatePhase.NEEDS_PERMISSION -> "Cần quyền cài đặt · chạm để tiếp tục"
                    else -> "Chạm để xem có gì mới và cập nhật"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(accents.accentPink.copy(alpha = pulse)),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

internal fun formatUpdateBytes(bytes: Long): String = when {
    bytes <= 0 -> "0 MB"
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
    else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
}
