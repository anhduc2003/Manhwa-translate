package com.manhwatranslate.demo

import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.InkGradient
import com.manhwatranslate.core.layout.LetteringMetrics
import com.manhwatranslate.core.layout.ShadowStyle
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.core.render.RenderPalette
import com.manhwatranslate.core.render.RenderStyle
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.runBlocking
import java.io.File
import javax.imageio.ImageIO

/**
 * Runs the full pipeline on a synthetic manhwa page and writes proof images to ./out.
 * This is how the pixel algorithms are verified without an Android device.
 */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val outputDir = File(args.firstOrNull() ?: "out").apply { mkdirs() }

    val measurer = AwtTextMeasurer()
    val page = SyntheticPage(measurer).render()
    ImageIO.write(page.image, "png", File(outputDir, "01-source.png"))

    val source = page.image.toArgbImage()
    val pipeline = TranslationPipeline(
        recognizer = GroundTruthRecognizer(page.texts),
        translationService = TranslationService(PhrasebookTranslator(Phrasebook.ENGLISH_TO_VIETNAMESE)),
        measurer = measurer,
        compositor = Java2DCompositor(measurer),
    )

    val options = PipelineOptions(
        script = SourceScript.AUTO,
        target = TranslationLanguage.VIETNAMESE,
        eraseMode = EraseMode.AUTO,
        render = RenderStyle(),
        maxTileHeight = 600,
    )

    val started = System.currentTimeMillis()
    val result = runBlocking {
        pipeline.process(source, options) { progress ->
            println("[${progress.stage}] ${(progress.fraction * 100).toInt()}% ${progress.message}")
        }
    }
    val elapsed = System.currentTimeMillis() - started

    ImageIO.write(result.image.toBufferedImage(), "png", File(outputDir, "02-translated.png"))
    ImageIO.write(result.cleanedImage.toBufferedImage(), "png", File(outputDir, "03-cleaned.png"))

    val bubble = RectI(70, 150, 520, 430)
    writePng(source, bubble, "04-bubble-before.png", outputDir)
    writePng(result.cleanedImage, bubble, "05-bubble-erased.png", outputDir)
    writePng(result.image, bubble, "06-bubble-after.png", outputDir)

    val sfx = RectI(560, 470, 940, 660)
    writePng(source, sfx, "07-sfx-before.png", outputDir)
    writePng(result.cleanedImage, sfx, "08-sfx-erased.png", outputDir)
    writePng(result.image, sfx, "09-sfx-after.png", outputDir)

    val title = RectI(440, 1040, 960, 1145)
    writePng(source, title, "10-title-before.png", outputDir)
    writePng(result.cleanedImage, title, "11-title-erased.png", outputDir)
    writePng(result.image, title, "12-title-after.png", outputDir)

    println()
    println("Vùng chữ: ${result.regions.size}")
    result.regions.forEach { region ->
        val translation = result.translations.firstOrNull { it.regionId == region.id }
        println("  #${region.id} ${region.box}  \"${region.text}\" -> \"${translation?.translatedText}\"")
    }
    println()

    println("Thời gian: ${elapsed}ms, pipeline báo ${result.elapsedMillis}ms")
    if (result.warnings.isNotEmpty()) {
        println("Cảnh báo:")
        result.warnings.forEach { println("  - $it") }
    }

    println()
    println("Mực còn sót trong từng khung chữ:")
    var beforeTotal = 0
    var afterTotal = 0
    for (region in result.regions) {
        val before = inkPixels(source, region.box)
        val after = inkPixels(result.cleanedImage, region.box)
        beforeTotal += before
        afterTotal += after
        val percent = if (before == 0) 0f else after * 100f / before
        val page = result.pagePixelsInMask[region.id] ?: 0
        println(
            "  #${region.id} ${region.box} mực ${before} -> ${after} (${"%.1f".format(percent)}%)" +
                "  giấy nền còn trong mặt nạ $page",
        )
    }
    println("Tổng mực trong khung chữ: $beforeTotal -> $afterTotal")
    val pageTotal = result.pagePixelsInMask.values.sum()
    println("Giấy nền bị mặt nạ phủ lên (đã trừ khỏi mặt nạ): $pageTotal px ở ${result.pagePixelsInMask.size} vùng")

    println()
    println("Chữ đã đặt vào bong bóng:")
    val layouts = pipeline.layoutsFor(result.cleanedImage, result.regions, result.translations, options)
    val stats = layouts.mapIndexed { index, layout ->
        val measured = LetteringMetrics.of(layout, measurer)
        val drawn = LetteringMetrics.outlineTouches(result.cleanedImage, layout, measurer)
        measured.copy(overflows = maxOf(measured.overflows, drawn))
    }
    var overflowTotal = 0
    var raggedTotal = 0f
    var sizeTotal = 0f
    var errorTotal = 0f
    var gradients = 0
    var styledTotal = 0
    var fallbackTotal = 0
    var standardTotal = 0
    val pageLetteringPx = result.regions.map { it.originalTextSizePx }.filter { it > 0f }.sorted()
        .let { if (it.isEmpty()) null else it[it.size / 2] }
    for ((index, stat) in stats.withIndex()) {
        val region = result.regions.getOrNull(index)
        overflowTotal += stat.overflows
        raggedTotal += stat.raggedness
        sizeTotal += stat.textSizePx
        println(
            "  #${region?.id ?: index} khung ${stat.box} dùng ${"%.0f".format(stat.usedShare * 100)}% " +
                "lòng ${"%.0f".format(stat.interiorShare * 100)}%, tràn ${stat.overflows}, " +
                "cỡ ${"%.1f".format(stat.textSizePx)}px, ${stat.lineCount} dòng, " +
                "lệch ${"%.2f".format(stat.raggedness)}",
        )
        if (region == null) continue
        val layout = layouts[index]
        val palette = RenderPalette.forBlock(
            result.cleanedImage,
            layout,
            options.render,
            if (region.lines.any { it.originalTextColorArgb != 0 }) 0 else region.originalTextColorArgb,
            region.lettering,
            region.originalTextSizePx,
        )
        // What the source had, what the palette decided to draw with it, and what actually landed
        // on the page — three different things, and only the middle one is a choice.
        val painted = LetteringMetrics.drawnInk(result.cleanedImage, result.image, layout, measurer)
        val sourceStops = region.lettering?.gradient?.stops?.map { it.argb }
            ?: listOfNotNull((region.lettering?.ink ?: region.originalTextColorArgb).takeIf { it != 0 })
        val chosenStops = palette.gradient?.stops?.map { it.argb } ?: listOfNotNull(palette.text.takeIf { it != 0 })
        val error = if (sourceStops.size == chosenStops.size) {
            sourceStops.zip(chosenStops).maxOf { (source, chosen) -> Colors.distance(source, chosen) }
        } else {
            val chosen = palette.gradient?.meanArgb ?: palette.text
            Colors.distance(sourceStops.firstOrNull() ?: 0, chosen)
        }
        errorTotal += error
        styledTotal++
        if (palette.gradient != null) gradients++
        if (palette.fellBackToAutoContrast) fallbackTotal++
        if (palette.usedStandardInk) standardTotal++
        println(
            "      màu ${stops(region.lettering?.gradient) ?: hex(sourceStops.firstOrNull() ?: 0)}" +
                " → ${stops(palette.gradient) ?: hex(palette.text)} lệch ${"%.0f".format(error)}, " +
                "viền ${if (palette.measuredOutline == 0) "—" else hex(palette.measuredOutline)} → ${hex(palette.stroke)}, " +
                "bóng ${shadowText(region.lettering?.shadow)}, vẽ ${hex(painted)}" +
                when {
                    palette.fellBackToAutoContrast -> ", phải đổi vì không đọc được"
                    palette.usedStandardInk -> ", dùng màu tiêu chuẩn"
                    else -> ""
                },
        )
    }
    val count = stats.size.coerceAtLeast(1)
    println(
        "Tổng: tràn $overflowTotal, lệch trung bình ${"%.3f".format(raggedTotal / count)}, " +
            "cỡ trung bình ${"%.1f".format(sizeTotal / count)}px",
    )
    println(
        "Màu: sai lệch trung bình ${"%.0f".format(errorTotal / styledTotal.coerceAtLeast(1))}, " +
            "$gradients/${styledTotal.coerceAtLeast(1)} khối có dốc màu, " +
            "$fallbackTotal khối phải đổi vì không đọc được, $standardTotal khối dùng màu tiêu chuẩn",
    )
    println()
    println("Kiểu chữ của từng mặt chữ gốc (em, và khoảng cách chữ app sẽ đặt):")
    reportFaceAdvances(measurer)

    println("Ảnh đã ghi vào ${outputDir.absolutePath}")
}

