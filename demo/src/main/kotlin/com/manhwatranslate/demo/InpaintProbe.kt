package com.manhwatranslate.demo

import com.manhwatranslate.core.erase.PatchFill
import com.manhwatranslate.core.erase.TextMaskBuilder
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import java.io.File
import javax.imageio.ImageIO

/**
 * Runs one background filler over one page region and writes what it produced, so a model can be
 * measured against the fill the app ships instead of guessed at.
 *
 * `./gradlew :demo:inpaintProbe -Pargs="page.jpg out/dir <model.onnx|patch>"`
 */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    if (args.size < 3) {
        println("usage: inpaintProbe <image> <outDir> <model.onnx|patch>")
        return
    }
    val page = ImageIO.read(File(args[0])).toArgbImage()
    val outDir = File(args[1]).apply { mkdirs() }
    val choice = args[2]

    val box = RectI(89, 237, 983, 790)
    val lines = listOf(
        TextLine(RectI(89, 237, 983, 558), "STICKY RANGER"),
        TextLine(RectI(315, 529, 819, 790), "YELLOW!"),
    )
    val region = TextRegion(0, box, lines, "STICKY RANGER YELLOW!")
    val mask = requireNotNull(TextMaskBuilder().build(page, region)) { "no mask for the region" }
    println("mask ${mask.width}x${mask.height} marked=${mask.markedCount()}")

    val began = System.nanoTime()
    val filled: ArgbImage = when (choice) {
        "patch" -> ArgbImage(page.width, page.height, page.pixels.copyOf()).also {
            val painted = PatchFill(
                pixels = it.pixels,
                pageWidth = it.width,
                pageHeight = it.height,
                cropLeft = mask.left,
                cropTop = mask.top,
                cropWidth = mask.width,
                cropHeight = mask.height,
                mask = mask.data,
            ).fill()
            println("patch painted $painted px")
        }

        else -> {
            val filler = LamaFiller(File(choice).toPath(), premultiply = false, inputSide = 512)
            val result = filler.fill(page, mask)
            requireNotNull(result) { "filler returned nothing: ${filler.lastFailure}" }
        }
    }
    val millis = (System.nanoTime() - began) / 1_000_000

    ImageIO.write(page.toBufferedImage(), "png", File(outDir, "source.png"))
    val maskImage = java.awt.image.BufferedImage(mask.width, mask.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
    for (y in 0 until mask.height) {
        for (x in 0 until mask.width) {
            val on = mask.at(x, y)
            maskImage.setRGB(x, y, if (on) 0xFFFFFF else 0x000000)
        }
    }
    ImageIO.write(maskImage, "png", File(outDir, "mask.png"))
    java.io.File(outDir, "mask.txt").writeText("${mask.left} ${mask.top} ${mask.width} ${mask.height}")
    ImageIO.write(filled.toBufferedImage(), "png", File(outDir, "filled.png"))
    println("$choice: ${millis}ms -> ${outDir.absolutePath}/filled.png")
}
