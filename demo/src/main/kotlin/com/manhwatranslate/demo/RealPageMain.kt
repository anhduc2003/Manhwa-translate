package com.manhwatranslate.demo

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.erase.MiganBackgroundFiller
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.core.render.RenderStyle
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.SfxSensitivity
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import javax.imageio.ImageIO

/**
 * Runs the real pipeline over a real manhwa page.
 *
 * With two arguments the page is read the way the app reads it: the bundled DBNet detector and
 * PP-OCR recogniser run through the desktop ONNX Runtime, so nothing about the text boxes is
 * hand-written. With a third argument the boxes come from that JSON file instead, which is what
 * pins the OCR when a page has to be measured against a fixed reading.
 *
 * `-Ptruth=<hand ocr.json>` scores whichever reading ran against hand-drawn boxes: detection
 * recall, and how close the recognised text is to the annotation.
 *
 * Run with `./gradlew :demo:realPage -Pargs="page.jpg out/dir"` (automatic) or
 * `-Pargs="page.jpg ocr.json out/dir"` (pinned), plus `-Ptranslations=pairs.json`.
 */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    if (args.size < 2) {
        println("usage: realpage <image> [ocr.json] <outDir>")
        println("  without ocr.json the bundled detector and recogniser read the page on this JVM")
        return
    }
    val imageFile = File(args[0])
    val pinnedOcrFile = if (args.size >= 3) File(args[1]) else null
    val outDir = File(args.last()).apply { mkdirs() }
    val truthFile = System.getProperty("truth")?.let(::File) ?: pinnedOcrFile

    val source = ImageIO.read(imageFile).toArgbImage()
    val truth = truthFile?.let { readDocument(it) }
    val ocr = if (pinnedOcrFile == null) openBundledOcr() else null

    println("=== ${imageFile.name} ${source.width}x${source.height} ===")
    val recognizer: TileRecognizer
    if (ocr != null) {
        val started = System.currentTimeMillis()
        val lines = ocr.read(source, SourceScript.LATIN)
        val readMillis = System.currentTimeMillis() - started
        println("Máy đọc chữ: tiny_det + small_rec trên ONNX Runtime, nạp ${ocr.loadMillis}ms, đọc ${readMillis}ms")
        println("Dòng chữ đọc được: ${lines.size}")
        writeAutoOcr(File(outDir, "${imageFile.nameWithoutExtension}-ocr-auto.json"), source, lines)
        if (truth != null) reportRecall(truth, lines)
        if (System.getProperty("regiondebug") != null) {
            val grouped = com.manhwatranslate.core.scan.RegionGrouper.group(source, lines)
            val split = com.manhwatranslate.core.scan.RegionSplitter.split(source, grouped)
            println("Gộp dòng: ${lines.size} -> ${grouped.size} vùng, tách lại: ${split.size}")
            grouped.forEach { println("  gộp ${it.box} lines=${it.lines.size}") }
            split.forEach { println("  tách ${it.box} lines=${it.lines.size}") }
        }
        recognizer = ocr
    } else {
        val document = readDocument(pinnedOcrFile!!)
        val regions = groupLines(document.boxes, source.width)
        println("Dòng OCR (tay): ${document.boxes.size}, vùng chữ: ${regions.size}")
        recognizer = FixedRegions(regions)
    }

    val measurer = AwtTextMeasurer()
    // -Pfillmodel=1 runs the erase stage with the on-device neural filler the app ships, which is
    // the path a phone takes and the only one that can rebuild the artwork under the lettering.
    val filler: com.manhwatranslate.core.erase.BackgroundFiller? =
        if (System.getProperty("lamamodel") != null) {
            val path = java.io.File(System.getProperty("lamamodel")).toPath()
            val aot = path.fileName.toString().contains("aot")
            val model = LamaFiller(path, premultiply = aot, inputSide = System.getProperty("modelside")?.toInt() ?: 512)
            println("Model vá nền: ${if (aot) "AOT manga" else "LaMa manga"}, nạp ${model.loadMillis}ms")
            model
        } else if (System.getProperty("fillmodel") != null) {
            val model = DesktopInpaintModel(File(System.getProperty("migan") ?: "models/migan-core-fp16.onnx").toPath())
            println("Model vá nền: MI-GAN ${model.inputWidth}x${model.inputHeight}, nạp ${model.loadMillis}ms")
            MiganBackgroundFiller(model)
        } else {
            null
        }
    val pipeline = TranslationPipeline(
        recognizer = recognizer,
        translationService = TranslationService(
            System.getProperty("translations")?.let { FileTranslator(File(it)) } ?: PseudoTranslator(),
        ),
        measurer = measurer,
        compositor = Java2DCompositor(measurer),
        backgroundFiller = filler,
    )
    val forcedEraseMode = System.getProperty("erase.mode")
        ?.let { name -> com.manhwatranslate.core.erase.EraseMode.entries.firstOrNull { it.name.equals(name, true) } }
    val comicMode = when (System.getProperty("comicmode")?.lowercase()) {
        "manga" -> com.manhwatranslate.core.model.ComicMode.MANGA
        "manhwa" -> com.manhwatranslate.core.model.ComicMode.MANHWA
        else -> com.manhwatranslate.core.model.ComicMode.MANHWA
    }
    val comicPreference = when (System.getProperty("comicauto")) {
        "1", "true" -> com.manhwatranslate.core.model.ComicModePreference.AUTO
        null -> null
        else -> if (comicMode == com.manhwatranslate.core.model.ComicMode.MANGA) {
            com.manhwatranslate.core.model.ComicModePreference.MANGA
        } else {
            com.manhwatranslate.core.model.ComicModePreference.MANHWA
        }
    }
    val options = PipelineOptions(
        eraseMode = forcedEraseMode ?: com.manhwatranslate.core.erase.EraseMode.AUTO,
        target = TranslationLanguage.VIETNAMESE,
        comicMode = comicMode,
        comicModePreference = comicPreference,
        script = if (comicMode == com.manhwatranslate.core.model.ComicMode.MANGA) {
            com.manhwatranslate.core.model.SourceScript.JAPANESE
        } else {
            com.manhwatranslate.core.model.SourceScript.AUTO
        },
        // `-Pfont=condensed` sets every block in the shout/title face, which is how a reader picks
        // it in the settings; it is also the face whose glyph coverage a real page exposed.
        render = RenderStyle(fontMode = fontMode(System.getProperty("fontmode"))),
        boxExpansion = 1.15f,
        maxTileHeight = 1800,
        sfxSensitivity = SFX_LEVEL,
    )
    val started = System.currentTimeMillis()
    val result = runBlocking { pipeline.process(source, options) { } }
    val elapsed = System.currentTimeMillis() - started

    val prefix = imageFile.nameWithoutExtension
    ImageIO.write(result.image.toBufferedImage(), "png", File(outDir, "$prefix-translated.png"))
    ImageIO.write(source.toBufferedImage(), "png", File(outDir, "$prefix-source.png"))
    ImageIO.write(result.cleanedImage.toBufferedImage(), "png", File(outDir, "$prefix-erased.png"))

    val stats = result.regions.mapNotNull { region ->
        val box = region.box.expanded(-1).clamped(source.width, source.height) ?: return@mapNotNull null
        val before = luminanceStd(source, box)
        val after = luminanceStd(result.cleanedImage, box)
        before to after
    }
    val medianBefore = stats.map { it.first }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
    val medianAfter = stats.map { it.second }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
    val collapsed = stats.count { it.second < it.first * 0.5f }
    val outside = changedOutside(source, result.cleanedImage, result.regions)
    val inkPerRegion = result.regions.map { region ->
        val box = region.box.clamped(source.width, source.height) ?: return@map 0 to 0
        inkPixels(source, box) to inkPixels(result.cleanedImage, box)
    }
    val inkBefore = inkPerRegion.sumOf { it.first }
    val inkAfter = inkPerRegion.sumOf { it.second }
    println("Vùng xử lý: ${result.regions.size}, bỏ qua SFX: ${result.skipped.size}")
    println("Độ lệch chuẩn trong khung chữ: trước ${"%.1f".format(medianBefore)} -> sau ${"%.1f".format(medianAfter)}")
    println("Số vùng có nền phẳng hơn 50% sau khi xoá: $collapsed/${stats.size}")
    println("Pixel bị đổi ngoài mọi khung chữ: $outside")
    println("Mực chữ trong các khung (pixel lệch nền > 60): $inkBefore -> $inkAfter")
    println("Số pixel mực còn sót trên mỗi khung, cao nhất: " +
        inkPerRegion.maxByOrNull { it.second }?.let { "trước ${it.first} -> sau ${it.second}" })

    val translations = result.translations.associateBy { it.regionId }
    val overflows = result.regions.count { region ->
        val translation = translations[region.id] ?: return@count false
        val layout = pipeline.layoutFor(region, translation.translatedText, options)
        val widest = layout.lines.maxOfOrNull { measurer.measureWidth(it, layout.textSizePx, layout.font) } ?: 0f
        val stroke = layout.textSizePx * options.render.strokeWidthFactor * 2f
        widest + stroke > layout.box.width || layout.blockHeightPx > layout.box.height
    }
    println("Vùng có chữ tràn khỏi khung: $overflows/${result.regions.size}")
    reportFaceSubstitutions(result.regions, translations)
    val fonts = result.regions.groupingBy { region -> describeFont(region.font) }.eachCount()
    println("Phông chữ đã chọn: " + fonts.entries.sortedByDescending { it.value }.joinToString { "${it.key} x${it.value}" })
    result.regions.forEach { region ->
        val translation = translations[region.id]
        val size = translation?.let {
            "%.1fpx".format(pipeline.layoutFor(region, it.translatedText, options).textSizePx)
        } ?: "-"
        println("  ${region.box} ${describeFont(region.font)} size=$size \"${region.text.take(30)}\"")
        println(typographyLine(region, com.manhwatranslate.core.erase.TextMaskBuilder().build(source, region)))
    }
    println("Thời gian: ${elapsed}ms")
    println()

    reportLettering(source, result.cleanedImage, result.image, result.regions, translations, pipeline, options)
    val pagePixels = result.pagePixelsInMask
    println("Giấy nền còn trong mặt nạ: ${pagePixels.values.sum()} px ở ${pagePixels.size} vùng")

    if (System.getProperty("regiondebug") != null) {
        println("Tất cả vùng:")
        result.regions.forEach { region ->
            println("  ${region.box} lines=${region.lines.size} \"${region.text.take(40)}\"")
        }
    }
    println("Vùng chưa phẳng hẳn:")
    stats.forEachIndexed { index, (before, after) ->
        if (after >= before * 0.5f) {
            val region = result.regions.getOrNull(index)
            println("  #$index std ${"%.1f".format(before)} -> ${"%.1f".format(after)} box=${region?.box} \"${region?.text?.take(50)}\"" )
        }
    }
    if (result.skipped.isNotEmpty()) {
        println("Vùng bị bỏ qua:")
        result.skipped.take(12).forEach { region ->
            val analysis = com.manhwatranslate.core.scan.SfxFilter.analyze(source, region, source.width, SFX_LEVEL)
            println("  ${region.box} \"${region.text.take(40)}\" score=${analysis.score} ${analysis.reasons.joinToString("; ")}")
        }
    }
    if (result.warnings.isNotEmpty()) {
        println("Cảnh báo: ${result.warnings.take(3)}")
    }
    println("Ảnh: ${outDir.absolutePath}/$prefix-*.png")
    println()
}

