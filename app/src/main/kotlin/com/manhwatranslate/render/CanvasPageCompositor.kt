package com.manhwatranslate.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderStyle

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
        val palette = paletteFor(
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

        val strokeWidth = layout.textSizePx * style.strokeWidthFactor * palette.strokeScale
        for ((index, line) in layout.lines.withIndex()) {
            if (line.isEmpty()) continue
            val linePalette = paletteForLine(palette, style, item.lineTextColors.getOrNull(index) ?: 0)
            val baseline = layout.baselineFor(index)
            val width = paint.measureText(line)
            val left = layout.leftFor(width)

            if (style.shadowEnabled && palette.shadow != Color.TRANSPARENT) {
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
        }
        if (fitScale < 0.999f) canvas.restore()
        if (turned != 0f) canvas.restore()
    }

    private data class Palette(
        val text: Int,
        val stroke: Int,
        val shadow: Int,
        val strokeScale: Float = 1f,
        val backgroundArgb: Int = 0,
    )

    private fun paletteForLine(palette: Palette, style: RenderStyle, originalTextColorArgb: Int): Palette {
        if (!style.autoContrast || originalTextColorArgb == 0 ||
            Colors.saturation(originalTextColorArgb) <= 65 ||
            Colors.distance(originalTextColorArgb, palette.backgroundArgb) < 85f
        ) {
            return palette
        }
        val stroke = if (Colors.isDark(originalTextColorArgb)) 0xE6FFFFFF.toInt() else 0xCC080808.toInt()
        return palette.copy(text = originalTextColorArgb, stroke = stroke)
    }

    /**
     * Bubbles are usually white, but manhwa also uses black bubbles, dark UI windows, and
     * coloured shout text. Reading the cleaned background under the box keeps translations
     * legible and faithful to the original ink colour.
     */
    private fun paletteFor(
        page: ArgbImage,
        layout: TextLayout,
        style: RenderStyle,
        originalTextColorArgb: Int,
    ): Palette {
        if (!style.autoContrast) {
            return Palette(style.textColor, style.strokeColor, style.shadowColor)
        }
        var sum = 0f
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0
        val step = maxOf(1, minOf(page.width, page.height) / 400)
        var y = layout.box.top.coerceAtLeast(0)
        while (y < layout.box.bottom && y < page.height) {
            var x = layout.box.left.coerceAtLeast(0)
            while (x < layout.box.right && x < page.width) {
                val p = page.get(x, y)
                sum += Colors.luminance(p)
                sumR += Colors.red(p)
                sumG += Colors.green(p)
                sumB += Colors.blue(p)
                count++
                x += step
            }
            y += step
        }
        val mean = if (count == 0) 255f else sum / count
        val meanBg = if (count == 0) 0xFFFFFFFF.toInt() else {
            Colors.opaque((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt())
        }
        if (originalTextColorArgb != 0 &&
            Colors.saturation(originalTextColorArgb) > 65 &&
            Colors.distance(originalTextColorArgb, meanBg) >= 85f
        ) {
            val stroke = if (Colors.isDark(originalTextColorArgb)) 0xE6FFFFFF.toInt() else 0xCC080808.toInt()
            return Palette(originalTextColorArgb, stroke, 0x55000000, backgroundArgb = meanBg)
        }
        return if (mean < 118f) {
            val darkStrokeScale = if (layout.textSizePx < 13f) 0f else 0.55f
            Palette(
                0xFFF6F6F6.toInt(),
                0xAA040812.toInt(),
                0x66000000,
                strokeScale = darkStrokeScale,
                backgroundArgb = meanBg,
            )
        } else {
            Palette(
                style.textColor,
                if (Colors.isDark(style.textColor)) 0xFFFFFFFF.toInt() else 0xFF080808.toInt(),
                0x55000000,
                backgroundArgb = meanBg,
            )
        }
    }
}
