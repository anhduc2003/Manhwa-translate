package com.manhwatranslate.demo

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.LetteringStyler
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderPalette
import com.manhwatranslate.core.render.RotationFit
import com.manhwatranslate.core.render.ShadowPlan
import com.manhwatranslate.core.render.TextDrawPlanner
import com.manhwatranslate.core.render.TextPalette
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.LinearGradientPaint
import java.awt.MultipleGradientPaint
import java.awt.Paint
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.geom.AffineTransform
import java.awt.geom.Ellipse2D
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.awt.image.ConvolveOp
import java.awt.image.Kernel
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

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
        val alpha = TextDrawPlanner.layerAlpha(style)
        TextDrawPlanner.plate(item)?.let { plate ->
            graphics.color = Color(
                Colors.red(item.plateColorArgb),
                Colors.green(item.plateColorArgb),
                Colors.blue(item.plateColorArgb),
                // The whole block sits in one alpha layer on the phone, plate included.
                Colors.alpha(item.plateColorArgb) * alpha / 255,
            )
            val width = plate.right - plate.left
            val height = plate.bottom - plate.top
            val shape = when (plate.shape) {
                com.manhwatranslate.core.model.PlateShape.RECTANGLE -> Rectangle2D.Float(plate.left, plate.top, width, height)
                com.manhwatranslate.core.model.PlateShape.OVAL -> Ellipse2D.Float(plate.left, plate.top, width, height)
                // RoundRectangle2D takes the arc's diameter where the canvas takes its radius.
                com.manhwatranslate.core.model.PlateShape.ROUNDED -> RoundRectangle2D.Float(
                    plate.left,
                    plate.top,
                    width,
                    height,
                    plate.cornerRadiusPx * 2f,
                    plate.cornerRadiusPx * 2f,
                )
            }
            graphics.fill(shape)
        }
        val font = measurer.font(layout.textSizePx, layout.font)
        val context = graphics.fontRenderContext
        val hasLineColors = item.lineTextColors.any { it != 0 }
        val palette = RenderPalette.forBlock(
            page,
            layout,
            style,
            if (hasLineColors) 0 else item.originalTextColorArgb,
            item.lettering,
            item.sourceTextSizePx,
        )
        // Two squeezes compose, exactly as on the phone: the planner pulls back a block the
        // layout could not fit, and RotationFit pulls back one whose turned corners would leave
        // the bubble it was fitted to.
        val widestLine = layout.lines.maxOfOrNull { measurer.measureWidth(it, layout.textSizePx, layout.font) } ?: 0f
        val fitScale = TextDrawPlanner.fitScale(item, widestLine) * RotationFit.scale(item, widestLine)
        val squeezed = fitScale < 0.999f
        val beforeSqueeze = if (squeezed) {
            // Scaled about the box's own centre, exactly as the canvas does it.
            graphics.transform.also {
                graphics.translate(layout.box.centerX.toDouble(), layout.box.centerY.toDouble())
                graphics.scale(fitScale.toDouble(), fitScale.toDouble())
                graphics.translate(-layout.box.centerX.toDouble(), -layout.box.centerY.toDouble())
            }
        } else {
            null
        }
        val shadow = TextDrawPlanner.shadow(item, palette)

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

            if (shadow != null) drawShadow(graphics, shape, shadow, alpha)
            // The line's own palette decides whether it wears a ring at all.
            val ringWidth = TextDrawPlanner.ringWidthPx(item, linePalette)
            if (ringWidth > 0.8f) {
                graphics.color = withAlpha(linePalette.stroke, alpha)
                graphics.stroke = BasicStroke(ringWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                graphics.draw(shape)
            }
            graphics.paint = paintFor(linePalette, layout, left, width, baseline, alpha)
            graphics.fill(shape)
            if (previous != null) graphics.transform = previous
        }
        if (beforeSqueeze != null) graphics.transform = beforeSqueeze
    }

    /**
     * The shadow under one line, blurred the way the phone's `setShadowLayer` blurs it.
     *
     * Java2D has no shadow paint, so the shape is drawn into its own layer and convolved — the
     * old code drew the shape a second time with a wide stroke, which is a hard band of colour
     * around the letters, not a shadow.
     */
    private fun drawShadow(graphics: Graphics2D, shape: Shape, shadow: ShadowPlan, alpha: Int) {
        // The phone draws the shadow inside the block's alpha layer, so it fades with the text.
        val colour = Color(
            Colors.red(shadow.argb),
            Colors.green(shadow.argb),
            Colors.blue(shadow.argb),
            Colors.alpha(shadow.argb) * alpha / 255,
        )
        val drop = AffineTransform.getTranslateInstance(shadow.dx.toDouble(), shadow.dy.toDouble())
            .createTransformedShape(shape)
        if (shadow.radiusPx <= 0.6f) {
            graphics.color = colour
            graphics.fill(drop)
            return
        }
        val bounds = drop.bounds2D
        val pad = ceil(shadow.radiusPx * 2f + 2f).toInt()
        val x = floor(bounds.x).toInt() - pad
        val y = floor(bounds.y).toInt() - pad
        val width = ceil(bounds.width).toInt() + pad * 2
        val height = ceil(bounds.height).toInt() + pad * 2
        if (width <= 0 || height <= 0) return
        val layer = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE)
        val layerGraphics = layer.createGraphics()
        layerGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        layerGraphics.color = colour
        layerGraphics.translate(-x.toDouble(), -y.toDouble())
        layerGraphics.fill(drop)
        layerGraphics.dispose()
        graphics.drawImage(blur(layer, shadow.radiusPx), x, y, null)
    }

    /** Gaussian blur of one layer, sized from the measured blur radius. */
    private fun blur(source: BufferedImage, radiusPx: Float): BufferedImage {
        val size = ((radiusPx * 2f).roundToInt().coerceIn(3, 31)) or 1
        val half = size / 2
        val sigma = (size / 3f).coerceAtLeast(0.8f)
        val kernel = FloatArray(size * size)
        var total = 0f
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = (x - half).toFloat()
                val dy = (y - half).toFloat()
                val weight = exp(-(dx * dx + dy * dy) / (2f * sigma * sigma))
                kernel[y * size + x] = weight
                total += weight
            }
        }
        if (total <= 0f) return source
        for (index in kernel.indices) kernel[index] /= total
        val out = BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_ARGB_PRE)
        ConvolveOp(Kernel(size, size, kernel), ConvolveOp.EDGE_ZERO_FILL, null).filter(source, out)
        return out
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