private val SFX_LEVEL = SfxSensitivity.MEDIUM

private fun fontMode(name: String?): com.manhwatranslate.core.layout.FontMode = when (name?.lowercase()) {
    "sans" -> com.manhwatranslate.core.layout.FontMode.SANS
    "serif" -> com.manhwatranslate.core.layout.FontMode.SERIF
    "condensed" -> com.manhwatranslate.core.layout.FontMode.CONDENSED
    "monospace" -> com.manhwatranslate.core.layout.FontMode.MONOSPACE
    else -> com.manhwatranslate.core.layout.FontMode.AUTO
}

private fun openBundledOcr(): DesktopPaddleOcr? {
    val onnx = File("app/src/main/assets/onnx")
    val det = File(onnx, "tiny_det.onnx")
    val dict = File(onnx, "small_rec_dict.json")
    // The recognizer is fetched by the app rather than shipped, so a checkout keeps its copy in
    // `models/`, which is gitignored; the release named in ModelRelease.kt holds the same bytes.
    val rec = listOf(File(onnx, "small_rec.onnx"), File("models/small_rec.onnx")).firstOrNull { it.isFile }
    if (!det.isFile || rec == null || !dict.isFile) {
        println(
            "! thiếu mô hình: cần ${onnx.path}/tiny_det.onnx, small_rec_dict.json và small_rec.onnx " +
                "(tải small_rec.onnx từ release models-v2 vào models/)",
        )
        return null
    }
    return DesktopPaddleOcr(det.toPath(), rec.toPath(), dict.toPath())
}

