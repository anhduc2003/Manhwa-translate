package com.manhwatranslate.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderPalette

/**
 * Draws translations onto the erased page. The page is uploaded into a Bitmap once, every
 * block is drawn on a single Canvas, then the pixels are copied back.
 */
class CanvasPageCompositor(private val measurer: AndroidTextMeasurer) : PageCompositor {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

    override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
        if (items.isEmpty()) return page
        val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(page.pixels, 0, page.width, 0, 0, page.width, page.height)
        val canvas = Canvas(bitmap)
        for (item in items) drawItem(canvas, page, item)
        bitmap.getPixels(page.pixels, 0, page.width, 0, 0, page.width, page.height)
        bitmap.recycle()
        return page
    }

    private fun drawItem(canvas: Canvas, page: ArgbImage, item: RenderItem) {
        val layout = item.layout
        val style = item.style
        if (layout.lines.isEmpty()) return

        val hasLineColors = item.lineTextColors.any { it != 0 }
        val palette = RenderPalette.forBlock(
            page,
            layout,
            style,
            if (hasLineColors) 0 else item.originalTextColorArgb,
        )
        val turned = item.rotationDegrees
        if (turned != 0f) {
            // Lettering drawn along a slant is translated along the same line, not levelled out.
            canvas.save()
            canvas.rotate(turned, layout.box.centerX.toFloat(), layout.box.centerY.toFloat())
        }
        paint.reset()
        paint.isAntiAlias = true
        paint.isSubpixelText = true
        paint.typeface = measurer.typefaceFor(layout.font)
        paint.textSize = layout.textSizePx
        paint.letterSpacing = layout.font.tracking
        paint.textAlign = Paint.Align.LEFT

        val maxLineWidth = layout.lines.maxOfOrNull { paint.measureText(it) } ?: 0f
        val fitScale = layout.scaleToFit(maxLineWidth)
        if (fitScale < 0.999f) {
            canvas.save()
            canvas.scale(
                fitScale,
                fitScale,
                layout.box.centerX.toFloat(),
                layout.box.centerY.toFloat(),
            )
        }

        val strokeFactor = if (item.strokeWidthFactor > 0f) item.strokeWidthFactor else style.strokeWidthFactor
        val strokeWidth = layout.textSizePx * strokeFactor * palette.strokeScale
        val shadow = item.shadowEnabled ?: style.shadowEnabled
        for ((index, line) in layout.lines.withIndex()) {
            if (line.isEmpty()) continue
            val linePalette = RenderPalette.forLine(palette, style, item.lineTextColors.getOrNull(index) ?: 0)
            val baseline = layout.baselineFor(index)
            val width = paint.measureText(line)
            val left = layout.leftFor(width, index)
            val lineTurn = item.lineRotationsDegrees.getOrNull(index) ?: 0f
            if (lineTurn != 0f) {
                // A source line that is not level keeps its own angle inside the block.
                canvas.save()
                canvas.rotate(lineTurn, left + width / 2f, baseline - layout.capHeightPx / 2f)
            }

            if (shadow && palette.shadow != Color.TRANSPARENT) {
                paint.style = Paint.Style.FILL
                paint.color = linePalette.text
                paint.setShadowLayer(
                    maxOf(1f, layout.textSizePx * 0.06f),
                    layout.textSizePx * 0.03f,
                    layout.textSizePx * 0.05f,
                    linePalette.shadow,
                )
                canvas.drawText(line, left, baseline, paint)
                paint.clearShadowLayer()
            }

            if (strokeWidth > 0.4f) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = strokeWidth * 2f
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeCap = Paint.Cap.ROUND
                paint.color = linePalette.stroke
                canvas.drawText(line, left, baseline, paint)
            }

            paint.style = Paint.Style.FILL
            paint.color = linePalette.text
            canvas.drawText(line, left, baseline, paint)
            if (lineTurn != 0f) canvas.restore()
        }
        if (fitScale < 0.999f) canvas.restore()
        if (turned != 0f) canvas.restore()
    }
}
