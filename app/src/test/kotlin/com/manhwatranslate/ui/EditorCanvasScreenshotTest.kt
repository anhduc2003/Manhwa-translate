package com.manhwatranslate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.manhwatranslate.core.edit.EditorTool
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.model.PlateShape
import com.manhwatranslate.ui.editor.ToolControlContent
import com.manhwatranslate.ui.theme.ManhwaTranslateTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the marquee layer and the new panels off-device so a layout change can be looked at. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class EditorCanvasScreenshotTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun selectionBar() {
        rule.setContent {
            ManhwaTranslateTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF050314))) {
                    SelectionActionBar(
                        count = 3,
                        additive = false,
                        onToggleAdditive = {},
                        onAi = {},
                        onRetranslate = {},
                        onRedraw = {},
                        onRestoreBrush = {},
                        onDuplicate = {},
                        onDelete = {},
                        onClear = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/screenshots/selection-bar.png")
    }

    @Test
    fun selectedGroupOnCanvas() {
        val page = testPage()
        val state = EditorUiState(
            page = page,
            selectedRegionId = 0,
            selectedRegionIds = setOf(0, 1),
            showBoxes = true,
            activeTool = EditorTool.SELECT_MOVE,
        )
        rule.setContent {
            ManhwaTranslateTheme {
                Box(Modifier.size(400.dp)) {
                    InteractiveCanvasViewport(
                        pageId = "p",
                        bitmap = testBitmap(),
                        regions = page.regions,
                        selectedRegionId = state.selectedRegionId,
                        selectedRegionIds = state.selectedRegionIds,
                        cropTransform = null,
                        multiSelectAdditive = false,
                        pendingMergeSourceId = null,
                        showBoxes = state.showBoxes,
                        showGrid = false,
                        lockSingleFingerPan = false,
                        activeTool = state.activeTool,
                        brushSizePx = 20f,
                        brushColorArgb = 0xFFFFFFFF.toInt(),
                        cloneAnchor = null,
                        zoomCommand = null,
                        onSelectRegion = {},
                        onToggleRegion = {},
                        onMarqueeSelect = {},
                        onMoveRegion = { _, _ -> },
                        onResizeRegion = {},
                        onDragLine = { _, _ -> },
                        onDragRect = {},
                        onBrushStroke = {},
                        onSetCloneAnchor = {},
                        onTapPointTool = { _, _ -> },
                        onMoveCrop = { _, _ -> },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/screenshots/group-selection.png")
    }

    @Test
    fun floatingCropOnCanvas() {
        val page = testPage()
        rule.setContent {
            ManhwaTranslateTheme {
                Box(Modifier.size(400.dp)) {
                    InteractiveCanvasViewport(
                        pageId = "p",
                        bitmap = testBitmap(),
                        regions = page.regions,
                        selectedRegionId = null,
                        selectedRegionIds = emptySet(),
                        cropTransform = CropTransformUi(
                            frame = RectI(60, 60, 260, 200),
                            patchWidth = 200,
                            patchHeight = 140,
                            preview = testBitmap(),
                            centerX = 400,
                            centerY = 400,
                            rotationDegrees = -18f,
                            flipHorizontal = true,
                        ),
                        multiSelectAdditive = false,
                        pendingMergeSourceId = null,
                        showBoxes = false,
                        showGrid = false,
                        lockSingleFingerPan = false,
                        activeTool = EditorTool.CROP_TRANSFORM,
                        brushSizePx = 20f,
                        brushColorArgb = 0xFFFFFFFF.toInt(),
                        cloneAnchor = null,
                        zoomCommand = null,
                        onSelectRegion = {},
                        onToggleRegion = {},
                        onMarqueeSelect = {},
                        onMoveRegion = { _, _ -> },
                        onResizeRegion = {},
                        onDragLine = { _, _ -> },
                        onDragRect = {},
                        onBrushStroke = {},
                        onSetCloneAnchor = {},
                        onTapPointTool = { _, _ -> },
                        onMoveCrop = { _, _ -> },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/screenshots/floating-crop.png")
    }

    @Test
    fun cropTransformPanel() {
        val page = testPage()
        val state = EditorUiState(
            page = page,
            selectedRegionId = 0,
            selectedRegionIds = setOf(0, 1),
            cropTransform = CropTransformUi(
                frame = RectI(60, 60, 260, 200),
                patchWidth = 200,
                patchHeight = 140,
                preview = testBitmap(),
                centerX = 250,
                centerY = 210,
                rotationDegrees = -15f,
                flipHorizontal = true,
            ),
            activeTool = EditorTool.CROP_TRANSFORM,
        )
        rule.setContent {
            ManhwaTranslateTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF050314))) {
                    ToolControlContent(
                        page = page,
                        state = state,
                        onTextChange = {},
                        onInsertSymbol = {},
                        onApplyText = {},
                        onRetranslate = {},
                        onRestoreRegionOriginal = {},
                        onWrapBrackets = { _, _ -> },
                        onApplyPronouns = { _, _ -> },
                        onSetNudgeStep = {},
                        onSetFontSizeStep = {},
                        onSetFont = { _, _ -> },
                        onSetWeight = { _: FontWeightLevel -> },
                        onSetFontSize = {},
                        onSetLineSpacing = {},
                        onSetLetterSpacing = {},
                        onSetRotation = {},
                        onSetTextColor = {},
                        onSetStrokeColor = {},
                        onSetStrokeWidth = {},
                        onSetShadow = { _, _ -> },
                        onSetShadowGeometry = { _, _, _ -> },
                        onSetOpacity = {},
                        onSetPlateBg = {},
                        onSetPlateStyle = { _: PlateShape, _ -> },
                        onSetEyedropperTarget = {},
                        onCopyStyle = {},
                        onPasteStyle = {},
                        onApplyStyleAll = {},
                        onSetRetouchParams = { _, _, _, _, _, _, _, _, _ -> },
                        onResizeDelta = { _, _ -> },
                        onMergeNext = {},
                        onCancelMerge = {},
                        onClearCloneAnchor = {},
                        onDoneInteractiveMode = {},
                        onCropRotation = {},
                        onCropRotateBy = {},
                        onCropFlip = {},
                        onCropSource = {},
                        onCropApply = {},
                        onCropCancel = {},
                        onSelectAllRegions = {},
                        onToggleAdditive = {},
                        onAutoRedraw = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/screenshots/crop-transform-panel.png")
    }
}
