package com.manhwatranslate.demo

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.manhwatranslate.core.colorize.ColorFieldModel
import com.manhwatranslate.core.colorize.ColorizeEngine
import com.manhwatranslate.core.colorize.GrayscaleGate
import com.manhwatranslate.core.colorize.PaletteStability
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.render.RenderStyle
import java.awt.image.BufferedImage
import java.io.File
import java.nio.FloatBuffer
import javax.imageio.ImageIO

/**
 * Runs the shipping colorize stage over a page and measures it: what the gate decided, how much
 * colour was added, how far any pixel's lightness moved, and whether the lettering palette survived.
 *
 * The page is turned grey first, because that is the only kind of page the stage touches; running it
 * again on the colour original proves the gate refuses a page that already has colour.
 *
 * Run with `./gradlew :demo:colorize -Pargs="<page.png> <model.onnx> <outDir>"`.
 */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val pagePath = args.getOrNull(0) ?: "out/01-source.png"
    val modelPath = args.getOrNull(1)
        ?: "${System.getProperty("user.home")}/.capy/work/models/colorunet-fp16.onnx"
    val outputDir = File(args.getOrNull(2) ?: "out/colorize").apply { mkdirs() }

    val colourPage = ImageIO.read(File(pagePath)).toArgbImage()
    val greyPage = toGrey(colourPage)
    ImageIO.write(greyPage.toBufferedImage(), "png", File(outputDir, "00-grey.png"))

    val boxes = listOf(
        RectI(95, 51, 305, 81), RectI(15, 241, 575, 321), RectI(573, 242, 967, 313),
        RectI(28, 792, 572, 901), RectI(599, 796, 951, 868), RectI(152, 1129, 388, 1151),
        RectI(463, 1299, 967, 1452),
    )
    val style = RenderStyle()

    OrtEnvironment.getEnvironment().let { environment ->
        OnnxColorField(environment, modelPath).use { model ->
            println("model $modelPath (long side ${model.longSide})")

            val colourGate = GrayscaleGate.measure(colourPage)
            val original = ColorizeEngine(model).colorize(colourPage.copy())
            println("source page: ${colourGate.reason}  colorized=${original.applied}")

            val page = toGrey(colourPage)
            val before = page.copy()
            val gate = GrayscaleGate.measure(page)
            println("gate: ${gate.reason}  (${gate.sampled} samples)")

            val stats = ColorizeEngine(model).colorize(page)
            println(
                "greyscale page: applied=${stats.applied} pixels=${stats.pixels} " +
                    "model=${stats.modelMillis}ms mean chroma=%.1f".format(stats.meanChroma),
            )
            println(
                "  lightness shift: peak %.3f  darkest band %.3f  lightest band %.3f".format(
                    stats.lightnessShiftPeak, stats.darkBandShift, stats.lightBandShift,
                ),
            )
            ImageIO.write(page.toBufferedImage(), "png", File(outputDir, "01-colorized.png"))

            val stability = PaletteStability.measure(
                original = before,
                colorized = page,
                boxes = boxes.map { PaletteStability.Box(it, textSizePx = 24f) },
                style = style,
            )
            println("palette: ${stability.summary()}")

            // Side by side, so the colour can be looked at next to the paper it came from.
            val pair = BufferedImage(before.width * 2 + 12, before.height, BufferedImage.TYPE_INT_RGB)
            val graphics = pair.createGraphics()
            graphics.drawImage(toGrey(colourPage).toBufferedImage(), 0, 0, null)
            graphics.drawImage(page.toBufferedImage(), before.width + 12, 0, null)
            graphics.dispose()
            ImageIO.write(pair, "png", File(outputDir, "02-before-after.png"))
            println("wrote ${outputDir.absolutePath}")
        }
    }
}

/** The shipping graph, wrapped as the demo's own [ColorFieldModel]. */
private class OnnxColorField(
    private val environment: OrtEnvironment,
    modelPath: String,
) : ColorFieldModel, AutoCloseable {
    private val session = environment.createSession(modelPath, OrtSession.SessionOptions())
    private val names = session.inputNames.toList()
    private val oversize = ((session.inputInfo.getValue(names[1]).info as ai.onnxruntime.TensorInfo)
        .shape.let { if (it.size == 4 && it[2] > 0) it[2].toInt() else 256 })
    override val longSide: Int = 768

    init {
        require(names.size >= 2) { "expected a two-input colorization graph, got $names" }
    }

    override fun colorize(luma: FloatArray, width: Int, height: Int): FloatArray? {
        val plane = width * height
        val overview = FloatArray(oversize * oversize)
        for (y in 0 until oversize) {
            val sy = (y.toFloat() / oversize * height).toInt().coerceIn(0, height - 1)
            for (x in 0 until oversize) {
                val sx = (x.toFloat() / oversize * width).toInt().coerceIn(0, width - 1)
                overview[y * oversize + x] = luma[sy * width + sx]
            }
        }
        val gray = OnnxTensor.createTensor(
            environment, FloatBuffer.wrap(luma.copyOf(plane)), longArrayOf(1, 1, height.toLong(), width.toLong()),
        )
        val small = OnnxTensor.createTensor(
            environment, FloatBuffer.wrap(overview),
            longArrayOf(1, 1, oversize.toLong(), oversize.toLong()),
        )
        val result = session.run(mapOf(names[0] to gray, names[1] to small))
        val output = result[0] as OnnxTensor
        val flat = FloatArray(3 * plane)
        val buffer = output.floatBuffer
        if (buffer.remaining() < 3 * plane) return null
        buffer.get(flat)
        output.close(); result.close(); gray.close(); small.close()
        return flat
    }

    override fun close() = session.close()
}

private fun toGrey(image: ArgbImage): ArgbImage {
    val out = ArgbImage(image.width, image.height, IntArray(image.pixels.size))
    for (y in 0 until image.height) {
        for (x in 0 until image.width) {
            val luma = Colors.luminance(image.get(x, y)).toInt()
            out.set(x, y, Colors.opaque(luma, luma, luma))
        }
    }
    return out
}