@Serializable
private data class OcrBox(
    val x0: Int,
    val y0: Int,
    val x1: Int,
    val y1: Int,
    val text: String,
    val score: Float = 0f,
    val angle: Float = 0f,
)

@Serializable
private data class OcrDocument(
    val width: Int,
    val height: Int,
    val boxes: List<OcrBox>,
)

private fun readDocument(file: File): OcrDocument =
    Json { ignoreUnknownKeys = true }.decodeFromString(OcrDocument.serializer(), file.readText())

/** The reading the bundled models produced, in the same shape as a hand annotation. */
private fun writeAutoOcr(file: File, source: ArgbImage, lines: List<TextRegion>) {
    val document = OcrDocument(
        width = source.width,
        height = source.height,
        boxes = lines.map { line ->
            OcrBox(line.box.left, line.box.top, line.box.right, line.box.bottom, line.text, line.confidence ?: 0f)
        },
    )
    file.writeText(Json { prettyPrint = true }.encodeToString(OcrDocument.serializer(), document))
}

/**
 * Scores the reading against hand-drawn boxes: how many annotated lines a box was found for, and
 * how close the recognised text is to the annotation.
 */
private fun reportRecall(truth: OcrDocument, read: List<TextRegion>) {
    val found = read.map { it.box }
    var hit = 0
    var close = 0
    val misses = ArrayList<String>()
    val similarities = ArrayList<Float>()
    for (box in truth.boxes) {
        val truthBox = RectI(box.x0, box.y0, box.x1, box.y1)
        val best = found.maxByOrNull { it.iou(truthBox) }
        val bestIou = best?.iou(truthBox) ?: 0f
        val covered = found.maxOfOrNull { it.coverageBy(truthBox) } ?: 0f
        if (bestIou >= 0.5f) {
            hit++
            val text = read[found.indexOf(best)].text
            similarities += similarity(text, box.text)
        }
        if (bestIou >= 0.5f || covered >= 0.8f) close++
        if (bestIou < 0.5f && covered < 0.8f) {
            misses += "  bỏ sót: [${box.x0},${box.y0},${box.x1},${box.y1}] iou=${"%.2f".format(bestIou)} " +
                "che=${"%.2f".format(covered)} \"${box.text.take(28)}\""
        }
    }
    val extra = read.count { line ->
        truth.boxes.none { box ->
            val truthBox = RectI(box.x0, box.y0, box.x1, box.y1)
            line.box.iou(truthBox) >= 0.3f || line.box.coverageBy(truthBox) >= 0.5f
        }
    }
    val median = similarities.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
    println("Đối chiếu khung tay: iou>=0.5 $hit/${truth.boxes.size}, phủ>=0.8 " +
        "$close/${truth.boxes.size}, đọc thêm ngoài bản tay: $extra/${read.size}")
    println("Độ giống chữ đã đọc (median, so với bản tay): ${"%.2f".format(median)}")
    misses.forEach(::println)
}

