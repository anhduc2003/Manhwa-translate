package com.manhwatranslate.ui.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.manhwatranslate.ai.AiProviderPreset
import com.manhwatranslate.ai.CuratedOfflineModels
import com.manhwatranslate.ui.AiChatMessageUi
import com.manhwatranslate.ui.EditorUiState
import com.manhwatranslate.ui.components.ManhwaModalBottomSheet
import com.manhwatranslate.ui.theme.LocalAccents
import com.manhwatranslate.ui.theme.Motion

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAssistantBottomSheet(
    state: EditorUiState,
    onDismiss: () -> Unit,
    onUpdateInput: (String) -> Unit,
    onSendPrompt: (String?) -> Unit,
    onCancelChat: () -> Unit,
    onClearChat: () -> Unit,
    onApplyPendingPlan: (Long) -> Unit,
    onUndoBatch: () -> Unit,
    onSelectPreset: (AiProviderPreset) -> Unit,
    onUpdateConfig: (baseUrl: String?, model: String?, apiKey: String?) -> Unit,
    onSaveApiKey: () -> Unit,
    onSetHybridInstant: (Boolean) -> Unit,
    onSetDeepThinking: (Boolean) -> Unit,
    onSetAutoExecute: (Boolean) -> Unit,
    onSetOfflineHardware: (threads: Int?, gpuLayers: Int?) -> Unit,
    onFetchLiveModels: () -> Unit,
    onTestConnection: () -> Unit,
    onDownloadOfflineModel: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeTab by remember { mutableIntStateOf(0) }
    val accents = LocalAccents.current

    ManhwaModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(8.dp).size(18.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Trợ lý AI · 150 Công cụ",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "${state.aiPreset.shortLabel} (${state.aiModel.ifBlank { state.aiPreset.defaultModel }})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (activeTab == 0 && state.aiChatMessages.isNotEmpty()) {
                    IconButton(onClick = onClearChat, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = "Xóa hội thoại", modifier = Modifier.size(18.dp))
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Outlined.Close, contentDescription = "Đóng", modifier = Modifier.size(18.dp))
                }
            }

            SecondaryTabRow(selectedTabIndex = activeTab) {
                Tab(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    text = { Text("Chat & Tự động hóa", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
                Tab(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    text = { Text("Model · API · Offline", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }

            AnimatedContent(
                targetState = activeTab,
                transitionSpec = { Motion.horizontalTabSlide(forward = targetState > initialState) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "aiTabSlide",
            ) { tab ->
                if (tab == 0) {
                    AiChatTabContent(
                        state = state,
                        modifier = Modifier.fillMaxHeight(),
                        onUpdateInput = onUpdateInput,
                        onSendPrompt = onSendPrompt,
                        onCancelChat = onCancelChat,
                        onApplyPendingPlan = onApplyPendingPlan,
                        onUndoBatch = onUndoBatch,
                        onOpenModelTab = { activeTab = 1 },
                        onSetDeepThinking = onSetDeepThinking,
                        onSetAutoExecute = onSetAutoExecute,
                    )
                } else {
                    AiModelConfigTabContent(
                        state = state,
                        modifier = Modifier.fillMaxHeight(),
                        onSelectPreset = onSelectPreset,
                        onUpdateConfig = onUpdateConfig,
                        onSaveApiKey = onSaveApiKey,
                        onSetHybridInstant = onSetHybridInstant,
                        onSetOfflineHardware = onSetOfflineHardware,
                        onFetchLiveModels = onFetchLiveModels,
                        onTestConnection = onTestConnection,
                        onDownloadOfflineModel = onDownloadOfflineModel,
                    )
                }
            }
        }
    }
}

@Composable
private fun AiChatTabContent(
    state: EditorUiState,
    modifier: Modifier = Modifier,
    onUpdateInput: (String) -> Unit,
    onSendPrompt: (String?) -> Unit,
    onCancelChat: () -> Unit,
    onApplyPendingPlan: (Long) -> Unit,
    onUndoBatch: () -> Unit,
    onOpenModelTab: () -> Unit,
    onSetDeepThinking: (Boolean) -> Unit,
    onSetAutoExecute: (Boolean) -> Unit,
) {
    val listState = rememberLazyListState()
    val accents = LocalAccents.current

    LaunchedEffect(state.aiChatMessages.size) {
        if (state.aiChatMessages.isNotEmpty()) {
            listState.animateScrollToItem(state.aiChatMessages.lastIndex)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Quick status & controls bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedButton(
                onClick = onOpenModelTab,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                shape = CircleShape,
                modifier = Modifier.height(30.dp),
            ) {
                Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("Model/API", style = MaterialTheme.typography.labelSmall)
            }
            FilterChip(
                selected = state.aiDeepThinking,
                onClick = { onSetDeepThinking(!state.aiDeepThinking) },
                label = {
                    Text(
                        if (state.aiDeepThinking) "🧠 Thinking + Kiểm chứng" else "⚡ Nhanh",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                },
                modifier = Modifier.height(30.dp),
            )
            Spacer(Modifier.weight(1f))
            Text("Tự chạy", style = MaterialTheme.typography.labelSmall)
            Switch(
                checked = state.aiAutoExecute,
                onCheckedChange = onSetAutoExecute,
            )
        }

        // One-tap Automation Command Presets
        val quickCommands = listOf(
            "🔎 Soi lỗi & Tự sửa" to "Kiểm tra trang này có lỗi gì rồi tự sửa tối ưu hết giúp tôi",
            "✨ Làm đẹp trang" to "Tất cả khung dọn dấu câu, xếp thứ tự đọc, tự cân dòng và khử nhiễu",
            "↩️ Về bản gốc" to "Phục hồi vùng đang chọn về bản gốc",
            "⚔️ Kiếm hiệp" to "Đổi giọng kiếm hiệp ta ngươi toàn trang",
            "🔥 Gắt Tao/Mày" to "Đổi giọng học đường tao mày toàn trang",
            "💬 Dịch lại hay" to "Dịch lại vùng đang chọn tự nhiên và mượt hơn",
            "🔊 Kiểu Hét" to "IN HOA khung đang chọn, viền dày và đổ bóng",
            "🧼 Trắng giấy" to "Làm trắng giấy và tăng tương phản toàn trang",
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(quickCommands) { (chipLabel, promptText) ->
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.clickable(enabled = !state.aiBusy) {
                        onSendPrompt(promptText)
                    },
                ) {
                    Text(
                        chipLabel,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Chat Message Feed
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.aiChatMessages, key = { it.id }) { msg ->
                AiChatBubble(
                    msg = msg,
                    canUndo = state.canUndo,
                    onApplyPending = { onApplyPendingPlan(msg.id) },
                    onUndo = onUndoBatch,
                )
            }
            if (state.aiBusy) {
                item(key = "thinking") {
                    Column(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            Text(
                                state.aiBusyStatus.ifBlank { "AI đang xử lý..." },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // The reply while the model is still writing it: the sentence appears as it
                        // forms instead of after the whole generation.
                        if (state.aiStreamingText.isNotBlank()) {
                            Text(
                                text = state.aiStreamingText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }

        // Input Box
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.aiInputText,
                onValueChange = onUpdateInput,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ra lệnh bất kỳ cho AI (vd: Cỡ 26 chữ đen viền trắng, phục hồi vùng 2...)") },
                maxLines = 3,
                shape = RoundedCornerShape(16.dp),
            )
            Button(
                onClick = { if (state.aiBusy) onCancelChat() else onSendPrompt(null) },
                enabled = state.aiBusy || state.aiInputText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.aiBusy) MaterialTheme.colorScheme.error else accents.heroButton,
                ),
                shape = CircleShape,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    if (state.aiBusy) Icons.Outlined.Stop else Icons.Outlined.Send,
                    contentDescription = if (state.aiBusy) "Dừng" else "Gửi",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiChatBubble(
    msg: AiChatMessageUi,
    canUndo: Boolean,
    onApplyPending: () -> Unit,
    onUndo: () -> Unit,
) {
    val bgColor = when {
        msg.isUser -> MaterialTheme.colorScheme.primaryContainer
        msg.isError -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val textColor = when {
        msg.isUser -> MaterialTheme.colorScheme.onPrimaryContainer
        msg.isError -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (msg.isUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bgColor)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!msg.isUser && msg.badge.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        msg.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    msg.latencyMs?.let { ms ->
                        Text(
                            if (ms < 1000) "${ms}ms" else "%.1fs".format(ms / 1000f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                msg.text,
                style = MaterialTheme.typography.bodySmall,
                color = textColor,
            )
            val combinedAudit = listOf(msg.thinking, msg.verificationReport)
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
            if (combinedAudit.isNotBlank()) {
                var expanded by remember(msg.id) { mutableStateOf(msg.verificationReport.isNotBlank()) }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded },
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            if (expanded) "🧠 Suy luận Thinking & Kiểm chứng (thu gọn)" else "🧠 Xem suy luận Thinking & Kiểm chứng",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (expanded) {
                            Text(
                                combinedAudit,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (msg.appliedTools.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    msg.appliedTools.forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                tag,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            if (msg.pendingPlan != null) {
                Button(
                    onClick = onApplyPending,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = CircleShape,
                    modifier = Modifier.height(32.dp),
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Áp dụng ${msg.pendingPlan.actions.size} lệnh", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (msg.canUndoBatch && canUndo) {
                OutlinedButton(
                    onClick = onUndo,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    shape = CircleShape,
                    modifier = Modifier.height(28.dp),
                ) {
                    Icon(Icons.Outlined.Undo, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Hoàn tác lệnh AI", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiModelConfigTabContent(
    state: EditorUiState,
    modifier: Modifier = Modifier,
    onSelectPreset: (AiProviderPreset) -> Unit,
    onUpdateConfig: (baseUrl: String?, model: String?, apiKey: String?) -> Unit,
    onSaveApiKey: () -> Unit,
    onSetHybridInstant: (Boolean) -> Unit,
    onSetOfflineHardware: (threads: Int?, gpuLayers: Int?) -> Unit,
    onFetchLiveModels: () -> Unit,
    onTestConnection: () -> Unit,
    onDownloadOfflineModel: (String) -> Unit,
) {
    var keyVisible by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Hardware Telemetry Banner
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Tăng tốc Phần cứng Thiết bị (CPU / GPU)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        state.aiHardwareSummary.ifBlank { "Đang đọc thông số ARM64 / Vulkan..." },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Text("1. Chọn Nguồn AI (Cloud Miễn phí · API · Custom · Offline)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AiProviderPreset.entries.forEach { preset ->
                val badge = when {
                    preset.isFreeCloud -> "FREE · ${preset.shortLabel}"
                    preset.isOffline -> "OFFLINE · ${preset.shortLabel}"
                    else -> preset.shortLabel
                }
                FilterChip(
                    selected = state.aiPreset == preset,
                    onClick = { onSelectPreset(preset) },
                    label = { Text(badge, style = MaterialTheme.typography.labelSmall) },
                )
            }
        }

        Text(
            state.aiPreset.hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!state.aiPreset.isOffline) {
            // Suggested + Live Models
            val modelChips = (state.aiLiveModels.ifEmpty { state.aiPreset.suggestedModels }).distinct()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("2. Chọn / Nhập Model", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                if (state.aiPreset.supportsLiveModelList) {
                    OutlinedButton(
                        onClick = onFetchLiveModels,
                        enabled = !state.aiFetchingModels,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        shape = CircleShape,
                        modifier = Modifier.height(30.dp),
                    ) {
                        if (state.aiFetchingModels) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
                        } else {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text("Quét danh sách /models", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            if (modelChips.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    modelChips.forEach { m ->
                        FilterChip(
                            selected = state.aiModel == m,
                            onClick = { onUpdateConfig(null, m, null) },
                            label = { Text(m, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }

            if (state.aiPreset != AiProviderPreset.GEMINI) {
                OutlinedTextField(
                    value = state.aiBaseUrl,
                    onValueChange = { onUpdateConfig(it, null, null) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Base URL (OpenAI / Kilo / DeepSeek / Grok / GLM / Ollama)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                )
            }

            OutlinedTextField(
                value = state.aiModel,
                onValueChange = { onUpdateConfig(null, it, null) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Tên Model ID") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
            )

            OutlinedTextField(
                value = state.aiApiKeyInput,
                onValueChange = { onUpdateConfig(null, null, it) },
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(
                        if (state.aiPreset.requiresApiKey) "API Key (Mã hóa an toàn Android Keystore)"
                        else "API Key (Tùy chọn — Kilo Free & Ollama không bắt buộc)",
                    )
                },
                singleLine = true,
                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { keyVisible = !keyVisible }) {
                        Icon(if (keyVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = null)
                    }
                },
                shape = RoundedCornerShape(12.dp),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onSaveApiKey,
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Lưu API Key")
                }
                OutlinedButton(
                    onClick = onTestConnection,
                    enabled = !state.aiBusy,
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                ) {
                    Text("Kiểm tra kết nối")
                }
            }
        } else {
            // OFFLINE HARDWARE & MODEL CONTROLS
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Tăng tốc Hybrid NLU (<5ms)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Lệnh rõ ràng chạy tức thì trên CPU; câu hỏi phức tạp đẩy sang GGUF.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = state.aiHybridInstant, onCheckedChange = onSetHybridInstant)
                }
            }

            Text("Tối ưu CPU P-Cores & GPU Offload", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "Tự động P-Cores", 2 to "2T", 4 to "4T", 6 to "6T").forEach { (t, lbl) ->
                    FilterChip(
                        selected = state.aiLlmThreads == t,
                        onClick = { onSetOfflineHardware(t, null) },
                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = state.aiLlmGpuLayers > 0,
                    onClick = { onSetOfflineHardware(null, 99) },
                    label = { Text("GPU + FlashAttn + Q8 KV", style = MaterialTheme.typography.labelSmall) },
                )
                FilterChip(
                    selected = state.aiLlmGpuLayers == 0,
                    onClick = { onSetOfflineHardware(null, 0) },
                    label = { Text("Chỉ CPU SIMD (0 GPU)", style = MaterialTheme.typography.labelSmall) },
                )
            }

            if (state.aiLocalModelPath.isNotBlank()) {
                Text(
                    "Model GGUF hiện tại: ${state.aiLocalModelName.ifBlank { state.aiLocalModelPath.substringAfterLast('/') }}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Text(
                    "Chưa có file .gguf trên máy — tải ngay model nhẹ bên dưới để chạy 100% không cần mạng/server:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (state.aiDownloadingModel) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Đang tải mô hình AI Offline (${(state.aiDownloadProgress.fraction * 100).toInt()}%)...",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    LinearProgressIndicator(
                        progress = { state.aiDownloadProgress.fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            CuratedOfflineModels.presets.forEach { opt ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(opt.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Text("${opt.speedBadge} • ${opt.subtitle}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(
                            onClick = { onDownloadOfflineModel(opt.url) },
                            enabled = !state.aiDownloadingModel,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Tải", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onTestConnection,
                enabled = !state.aiBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = CircleShape,
            ) {
                Text("Kiểm tra hiệu năng AI Offline ngay")
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
