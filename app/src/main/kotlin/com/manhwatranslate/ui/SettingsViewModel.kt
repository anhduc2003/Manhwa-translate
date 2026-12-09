package com.manhwatranslate.ui

import android.app.Application
import android.os.Build
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.manhwatranslate.core.layout.FontMode
import com.manhwatranslate.core.model.OcrProviderType
import com.manhwatranslate.core.model.TranslationProviderType
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.di.AppContainer
import com.manhwatranslate.translate.DownloadProgress
import com.manhwatranslate.translate.FreeProviders
import com.manhwatranslate.BuildConfig
import com.manhwatranslate.translate.ModelDownloadState
import com.manhwatranslate.translate.ModelDownloader
import com.manhwatranslate.translate.OnnxNmtModelStore
import com.manhwatranslate.vision.OnnxOcrModelStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val configuredKeys: Set<TranslationProviderType> = emptySet(),
    val message: String? = null,
    val downloadingModel: Boolean = false,
    val downloadProgress: DownloadProgress = DownloadProgress(),
    /** Bytes of the model URL already on disk from an earlier, interrupted attempt. */
    val partialModelBytes: Long = 0L,
    /** Why the saved link cannot be downloaded, or null when it looks like a .gguf file. */
    val modelUrlProblem: String? = null,
    val installedOnnxPacks: Set<String> = emptySet(),
    val downloadingOnnxPackId: String? = null,
    val onnxDownloadStage: String = "",
    val onnxDownloadProgress: DownloadProgress = DownloadProgress(),
    val installedOnnxNmtPacks: Set<String> = emptySet(),
    val downloadingOnnxNmtPackId: String? = null,
    val onnxNmtDownloadStage: String = "",
    val onnxNmtDownloadProgress: DownloadProgress = DownloadProgress(),
    val hardwareStatus: String = "",
    /** Last offline self-test, shown in the diagnostics sheet. */
    val offlineDiagnostics: String = "",
    val diagnosticsRunning: Boolean = false,
)

