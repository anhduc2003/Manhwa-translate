package com.manhwatranslate.demo

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderPalette
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.AffineTransform

/** Java2D twin of the Android compositor, used to verify the layout math off-device. */
class Java2DCompositor(private val measurer: AwtTextMeasurer) : PageCompositor {

    override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
        val image = page.toBufferedImage()
        val graphics = image.createGraphics()
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        for (item in items) draw(graphics, page, item)
        graphics.dispose()
        return image.toArgbImage()
    }

    private fun draw(graphics: Graphics2D, page: ArgbImage, item: RenderItem) {
        val layout = item.layout
        val turned = item.rotationDegrees
        if (turned != 0f) {
            val previous = graphics.transform
            graphics.rotate(Math.toRadians(turned.toDouble()), layout.box.centerX.toDouble(), layout.box.centerY.toDouble())
            try {
                drawBody(graphics, page, item)
            } finally {
                graphics.transform = previous
            }
            return
        }
        drawBody(graphics, page, item)
    }

    private fun drawBody(graphics: Graphics2D, page: ArgbImage, item: RenderItem) {
        val layout = item.layout
        val style = item.style
        val font = measurer.font(layout.textSizePx, layout.font)
        val context = graphics.fontRenderContext
        val alpha = (style.opacity.coerceIn(0f, 1f) * 255).toInt()
        val hasLineColors = item.lineTextColors.any { it != 0 }
        val palette = RenderPalette.forBlock(page, layout, style, if (hasLineColors) 0 else item.originalTextColorArgb)
        val outlineWidth = layout.textSizePx * style.strokeWidthFactor * palette.strokeScale * 2f

        for ((index, line) in layout.lines.withIndex()) {
            if (line.isEmpty()) continue
            val baseline = layout.baselineFor(index)
            val glyphs = font.createGlyphVector(context, line)
            val width = glyphs.logicalBounds.width.toFloat()
            val left = layout.leftFor(width)
            val shape = glyphs.getOutline(left, baseline)
            val linePalette = RenderPalette.forLine(palette, style, item.lineTextColors.getOrNull(index) ?: 0)

            if (style.shadowEnabled) {
                val shadow = AffineTransform.getTranslateInstance(1.5, 2.0).createTransformedShape(shape)
                graphics.color = Color(0, 0, 0, 60)
                graphics.fill(shadow)
            }
            if (outlineWidth > 0.8f) {
                graphics.color = withAlpha(linePalette.stroke, alpha)
                graphics.stroke = BasicStroke(outlineWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                graphics.draw(shape)
            }
            graphics.color = withAlpha(linePalette.text, alpha)
            graphics.fill(shape)
        }
    }

    private fun withAlpha(argb: Int, alpha: Int): Color =
        Color(Colors.red(argb), Colors.green(argb), Colors.blue(argb), alpha * Colors.alpha(argb) / 255)
}
