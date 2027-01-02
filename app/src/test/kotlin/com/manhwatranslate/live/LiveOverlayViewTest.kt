package com.manhwatranslate.live

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import com.manhwatranslate.core.geometry.RectI
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LiveOverlayViewTest {

    @Test
    fun `a translated block paints inside its scaled box`() {
        val view = LiveOverlayView(RuntimeEnvironment.getApplication())
        view.setBlocks(
            blocks = listOf(LiveBlock("Start", "Bắt đầu", RectI(10, 20, 200, 80))),
            captureWidth = 400,
            captureHeight = 800,
        )
        view.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 800, 1600)
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        val bitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        assertTrue(Color.alpha(bitmap.getPixel(100, 100)) > 0)
        assertEquals(0, Color.alpha(bitmap.getPixel(700, 1500)))
    }

    @Test
    fun `a long translation grows the plate instead of clipping words`() {
        val view = LiveOverlayView(RuntimeEnvironment.getApplication())
        view.setBlocks(
            blocks = listOf(
                LiveBlock(
                    sourceText = "Timer",
                    translatedText = "Hẹn giờ: đã tắt hoàn toàn",
                    box = RectI(10, 100, 90, 110),
                ),
            ),
            captureWidth = 400,
            captureHeight = 800,
        )
        view.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 800, 1600)
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        val bitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        // Original box is y=200..220 on the overlay; the grown plate must paint below it.
        var paintedBelow = false
        for (y in 222 until 300) {
            if (Color.alpha(bitmap.getPixel(100, y)) > 0) {
                paintedBelow = true
                break
            }
        }
        assertTrue(paintedBelow)
    }

    @Test
    fun `an unchanged translation is not painted over the source`() {
        val view = LiveOverlayView(RuntimeEnvironment.getApplication())
        view.setBlocks(
            blocks = listOf(LiveBlock("Start", "Start", RectI(10, 20, 200, 80))),
            captureWidth = 400,
            captureHeight = 800,
        )
        view.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 800, 1600)
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        val bitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        assertEquals(0, Color.alpha(bitmap.getPixel(100, 100)))
    }

    @Test
    fun `new plates fade in and removed plates fade out`() {
        val view = LiveOverlayView(RuntimeEnvironment.getApplication())
        view.setBlocks(
            blocks = listOf(LiveBlock("Start", "Bắt đầu", RectI(10, 20, 200, 80))),
            captureWidth = 400,
            captureHeight = 800,
        )
        view.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 800, 1600)

        val startBitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(startBitmap))
        assertEquals(0, Color.alpha(startBitmap.getPixel(100, 100)))

        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        val settledBitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(settledBitmap))
        assertTrue(Color.alpha(settledBitmap.getPixel(100, 100)) > 0)

        view.setBlocks(emptyList(), 400, 800)
        val fadingBitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(fadingBitmap))
        assertTrue(Color.alpha(fadingBitmap.getPixel(100, 100)) > 0)

        ShadowSystemClock.advanceBy(Duration.ofMillis(200))
        val goneBitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(goneBitmap))
        assertEquals(0, Color.alpha(goneBitmap.getPixel(100, 100)))
    }

    @Test
    fun `a moved plate glides to its new box`() {
        val view = LiveOverlayView(RuntimeEnvironment.getApplication())
        view.setBlocks(
            blocks = listOf(LiveBlock("Start", "Bắt đầu", RectI(10, 20, 200, 80))),
            captureWidth = 400,
            captureHeight = 800,
        )
        view.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 800, 1600)
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))

        view.setBlocks(
            blocks = listOf(LiveBlock("Start", "Bắt đầu", RectI(10, 220, 200, 280))),
            captureWidth = 400,
            captureHeight = 800,
        )
        val startBitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(startBitmap))
        assertTrue(Color.alpha(startBitmap.getPixel(100, 100)) > 0)
        assertEquals(0, Color.alpha(startBitmap.getPixel(100, 500)))

        ShadowSystemClock.advanceBy(Duration.ofMillis(250))
        val movedBitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(movedBitmap))
        assertEquals(0, Color.alpha(movedBitmap.getPixel(100, 100)))
        assertTrue(Color.alpha(movedBitmap.getPixel(100, 500)) > 0)
    }
}
