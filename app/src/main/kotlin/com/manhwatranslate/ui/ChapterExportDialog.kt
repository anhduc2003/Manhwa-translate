package com.manhwatranslate.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.manhwatranslate.core.export.ChapterIdentity
import com.manhwatranslate.export.ChapterExportOptions
import com.manhwatranslate.export.ChapterImageFormat

/**
 * Chapter export sheet. The identity fields come prefilled from the page title/URL, but every
 * one of them stays editable so a site with a bad title does not force a bad file name.
 */
@Composable
fun ChapterExportDialog(
    initial: ChapterIdentity,
    pageCount: Int,
    exporting: Boolean,
    onDismiss: () -> Unit,
    onExport: (ChapterExportOptions) -> Unit,
) {
    var series by remember(initial) { mutableStateOf(initial.series) }
    var chapter by remember(initial) { mutableStateOf(initial.chapter) }
    var chapterTitle by remember(initial) { mutableStateOf(initial.chapterTitle) }
    var format by remember { mutableStateOf(ChapterImageFormat.ORIGINAL_JPEG) }
    var quality by remember { mutableStateOf(95f) }
    var scale by remember { mutableStateOf(100f) }
    var includeMetadata by remember { mutableStateOf(true) }
    var includeReadme by remember { mutableStateOf(true) }
    var saveProject by remember { mutableStateOf(true) }
    var openInEditor by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    val identity = ChapterIdentity(
        series = series.trim(),
        chapter = chapter.trim(),
        chapterTitle = chapterTitle.trim(),
        sourceUrl = initial.sourceUrl,
    )

    AlertDialog(
        onDismissRequest = { if (!exporting) onDismiss() },
        title = { Text("Xuất chương thành ZIP") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Tên file: ${identity.fileStem}.zip",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "$pageCount trang đã dịch · có thể sửa lại từng trang trong Canvas Studio",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = series,
                    onValueChange = { series = it },
                    label = { Text("Tên truyện") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = chapter,
                        onValueChange = { chapter = it },
                        label = { Text("Chương") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = chapterTitle,
                        onValueChange = { chapterTitle = it },
                        label = { Text("Tên chương (tuỳ chọn)") },
                        singleLine = true,
                        modifier = Modifier.weight(1.5f),
                    )
                }

                Text("Định dạng ảnh", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ChapterImageFormat.entries.forEach { option ->
                        FilterChip(
                            selected = format == option,
                            onClick = { format = option },
                            label = { Text(option.label) },
                        )
                    }
                }
                if (format != ChapterImageFormat.PNG && format != ChapterImageFormat.ORIGINAL_JPEG) {
                    Text("Chất lượng: ${quality.toInt()}%", style = MaterialTheme.typography.bodySmall)
                    Slider(value = quality, onValueChange = { quality = it }, valueRange = 50f..100f)
                }
                Text("Tỉ lệ ảnh: ${scale.toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(value = scale, onValueChange = { scale = it }, valueRange = 50f..150f, steps = 3)

                CheckRow("Kèm metadata.json", includeMetadata) { includeMetadata = it }
                CheckRow("Kèm README.txt", includeReadme) { includeReadme = it }
                CheckRow(
                    label = "Lưu các trang thành dự án canvas để sửa trong app",
                    checked = saveProject,
                ) { checked ->
                    saveProject = checked
                    if (!checked) openInEditor = false
                }
                CheckRow(
                    label = "Mở trang đầu trong Canvas Studio sau khi xuất (cần lưu dự án)",
                    checked = openInEditor,
                    enabled = saveProject,
                ) { checked ->
                    openInEditor = checked
                    if (checked) saveProject = true
                }

                TextButton(onClick = { advanced = !advanced }) {
                    Text(if (advanced) "Ẩn tuỳ chọn nâng cao" else "Tuỳ chọn nâng cao")
                }
                if (advanced) {
                    OutlinedTextField(
                        value = folder,
                        onValueChange = { folder = it },
                        label = { Text("Thư mục trong ZIP (tuỳ chọn)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Ảnh giữ đúng thứ tự đọc; tên trang luôn là 001, 002… để không phụ thuộc tên truyện.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !exporting && pageCount > 0,
                onClick = {
                    onExport(
                        ChapterExportOptions(
                            identity = identity,
                            format = format,
                            quality = quality.toInt(),
                            scalePercent = scale.toInt(),
                            includeMetadata = includeMetadata,
                            includeReadme = includeReadme,
                            folder = folder,
                            saveProject = saveProject,
                            openInEditor = openInEditor,
                        ),
                    )
                },
            ) {
                Text(if (exporting) "Đang xuất…" else "Xuất ZIP")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !exporting) { Text("Huỷ") }
        },
    )
}

@Composable
private fun CheckRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}