private fun similarity(read: String, truth: String): Float {
    val a = read.uppercase().filter { it.isLetterOrDigit() }
    val b = truth.uppercase().filter { it.isLetterOrDigit() }
    if (a.isEmpty() && b.isEmpty()) return 1f
    val longest = maxOf(a.length, b.length)
    return 1f - editDistance(a, b).toFloat() / longest.toFloat()
}

private fun editDistance(a: String, b: String): Int {
    var previous = IntArray(b.length + 1) { it }
    var current = IntArray(b.length + 1)
    for (i in 1..a.length) {
        current[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
        }
        val swap = previous
        previous = current
        current = swap
    }
    return previous[b.length]
}

/**
 * Characters the translation asked for and the face it was set in cannot draw. This is the gap a
 * real page exposed: an ellipsis in a shout line, set in the display face, drew a blank box. The
 * pipeline now settles the text on what the face can draw before it is measured; this prints what
 * it had to change, so a page that needs a face patched says so instead of failing quietly.
 */
private fun reportFaceSubstitutions(
    regions: List<TextRegion>,
    translations: Map<Int, com.manhwatranslate.core.model.RegionTranslation>,
) {
    val coverage = com.manhwatranslate.core.layout.FaceCoverage.Bundled
    val changed = ArrayList<String>()
    var count = 0
    for (region in regions) {
        val text = translations[region.id]?.translatedText ?: continue
        val face = com.manhwatranslate.core.layout.ManhwaFonts
            .assetFor(region.font.family, region.font.weight, region.font.italic) ?: continue
        val missing = text.filter { !it.isWhitespace() && !coverage.covers(face, it.code) }
        if (missing.isEmpty()) continue
        count += missing.length
        val fitted = coverage.fit(face, text)
        changed += "  ${face.substringAfterLast('/')}: " +
            missing.toList().distinct().joinToString(" ") { "U+%04X".format(it.code) } +
            " trong \"${text.take(40)}\" -> \"${fitted.take(40)}\""
    }
    println("Ký tự phải đổi vì phông không có: $count")
    changed.forEach(::println)
    println()
}