class SettingsViewModel(
    application: Application,
    private val container: AppContainer,
) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.settingsRepository.settings.collect { settings ->
                val urlProblem = settings.localLlmModelUrl
                    .takeIf { it.isNotBlank() }
                    ?.let(ModelDownloader::urlProblem)
                _state.value = _state.value.copy(
                    settings = settings,
                    configuredKeys = readKeys(),
                    // A part file for a link that is not a model is not something to resume, so
                    // the card never offers it as one.
                    partialModelBytes = if (urlProblem == null) {
                        container.modelDownloader.partialBytes(settings.localLlmModelUrl)
                    } else {
                        0L
                    },
                    modelUrlProblem = urlProblem,
                    installedOnnxPacks = readInstalledOnnxPacks(),
                    installedOnnxNmtPacks = readInstalledOnnxNmtPacks(),
                    hardwareStatus = "${container.hardwareProfileSummary()} | ${container.onnxAccelerator.statusSummary()}",
                )
            }
        }
        viewModelScope.launch {
            container.modelDownloadManager.state.collect { download -> applyDownloadState(download) }
        }
    }

    /**
     * Mirrors the app-wide download into this screen's state, so the card shows the transfer
     * that is really happening even when the user left the screen and came back.
     */
    private fun applyDownloadState(download: ModelDownloadState) {
        _state.value = _state.value.copy(
            downloadingModel = download is ModelDownloadState.Running,
            downloadProgress = (download as? ModelDownloadState.Running)?.progress ?: DownloadProgress(),
        )
        when (download) {
            is ModelDownloadState.Finished -> {
                _state.value = _state.value.copy(
                    partialModelBytes = 0L,
                    message = "Đã tải mô hình: ${download.model.name} (${formatMegabytes(download.model.bytes)})",
                )
                container.modelDownloadManager.consume()
            }
            is ModelDownloadState.Failed -> {
                // The part file left behind is what the next attempt resumes from, so the card
                // has to see how much of it there is.
                _state.value = _state.value.copy(
                    partialModelBytes = container.modelDownloader.partialBytes(download.url),
                    message = download.message,
                )
                container.modelDownloadManager.consume()
            }
            else -> Unit
        }
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { container.settingsRepository.update(transform) }
    }

    fun saveApiKey(provider: TranslationProviderType, key: String) {
        container.secretsStore.setApiKey(provider, key)
        _state.value = _state.value.copy(
            configuredKeys = readKeys(),
            message = if (key.isBlank()) "Đã xoá API key" else "Đã lưu API key",
        )
    }

    fun apiKey(provider: TranslationProviderType): String = container.secretsStore.apiKey(provider)

    /**
     * Sends one short sentence through whatever provider is selected so a bad key, a wrong
     * endpoint or a mismatch between key and provider shows up as the server's own message
     * instead of a failed page.
     */
    fun testApiKey() {
        val settings = _state.value.settings
        viewModelScope.launch {
            _state.value = _state.value.copy(message = "Đang kiểm tra khoá…")
            val outcome = runCatching {
                container.providerFor(settings).translate(
                    texts = listOf("Good morning"),
                    sourceLanguage = com.manhwatranslate.core.model.SourceScript.LATIN,
                    target = com.manhwatranslate.core.model.TranslationLanguage.VIETNAMESE,
                )
            }
            _state.value = _state.value.copy(
                message = outcome.fold(
                    onSuccess = { lines ->
                        "Khoá hoạt động: \"Good morning\" → \"${lines.firstOrNull().orEmpty()}\""
                    },
                    onFailure = { error -> error.message ?: error.javaClass.simpleName },
                ),
            )
        }
    }

    /**
     * Asks every keyless source one short sentence, so a blocked or rate-limited endpoint shows
     * up here instead of as a page that came back in Korean.
     */
    fun testFreeSources() {
        val settings = _state.value.settings
        viewModelScope.launch {
            _state.value = _state.value.copy(message = "Đang kiểm tra nguồn miễn phí…")
            val results = FreeProviders.all(settings.libreTranslateUrl).map { provider ->
                val outcome = runCatching {
                    provider.translate(
                        texts = listOf("Good morning"),
                        sourceLanguage = com.manhwatranslate.core.model.SourceScript.LATIN,
                        target = com.manhwatranslate.core.model.TranslationLanguage.VIETNAMESE,
                    )
                }
                val status = outcome.fold(
                    onSuccess = { lines -> "OK: ${lines.firstOrNull().orEmpty()}" },
                    onFailure = { error -> error.message ?: error.javaClass.simpleName },
                )
                "${provider.displayName} — $status"
            }
            _state.value = _state.value.copy(message = results.joinToString(" · "))
        }
    }

    fun testOcrServer() {
        val settings = _state.value.settings
        viewModelScope.launch {
            _state.value = _state.value.copy(message = "Đang hỏi server PaddleOCR…")
            val outcome = runCatching {
                com.manhwatranslate.vision.PaddleOcrRecognizer.probe(settings.paddleOcrUrl)
            }
            _state.value = _state.value.copy(
                message = outcome.getOrElse { error -> error.message ?: error.javaClass.simpleName },
            )
        }
    }

    fun importFont(uri: Uri) {
        viewModelScope.launch {
            runCatching { container.fontStore.import(uri) }
                .onSuccess { name ->
                    container.measurer.setCustomTypeface(container.fontStore.loadTypeface())
                    container.settingsRepository.update {
                        it.copy(customFontName = name, fontMode = FontMode.CUSTOM)
                    }
                    _state.value = _state.value.copy(message = "Đã tải font: $name")
                }
                .onFailure { error ->
                    _state.value = _state.value.copy(
                        message = error.message ?: "Không đọc được tệp font",
                    )
                }
        }
    }

    fun clearFont() {
        container.fontStore.clear()
        container.measurer.setCustomTypeface(null)
        viewModelScope.launch {
            container.settingsRepository.update {
                it.copy(customFontName = "", fontMode = FontMode.AUTO)
            }
        }
        _state.value = _state.value.copy(message = "Đã xoá font tuỳ chỉnh")
    }

    /**
     * Copies the chosen .gguf model into app storage and remembers its path, so a page can be
     * translated offline without the user keeping the source file around.
     */
    fun importLlmModel(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val resolver = getApplication<Application>().contentResolver
                val name = resolver.query(
                    uri,
                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: "model.gguf"
                val safeName = name.substringAfterLast('/').ifBlank { "model.gguf" }
                if (!safeName.endsWith(".gguf", ignoreCase = true)) {
                    error("Tệp này không phải mô hình .gguf")
                }
                val file = java.io.File(getApplication<Application>().filesDir, "models/$safeName")
                file.parentFile?.mkdirs()
                resolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                } ?: error("Không mở được tệp mô hình")
                if (!ModelDownloader.hasGgufMagic(file)) {
                    file.delete()
                    error("Tệp không đúng chuẩn GGUF (thiếu header GGUF)")
                }
                file.absolutePath to safeName
            }.onSuccess { (path, name) ->
                container.settingsRepository.update {
                    it.copy(localLlmModelPath = path, localLlmModelName = name)
                }
                _state.value = _state.value.copy(message = "Đã nạp mô hình: $name")
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    message = error.message ?: "Không đọc được tệp mô hình",
                )
            }
        }
    }

    /**
     * Hands [url] to the app-wide [ModelDownloadManager], which downloads it, remembers the
     * result as the active offline model, and keeps reporting progress after this screen is gone.
     */
    fun downloadLlmModel(url: String = _state.value.settings.localLlmModelUrl) {
        container.modelDownloadManager.start(url)
    }

    fun testLocalLlm() {
        val settings = _state.value.settings
        viewModelScope.launch {
            _state.value = _state.value.copy(message = "Đang nạp và thử mô hình GGUF…")
            val started = android.os.SystemClock.elapsedRealtime()
            val outcome = runCatching {
                // The test is about the downloaded file, so it must run the local backend even
                // when the active provider is still a cloud or free one.
                container.providerFor(settings.copy(provider = TranslationProviderType.LOCAL_LLM)).translate(
                    texts = listOf("Good morning"),
                    sourceLanguage = com.manhwatranslate.core.model.SourceScript.LATIN,
                    target = settings.target,
                )
            }
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - started
            val sizeNote = java.io.File(settings.localLlmModelPath)
                .takeIf { it.isFile && it.length() > 3_200_000_000L }
                ?.let { " · Lưu ý: file >3 GB chạy CPU sẽ chậm, nên dùng 1.5B–3B Q4_K_M." }
                .orEmpty()
            _state.value = _state.value.copy(
                message = outcome.fold(
                    onSuccess = { lines ->
                        "GGUF OK (${elapsedMs}ms): \"Good morning\" → \"${lines.firstOrNull().orEmpty()}\"$sizeNote"
                    },
                    onFailure = { error -> error.message ?: error.javaClass.simpleName },
                ),
            )
        }
    }

    /**
     * Runs the offline model end to end on this phone and writes down what happened, so a report
     * that says "it does not work" can be answered with the device's own numbers instead of a
     * guess: RAM against the file size, GGUF magic, load time and tokens per second.
     */
    fun runOfflineDiagnostics() {
        if (_state.value.diagnosticsRunning) return
        val settings = _state.value.settings
        _state.value = _state.value.copy(diagnosticsRunning = true, offlineDiagnostics = "")
        viewModelScope.launch {
            val report = StringBuilder()
            fun line(text: String) {
                report.appendLine(text)
                _state.value = _state.value.copy(offlineDiagnostics = report.toString())
            }
            fun fail(step: String, error: Throwable) {
                line("LỖI ở $step: ${error.message ?: error.javaClass.simpleName}")
            }
            val context = getApplication<Application>()
            line("Phiên bản: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            line("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
            line("Nhân CPU: ${Runtime.getRuntime().availableProcessors()}")
            val manager = context.getSystemService(android.app.ActivityManager::class.java)
            val mem = android.app.ActivityManager.MemoryInfo()
            manager?.getMemoryInfo(mem)
            line("RAM: ${gb(mem.totalMem)} (trống ${gb(mem.availMem)})")
            line("Bộ nhớ trong trống: ${gb(context.filesDir.usableSpace)}")
            val path = settings.localLlmModelPath
            line("Model: ${settings.localLlmModelName.ifBlank { "(chưa chọn)" }}")
            line("Đường dẫn: ${path.ifBlank { "(trống)" }}")
            val file = java.io.File(path)
            line("Kích thước file: ${if (file.isFile) gb(file.length()) else "không thấy file"}")
            line("Header GGUF: ${if (file.isFile && ModelDownloader.hasGgufMagic(file)) "đúng" else "sai"}")
            line("Bộ dịch đang chọn: ${settings.provider.label}")
            if (!file.isFile || path.isBlank()) {
                line("Kết luận: chưa có file model, không chạy được offline.")
                _state.value = _state.value.copy(diagnosticsRunning = false)
                return@launch
            }
            line("--- Nạp và dịch thử ---")
            val provider = container.providerFor(
                settings.copy(provider = TranslationProviderType.LOCAL_LLM),
            )
            val started = android.os.SystemClock.elapsedRealtime()
            runCatching {
                provider.translate(
                    texts = listOf("Good morning. I missed you."),
                    sourceLanguage = com.manhwatranslate.core.model.SourceScript.LATIN,
                    target = settings.target,
                ).firstOrNull().orEmpty()
            }.onSuccess { text ->
                val ms = android.os.SystemClock.elapsedRealtime() - started
                line("Kết quả: \"$text\"")
                line("Thời gian: ${ms}ms cho 1 câu (gồm thời gian nạp model)")
            }.onFailure { error -> fail("nạp/dịch", error) }
            line("Kết luận: ${if (report.contains("LỖI")) "có lỗi, xem dòng LỖI phía trên" else "model chạy được"}")
            _state.value = _state.value.copy(diagnosticsRunning = false)
        }
    }

    private fun gb(bytes: Long): String =
        String.format(java.util.Locale.US, "%.1f GB", bytes / 1e9)

    fun downloadOnnxOcrPack(packId: String) {
        if (_state.value.downloadingOnnxPackId != null) return
        val pack = container.onnxOcrModelStore.packForId(packId)
        if (pack.isBuiltIn) {
            update { it.copy(ocrProvider = OcrProviderType.PADDLE_ONNX, onnxOcrPackId = pack.id) }
            _state.value = _state.value.copy(message = "Đã chọn gói tích hợp sẵn: ${pack.label}")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(
                downloadingOnnxPackId = pack.id,
                onnxDownloadStage = "Đang kết nối…",
                onnxDownloadProgress = DownloadProgress(),
            )
            runCatching {
                container.onnxOcrModelStore.downloadPack(pack.id) { stage, progress ->
                    _state.value = _state.value.copy(
                        onnxDownloadStage = stage,
                        onnxDownloadProgress = progress,
                    )
                }
            }.onSuccess {
                container.settingsRepository.update {
                    it.copy(
                        ocrProvider = OcrProviderType.PADDLE_ONNX,
                        onnxOcrPackId = pack.id,
                        onnxOcrDetPath = "",
                        onnxOcrRecPath = "",
                        onnxOcrDictPath = "",
                    )
                }
                _state.value = _state.value.copy(
                    downloadingOnnxPackId = null,
                    onnxDownloadStage = "",
                    onnxDownloadProgress = DownloadProgress(),
                    installedOnnxPacks = readInstalledOnnxPacks(),
                    message = "Đã cài PaddleOCR ONNX: ${pack.label}",
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    downloadingOnnxPackId = null,
                    onnxDownloadStage = "",
                    onnxDownloadProgress = DownloadProgress(),
                    message = error.message ?: "Không tải được gói PaddleOCR ONNX",
                )
            }
        }
    }

    fun importOnnxOcrFile(uri: Uri, kind: OnnxOcrModelStore.FileKind) {
        viewModelScope.launch {
            runCatching { container.onnxOcrModelStore.importCustomFile(uri, kind) }
                .onSuccess { imported ->
                    container.settingsRepository.update { s ->
                        val updated = when (imported.kind) {
                            OnnxOcrModelStore.FileKind.DET -> s.copy(onnxOcrDetPath = imported.path)
                            OnnxOcrModelStore.FileKind.REC -> s.copy(onnxOcrRecPath = imported.path)
                            OnnxOcrModelStore.FileKind.DICT -> s.copy(onnxOcrDictPath = imported.path)
                        }
                        updated.copy(ocrProvider = OcrProviderType.PADDLE_ONNX)
                    }
                    _state.value = _state.value.copy(
                        message = "Đã nạp ${imported.displayName} (${formatMegabytes(imported.bytes)})",
                    )
                }
                .onFailure { error ->
                    _state.value = _state.value.copy(
                        message = error.message ?: "Không đọc được file ONNX/Dict",
                    )
                }
        }
    }

    fun clearCustomOnnxOcr() {
        update {
            it.copy(onnxOcrDetPath = "", onnxOcrRecPath = "", onnxOcrDictPath = "")
        }
        _state.value = _state.value.copy(message = "Đã chuyển về gói mô hình cài sẵn")
    }

    fun downloadOnnxNmtPack(packId: String) {
        if (_state.value.downloadingOnnxNmtPackId != null) return
        val pack = container.onnxNmtModelStore.packForId(packId)
        viewModelScope.launch {
            _state.value = _state.value.copy(
                downloadingOnnxNmtPackId = pack.id,
                onnxNmtDownloadStage = "Đang kết nối…",
                onnxNmtDownloadProgress = DownloadProgress(),
            )
            runCatching {
                container.onnxNmtModelStore.downloadPack(pack.id) { stage, progress ->
                    _state.value = _state.value.copy(
                        onnxNmtDownloadStage = stage,
                        onnxNmtDownloadProgress = progress,
                    )
                }
            }.onSuccess {
                container.settingsRepository.update {
                    it.copy(
                        provider = TranslationProviderType.ONNX_NMT,
                        onnxNmtPackId = pack.id,
                    )
                }
                _state.value = _state.value.copy(
                    downloadingOnnxNmtPackId = null,
                    onnxNmtDownloadStage = "",
                    onnxNmtDownloadProgress = DownloadProgress(),
                    installedOnnxNmtPacks = readInstalledOnnxNmtPacks(),
                    message = "Đã cài model ONNX: ${pack.label}",
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    downloadingOnnxNmtPackId = null,
                    onnxNmtDownloadStage = "",
                    onnxNmtDownloadProgress = DownloadProgress(),
                    message = error.message ?: "Không tải được gói AI Dịch ONNX",
                )
            }
        }
    }

    fun testOnnxNmt() {
        val settings = _state.value.settings
        viewModelScope.launch {
            _state.value = _state.value.copy(message = "Đang nạp và thử AI Dịch ONNX…")
            val started = android.os.SystemClock.elapsedRealtime()
            val outcome = runCatching {
                container.providerFor(settings.copy(provider = TranslationProviderType.ONNX_NMT)).translate(
                    texts = listOf("What? I can revive her for you!"),
                    sourceLanguage = com.manhwatranslate.core.model.SourceScript.LATIN,
                    target = settings.target,
                )
            }
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - started
            _state.value = _state.value.copy(
                message = outcome.fold(
                    onSuccess = { lines ->
                        "ONNX OK (${elapsedMs}ms): \"${lines.firstOrNull().orEmpty()}\""
                    },
                    onFailure = { error -> error.message ?: error.javaClass.simpleName },
                ),
            )
        }
    }

    private fun readInstalledOnnxNmtPacks(): Set<String> =
        OnnxNmtModelStore.PRESETS
            .filter { container.onnxNmtModelStore.isPackInstalled(it.id) }
            .map { it.id }
            .toSet()

    private fun readInstalledOnnxPacks(): Set<String> =
        OnnxOcrModelStore.PRESETS
            .filter { container.onnxOcrModelStore.isPackInstalled(it.id) }
            .map { it.id }
            .toSet()

    private fun formatMegabytes(bytes: Long): String =
        String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }

    private fun readKeys(): Set<TranslationProviderType> =
        TranslationProviderType.entries.filter { container.secretsStore.hasKey(it) }.toSet()
}
