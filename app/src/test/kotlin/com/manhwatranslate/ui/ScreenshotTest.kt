package com.manhwatranslate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.manhwatranslate.ui.theme.ManhwaTranslateTheme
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
