package com.manhwatranslate.ui

import android.app.Application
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
import com.manhwatranslate.vision.EasyOcrModelStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val configuredKeys: Set<TranslationProviderType> = emptySet(),
    val message: String? = null,
    val installedOcrPacks: Set<String> = emptySet(),
    val downloadingOcrPackId: String? = null,
    val ocrDownloadStage: String = "",
    val ocrDownloadProgress: DownloadProgress = DownloadProgress(),
    val hardwareStatus: String = "",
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
                _state.value = _state.value.copy(
                    settings = settings,
                    configuredKeys = readKeys(),
                    installedOcrPacks = readInstalledOcrPacks(),
                    hardwareStatus = "${container.hardwareProfileSummary()} | ${container.onnxAccelerator.statusSummary()}",
                )
            }
        }
    }

    /**
     * Mirrors the app-wide download into this screen's state, so the card shows the transfer
     * that is really happening even when the user left the screen and came back.
     */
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

    fun downloadOcrPack(packId: String) {
        if (_state.value.downloadingOcrPackId != null) return
        val pack = container.easyOcrModelStore.packForId(packId)
        if (pack.isBuiltIn) {
            update { it.copy(ocrProvider = OcrProviderType.EASY_OCR, onnxOcrPackId = pack.id) }
            _state.value = _state.value.copy(message = "Đã chọn gói tích hợp sẵn: ${pack.label}")
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(
                downloadingOcrPackId = pack.id,
                ocrDownloadStage = "Đang kết nối…",
                ocrDownloadProgress = DownloadProgress(),
            )
            runCatching {
                container.easyOcrModelStore.downloadPack(pack.id) { stage, progress ->
                    _state.value = _state.value.copy(
                        ocrDownloadStage = stage,
                        ocrDownloadProgress = progress,
                    )
                }
            }.onSuccess {
                container.settingsRepository.update {
                    it.copy(
                        ocrProvider = OcrProviderType.EASY_OCR,
                        onnxOcrPackId = pack.id,
                    )
                }
                _state.value = _state.value.copy(
                    downloadingOcrPackId = null,
                    ocrDownloadStage = "",
                    ocrDownloadProgress = DownloadProgress(),
                    installedOcrPacks = readInstalledOcrPacks(),
                    message = "Đã cài EasyOCR: ${pack.label}",
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(
                    downloadingOcrPackId = null,
                    ocrDownloadStage = "",
                    ocrDownloadProgress = DownloadProgress(),
                    message = error.message ?: "Không tải được gói EasyOCR",
                )
            }
        }
    }

    private fun readInstalledOcrPacks(): Set<String> =
        EasyOcrModelStore.PRESETS
            .filter { container.easyOcrModelStore.isPackInstalled(it.id) }
            .map { it.id }
            .toSet()

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }

    private fun readKeys(): Set<TranslationProviderType> =
        TranslationProviderType.entries.filter { container.secretsStore.hasKey(it) }.toSet()
}
