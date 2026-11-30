package com.manhwatranslate.demo

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.LetteringStyler
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderPalette
import com.manhwatranslate.core.render.TextPalette
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.LinearGradientPaint
import java.awt.MultipleGradientPaint
import java.awt.Paint
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Point2D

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
        if (item.plateColorArgb != 0) {
            val pad = if (item.platePaddingPx > 0f) item.platePaddingPx else maxOf(4f, layout.padding) * 0.4f
            val l = layout.box.left - pad
            val t = layout.box.top - pad
            val w = layout.box.width + pad * 2f
            val h = layout.box.height + pad * 2f
            graphics.color = Color(
                Colors.red(item.plateColorArgb),
                Colors.green(item.plateColorArgb),
                Colors.blue(item.plateColorArgb),
                Colors.alpha(item.plateColorArgb),
            )
            val shape = when (item.plateShape) {
                com.manhwatranslate.core.model.PlateShape.RECTANGLE -> java.awt.geom.Rectangle2D.Float(l, t, w, h)
                com.manhwatranslate.core.model.PlateShape.OVAL -> java.awt.geom.Ellipse2D.Float(l, t, w, h)
                com.manhwatranslate.core.model.PlateShape.ROUNDED -> {
                    val corner = minOf(layout.box.width, layout.box.height) * 0.22f
                    java.awt.geom.RoundRectangle2D.Float(l, t, w, h, corner, corner)
                }
            }
            graphics.fill(shape)
        }
        val font = measurer.font(layout.textSizePx, layout.font)
        val context = graphics.fontRenderContext
        val alpha = (style.opacity.coerceIn(0f, 1f) * 255).toInt()
        val hasLineColors = item.lineTextColors.any { it != 0 }
        val palette = RenderPalette.forBlock(
            page,
            layout,
            style,
            if (hasLineColors) 0 else item.originalTextColorArgb,
            item.lettering,
            item.sourceTextSizePx,
        )
        val strokeFactor = if (item.explicitStrokeWidth || item.strokeWidthFactor > 0f) {
            item.strokeWidthFactor
        } else {
            style.strokeWidthFactor
        }
        val outlineWeight = layout.textSizePx * strokeFactor
        // A shadow is drawn when the source had one; a caller with no measurement keeps the style.
        val measuredShadow = palette.shadowStyle
        val shadowColour = if (measuredShadow != null) {
            Color(
                Colors.red(measuredShadow.argb),
                Colors.green(measuredShadow.argb),
                Colors.blue(measuredShadow.argb),
                255,
            )
        } else {
            palette.shadow.takeIf { it != 0 }?.let {
                Color(Colors.red(it), Colors.green(it), Colors.blue(it), Colors.alpha(it))
            }
        }
        val shadowOffsetX = item.shadowOffsetX ?: measuredShadow?.offsetX ?: 1.5f
        val shadowOffsetY = item.shadowOffsetY ?: measuredShadow?.offsetY ?: 2.0f
        val shadowSpread = (item.shadowSpreadPx ?: measuredShadow?.spreadPx ?: 0f).coerceAtMost(layout.textSizePx * 0.6f)

        for ((index, line) in layout.lines.withIndex()) {
            if (line.isEmpty()) continue
            val baseline = layout.baselineFor(index)
            val glyphs = font.createGlyphVector(context, line)
            val width = glyphs.logicalBounds.width.toFloat()
            val left = layout.leftFor(width, index)
            val shape = glyphs.getOutline(left, baseline)
            val linePalette = RenderPalette.forLine(palette, style, item.lineTextColors.getOrNull(index) ?: 0)
            val lineTurn = item.lineRotationsDegrees.getOrNull(index) ?: 0f
            val previous = if (lineTurn != 0f) {
                // A non-horizontal source line keeps its own angle inside the block.
                graphics.transform.also {
                    graphics.rotate(
                        Math.toRadians(lineTurn.toDouble()),
                        (left + width / 2f).toDouble(),
                        (baseline - layout.capHeightPx / 2f).toDouble(),
                    )
                }
            } else {
                null
            }

            if (shadowColour != null) {
                val drop = AffineTransform.getTranslateInstance(
                    shadowOffsetX.toDouble(),
                    shadowOffsetY.toDouble(),
                ).createTransformedShape(shape)
                graphics.color = shadowColour
                if (shadowSpread > 0.6f) {
                    // Java2D has no shadow blur, so the measured spread becomes a soft edge of the
                    // same colour: a wide round stroke under the fill.
                    graphics.stroke = BasicStroke(shadowSpread * 2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    graphics.draw(drop)
                }
                graphics.fill(drop)
            }
            // The line's own palette decides whether it wears a ring at all.
            if (linePalette.stroke != 0 && linePalette.strokeScale > 0f) {
                val outlineWidth = outlineWeight * linePalette.strokeScale * 2f
                if (outlineWidth > 0.8f) {
                    graphics.color = withAlpha(linePalette.stroke, alpha)
                    graphics.stroke = BasicStroke(outlineWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    graphics.draw(shape)
                }
            }
            graphics.paint = paintFor(linePalette, layout, left, width, baseline, alpha)
            graphics.fill(shape)
            if (previous != null) graphics.transform = previous
        }
    }

    /**
     * The fill paint: the source's measured gradient when there was one, otherwise the flat ink.
     * The geometry comes from the same helper the Android compositor uses, so the two cannot drift.
     */
    private fun paintFor(
        palette: TextPalette,
        layout: TextLayout,
        left: Float,
        width: Float,
        baseline: Float,
        alpha: Int,
    ): Paint {
        val gradient = palette.gradient
        val flat = withAlpha(palette.text, alpha)
        if (gradient == null || gradient.stops.size < 2) return flat
        val axis = LetteringStyler.gradientAxis(gradient, layout, left, width, baseline)
        if (axis.lengthSquared < 0.5f) return flat
        val fractions = gradient.stops.map { it.position.coerceIn(0f, 1f) }.toFloatArray()
        val colors = gradient.stops.map { withAlpha(it.argb, alpha) }.toTypedArray()
        return runCatching {
            LinearGradientPaint(
                Point2D.Float(axis.x0, axis.y0),
                Point2D.Float(axis.x1, axis.y1),
                fractions,
                colors,
                MultipleGradientPaint.CycleMethod.NO_CYCLE,
            )
        }.getOrElse { flat }
    }

    private fun withAlpha(argb: Int, alpha: Int): Color =
        Color(Colors.red(argb), Colors.green(argb), Colors.blue(argb), alpha * Colors.alpha(argb) / 255)
}
