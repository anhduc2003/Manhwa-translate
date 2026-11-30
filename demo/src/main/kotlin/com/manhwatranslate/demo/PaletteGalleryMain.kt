package com.manhwatranslate.demo

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.InkGradient
import com.manhwatranslate.core.layout.InkStop
import com.manhwatranslate.core.layout.LayoutStyle
import com.manhwatranslate.core.layout.LetteringStyle
import com.manhwatranslate.core.layout.ShadowStyle
import com.manhwatranslate.core.layout.TextLayoutEngine
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderPalette
import com.manhwatranslate.core.render.RenderStyle
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Renders the same translated line over every kind of paper a manhwa page uses — white, cream,
 * three greys, black, navy, rose, red, yellow, green, purple, a shaded bubble, a shout panel and
 * two source styles built to break the old palette — and writes one PNG per case.
 *
 * Each PNG is the palette's answer on that paper, drawable twice from two builds to compare the
 * old policy against the new one side by side. The cases that matter are the ones where a ring
 * would be invisible, or the colour of the ink it surrounds, or where the source lettering cannot
 * be read at all.
 */
private data class GalleryCase(
    val caption: String,
    val paper: (x: Int, y: Int, width: Int, height: Int) -> Int,
    val ink: Int,
    val outline: Int = 0,
    val shadow: ShadowStyle? = null,
    val gradient: InkGradient? = null,
)

private fun flat(argb: Int) = { _: Int, _: Int, _: Int, _: Int -> argb }

private fun horizontalGradient(left: Int, right: Int) = { x: Int, _: Int, width: Int, _: Int ->
    val t = (x.toFloat() / width.coerceAtLeast(1)).coerceIn(0f, 1f)
    blend(left, right, t)
}

private fun diagonalGradient(topLeft: Int, bottomRight: Int) = { x: Int, y: Int, width: Int, height: Int ->
    val t = ((x.toFloat() / width.coerceAtLeast(1)) + (y.toFloat() / height.coerceAtLeast(1))) / 2f
    blend(topLeft, bottomRight, t.coerceIn(0f, 1f))
}

/** A soft highlight in the middle of the paper, the way a shaded bubble is painted. */
private fun highlightGradient(centre: Int, edge: Int) = { x: Int, y: Int, width: Int, height: Int ->
    val dx = (x.toFloat() / width.coerceAtLeast(1)) - 0.5f
    val dy = (y.toFloat() / height.coerceAtLeast(1)) - 0.5f
    blend(centre, edge, (kotlin.math.hypot(dx, dy) * 2.2f).coerceIn(0f, 1f))
}

private fun blend(from: Int, to: Int, t: Float): Int = com.manhwatranslate.core.image.Colors.pack(
    0xFF,
    (com.manhwatranslate.core.image.Colors.red(from) + (com.manhwatranslate.core.image.Colors.red(to) - com.manhwatranslate.core.image.Colors.red(from)) * t).toInt(),
    (com.manhwatranslate.core.image.Colors.green(from) + (com.manhwatranslate.core.image.Colors.green(to) - com.manhwatranslate.core.image.Colors.green(from)) * t).toInt(),
    (com.manhwatranslate.core.image.Colors.blue(from) + (com.manhwatranslate.core.image.Colors.blue(to) - com.manhwatranslate.core.image.Colors.blue(from)) * t).toInt(),
)

private fun verticalGradient(top: Int, bottom: Int) = { _: Int, y: Int, _: Int, height: Int ->
    val t = (y.toFloat() / height.coerceAtLeast(1)).coerceIn(0f, 1f)
    com.manhwatranslate.core.image.Colors.pack(
        0xFF,
        (com.manhwatranslate.core.image.Colors.red(top) + (com.manhwatranslate.core.image.Colors.red(bottom) - com.manhwatranslate.core.image.Colors.red(top)) * t).toInt(),
        (com.manhwatranslate.core.image.Colors.green(top) + (com.manhwatranslate.core.image.Colors.green(bottom) - com.manhwatranslate.core.image.Colors.green(top)) * t).toInt(),
        (com.manhwatranslate.core.image.Colors.blue(top) + (com.manhwatranslate.core.image.Colors.blue(bottom) - com.manhwatranslate.core.image.Colors.blue(top)) * t).toInt(),
    )
}