private fun shadowText(shadow: ShadowStyle?): String = if (shadow == null) {
    "—"
} else {
    "%+,.0fx%+,.0f mờ %.0f %s".format(shadow.offsetX, shadow.offsetY, shadow.spreadPx, hex(shadow.argb))
}

private fun stops(gradient: InkGradient?): String? =
    gradient?.stops?.joinToString("-") { hex(it.argb) }

private fun hex(argb: Int): String =
    if (argb == 0) "—" else "#%06X".format(argb and 0xFFFFFF)

private fun writePng(image: ArgbImage, rect: RectI, name: String, dir: File) {
    val crop = image.crop(rect)
    ImageIO.write(crop.toBufferedImage(), "png", File(dir, name))
}

private fun inkPixels(image: ArgbImage, rect: RectI): Int {
    val clamped = rect.clamped(image.width, image.height) ?: return 0
    val values = ArrayList<Float>()
    for (y in clamped.top until clamped.bottom) {
        for (x in clamped.left until clamped.right) {
            values.add(Colors.luminance(image.get(x, y)))
        }
    }
    if (values.isEmpty()) return 0
    values.sort()
    val background = values[values.size / 2]
    return values.count { kotlin.math.abs(it - background) > 60f }
}

/**
 * What each bundled face's own advance is, and what tracking the pipeline would apply to it.
 *
 * [FontTracking] aims every face at one advance so a page does not read tight in one face and
 * spaced out in the next; printing the raw number next to the correction is how that target is
 * kept honest instead of saturating the clamp on every face.
 */
private fun reportFaceAdvances(measurer: AwtTextMeasurer) {
    val probe = "Đừng động vào cô ấy"
    for (family in com.manhwatranslate.core.layout.FontFamilyKind.entries) {
        for (weight in listOf(
            com.manhwatranslate.core.layout.FontWeightLevel.REGULAR,
            com.manhwatranslate.core.layout.FontWeightLevel.BOLD,
            com.manhwatranslate.core.layout.FontWeightLevel.BLACK,
        )) {
            for (italic in listOf(false, true)) {
                val spec = com.manhwatranslate.core.layout.FontSpec(family, weight, italic, tracking = 0f)
                val asset = com.manhwatranslate.core.layout.ManhwaFonts.assetFor(family, weight, italic)
                    ?: continue
                val width = measurer.measureWidth(probe, 100f, spec)
                if (width <= 0f) continue
                val advance = width / probe.length / 100f
                val tracking = com.manhwatranslate.core.layout.FontTracking.em(measurer, spec)
                println(
                    "  %-10s %-8s %-7s advance=%.3fem tracking=%+.3fem".format(
                        family, weight, if (italic) "italic" else "upright", advance, tracking,
                    ),
                )
            }
        }
    }
}
