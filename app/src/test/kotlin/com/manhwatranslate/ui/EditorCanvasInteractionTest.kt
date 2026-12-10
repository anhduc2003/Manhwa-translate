package com.manhwatranslate.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.manhwatranslate.core.edit.EditorTool
import com.manhwatranslate.core.edit.SelectionMarquee
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.ui.theme.ManhwaTranslateTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Drives the canvas with touch input: a drag on empty space must catch the blocks it covers, a drag
 * inside the selection must move the whole group, and a tap must select the block under the finger.
 *
 * The page is 800px wide and fitted into a 400dp (1200px) square at 1.5x with no offset, so an
 * image point (x, y) sits at screen (1.5x, 1.5y).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class EditorCanvasInteractionTest {

    @get:Rule
    val rule = createComposeRule()

    @Composable
    private fun canvas(
        selectedRegionId: Int? = null,
        selectedRegionIds: Set<Int> = emptySet(),
        onSelectRegion: (Int?) -> Unit = {},
        onToggleRegion: (Int) -> Unit = {},
        onMarqueeSelect: (RectI) -> Unit = {},
        onMoveRegion: (Int, Int) -> Unit = { _, _ -> },
    ) {
        ManhwaTranslateTheme {
            Box(Modifier.size(400.dp)) {
                InteractiveCanvasViewport(
                    pageId = "p",
                    bitmap = testBitmap(),
                    regions = testPage().regions,
                    selectedRegionId = selectedRegionId,
                    selectedRegionIds = selectedRegionIds,
                    cropTransform = null,
                    multiSelectAdditive = false,
                    pendingMergeSourceId = null,
                    showBoxes = true,
                    showGrid = false,
                    lockSingleFingerPan = false,
                    activeTool = EditorTool.SELECT_MOVE,
                    brushSizePx = 20f,
                    brushColorArgb = 0xFFFFFFFF.toInt(),
                    cloneAnchor = null,
                    zoomCommand = null,
                    onSelectRegion = onSelectRegion,
                    onToggleRegion = onToggleRegion,
                    onMarqueeSelect = onMarqueeSelect,
                    onMoveRegion = onMoveRegion,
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

    @Test
    fun `a drag over empty canvas marquee-selects the blocks it touches`() {
        var marquee: RectI? = null
        var tapped: Int? = null
        rule.setContent { canvas(onMarqueeSelect = { marquee = it }, onSelectRegion = { tapped = it }) }
        rule.waitForIdle()

        // Screen (40,40)..(600,380) → image (27,27)..(400,253): the two top bubbles, not the bottom ones.
        rule.onRoot().performTouchInput {
            swipe(Offset(40f, 40f), Offset(600f, 380f), durationMillis = 320)
        }
        rule.waitForIdle()

        assertNotNull("a drag on empty canvas must draw a marquee", marquee)
        assertEquals(
            setOf(0, 1),
            SelectionMarquee.regionsTouched(testPage().regions, marquee!!),
        )
        assertEquals(null, tapped)
    }

    @Test
    fun `dragging inside the selection moves the whole group`() {
        var moved: Pair<Int, Int>? = null
        rule.setContent {
            canvas(selectedRegionId = 0, selectedRegionIds = setOf(0, 1), onMoveRegion = { dx, dy -> moved = dx to dy })
        }
        rule.waitForIdle()

        // Starts inside block #0 (image 160,133) and drags right and down by (67,40) image pixels.
        rule.onRoot().performTouchInput {
            swipe(Offset(240f, 200f), Offset(340f, 260f), durationMillis = 320)
        }
        rule.waitForIdle()

        assertNotNull("dragging inside the selection must move the group", moved)
        assertEquals(67 to 40, moved)
    }

    @Test
    fun `tapping a block selects it`() {
        var selected: Int? = null
        var cleared = false
        rule.setContent {
            canvas(onSelectRegion = { id -> if (id == null) cleared = true else selected = id })
        }
        rule.waitForIdle()

        // Block #3 sits at image (340..540, 400..540) → screen (510..810, 600..810).
        rule.onRoot().performTouchInput { click(Offset(640f, 700f)) }
        rule.waitForIdle()

        assertEquals(3, selected)
        assertTrue("tapping a block must not clear the selection", !cleared)
    }
}