private fun cases(): List<GalleryCase> = listOf(
    GalleryCase("trắng · chữ đen, không viền", flat(0xFFFFFFFF.toInt()), 0xFF101010.toInt()),
    GalleryCase("trắng ngà · chữ đen, không viền", flat(0xFFF7F6F2.toInt()), 0xFF131313.toInt()),
    GalleryCase("xám rất nhạt · chữ đen", flat(0xFFEDEDEF.toInt()), 0xFF131313.toInt()),
    GalleryCase("xám trung · chữ đen", flat(0xFF8C8C90.toInt()), 0xFF131313.toInt()),
    GalleryCase("xám đậm · chữ trắng", flat(0xFF2B2B31.toInt()), 0xFFFDFDFD.toInt()),
    GalleryCase("đen · chữ trắng", flat(0xFF0E0E12.toInt()), 0xFFFDFDFD.toInt()),
    GalleryCase("navy · chữ trắng", flat(0xFF1B2A4A.toInt()), 0xFFFDFDFD.toInt()),
    GalleryCase("hồng nhạt · chữ đen", flat(0xFFF6D6DE.toInt()), 0xFF131313.toInt()),
    GalleryCase("hồng đậm · chữ trắng", flat(0xFFC97E8E.toInt()), 0xFFFDFDFD.toInt()),
    GalleryCase("đỏ · chữ trắng, viền đen của gốc", flat(0xFFB3261E.toInt()), 0xFFFDFDFD.toInt(), outline = 0xFF180A0A.toInt()),
    GalleryCase("vàng · chữ đen", flat(0xFFF4E3A1.toInt()), 0xFF131313.toInt()),
    GalleryCase("xanh lá · chữ trắng", flat(0xFF2E8B57.toInt()), 0xFFFDFDFD.toInt()),
    GalleryCase("tím · chữ trắng", flat(0xFF6D4B9C.toInt()), 0xFFFDFDFD.toInt()),
    GalleryCase("bong bóng chuyển sắc dọc · chữ đen", verticalGradient(0xFFFFFFFF.toInt(), 0xFFBFC4CC.toInt()), 0xFF131313.toInt()),
    GalleryCase("bong bóng chuyển sắc ngang · chữ đen", horizontalGradient(0xFFDDE6F2.toInt(), 0xFF9AA6B8.toInt()), 0xFF131313.toInt()),
    GalleryCase("bong bóng chuyển sắc chéo · chữ trắng", diagonalGradient(0xFF5A6C8C.toInt(), 0xFF1B2233.toInt()), 0xFFFDFDFD.toInt()),
    GalleryCase("bong bóng có quầng sáng giữa · chữ đen", highlightGradient(0xFFFFFFFF.toInt(), 0xFFC3C8D2.toInt()), 0xFF131313.toInt()),
    GalleryCase("bong bóng hồng chuyển sắc · chữ trắng", verticalGradient(0xFFF6D6DE.toInt(), 0xFFB0728A.toInt()), 0xFFFDFDFD.toInt()),
    GalleryCase(
        "panel tối · shout vàng gradient, viền + bóng của gốc",
        flat(0xFF3A3550.toInt()),
        ink = 0xFFFE8437.toInt(),
        outline = 0xFF1B191C.toInt(),
        shadow = ShadowStyle(offsetX = 3f, offsetY = 4f, spreadPx = 6f, argb = 0xFF6E6A78.toInt()),
        gradient = InkGradient(
            dx = 0f,
            dy = 1f,
            stops = listOf(InkStop(0f, 0xFFFCCF79.toInt()), InkStop(1f, 0xFFFE8437.toInt())),
        ),
    ),
    GalleryCase("viền gần trùng màu chữ đỏ", flat(0xFFFFFFFF.toInt()), 0xFFC0392B.toInt(), outline = 0xFFB0301F.toInt()),
    GalleryCase(
        "chữ navy có sắc độ như ảnh chụp",
        flat(0xFFFFFFFF.toInt()),
        ink = 0xFF4A6FA8.toInt(),
        gradient = InkGradient(
            dx = 0f,
            dy = 1f,
            stops = listOf(InkStop(0f, 0xFF4A6FA8.toInt()), InkStop(1f, 0xFF3D5B85.toInt())),
        ),
    ),
    GalleryCase("chữ navy như ảnh chụp trên bong bóng trắng", flat(0xFFFFFFFF.toInt()), 0xFF2E4A73.toInt()),
    GalleryCase("cùng màu navy đó trên trang bị ám xanh", flat(0xFFA8C0E8.toInt()), 0xFF2E4A73.toInt()),
    GalleryCase("chữ vàng nhạt trên giấy trắng", flat(0xFFFFFFFF.toInt()), 0xFFFFE9A8.toInt()),
)

