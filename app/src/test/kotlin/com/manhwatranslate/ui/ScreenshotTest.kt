package com.manhwatranslate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.manhwatranslate.ui.theme.ManhwaTranslateTheme
import com.manhwatranslate.update.UpdatePhase
import com.manhwatranslate.update.UpdateState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders whole screens off-device so a layout or colour change can be looked at before it ships. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun reader() {
        screenshot("reader") {
            Box(Modifier.fillMaxSize().background(Color(0xFF050314))) {
                EmptyReader(onPaste = {}, modifier = Modifier.fillMaxSize())
            }
        }
    }

    @Test
    fun settings() {
        screenshot("settings") {
            SettingsContent(
                settings = com.manhwatranslate.data.AppSettings(),
                configuredKeys = emptySet(),
                snackbar = SnackbarHostState(),
                apiKeyFor = { "" },
                onUpdate = {},
                onSaveKey = { _, _ -> },
                onTestKey = { _, _ -> },
                onTestOcr = {},
                onTestFree = {},
                onPickFont = {},
                installedOnnxPacks = emptySet(),
                downloadingOnnxPackId = null,
                onnxDownloadStage = "",
                onnxDownloadProgress = com.manhwatranslate.translate.DownloadProgress(),
                hardwareStatus = "",
                onDownloadOnnxPack = {},
                onPickOnnxFile = {},
                onClearCustomOnnx = {},
                onClearFont = {},
                onBack = {},
            )
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h2600dp-xxhdpi")
    fun settingsFull() {
        // A tall window so the whole settings list is captured in one frame: the order of the
        // sections and the comic-mode card are what this one is for.
        screenshot("settings-full") {
            SettingsContent(
                settings = com.manhwatranslate.data.AppSettings(),
                configuredKeys = emptySet(),
                snackbar = SnackbarHostState(),
                apiKeyFor = { "" },
                onUpdate = {},
                onSaveKey = { _, _ -> },
                onTestKey = { _, _ -> },
                onTestOcr = {},
                onTestFree = {},
                onPickFont = {},
                installedOnnxPacks = emptySet(),
                downloadingOnnxPackId = null,
                onnxDownloadStage = "",
                onnxDownloadProgress = com.manhwatranslate.translate.DownloadProgress(),
                hardwareStatus = "",
                onDownloadOnnxPack = {},
                onPickOnnxFile = {},
                onClearCustomOnnx = {},
                onClearFont = {},
                onBack = {},
            )
        }
    }

    @Test
    fun typographySheet() {
        // The auto mode's sample card is what the reader checks before trusting "Theo tranh": it
        // has to show the three weights auto picks between, not one family's name.
        screenshot("typography") {
            Box(Modifier.fillMaxSize().background(Color(0xFF0B0A1F))) {
            TypographySheet(
                settings = com.manhwatranslate.data.AppSettings(),
                onUpdate = {},
                onPickFont = {},
                onClearFont = {},
                onOpenLibrary = {},
                onClose = {},
            )
            }
        }
    }

    @Test
    fun typographyPinned() {
        // A pinned family keeps its own face: only the dialogue family is swapped for the
        // lowercase face, so the display face must still show as itself.
        screenshot("typography-pinned") {
            Box(Modifier.fillMaxSize().background(Color(0xFF0B0A1F))) {
                TypographySheet(
                    settings = com.manhwatranslate.data.AppSettings(fontMode = com.manhwatranslate.core.layout.FontMode.CONDENSED),
                    onUpdate = {},
                    onPickFont = {},
                    onClearFont = {},
                    onOpenLibrary = {},
                    onClose = {},
                )
            }
        }
    }

    @Test
    fun splash() {
        // The splash pulses forever, so the test clock is driven by hand and one frame is captured
        // after the logo has faded in.
        rule.mainClock.autoAdvance = false
        rule.setContent {
            ManhwaTranslateTheme {
                Box(Modifier.fillMaxSize()) { SplashScreen() }
            }
        }
        rule.mainClock.advanceTimeBy(1_200)
        rule.onRoot().captureRoboImage("build/screenshots/splash.png")
    }

    @Test
    fun home() {
        screenshot("home") { HomeContent(state = HomeUiState(), snackbar = SnackbarHostState(), onPickImages = {}, onCapture = {}, onOpenSettings = {}, onOpenWebReader = {}, onOpenPage = {}, onOpenGroup = {}, onDeletePage = {}, onCancelProcessing = {}) }
    }

    @Test
    fun homePopulated() {
        screenshot("home-populated") {
            HomeContent(
                state = sampleLibraryState(),
                snackbar = SnackbarHostState(),
                onPickImages = {},
                onCapture = {},
                onOpenSettings = {},
                onOpenWebReader = {},
                onOpenPage = {},
                onOpenGroup = {},
                onDeletePage = {},
                onCancelProcessing = {},
            )
        }
    }

    @Test
    fun library() {
        screenshot("library") {
            HomeContent(
                state = HomeUiState(),
                snackbar = SnackbarHostState(),
                onPickImages = {},
                onCapture = {},
                onOpenSettings = {},
                onOpenWebReader = {},
                onOpenPage = {},
                onOpenGroup = {},
                onDeletePage = {},
                onCancelProcessing = {},
                initialTab = 2,
            )
        }
    }

    @Test
    fun libraryPopulated() {
        screenshot("library-populated") {
            HomeContent(
                state = sampleLibraryState(),
                snackbar = SnackbarHostState(),
                onPickImages = {},
                onCapture = {},
                onOpenSettings = {},
                onOpenWebReader = {},
                onOpenPage = {},
                onOpenGroup = {},
                onDeletePage = {},
                onCancelProcessing = {},
                initialTab = 2,
            )
        }
    }

    @Test
    fun webReaderChrome() {
        screenshot("web-reader-chrome") {
            Box(Modifier.fillMaxSize().background(Color(0xFF050314))) {
                Column(Modifier.fillMaxSize()) {
                    WebReaderTopBar(
                        host = "manhuagui.com",
                        subtitle = "Đang dịch · 5/12 ảnh",
                        translating = true,
                        autoTranslate = true,
                        onBack = {},
                        onRefresh = {},
                        onOpenPanel = {},
                    )
                    AddressBar(
                        value = "https://manhuagui.com/comic/123/456.html",
                        onValueChange = {},
                        onOpen = {},
                        onPaste = {},
                    )
                    Spacer(Modifier.weight(1f))
                    TranslateDock(
                        state = WebReaderUiState(
                            url = "https://manhuagui.com/comic/123/456.html",
                            translating = true,
                            translatedCount = 5,
                            totalImages = 12,
                            activity = "Đang dịch trang 5/12",
                        ),
                        pageLoaded = true,
                        onTranslate = {},
                    )
                }
            }
        }
    }

    @Test
    fun webReaderQuickPanel() {
        screenshot("web-reader-quick-panel") {
            Box(Modifier.fillMaxSize().background(Color(0xFF050314))) {
                ReaderQuickPanel(
                    state = WebReaderUiState(
                        url = "https://manhuagui.com/comic/123/456.html",
                        details = listOf("12 ảnh"),
                        exportReady = true,
                    ),
                    onClose = {},
                    onToggleAds = {},
                    onToggleAuto = {},
                    onToggleReader = {},
                    onToggleDesktop = {},
                    onToggleKeepAwake = {},
                    onTogglePrefetch = {},
                    onInspectAllTools = {},
                    onAllSettings = {},
                    onOpenDetails = {},
                    onOpenExport = {},
                    onOpenDiagnostics = {},
                )
            }
        }
    }

    @Test
    fun webReaderSettings() {
        screenshot("web-reader-settings") {
            Box(Modifier.fillMaxSize().background(Color(0xFF050314))) {
                WebSettingsSheet(
                    state = WebReaderUiState(url = "https://manhuagui.com/comic/123/456.html"),
                    onClose = {},
                    onBack = {},
                    onToggleAds = {},
                    onToggleSource = {},
                    onToggleAuto = {},
                    onToggleSkill = {},
                    onEnableAllSkills = {},
                    onInspectAllTools = {},
                    onToggleReader = {},
                    onToggleDesktop = {},
                    onToggleKeepAwake = {},
                    onTogglePrefetch = {},
                    onClearTranslations = {},
                    onClearCookies = {},
                    onOpenExternal = {},
                )
            }
        }
    }

    @Test
    fun webReaderCatalog() {
        screenshot("web-reader-catalog") {
            Box(Modifier.fillMaxSize().background(Color(0xFF050314)).padding(16.dp)) {
                WebAutoSkillsCatalogContent(
                    state = WebReaderUiState(url = "https://manhuagui.com/comic/123/456.html"),
                    onToggleSkill = {},
                    onEnableAll = {},
                    onDismiss = {},
                )
            }
        }
    }

    private fun sampleUpdateInfo() = com.manhwatranslate.update.UpdateInfo(
        versionName = "2.6.50",
        tagName = "v2.6.50",
        title = "Manhwa Translate 2.6.50",
        notes = "## What's Changed\n" +
            "* ui: refresh home, library, settings and shared chrome by @anhduc2003 in https://github.com/anhduc2003/Manhwa-translate/pull/163\n" +
            "* fix(web): make the automatic translation recover, stay sharp and stop looping by @anhduc2003 in https://github.com/anhduc2003/Manhwa-translate/pull/162\n" +
            "* motion: shared-axis depth transitions for every screen by @anhduc2003 in https://github.com/anhduc2003/Manhwa-translate/pull/164\n\n" +
            "**Full Changelog**: https://github.com/anhduc2003/Manhwa-translate/compare/v2.6.49...v2.6.50",
        publishedAt = "2026-12-22T06:02:56Z",
        apkName = "app-arm64-v8a-release.apk",
        apkUrl = "https://github.com/anhduc2003/Manhwa-translate/releases/download/v2.6.50/app-arm64-v8a-release.apk",
        apkSize = 179_626_498L,
        sha256Url = "https://github.com/anhduc2003/Manhwa-translate/releases/download/v2.6.50/SHA256SUMS.txt",
        htmlUrl = "https://github.com/anhduc2003/Manhwa-translate/releases/tag/v2.6.50",
        abiLabel = "arm64-v8a",
    )

    private fun updateShot(name: String, state: UpdateState) {
        screenshot(name) {
            Box(
                Modifier.fillMaxSize().background(Color(0xFF050314)).padding(vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                UpdateDialogContent(
                    state = state,
                    currentVersion = "2.6.49",
                    onDismiss = {},
                    onUpdate = {},
                    onInstall = {},
                    onRetry = {},
                    onSkip = {},
                    onOpenPermission = {},
                    onCancelDownload = {},
                )
            }
        }
    }

    @Test
    fun updateAvailable() {
        updateShot(
            "update-available",
            UpdateState(phase = UpdatePhase.AVAILABLE, info = sampleUpdateInfo(), totalBytes = 179_626_498L),
        )
    }

    @Test
    fun updateDownloading() {
        updateShot(
            "update-downloading",
            UpdateState(
                phase = UpdatePhase.DOWNLOADING,
                info = sampleUpdateInfo(),
                progress = 0.42f,
                downloadedBytes = 75_443_129L,
                totalBytes = 179_626_498L,
            ),
        )
    }

    @Test
    fun updateReady() {
        updateShot(
            "update-ready",
            UpdateState(
                phase = UpdatePhase.READY,
                info = sampleUpdateInfo(),
                progress = 1f,
                downloadedBytes = 179_626_498L,
                totalBytes = 179_626_498L,
            ),
        )
    }

    @Test
    fun updatePermission() {
        updateShot(
            "update-permission",
            UpdateState(phase = UpdatePhase.NEEDS_PERMISSION, info = sampleUpdateInfo(), progress = 1f),
        )
    }

    @Test
    fun updateUpToDate() {
        updateShot("update-uptodate", UpdateState(phase = UpdatePhase.UP_TO_DATE))
    }

    @Test
    fun updateFailed() {
        updateShot(
            "update-failed",
            UpdateState(phase = UpdatePhase.FAILED, error = "Không kết nối được tới GitHub"),
        )
    }

    @Test
    fun updateAboutCard() {
        screenshot("update-about-card") {
            Box(Modifier.fillMaxSize().background(Color(0xFF050314)).padding(18.dp)) {
                val palette = rememberSettingsPalette()
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    UpdateAboutCard(
                        palette = palette,
                        state = UpdateState(phase = UpdatePhase.AVAILABLE, info = sampleUpdateInfo()),
                        onCheckUpdate = {},
                        onOpenUpdate = {},
                    )
                    UpdateAboutCard(
                        palette = palette,
                        state = UpdateState(phase = UpdatePhase.UP_TO_DATE),
                        onCheckUpdate = {},
                        onOpenUpdate = {},
                    )
                }
            }
        }
    }

    @Test
    fun updateBanner() {
        screenshot("update-banner") {
            Box(Modifier.fillMaxSize().background(Color(0xFF050314)).padding(18.dp)) {
                UpdateBanner(
                    state = UpdateState(phase = UpdatePhase.AVAILABLE, info = sampleUpdateInfo()),
                    onClick = {},
                )
            }
        }
    }

    private fun sampleLibraryState(): HomeUiState {
        val now = System.currentTimeMillis()
        fun page(id: String, groupId: String, index: Int, count: Int, title: String, ageMinutes: Long) =
            com.manhwatranslate.data.SavedPage(
                id = id,
                groupId = groupId,
                pageIndex = index,
                pageCount = count,
                createdAt = now - ageMinutes * 60_000L,
                title = title,
                width = 800,
                height = 1200,
                regions = emptyList(),
                translations = emptyList(),
                targetLanguage = "vi",
                providerName = "Miễn phí",
                durationMs = 1200L,
            )
        return HomeUiState(
            pages = listOf(
                page("g1-1", "g1", 0, 3, "Chương 12 - trang 1.jpg", 5),
                page("g1-2", "g1", 1, 3, "Chương 12 - trang 2.jpg", 4),
                page("g1-3", "g1", 2, 3, "Chương 12 - trang 3.jpg", 3),
                page("g2-1", "g2", 0, 2, "Chương 13 - trang 1.jpg", 40),
                page("g2-2", "g2", 1, 2, "Chương 13 - trang 2.jpg", 39),
                page("loose-1", "", 0, 1, "Ảnh lẻ 1.jpg", 90),
                page("loose-2", "", 0, 1, "Ảnh lẻ 2.jpg", 120),
            ),
            groups = listOf(
                com.manhwatranslate.data.PageGroup(id = "g1", title = "Chương 12", createdAt = now - 5 * 60_000L),
                com.manhwatranslate.data.PageGroup(id = "g2", title = "Chương 13", createdAt = now - 40 * 60_000L),
            ),
        )
    }

    private fun screenshot(name: String, content: @Composable () -> Unit) {
        rule.setContent {
            ManhwaTranslateTheme {
                Box(Modifier.fillMaxSize()) { content() }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/screenshots/$name.png")
    }
}
