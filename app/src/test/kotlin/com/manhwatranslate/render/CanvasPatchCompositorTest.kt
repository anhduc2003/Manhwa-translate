package com.manhwatranslate.render

import android.graphics.Bitmap
import android.graphics.Color
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.FontSpec
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CanvasPatchCompositorTest {

    @Test
    fun `copying a patch through bitmap offset and stride stays inside the rectangle`() {
        val width = 80
        val height = 60
        val white = Color.WHITE
        val cleanedColor = Color.rgb(10, 20, 30)
        val display = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        display.setPixels(IntArray(width * height) { white }, 0, width, 0, 0, width, height)
        val cleaned = ArgbImage.filled(width, height, cleanedColor)
        val composed = ArgbImage.filled(width, height, white)
        val rect = RectI(20, 15, 50, 40)
        val offset = rect.top * width + rect.left

        display.setPixels(cleaned.pixels, offset, width, rect.left, rect.top, rect.width, rect.height)
        display.getPixels(composed.pixels, offset, width, rect.left, rect.top, rect.width, rect.height)

        for (y in 0 until height) {
            for (x in 0 until width) {
                val expected = if (rect.contains(x, y)) cleanedColor else white
                assertEquals("pixel ($x,$y)", expected, composed.get(x, y))
            }
        }
    }

    @Test
    fun `drawing blocks onto a page bitmap is clipped to the patch rectangle`() {
        val width = 80
        val height = 60
        val white = Color.WHITE
        val display = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        display.setPixels(IntArray(width * height) { white }, 0, width, 0, 0, width, height)
        val page = ArgbImage.filled(width, height, white)
        val layout = TextLayout(
            lines = listOf("HELLO"),
            textSizePx = 40f,
            lineHeightPx = 48f,
            blockHeightPx = 48f,
            box = RectI(0, 0, width, height),
            padding = 2f,
            font = FontSpec.Default,
            fits = true,
            capHeightPx = 30f,
            descentPx = 8f,
        )
        val item = RenderItem(
            layout = layout,
            style = RenderStyle(
                autoContrast = false,
                textColor = Color.BLACK,
                strokeColor = Color.WHITE,
                strokeWidthFactor = 0f,
                shadowEnabled = false,
            ),
            strokeWidthFactor = 0f,
            explicitStrokeWidth = true,
        )
        val compositor = CanvasPageCompositor(AndroidTextMeasurer(null))
        val clip = RectI(20, 15, 50, 40)
        compositor.drawItemsOnto(
            bitmap = display,
            page = page,
            items = listOf(item),
            clipLeft = clip.left,
            clipTop = clip.top,
            clipWidth = clip.width,
            clipHeight = clip.height,
        )

        var changedInside = false
        for (y in 0 until height) {
            for (x in 0 until width) {
                val pixel = display.getPixel(x, y)
                if (clip.contains(x, y)) {
                    if (pixel != white) changedInside = true
                } else {
                    assertEquals("pixel ($x,$y) outside the clip changed", white, pixel)
                }
            }
        }
        assertTrue("the block did not draw inside the clip", changedInside)
    }
}