private const val PAGE_WIDTH = 460
private const val PAGE_HEIGHT = 156
private const val CAPTION_BAND = 34

fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val output = File(args.firstOrNull() ?: "out-palette").apply { mkdirs() }
    val measurer = AwtTextMeasurer()
    val layoutEngine = TextLayoutEngine(measurer)
    val style = RenderStyle(strokeWidthFactor = 0.06f, maxTextSizePx = 30f)

    cases().forEachIndexed { index, case ->
        val page = bubbleImage(case, measurer)
        val box = RectI(40, CAPTION_BAND + 16, PAGE_WIDTH - 40, PAGE_HEIGHT - 16)
        val layout = layoutEngine.layout(
            "Đừng hòng chạy thoát khỏi đây!",
            box,
            LayoutStyle(
                minTextSizePx = 12f,
                maxTextSizePx = 30f,
                preferredLines = 2,
                strokeWidthFactor = style.strokeWidthFactor,
            ),
        )
        val item = RenderItem(
            layout = layout,
            style = style,
            originalTextColorArgb = case.ink,
            strokeWidthFactor = style.strokeWidthFactor,
            lettering = LetteringStyle(
                ink = case.ink,
                outline = case.outline,
                gradient = case.gradient,
                shadow = case.shadow,
            ),
            sourceTextSizePx = layout.textSizePx,
        )
        val drawn = Java2DCompositor(measurer).compose(page.copy(), listOf(item)).toBufferedImage()
        val palette = RenderPalette.forBlock(
            page,
            layout,
            style,
            case.ink,
            item.lettering,
            layout.textSizePx,
        )
        caption(drawn, case.caption, palette.strokeScale > 0f)
        val name = "%02d-%s.png".format(index + 1, case.caption.substringBefore(" ·").replace(' ', '-'))
        ImageIO.write(drawn, "png", File(output, name))
        println("%02d %-52s paper #%08X ink #%08X stroke #%08X scale %.2f".format(
            index + 1, case.caption, palette.backgroundArgb, palette.text, palette.stroke, palette.strokeScale,
        ))
    }
    println("Ảnh đã ghi vào $output")
}

/** A speech bubble of the case's paper on a neutral page, so the paper is the only variable. */
private fun bubbleImage(case: GalleryCase, measurer: AwtTextMeasurer): ArgbImage {
    val image = BufferedImage(PAGE_WIDTH, PAGE_HEIGHT, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    graphics.color = Color(0xD9, 0xD9, 0xDE)
    graphics.fillRect(0, 0, PAGE_WIDTH, PAGE_HEIGHT)
    val left = 20
    val top = CAPTION_BAND + 4
    val width = PAGE_WIDTH - left * 2
    val height = PAGE_HEIGHT - top - 8
    val shape = java.awt.geom.RoundRectangle2D.Float(left.toFloat(), top.toFloat(), width.toFloat(), height.toFloat(), 46f, 46f)
    graphics.clip = shape
    val paperTop = case.paper(left, top, width, height)
    val paperBottom = case.paper(left, top + height, width, height)
    if (paperTop != paperBottom) {
        graphics.paint = GradientPaint(0f, top.toFloat(), java.awt.Color(paperTop), 0f, (top + height).toFloat(), java.awt.Color(paperBottom))
        graphics.fill(shape)
    } else {
        graphics.color = java.awt.Color(paperTop)
        graphics.fill(shape)
    }
    graphics.clip = null
    graphics.color = Color(0x8A, 0x8A, 0x92)
    graphics.stroke = BasicStroke(2f)
    graphics.draw(shape)
    graphics.dispose()
    return image.toArgbImage()
}

private fun caption(image: BufferedImage, text: String, ringed: Boolean) {
    val graphics = image.createGraphics()
    graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    graphics.color = Color(0xF4, 0xF4, 0xF7)
    graphics.fillRect(0, 0, PAGE_WIDTH, CAPTION_BAND - 6)
    graphics.font = Font("SansSerif", Font.PLAIN, 14)
    graphics.color = Color(0x33, 0x33, 0x3B)
    graphics.drawString(text, 12, 21)
    graphics.font = Font("SansSerif", Font.PLAIN, 11)
    graphics.color = Color(0x77, 0x77, 0x82)
    graphics.drawString(if (ringed) "viền: có" else "viền: không", PAGE_WIDTH - 78, 21)
    graphics.dispose()
}
