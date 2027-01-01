package com.manhwatranslate.live

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import com.manhwatranslate.core.geometry.RectI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
        val bitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        assertEquals(0, Color.alpha(bitmap.getPixel(100, 100)))
    }
}