/**
 * What the renderer decided to draw for each block, against what the source lettering actually was:
 * its ink, its outline, its gradient, its drop shadow, and the container it was fitted into.
 *
 * The drawn values are read from [RenderPalette] and the same arithmetic the compositor uses, so
 * this is the drawing decision rather than an estimate of it; the ink colour drift is measured on
 * the pixels, so a decision that did not reach the page shows up as a number.
 */
private fun reportLettering(
    source: ArgbImage,
    cleaned: ArgbImage,
    rendered: ArgbImage,
    regions: List<TextRegion>,
    translations: Map<Int, com.manhwatranslate.core.model.RegionTranslation>,
    pipeline: TranslationPipeline,
    options: PipelineOptions,
) {
    if (regions.isEmpty()) return
    val pageLettering = regions.map { it.originalTextSizePx }.filter { it > 0f }.sorted()
        .getOrNull(regions.size / 2)
    var shadowRegions = 0
    var shadowOffsetError = 0f
    var shadowScaledError = 0f
    var outlineRegions = 0
    var outlineKept = 0
    var gradientRegions = 0
    var gradientKept = 0
    var inkKept = 0
    var fellBack = 0
    var containerFound = 0
    var driftSum = 0f
    var driftMax = 0f
    val rows = ArrayList<String>()
    for (region in regions) {
        val style = region.lettering ?: continue
        val text = translations[region.id]?.translatedText ?: region.text
        if (text.isBlank()) continue
        val layout = pipeline.layoutFor(region, text, options, cleaned, pageLettering)
        val palette = com.manhwatranslate.core.render.RenderPalette.forBlock(
            cleaned, layout, options.render, region.originalTextColorArgb, style,
        )
        val drawnSize = layout.textSizePx
        val sourceSize = region.originalTextSizePx.takeIf { it > 0f } ?: drawnSize
        val ratio = drawnSize / sourceSize
        val strokeFactor = if (region.strokeWidthFactor > 0f) region.strokeWidthFactor else options.render.strokeWidthFactor
        val outlineWidth = drawnSize * strokeFactor * palette.strokeScale * 2f
        val container = com.manhwatranslate.core.layout.BubbleLayoutAnalyzer
            .interior(cleaned, region.uprightBox(), region.uprightBox().expanded(1), region.rotationDegrees)
        if (container.foundOutline) containerFound++
        if (palette.fellBackToAutoContrast) fellBack++

        val sourceInk = style.gradient?.meanArgb ?: style.ink
        if (sourceInk != 0 && Colors.distance(palette.text, sourceInk) < 40f) inkKept++
        val shadow = style.shadow
        if (shadow != null) {
            shadowRegions++
            val reach = kotlin.math.hypot(shadow.offsetX.toDouble(), shadow.offsetY.toDouble()).toFloat()
            shadowOffsetError += reach
            shadowScaledError += kotlin.math.abs(reach * ratio - reach)
        }
        if (style.outline != 0) {
            outlineRegions++
            if (Colors.distance(palette.stroke, style.outline) < 40f) outlineKept++
        }
        val sourceGradient = style.gradient
        if (sourceGradient != null) {
            gradientRegions++
            val drawn = palette.gradient
            if (drawn != null && drawn.stops.size == sourceGradient.stops.size &&
                drawn.stops.indices.all { Colors.distance(drawn.stops[it].argb, sourceGradient.stops[it].argb) < 24f }
            ) {
                gradientKept++
            }
        }
        val drift = Colors.distance(meanInk(rendered, region.box), meanInk(source, region.box))
        driftSum += drift
        driftMax = maxOf(driftMax, drift)
        rows += "  #${region.id} ${describeFont(region.font)} " +
            "size ${"%.1f".format(sourceSize)}->${"%.1f".format(drawnSize)}px (x${"%.2f".format(ratio)}) " +
            "khung ${layout.box.width}x${layout.box.height} " +
            "mực ${hex(sourceInk)}->${hex(palette.text)} " +
            "viền ${hex(style.outline)}->${hex(palette.stroke)} dày ${"%.1f".format(outlineWidth)}px " +
            "bóng ${shadowText(shadow)} " +
            "chuyển sắc ${gradientText(style.gradient)}->${gradientText(palette.gradient)} " +
            "lệch mực ${"%.0f".format(drift)} " +
            "vùng=${if (container.foundOutline) "bong bóng" else "khung nới"}"
    }
    val counted = rows.size.coerceAtLeast(1)
    println("Chữ đã vẽ giữ được nét nguồn:")
    println("  mực: $inkKept/$counted vùng giữ đúng màu mực, lệch màu trung bình ${"%.0f".format(driftSum / counted)} " +
        "(cao nhất ${"%.0f".format(driftMax)})")
    println("  viền chữ: $outlineKept/$outlineRegions vùng giữ đúng màu viền")
    println("  chuyển sắc: $gradientKept/$gradientRegions vùng giữ đúng điểm dừng")
    println("  bóng đổ: $shadowRegions vùng có bóng nguồn, dịch chuyển trung bình " +
        "${"%.1f".format(if (shadowRegions == 0) 0f else shadowOffsetError / shadowRegions)}px, " +
        "sai do không co theo cỡ chữ ${"%.1f".format(shadowScaledError)}px")
    println("  màu mực bị đổi vì tương phản: $fellBack/$counted vùng")
    println("  khung bong bóng tìm được: $containerFound/${regions.size}")
    rows.take(20).forEach(::println)
    println()
}

