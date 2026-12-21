package com.manhwatranslate.demo

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.model.RegionStyleOverride
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Draws one block in two frames so the editor's frame behaviour can be looked at off-device.
 *
 * The frame the reader drags is the width the text is set in: narrowing it takes more lines at the
 * same size and the frame grows to hold them. This renders the same block in a wide and a narrow
 * frame, with the frame drawn around each, so a change to that behaviour is visible before it ships.
 *
 * `./gradlew :demo:frameProbe -Pargs="outDir"`
 */
fun main(args: Array<String>) {
    val outDir = File(args.getOrElse(0) { "build/frame-probe" })
    outDir.mkdirs()

    val measurer = AwtTextMeasurer()
    val pipeline = TranslationPipeline(
        recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> = emptyList()
        },
        translationService = TranslationService(
            object : TranslationProvider {
                override val id = "probe"
                override val displayName = "Probe"
                override suspend fun translate(
                    texts: List<String>,
                    sourceLanguage: SourceScript,
                    target: TranslationLanguage,
                ): List<String> = texts
            },
        ),
        measurer = measurer,
        compositor = Java2DCompositor(measurer),
    )

    val text = "Ngược lại để lo lắng của tôi, vấn đề về chồng sếp và những chuyện hằng ngày " +
        "của chúng tôi vẫn thế, chẳng có gì đổi thay cả"
    val options = PipelineOptions(script = SourceScript.LATIN)
    val frames = listOf(
        "wide" to RectI(40, 40, 640, 300),
        "narrow" to RectI(40, 40, 340, 300),
    )

    val rendered = frames.map { (name, box) ->
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, text)),
            text = text,
            script = SourceScript.LATIN,
            originalTextSizePx = 26f,
            styleOverride = RegionStyleOverride(frameIsContainer = true),
        )
        val layout = pipeline.layoutFor(region, text, options)
        println(
            "$name: ${layout.lines.size} dòng, ${layout.textSizePx}px, giãn dòng ${layout.lineHeightPx}px, " +
                "canh ${layout.alignment}, khối cao ${layout.blockHeightPx}px",
        )
        name to (box to layout)
    }

    val width = 720
    val height = 380
    val sheet = BufferedImage(width * 2, height, BufferedImage.TYPE_INT_RGB)
    val graphics = sheet.createGraphics()
    graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    graphics.color = Color.WHITE
    graphics.fillRect(0, 0, sheet.width, sheet.height)
    graphics.font = Font("SansSerif", Font.PLAIN, 13)

    rendered.forEachIndexed { index, (name, pair) ->
        val (box, layout) = pair
        val dx = index * width
        graphics.color = Color(0x333333)
        graphics.drawString("$name — ${layout.lines.size} dòng @ ${layout.textSizePx.toInt()}px", dx + 40, 24)
        graphics.color = Color(0x8A2BE2)
        graphics.stroke = BasicStroke(2f)
        graphics.drawRect(dx + box.left, box.top, box.width, box.height)
        graphics.color = Color(0x111111)
        drawBlock(graphics, layout, dx)
    }
    graphics.dispose()
    ImageIO.write(sheet, "png", File(outDir, "frame-probe.png"))
    println("Ảnh: ${File(outDir, "frame-probe.png").absolutePath}")
}

private fun drawBlock(graphics: java.awt.Graphics2D, layout: TextLayout, dx: Int) {
    val font = AwtTextMeasurer().font(layout.textSizePx, layout.font)
    graphics.font = font
    layout.lines.forEachIndexed { index, line ->
        val width = graphics.fontMetrics.getStringBounds(line, graphics).width.toFloat()
        val left = layout.leftFor(width, index)
        graphics.drawString(line, dx + left, layout.baselineFor(index))
    }
}
