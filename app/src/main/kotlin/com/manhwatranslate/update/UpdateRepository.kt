package com.manhwatranslate.update

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class UpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    READY,
    NEEDS_PERMISSION,
    FAILED,
}

data class UpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val info: UpdateInfo? = null,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null,
    val dialogVisible: Boolean = false,
    val skippedVersion: String? = null,
    val lastCheckedAt: Long = 0L,
) {
    /** True while there is a release to offer: available, downloading, downloaded or waiting for permission. */
    val hasUpdate: Boolean
        get() = info != null && phase in setOf(
            UpdatePhase.AVAILABLE,
            UpdatePhase.DOWNLOADING,
            UpdatePhase.READY,
            UpdatePhase.NEEDS_PERMISSION,
        )
}

private val Context.updateDataStore: DataStore<Preferences> by preferencesDataStore(name = "manhwa_update")

/**
 * Owns the whole update flow: the throttled check whenever the app comes to the foreground, the
 * manual check from Settings, the download with progress, and the hand-off to the system
 * installer. The UI only renders [state] and calls back into this class, so the dialog can be
 * closed and reopened without losing a running download.
 */
class UpdateRepository(
    private val context: Context,
    private val checker: UpdateChecker,
    private val downloader: UpdateDownloader,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val store: DataStore<Preferences> = context.updateDataStore,
) {
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    init {
        scope.launch {
            val prefs = runCatching { store.data.first() }.getOrNull() ?: return@launch
            _state.update {
                it.copy(
                    // A skip or a check that ran before the stored values finished loading is
                    // newer than the stored ones; keep them instead of overwriting them.
                    skippedVersion = it.skippedVersion ?: prefs[SKIPPED_VERSION],
                    lastCheckedAt = maxOf(it.lastCheckedAt, prefs[LAST_CHECKED_AT] ?: 0L),
                )
            }
        }
    }

    /**
     * Called whenever the app comes to the foreground — at launch and on every return from the
     * background. Checks at most every [AUTO_CHECK_INTERVAL_MS], so a release published while the
     * app was open or in the background is offered without a manual check.
     */
    fun checkOnForeground() {
        val now = clock()
        val current = _state.value
        if (current.phase == UpdatePhase.CHECKING || current.phase == UpdatePhase.DOWNLOADING) return
        if (current.lastCheckedAt > 0 && now - current.lastCheckedAt < AUTO_CHECK_INTERVAL_MS) return
        check(showDialog = true, silent = true)
    }

    /** Called from Settings → Về ứng dụng; always asks GitHub and shows the result. */
    fun checkManually() {
        if (_state.value.phase == UpdatePhase.DOWNLOADING) return
        check(showDialog = true, silent = false)
    }

    private fun check(showDialog: Boolean, silent: Boolean) {
        if (checkJob?.isActive == true) return
        checkJob = scope.launch {
            _state.update { it.copy(phase = UpdatePhase.CHECKING, error = null) }
            val result = runCatching { checker.check() }.getOrElse {
                UpdateCheckResult.Failed(it.message ?: "Không kiểm tra được bản cập nhật")
            }
            when (result) {
                is UpdateCheckResult.Available -> {
                    persistLastChecked()
                    val skipped = _state.value.skippedVersion == result.info.versionName
                    // Only a complete, verified file is ready to install: a partial download left
                    // by an interrupted transfer is offered as a download, not as an APK the
                    // installer will reject as unparseable.
                    val cached = downloader.verifiedCachedApk(result.info)
                    _state.update {
                        it.copy(
                            phase = if (cached != null) UpdatePhase.READY else UpdatePhase.AVAILABLE,
                            info = result.info,
                            progress = if (cached != null) 1f else 0f,
                            downloadedBytes = if (cached != null) cached.length() else 0L,
                            totalBytes = result.info.apkSize,
                            error = null,
                            dialogVisible = showDialog && !skipped,
                        )
                    }
                }
                UpdateCheckResult.UpToDate -> {
                    persistLastChecked()
                    _state.update {
                        it.copy(
                            phase = UpdatePhase.UP_TO_DATE,
                            info = null,
                            error = null,
                            dialogVisible = showDialog && !silent,
                        )
                    }
                }
                is UpdateCheckResult.Failed -> _state.update {
                    // A failed check is not a check: leave the timestamp alone so the next
                    // foreground tries again instead of staying silent for the whole interval.
                    it.copy(
                        phase = UpdatePhase.FAILED,
                        error = result.message,
                        dialogVisible = showDialog && !silent,
                    )
                }
            }
        }
    }

    fun openDialog() {
        _state.update { it.copy(dialogVisible = true) }
    }

    fun dismissDialog() {
        _state.update { it.copy(dialogVisible = false) }
    }

    fun skipVersion() {
        val version = _state.value.info?.versionName ?: return
        _state.update { it.copy(dialogVisible = false, skippedVersion = version) }
        scope.launch { store.edit { it[SKIPPED_VERSION] = version } }
    }

    fun download() {
        val info = _state.value.info ?: return
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            _state.update {
                it.copy(
                    phase = UpdatePhase.DOWNLOADING,
                    progress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = info.apkSize,
                    error = null,
                )
            }
            try {
                val file = downloader.download(info) { done, total ->
                    _state.update {
                        it.copy(
                            progress = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f,
                            downloadedBytes = done,
                            totalBytes = if (total > 0) total else it.totalBytes,
                        )
                    }
                }
                _state.update {
                    it.copy(
                        phase = UpdatePhase.READY,
                        progress = 1f,
                        downloadedBytes = file.length(),
                        totalBytes = file.length(),
                    )
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(phase = UpdatePhase.AVAILABLE, progress = 0f, downloadedBytes = 0L) }
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(phase = UpdatePhase.FAILED, error = e.message ?: "Tải bản cập nhật thất bại")
                }
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    fun install() {
        val info = _state.value.info ?: return
        val apk = downloader.cachedApk(info)
        if (apk == null) {
            // A partial or stale file is not installable: offer the download again instead of
            // handing the installer an APK it rejects as unparseable.
            _state.update { it.copy(phase = UpdatePhase.AVAILABLE, progress = 0f, downloadedBytes = 0L) }
            return
        }
        if (!ApkInstaller.canInstall(context)) {
            _state.update { it.copy(phase = UpdatePhase.NEEDS_PERMISSION) }
            return
        }
        if (ApkInstaller.install(context, apk)) {
            _state.update { it.copy(phase = UpdatePhase.READY) }
        } else {
            _state.update { it.copy(phase = UpdatePhase.FAILED, error = "Không mở được trình cài đặt") }
        }
    }

    fun openInstallPermission() {
        ApkInstaller.openPermissionSettings(context)
    }

    /** Called when the app returns to the foreground: installs as soon as the permission is granted. */
    fun onResume() {
        val current = _state.value
        if (current.phase == UpdatePhase.NEEDS_PERMISSION && ApkInstaller.canInstall(context)) {
            install()
        }
    }

    private fun persistLastChecked() {
        val now = clock()
        _state.update { it.copy(lastCheckedAt = now) }
        scope.launch { store.edit { it[LAST_CHECKED_AT] = now } }
    }

    internal companion object {
        val SKIPPED_VERSION = stringPreferencesKey("skipped_version")
        val LAST_CHECKED_AT = longPreferencesKey("last_checked_at")

        /**
         * How long a successful check silences the next foreground check. Short enough that
         * opening the app after a release is published offers it, long enough that switching
         * between apps does not ask GitHub every time (the unauthenticated API allows 60 an hour).
         */
        const val AUTO_CHECK_INTERVAL_MS = 15 * 60 * 1000L
    }
}
