package com.manhwatranslate.demo

import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.erase.EraseOptions
import com.manhwatranslate.core.erase.MiganBackgroundFiller
import com.manhwatranslate.core.erase.TextEraser
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.erase.TextMaskBuilder
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextRegion
import java.io.File
import javax.imageio.ImageIO

/**
 * Measures the erase stage instead of assuming it: every region of the synthetic pages is cleaned
 * four ways (SOLID, DIFFUSION, the neural MODEL, and AUTO's own choice) and each result is scored
 * against the same page drawn without lettering.
 *
 * The second page holds the two cases the first one cannot test — a tinted bubble with paper grain
 * and lettering sitting directly on hatched artwork — which is where a flat surface fill has to
 * lose if the model is worth its cost.
 *
 * Run with `./gradlew :demo:migan`.
 */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val outputDir = File(args.firstOrNull() ?: "out/erase").apply { mkdirs() }
    // The graph is no longer in the repository: fetch it from the models-v1 release once.
    val modelPath = File(System.getProperty("migan") ?: "models/migan-core-fp16.onnx")

    DesktopInpaintModel(modelPath.toPath()).use { model ->
        println("MI-GAN window ${model.inputWidth}x${model.inputHeight}, graph load ${model.loadMillis}ms")
        val measurer = AwtTextMeasurer()
        val plain = SyntheticPage(measurer)
        measure(
            label = "plain page",
            page = plain.render().image.toArgbImage(),
            truth = plain.render(withText = false).image.toArgbImage(),
            regions = plain.render().texts,
            filler = { MiganBackgroundFiller(model) },
            outputDir = File(outputDir, "plain"),
        )
        val painted = SyntheticPage(measurer)
        measure(
            label = "painted page (tint + grain, lettering over hatched art)",
            page = painted.render(painted = true).image.toArgbImage(),
            truth = painted.render(withText = false, painted = true).image.toArgbImage(),
            regions = painted.render(painted = true).texts,
            filler = { MiganBackgroundFiller(model) },
            outputDir = File(outputDir, "painted"),
        )
    }
    println()
    println("Ảnh đã ghi vào ${outputDir.absolutePath}")
}

