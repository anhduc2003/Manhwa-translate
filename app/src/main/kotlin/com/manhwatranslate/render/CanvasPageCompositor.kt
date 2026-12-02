package com.manhwatranslate.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.PlateShape
import com.manhwatranslate.core.layout.LetteringStyler
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderPalette
import com.manhwatranslate.core.render.TextPalette

/**
 * Draws translations onto the erased page. The page is uploaded into a Bitmap once, every
 * block is drawn on a single Canvas, then the pixels are copied back.
 */
class CanvasPageCompositor(private val measurer: AndroidTextMeasurer) : PageCompositor {

    override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
        if (items.isEmpty()) return page
        val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.setPixels(page.pixels, 0, page.width, 0, 0, page.width, page.height)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
            for (item in items) drawItem(canvas, page, item, paint)
            bitmap.getPixels(page.pixels, 0, page.width, 0, 0, page.width, page.height)
        } finally {
            bitmap.recycle()
        }
        return page
    }

    private fun drawItem(canvas: Canvas, page: ArgbImage, item: RenderItem, paint: Paint) {
        val layout = item.layout
        val style = item.style
        if (layout.lines.isEmpty()) return

        val hasLineColors = item.lineTextColors.any { it != 0 }
        val palette = RenderPalette.forBlock(
            page,
            layout,
            style,
            if (hasLineColors) 0 else item.originalTextColorArgb,
            item.lettering,
            item.sourceTextSizePx,
        )
        val layerAlpha = (style.opacity.coerceIn(0.05f, 1f) * 255).toInt()
        val useAlphaLayer = layerAlpha < 254
        if (useAlphaLayer) {
            canvas.saveLayerAlpha(null, layerAlpha)
        }
        val turned = item.rotationDegrees
        if (turned != 0f) {
            // Lettering drawn along a slant is translated along the same line, not levelled out.
            canvas.save()
            canvas.rotate(turned, layout.box.centerX.toFloat(), layout.box.centerY.toFloat())
        }
        if (item.plateColorArgb != 0) {
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.FILL
            paint.color = item.plateColorArgb
            val pad = if (item.platePaddingPx > 0f) item.platePaddingPx else maxOf(4f, layout.padding) * 0.4f
            val l = layout.box.left - pad
            val t = layout.box.top - pad
            val r = layout.box.right + pad
            val b = layout.box.bottom + pad
            when (item.plateShape) {
                PlateShape.RECTANGLE -> canvas.drawRect(l, t, r, b, paint)
                PlateShape.OVAL -> canvas.drawOval(l, t, r, b, paint)
                PlateShape.ROUNDED -> {
                    val corner = minOf(layout.box.width, layout.box.height) * 0.22f
                    canvas.drawRoundRect(l, t, r, b, corner, corner, paint)
                }
            }
        }
        paint.reset()
        paint.isAntiAlias = true
        paint.isSubpixelText = true
        paint.typeface = measurer.typefaceFor(layout.font)
        paint.textSize = layout.textSizePx
        paint.letterSpacing = layout.font.tracking
        paint.isFakeBoldText = measurer.needsFakeBold(layout.font)
        paint.textSkewX = if (measurer.needsFakeItalic(layout.font)) -0.2f else 0f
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

        val strokeFactor = if (item.explicitStrokeWidth || item.strokeWidthFactor > 0f) {
            item.strokeWidthFactor
        } else {
            style.strokeWidthFactor
        }
        val outlineWeight = layout.textSizePx * strokeFactor
        // A shadow comes from the measured second ink; a caller with no measurement keeps the style.
        val measuredShadow = palette.shadowStyle
        val shadowColour = if (measuredShadow != null) {
            Color.argb(
                255,
                Color.red(measuredShadow.argb),
                Color.green(measuredShadow.argb),
                Color.blue(measuredShadow.argb),
            )
        } else {
            palette.shadow
        }
        val shadowRadius = (item.shadowSpreadPx ?: measuredShadow?.spreadPx ?: (layout.textSizePx * 0.06f))
            .coerceAtMost(layout.textSizePx * 0.6f)
        val shadowDx = item.shadowOffsetX ?: measuredShadow?.offsetX ?: (layout.textSizePx * 0.03f)
        val shadowDy = item.shadowOffsetY ?: measuredShadow?.offsetY ?: (layout.textSizePx * 0.05f)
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

            if (shadowColour != Color.TRANSPARENT) {
                paint.style = Paint.Style.FILL
                paint.color = linePalette.text
                paint.setShadowLayer(maxOf(1f, shadowRadius), shadowDx, shadowDy, shadowColour)
                canvas.drawText(line, left, baseline, paint)
                paint.clearShadowLayer()
            }

            // The line's own palette decides whether it wears a ring at all: a source with no
            // outline, or one whose outline is a shade of its ink, is drawn as plain fill.
            val lineStroke = if (linePalette.stroke == 0) 0f else outlineWeight * linePalette.strokeScale
            if (lineStroke > 0.4f) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = lineStroke * 2f
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeCap = Paint.Cap.ROUND
                paint.color = linePalette.stroke
                canvas.drawText(line, left, baseline, paint)
            }

            paint.style = Paint.Style.FILL
            paint.color = linePalette.text
            paint.shader = gradientShader(linePalette, layout, left, width, baseline)
            canvas.drawText(line, left, baseline, paint)
            paint.shader = null
            if (lineTurn != 0f) canvas.restore()
        }
        if (fitScale < 0.999f) canvas.restore()
        if (turned != 0f) canvas.restore()
        if (useAlphaLayer) canvas.restore()
    }

    /**
     * The source's measured gradient, mapped onto this line by the shared helper in core so the
     * Android canvas and the demo harness draw the same thing.
     */
    private fun gradientShader(
        palette: TextPalette,
        layout: TextLayout,
        left: Float,
        width: Float,
        baseline: Float,
    ): Shader? {
        val gradient = palette.gradient ?: return null
        if (gradient.stops.size < 2) return null
        val axis = LetteringStyler.gradientAxis(gradient, layout, left, width, baseline)
        if (axis.lengthSquared < 0.5f) return null
        val colors = gradient.stops.map { it.argb }.toIntArray()
        val positions = gradient.stops.map { it.position.coerceIn(0f, 1f) }.toFloatArray()
        return runCatching {
            LinearGradient(axis.x0, axis.y0, axis.x1, axis.y1, colors, positions, Shader.TileMode.CLAMP)
        }.getOrNull()
    }
}
