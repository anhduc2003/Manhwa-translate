package com.manhwatranslate.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.PlateShape
import com.manhwatranslate.core.layout.LetteringStyler
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderPalette
import com.manhwatranslate.core.render.RotationFit
import com.manhwatranslate.core.render.TextDrawPlanner
import com.manhwatranslate.core.render.TextPalette

/**
 * Draws translations onto the erased page. The page is uploaded into a Bitmap once, every
 * block is drawn on a single Canvas, then the pixels are copied back.
 */
class CanvasPageCompositor(private val measurer: AndroidTextMeasurer) : PageCompositor {

    /**
     * A page-sized bitmap kept between renders.
     *
     * A page is tens of millions of pixels, and allocating one per render was a large part of the
     * wait after every edit. The buffer is reused; it is only ever touched on the render thread.
     */
    private var scratch: Bitmap? = null

    private fun scratchFor(width: Int, height: Int): Bitmap {
        val current = scratch
        if (current != null && !current.isRecycled && current.width == width && current.height == height) {
            return current
        }
        current?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { scratch = it }
    }

    // A cancelled render keeps running to its end, so two of them can overlap on the shared
    // buffer; the lock is what keeps the reused bitmap to one writer.
    @Synchronized
    override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
        if (items.isEmpty()) return page
        val bitmap = scratchFor(page.width, page.height)
        bitmap.setPixels(page.pixels, 0, page.width, 0, 0, page.width, page.height)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        for (item in items) drawItem(canvas, page, item, paint)
        bitmap.getPixels(page.pixels, 0, page.width, 0, 0, page.width, page.height)
        return page
    }

    /**
     * Draws one block onto a page bitmap the caller already holds.
     *
     * The editor redraws the block the reader is dragging straight onto the bitmap on screen, so
     * the text follows the frame instead of waiting for a whole page to be composed.
     */
    fun drawOnto(bitmap: Bitmap, page: ArgbImage, item: RenderItem) {
        if (bitmap.isRecycled || bitmap.width != page.width || bitmap.height != page.height) return
        val canvas = Canvas(bitmap)
        drawItem(canvas, page, item, Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG))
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
        val layerAlpha = TextDrawPlanner.layerAlpha(style)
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
        TextDrawPlanner.plate(item)?.let { plate ->
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.FILL
            paint.color = item.plateColorArgb
            val rect = RectF(plate.left, plate.top, plate.right, plate.bottom)
            when (plate.shape) {
                PlateShape.RECTANGLE -> canvas.drawRect(rect, paint)
                PlateShape.OVAL -> canvas.drawOval(rect, paint)
                PlateShape.ROUNDED ->
                    canvas.drawRoundRect(rect, plate.cornerRadiusPx, plate.cornerRadiusPx, paint)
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
        // Two squeezes compose: the planner pulls back a block the layout could not fit, and
        // RotationFit pulls back one whose turned corners would leave the bubble it was fitted to.
        val fitScale = TextDrawPlanner.fitScale(item, maxLineWidth) * RotationFit.scale(item, maxLineWidth)
        if (fitScale < 0.999f) {
            canvas.save()
            canvas.scale(
                fitScale,
                fitScale,
                layout.box.centerX.toFloat(),
                layout.box.centerY.toFloat(),
            )
        }

        // The shadow the palette decided on, with the source's own geometry when it measured one.
        val shadow = TextDrawPlanner.shadow(item, palette)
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

            if (shadow != null) {
                paint.style = Paint.Style.FILL
                paint.color = linePalette.text
                paint.setShadowLayer(maxOf(1f, shadow.radiusPx), shadow.dx, shadow.dy, shadow.argb)
                canvas.drawText(line, left, baseline, paint)
                paint.clearShadowLayer()
            }

            // The line's own palette decides whether it wears a ring at all: a source with no
            // outline, or one whose outline is a shade of its ink, is drawn as plain fill.
            val ringWidth = TextDrawPlanner.ringWidthPx(item, linePalette)
            if (ringWidth > 0.8f) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = ringWidth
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