private fun measure(
    label: String,
    page: ArgbImage,
    truth: ArgbImage,
    regions: List<SyntheticPage.GroundTruthText>,
    filler: () -> MiganBackgroundFiller,
    outputDir: File,
) {
    outputDir.mkdirs()
    ImageIO.write(page.toBufferedImage(), "png", File(outputDir, "00-source.png"))
    ImageIO.write(truth.toBufferedImage(), "png", File(outputDir, "01-background-truth.png"))
    val textRegions = regions.mapIndexed { index, drawn ->
        TextRegion(id = index, box = drawn.box, lines = drawn.lines, text = drawn.text)
    }
    val builder = TextMaskBuilder()
    val masks = textRegions.map { builder.build(page, it) }
    for ((index, mask) in masks.withIndex()) {
        if (mask == null) continue
        ImageIO.write(maskOverlay(page, mask).toBufferedImage(), "png", File(outputDir, "02-mask-$index.png"))
        ImageIO.write(maskImage(mask).toBufferedImage(), "png", File(outputDir, "03-maskmap-$index.png"))
        ImageIO.write(PageMetrics.artworkMap(page, truth, mask).toBufferedImage(), "png", File(outputDir, "04-art-$index.png"))
    }
    println()
    println("==== $label: ${textRegions.size} regions, ${page.width}x${page.height}")
    println("   mask quality vs the unlettered page: recall = lettering covered, art = artwork swallowed, missed = lettering not masked")
    for ((index, mask) in masks.withIndex()) {
        if (mask == null) { println("   #$index no mask"); continue }
        val truthBox = PageMetrics.letteringBounds(page, truth, textRegions[index].box)
        val split = PageMetrics.missedLetteringSplit(page, truth, mask, textRegions[index].box)
        println(
            "   #%-2d %-26s true ink %-22s recall %5.1f%%   art %5d   missed %5d   marked %6d".format(
                index,
                textRegions[index].box.toString(),
                truthBox?.toString() ?: "none",
                PageMetrics.glyphRecall(page, truth, mask) * 100f,
                PageMetrics.maskedArtwork(page, truth, mask),
                PageMetrics.missedLettering(page, truth, mask),
                mask.markedCount(),
            ),
        )
        println("       missed inside box ${split.first}, outside box ${split.second}")
    }

    val modes = listOf(EraseMode.SOLID, EraseMode.DIFFUSION, EraseMode.MODEL, EraseMode.AUTO)
    for (mode in modes) {
        val working = page.copy()
        val started = System.nanoTime()
        var fallbacks = 0
        val chosen = ArrayList<String>(textRegions.size)
        val perRegion = LongArray(textRegions.size)
        val eraser = TextEraser(
            EraseOptions(mode = mode),
            filler = if (mode == EraseMode.MODEL || mode == EraseMode.AUTO) filler() else null,
        )
        val reasoning = ArrayList<String>(textRegions.size)
        for ((index, region) in textRegions.withIndex()) {
            val mask = masks[index] ?: continue
            val regionStarted = System.nanoTime()
            val stats = eraser.erase(working, mask)
            stats.choice?.let { reasoning += "#${region.id} $it" }
            perRegion[index] = (System.nanoTime() - regionStarted) / 1_000_000
            if (stats.fellBack) fallbacks++
            chosen += "#${region.id} ${stats.mode}${if (stats.modelTiles > 0) "(${stats.modelTiles}t)" else ""}"
        }
        val elapsed = (System.nanoTime() - started) / 1_000_000
        println()
        println(
            "-- $mode: erase stage ${elapsed}ms, fallbacks $fallbacks, " +
                "model ${eraser.modelMillis}ms in ${eraser.budgetSkips} skipped regions",
        )
        println("   ${chosen.joinToString("  ")}")
        for (line in reasoning) println("   why $line")
        println("   box  region                     ink before -> after  left%   residue  drift  grain   peak  invented   ms")
        var totalBefore = 0
        var totalAfter = 0
        for ((index, region) in textRegions.withIndex()) {
            val mask = masks[index] ?: continue
            val before = PageMetrics.inkPixels(page, region.box)
            val after = PageMetrics.inkPixels(working, region.box)
            totalBefore += before
            totalAfter += after
            val ratio = if (before == 0) 0f else after * 100f / before
            println(
                "   #%-2d %-26s %6d -> %6d  %5.1f%%  %6.2f%%  %6.2f  %6.2f  %5.1f  %7.2f  %4d".format(
                    region.id,
                    region.box.toString(),
                    before,
                    after,
                    ratio,
                    PageMetrics.inkAxisResidue(working, mask) * 100f,
                    PageMetrics.smoothColourDrift(working, truth, mask),
                    PageMetrics.grainRatio(working, truth, mask),
                    PageMetrics.peakColourDrift(working, truth, mask),
                    PageMetrics.addedStructure(working, truth, mask),
                    perRegion[index],
                ),
            )
        }
        println("   total ink $totalBefore -> $totalAfter")
        ImageIO.write(working.toBufferedImage(), "png", File(outputDir, "${mode.name.lowercase()}-page.png"))
        for ((index, mask) in masks.withIndex()) {
            if (mask == null) continue
            val crop = RectI(mask.left, mask.top, mask.right, mask.bottom)
            ImageIO.write(working.crop(crop).toBufferedImage(), "png", File(outputDir, "${mode.name.lowercase()}-box$index.png"))
            ImageIO.write(truth.crop(crop).toBufferedImage(), "png", File(outputDir, "truth-box$index.png"))
        }
    }
}

/** The mask on its own, white where lettering is, for measuring coverage. */
internal fun maskImage(mask: TextMask): ArgbImage {
    val out = ArgbImage(mask.width, mask.height, IntArray(mask.width * mask.height))
    for (index in 0 until mask.width * mask.height) {
        out.pixels[index] = if (mask.data[index].toInt() != 0) Colors.opaque(255, 255, 255) else Colors.opaque(0, 0, 0)
    }
    return out
}

/** The mask painted over the page, so a glyph-accurate mask can be looked at rather than argued about. */
internal fun maskOverlay(image: ArgbImage, mask: TextMask, alpha: Float = 0.55f): ArgbImage {
    val out = image.crop(RectI(mask.left, mask.top, mask.right, mask.bottom))
    for (y in 0 until mask.height) {
        for (x in 0 until mask.width) {
            if (mask.data[y * mask.width + x].toInt() == 0) continue
            val pixel = out.get(x, y)
            out.set(
                x,
                y,
                Colors.opaque(
                    (Colors.red(pixel) * (1 - alpha) + 255 * alpha).toInt(),
                    (Colors.green(pixel) * (1 - alpha)).toInt(),
                    (Colors.blue(pixel) * (1 - alpha)).toInt(),
                ),
            )
        }
    }
    return out
}