/** Mean colour of the pixels in [box] that are not the paper, so two letterings compare like for like. */
private fun meanInk(image: ArgbImage, box: RectI): Int {
    val clamped = box.clamped(image.width, image.height) ?: return 0
    val values = ArrayList<Int>(clamped.width * clamped.height)
    for (y in clamped.top until clamped.bottom) {
        for (x in clamped.left until clamped.right) values.add(image.get(x, y))
    }
    if (values.isEmpty()) return 0
    val sorted = values.map { Colors.luminance(it) }.sorted()
    val paper = sorted[sorted.size / 2]
    var r = 0L
    var g = 0L
    var b = 0L
    var count = 0
    for (pixel in values) {
        if (kotlin.math.abs(Colors.luminance(pixel) - paper) <= 60f) continue
        r += Colors.red(pixel)
        g += Colors.green(pixel)
        b += Colors.blue(pixel)
        count++
    }
    if (count == 0) return 0
    return Colors.opaque((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
}

private fun gradientText(gradient: com.manhwatranslate.core.layout.InkGradient?): String =
    if (gradient == null) "-" else gradient.stops.joinToString("/") { "${hex(it.argb)}@${"%.2f".format(it.position)}" }

private fun shadowText(shadow: com.manhwatranslate.core.layout.ShadowStyle?): String =
    if (shadow == null) "-" else "(${"%.1f".format(shadow.offsetX)},${"%.1f".format(shadow.offsetY)})" +
        " r=${"%.1f".format(shadow.spreadPx)} ${hex(shadow.argb)}"

private fun hex(argb: Int): String =
    if (argb == 0) "-" else "#%06X".format(argb and 0xFFFFFF)

/** Pixels that stand out from the box's own background, so letters count on light and dark bubbles alike. */
private fun inkPixels(image: ArgbImage, box: RectI): Int {
    val values = ArrayList<Float>()
    for (y in box.top until box.bottom) {
        for (x in box.left until box.right) values.add(Colors.luminance(image.get(x, y)))
    }
    if (values.isEmpty()) return 0
    values.sort()
    val background = values[values.size / 2]
    return values.count { kotlin.math.abs(it - background) > 60f }
}

private fun luminanceStd(image: ArgbImage, box: RectI): Float {
    var sum = 0.0
    var sumSquares = 0.0
    var count = 0
    for (y in box.top until box.bottom) {
        for (x in box.left until box.right) {
            val value = Colors.luminance(image.get(x, y)).toDouble()
            sum += value
            sumSquares += value * value
            count++
        }
    }
    if (count == 0) return 0f
    val mean = sum / count
    val variance = sumSquares / count - mean * mean
    return if (variance <= 0.0) 0f else kotlin.math.sqrt(variance).toFloat()
}

/** Pixels the erase stage touched that are not inside any detected text box. */
private fun changedOutside(source: ArgbImage, cleaned: ArgbImage, regions: List<TextRegion>): Long {
    val mask = Array(regions.size) { regions[it].box.expanded(3) }
    var changed = 0L
    for (y in 0 until source.height step 2) {
        for (x in 0 until source.width step 2) {
            if (mask.any { it.contains(x, y) }) continue
            if (Colors.distance(source.get(x, y), cleaned.get(x, y)) > 18f) changed++
        }
    }
    return changed
}

private fun groupLines(boxes: List<OcrBox>, pageWidth: Int): List<TextRegion> =
    boxes.filter { it.text.isNotBlank() }
        .sortedWith(compareBy({ it.y0 }, { it.x0 }))
        .mapIndexed { index, box ->
            val rect = RectI(box.x0, box.y0, box.x1, box.y1)
            val script = when {
                box.text.any { it in '\u3040'..'\u30FF' || it in '\u3400'..'\u9FFF' } ->
                    SourceScript.JAPANESE
                box.text.any { it in '\uAC00'..'\uD7A3' } -> SourceScript.KOREAN
                else -> SourceScript.LATIN
            }
            TextRegion(
                id = index,
                box = rect,
                lines = listOf(TextLine(rect, box.text)),
                text = box.text,
                script = script,
                rotationDegrees = box.angle,
                uprightWidthPx = if (box.angle != 0f) rect.width else 0,
                uprightHeightPx = if (box.angle != 0f) rect.height else 0,
            )
        }


/** Hands the pipeline the pre-computed regions for each tile, like an OCR would. */
private class FixedRegions(private val regions: List<TextRegion>) : TileRecognizer {
    override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
        kotlinx.coroutines.delay(1)
        return regions.filter { tile.rect.contains(it.box.centerX, it.box.centerY) }
    }
}

/**
 * Translations read from a JSON file of [source text fragment, translation] pairs, so a real page
 * is laid out with real Vietnamese. A text with no matching fragment is returned unchanged.
 */
private class FileTranslator(file: File) : TranslationProvider {
    private val pairs = Json.decodeFromString<List<List<String>>>(file.readText())
    override val id: String = "file"
    override val displayName: String = "File"
    override val recommendedBatchSize: Int = 24

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> = texts.map { text ->
        pairs.firstOrNull { text.uppercase().contains(it[0].uppercase()) }?.get(1) ?: text
    }
}

/** Length-matched fake translation so the layout is exercised with realistic proportions. */
private class PseudoTranslator : TranslationProvider {
    override val id: String = "pseudo"
    override val displayName: String = "Pseudo"
    override val recommendedBatchSize: Int = 24

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> = texts.map { pseudo(it) }

    private fun pseudo(text: String): String {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return text
        val builder = StringBuilder()
        words.forEachIndexed { index, word ->
            if (index > 0) builder.append(' ')
            builder.append(vietnameseLike(word))
        }
        return builder.toString()
    }

    private fun vietnameseLike(word: String): String {
        val syllables = listOf("tôi", "không", "ngươi", "một", "cái", "chuyện", "này", "đi", "rồi",
            "là", "của", "như", "thế", "sẽ", "được", "trong", "mà", "đã", "có", "khi", "rất", "vẫn")
        val cleaned = word.filter { it.isLetter() }
        if (cleaned.isEmpty()) return word
        val target = cleaned.length
        val candidates = syllables.filter { it.length <= maxOf(2, target + 1) }
        val pick = candidates[(cleaned.hashCode().let { if (it < 0) -it else it }) % candidates.size.coerceAtLeast(1)]
        return if (cleaned.first().isUpperCase()) pick.replaceFirstChar { it.uppercase() } else pick
    }
}

private fun describeFont(font: com.manhwatranslate.core.layout.FontSpec): String =
    "${font.family}/${font.weight}" +
        (if (font.italic) "/italic" else "") +
        (if (font.tracking != 0f) "/track=%.3f".format(font.tracking) else "")

/** One line of the typography report: what the source measured and what the pipeline chose. */
internal fun typographyLine(
    region: com.manhwatranslate.core.model.TextRegion,
    mask: com.manhwatranslate.core.erase.TextMask?,
): String {
    val metrics = mask?.metrics
    val lines = region.lines.size.coerceAtLeast(1)
    val pitch = region.box.height.toFloat() / lines
    val slant = metrics?.slant ?: 0f
    val stroke = metrics?.strokeWidthPx ?: 0f
    val letters = region.text.filter { it.isLetter() }
    val caps = letters.isNotEmpty() && letters.all { it.isUpperCase() }
    return "  ${region.box} slant=%.3f stroke=%.2f pitch=%.1f srcSize=%.1f face=%s caps=%s \"%s\"".format(
        slant, stroke, pitch, region.originalTextSizePx, describeFont(region.font), caps,
        region.text.take(24),
    )
}
