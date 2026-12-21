package com.manhwatranslate.demo

import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.erase.MiganBackgroundFiller
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.erase.TextMaskBuilder
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.FontMode
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.ComicProfiles
import com.manhwatranslate.core.model.ComicModePreference
import com.manhwatranslate.core.model.RegionKind
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.PageProcessingResult
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.core.render.RenderStyle
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.ImageTiler
import com.manhwatranslate.core.scan.SfxSensitivity
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Dumps every pipeline stage of a page to its own image, so a fix can be proven with pixels
 * instead of prose.
 *
 * `01-detect-lines.png` is the raw reading: the bundled DBNet/PP-OCR read every tile the pipeline
 * scans and the boxes are deduplicated across tile overlaps. `02-regions.png` is what the scan
 * stage kept after merge/group/split/classify, coloured by kind. `03-mask.png` projects the mask
 * `TextMaskBuilder` hands the eraser (paper dimmed, masked pixels magenta) and `04-erased.png`
 * paints that same mask with the paper colour a flat fill would use, so mask holes are visible
 * without the fill hiding them. `05-filled.png` is the pipeline's own cleaned page and
 * `06-composed.png` its final render. The JSON beside them records the lines, the regions with the
 * measured style, the layout chosen for each translated block, and the mask/ink measurements.
 *
 * The masks in 03/04 are the first-pass masks; the pipeline's retries (contrast fallback, aggressive
 * mask) live inside `prepare` and only show in 05. That split is deliberate: 03/04 answer "did the
 * mask cover the letters", 05 answers "did the fill rebuild the paper".
 *
 * Determinism: the same image and the same flags produce the same files, with no timestamps. With
 * `-Ptruth=<ocr.json>` the reading is pinned, which is how the corpus is measured repeatably.
 *
 *     ./gradlew :demo:stageDump -Pargs="page.png out/dir"
 *     ./gradlew :demo:stageDump -Pargs="page.png truth.json out/dir" -Ptruth=truth.json
 */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    if (args.size < 2) {
        println("usage: stageDump <image> [ocr.json] <outDir>")
        println("  without ocr.json the bundled detector and recogniser read the page on this JVM")
        println("  flags: -Ptruth= -Pfont= -Pcomic= -Pcomicauto= -Perasemode= -Pfillmodel= " +
            "-Plamamodel= -Pmodelside= -Ptranslations= -Protations= -Pcrops=1")
        return
    }
    val input = File(args[0])
    if (input.isDirectory) {
        dumpDirectory(input, File(args.last()).apply { mkdirs() }, System.getProperty("truth")?.let(::File))
        return
    }
    val pinnedOcrFile = if (args.size >= 3) File(args[1]) else null
    dumpPage(
        imageFile = input,
        pinnedOcrFile = pinnedOcrFile,
        outDir = File(args.last()).apply { mkdirs() },
        truthFile = System.getProperty("truth")?.let(::File) ?: pinnedOcrFile,
    )
}

/**
 * Dumps every page in a directory. A page's truth file is looked up beside the pages as
 * `../truth/<name>.json`, so a whole corpus is scored without passing one flag per page.
 */
private fun dumpDirectory(directory: File, outRoot: File, truthOverride: File?) {
    val pages = directory.listFiles { file ->
        file.isFile && file.extension.lowercase() in setOf("png", "jpg", "jpeg")
    }?.sortedBy { it.name }.orEmpty()
    if (pages.isEmpty()) {
        println("! không có trang nào trong " + directory.path)
        return
    }
    for (page in pages) {
        val truth = truthOverride
            ?: File(directory.parentFile, "truth/" + page.nameWithoutExtension + ".json").takeIf { it.isFile }
        dumpPage(page, null, File(outRoot, page.nameWithoutExtension).apply { mkdirs() }, truth)
        println()
    }
}

private fun dumpPage(
    imageFile: File,
    pinnedOcrFile: File?,
    outDir: File,
    truthFile: File?,
) {
    outDir.mkdirs()
    val source = ImageIO.read(imageFile).toArgbImage()
    val prefix = imageFile.nameWithoutExtension
    println("=== $prefix ${source.width}x${source.height} ===")

    val truth = truthFile?.let { readStageDocument(it) }
    val ocr = if (pinnedOcrFile == null) openStageOcr() else null
    if (pinnedOcrFile == null && ocr == null) {
        println("! không có máy đọc chữ và không có ocr.json: không chạy được")
        return
    }

    val options = stageOptions()
    val pinned = pinnedOcrFile?.let { readStageDocument(it) }
    // The raw reading is reproduced outside the pipeline on exactly the tiles the pipeline scans,
    // so 01 is what the reader saw rather than a re-derivation of what the pipeline decided.
    val rawLines = if (pinned != null) {
        pinnedRegions(pinned)
    } else {
        readTiles(ocr!!, source, options)
    }
    println("Dòng OCR thô: ${rawLines.size}")
    if (truth != null) reportStageRecall(truth, rawLines)
    writeStageOcr(File(outDir, "$prefix-ocr-auto.json"), source, rawLines)

    val recognizer: TileRecognizer = if (pinned != null) {
        PinnedRegions(pinnedRegions(pinned))
    } else {
        ocr!!
    }
    val measurer = AwtTextMeasurer()
    val pipeline = TranslationPipeline(
        recognizer = recognizer,
        translationService = TranslationService(
            System.getProperty("translations")?.let { StageFileTranslator(File(it)) } ?: StagePseudoTranslator(),
        ),
        measurer = measurer,
        compositor = Java2DCompositor(measurer),
        backgroundFiller = stageFiller(),
    )
    val started = System.currentTimeMillis()
    val result = runBlocking { pipeline.process(source, options) { } }
    val elapsed = System.currentTimeMillis() - started
    println("Vùng pipeline giữ: ${result.regions.size}, bỏ qua: ${result.skipped.size}, " +
        "chưa xoá được: ${result.unerased.size}")

    val builder = TextMaskBuilder()
    val masks = result.regions.map { region -> region to buildStageMask(builder, source, region, options) }
    val maskOverlay = drawMaskOverlay(source, masks)
    val flatErase = drawFlatErase(source, masks)
    val lineOverlay = drawLineOverlay(source, rawLines)
    val regionOverlay = drawRegionOverlay(source, result.regions, result.skipped, result.unerased)

    ImageIO.write(lineOverlay, "png", File(outDir, "01-detect-lines.png"))
    ImageIO.write(regionOverlay, "png", File(outDir, "02-regions.png"))
    ImageIO.write(maskOverlay, "png", File(outDir, "03-mask.png"))
    ImageIO.write(flatErase, "png", File(outDir, "04-erased.png"))
    ImageIO.write(result.cleanedImage.toBufferedImage(), "png", File(outDir, "05-filled.png"))
    ImageIO.write(result.image.toBufferedImage(), "png", File(outDir, "06-composed.png"))

    val pageLetteringPx = result.regions.map { it.originalTextSizePx }.filter { it > 0f }.sorted()
        .getOrNull(result.regions.size / 2)
    val translations = result.translations.associateBy { it.regionId }
    // The page's own layout, not a re-derivation of it: the drawn size and weight are decided for
    // the whole page (its median lettering size and stroke ratio), so a harness that laid each
    // block out on its own would report a page the app never draws.
    val planned = pipeline.layoutsFor(result.cleanedImage, result.regions, result.translations, options)
    val layouts = result.regions.mapIndexed { index, region -> region.id to planned[index] }.toMap()
    val report = buildStageReport(
        imageFile = imageFile,
        source = source,
        rawLines = rawLines,
        result = result,
        masks = masks,
        layouts = layouts,
        translations = translations,
        measurer = measurer,
        options = options,
        elapsed = elapsed,
        pinned = pinnedOcrFile != null,
        truth = truth,
    )
    File(outDir, "$prefix-stages.json").writeText(
        Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), report),
    )
    if (System.getProperty("crops") != null) {
        writeCrops(outDir, source, masks, maskOverlay, result)
        println("Crops: ${outDir.absolutePath}/crops")
    }
    printStageSummary(source, result, masks, layouts, translations)
    println("Ảnh: ${outDir.absolutePath}/01-detect-lines.png … 06-composed.png")
    println("JSON: ${outDir.absolutePath}/$prefix-stages.json")
}

private const val MAGENTA = 0xFFFF00C8.toInt()

private fun stageOptions(): PipelineOptions {
    val comicMode = when (System.getProperty("comicmode")?.lowercase()) {
        "manga" -> ComicMode.MANGA
        "manhwa" -> ComicMode.MANHWA
        else -> ComicMode.MANHWA
    }
    val comicPreference = when (System.getProperty("comicauto")) {
        "1", "true" -> ComicModePreference.AUTO
        null -> null
        else -> if (comicMode == ComicMode.MANGA) ComicModePreference.MANGA else ComicModePreference.MANHWA
    }
    val forcedErase = System.getProperty("erase.mode")
        ?.let { name -> EraseMode.entries.firstOrNull { it.name.equals(name, true) } }
    // The app reads every tile again at a slant (AppSettings: ±20° manhwa, ±10° manga). A harness
    // that left that off would show a page the app never renders; "none" turns it off for a probe.
    val rotationsSetting = System.getProperty("rotations")
    val rotations = when {
        rotationsSetting == null -> if (comicMode == ComicMode.MANGA) listOf(-10f, 10f) else listOf(-20f, 20f)
        rotationsSetting.equals("none", true) -> emptyList()
        else -> rotationsSetting.split(',').mapNotNull { it.trim().toFloatOrNull() }
    }
    return PipelineOptions(
        eraseMode = forcedErase ?: EraseMode.AUTO,
        target = TranslationLanguage.VIETNAMESE,
        comicMode = comicMode,
        comicModePreference = comicPreference,
        script = if (comicMode == ComicMode.MANGA) SourceScript.JAPANESE else SourceScript.AUTO,
        render = RenderStyle(fontMode = stageFontMode(System.getProperty("fontmode"))),
        boxExpansion = 1.15f,
        maxTileHeight = 1800,
        sfxSensitivity = SfxSensitivity.MEDIUM,
        rotationAngles = rotations,
    )
}

private fun stageFontMode(name: String?): FontMode = when (name?.lowercase()) {
    "sans" -> FontMode.SANS
    "serif" -> FontMode.SERIF
    "condensed" -> FontMode.CONDENSED
    "monospace" -> FontMode.MONOSPACE
    else -> FontMode.AUTO
}

private fun stageFiller(): BackgroundFiller? {
    val lamamodel = System.getProperty("lamamodel")
    if (lamamodel != null) {
        val path = File(lamamodel).toPath()
        val aot = path.fileName.toString().contains("aot")
        val model = LamaFiller(path, premultiply = aot, inputSide = System.getProperty("modelside")?.toInt() ?: 512)
        println("Model vá nền: ${if (aot) "AOT manga" else "LaMa manga"}, nạp ${model.loadMillis}ms")
        return model
    }
    if (System.getProperty("fillmodel") != null) {
        val model = DesktopInpaintModel(File(System.getProperty("migan") ?: "models/migan-core-fp16.onnx").toPath())
        println("Model vá nền: MI-GAN ${model.inputWidth}x${model.inputHeight}, nạp ${model.loadMillis}ms")
        return MiganBackgroundFiller(model)
    }
    return null
}

private fun openStageOcr(): DesktopPaddleOcr? {
    val onnx = File("app/src/main/assets/onnx")
    val det = File(onnx, "tiny_det.onnx")
    // The larger recogniser is downloaded by the app at runtime and is not in the repository, so a
    // checkout only has the bundled tiny pair. Reading with it is what a fresh clone can do; the
    // bigger graph is used when a previous run left it in models/.
    val recognisers = listOf(
        Triple(File(onnx, "small_rec.onnx"), File(onnx, "small_rec_dict.json"), "small"),
        Triple(File("models/small_rec.onnx"), File(onnx, "small_rec_dict.json"), "small"),
        Triple(File(onnx, "tiny_rec.onnx"), File(onnx, "tiny_rec_dict.json"), "tiny"),
    )
    val (rec, dict, name) = recognisers.firstOrNull { (rec, dict, _) -> rec.isFile && dict.isFile }
        ?: run {
            println("! thiếu mô hình: cần ${onnx.path}/tiny_det.onnx và một cặp nhận diện (small_rec/tiny_rec)")
            return null
        }
    if (!det.isFile) {
        println("! thiếu mô hình: cần ${onnx.path}/tiny_det.onnx")
        return null
    }
    println("Máy đọc chữ: $name (${rec.path})")
    return DesktopPaddleOcr(det.toPath(), rec.toPath(), dict.toPath())
}

/** Reads every tile the pipeline scans, with the same tiling, and drops boxes seen in an overlap. */
private fun readTiles(ocr: DesktopPaddleOcr, source: ArgbImage, options: PipelineOptions): List<TextRegion> {
    val read = ArrayList<TextRegion>()
    val tiles = ImageTiler.split(source, options.maxTileHeight, options.tileOverlap)
    for (tile in tiles) {
        val lines = ocr.read(tile.image, SourceScript.LATIN)
            .map { it.translated(tile.rect.left, tile.rect.top) }
        for (line in lines) {
            val duplicate = read.any { existing ->
                existing.box.iou(line.box) >= 0.6f &&
                    existing.text.lowercase() == line.text.lowercase()
            }
            if (!duplicate) read += line.copy(id = read.size)
        }
    }
    return read
}

@Serializable
private data class StageOcrBox(
    val x0: Int,
    val y0: Int,
    val x1: Int,
    val y1: Int,
    val text: String,
    val score: Float = 0f,
    val angle: Float = 0f,
)

@Serializable
private data class StageOcrDocument(
    @SerialName("width") val width: Int,
    @SerialName("height") val height: Int,
    @SerialName("boxes") val boxes: List<StageOcrBox>,
)

private fun readStageDocument(file: File): StageOcrDocument =
    Json { ignoreUnknownKeys = true }.decodeFromString(StageOcrDocument.serializer(), file.readText())

private fun pinnedRegions(document: StageOcrDocument): List<TextRegion> =
    document.boxes.filter { it.text.isNotBlank() }
        .sortedWith(compareBy({ it.y0 }, { it.x0 }))
        .mapIndexed { index, box ->
            val rect = RectI(box.x0, box.y0, box.x1, box.y1)
            val script = when {
                box.text.any { it in '\u3040'..'\u30FF' || it in '\u3400'..'\u9FFF' } -> SourceScript.JAPANESE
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

private class PinnedRegions(private val regions: List<TextRegion>) : TileRecognizer {
    override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
        regions.filter { tile.rect.contains(it.box.centerX, it.box.centerY) }
}

private class StageFileTranslator(file: File) : TranslationProvider {
    private val pairs = Json.decodeFromString<List<List<String>>>(file.readText())
    override val id: String = "file"
    override val displayName: String = "File"
    override val recommendedBatchSize: Int = 24

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> = texts.map(::translateOne)

    /**
     * A region can hold several source lines OCR merged. The phrasebook covers those by matching
     * every known phrase in the text, longest first, and joining the Vietnamese pieces in order —
     * which is the sentence a translator would return for the merged block.
     */
    private fun translateOne(text: String): String {
        pairs.firstOrNull { it[0].equals(text, ignoreCase = true) }?.let { return it[1] }
        val used = BooleanArray(text.length)
        val pieces = ArrayList<Pair<Int, String>>()
        for (pair in pairs.sortedByDescending { it[0].length }) {
            val needle = pair[0]
            if (needle.isEmpty()) continue
            var from = 0
            while (from <= text.length - needle.length) {
                val at = text.indexOf(needle, from, ignoreCase = true)
                if (at < 0) break
                val range = at until at + needle.length
                if (range.any { used[it] }) {
                    from = at + 1
                    continue
                }
                for (index in range) used[index] = true
                pieces += at to pair[1]
                from = at + needle.length
            }
        }
        if (pieces.isEmpty()) return text
        return pieces.sortedBy { it.first }.joinToString(" ") { it.second }
    }
}

private class StagePseudoTranslator : TranslationProvider {
    override val id: String = "pseudo"
    override val displayName: String = "Pseudo"
    override val recommendedBatchSize: Int = 24

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> = texts.map(::pseudo)

    private fun pseudo(text: String): String {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return text
        return words.joinToString(" ") { word ->
            val cleaned = word.filter { it.isLetter() }
            if (cleaned.isEmpty()) {
                word
            } else {
                val syllables = listOf(
                    "tôi", "không", "ngươi", "một", "cái", "chuyện", "này", "đi", "rồi",
                    "là", "của", "như", "thế", "sẽ", "được", "trong", "mà", "đã", "có", "khi",
                )
                val pick = syllables[(cleaned.hashCode().let { if (it < 0) -it else it }) % syllables.size]
                if (cleaned.first().isUpperCase()) pick.replaceFirstChar { it.uppercase() } else pick
            }
        }
    }
}

/** The first-pass mask the pipeline hands its eraser, before the fallbacks inside `prepare`. */
private fun buildStageMask(
    builder: TextMaskBuilder,
    source: ArgbImage,
    region: TextRegion,
    options: PipelineOptions,
): TextMask? {
    val profile = ComicProfiles.of(options.comicMode)
    val eraseBounds = if (profile.bubbleBoundedErase) region.plate?.union(region.box) else null
    val coverage = (eraseBounds ?: region.box).let { base ->
        val shrink = maxOf(6, minOf(base.width, base.height) / 12)
        base.expanded(-shrink).union(region.box).takeIf { it.width > 0 && it.height > 0 }
    }
    fun clipped(mask: TextMask): TextMask =
        if (eraseBounds == null) mask else mask.clippedTo(eraseBounds)
    return builder.build(source, region, coverage = coverage)?.let(::clipped)
        ?: builder.build(source, region)?.let(::clipped)
}

private fun drawLineOverlay(source: ArgbImage, lines: List<TextRegion>): BufferedImage {
    val out = source.toBufferedImage()
    val graphics = overlayGraphics(out)
    val box = Color(0x20, 0xE0, 0xC0, 90)
    val edge = Color(0x00, 0xD8, 0xA8)
    lines.forEachIndexed { index, line ->
        graphics.color = box
        graphics.fillRect(line.box.left, line.box.top, line.box.width, line.box.height)
        graphics.color = edge
        graphics.stroke = BasicStroke(2f)
        graphics.drawRect(line.box.left, line.box.top, line.box.width, line.box.height)
        drawLabel(graphics, "#$index", line.box, edge, out.width, out.height)
    }
    graphics.dispose()
    return out
}

private fun drawRegionOverlay(
    source: ArgbImage,
    regions: List<TextRegion>,
    skipped: List<TextRegion>,
    unerased: List<TextRegion>,
): BufferedImage {
    val out = source.toBufferedImage()
    val graphics = overlayGraphics(out)
    for (region in skipped) {
        graphics.color = Color(0xFF, 0x60, 0x50, 70)
        graphics.fillRect(region.box.left, region.box.top, region.box.width, region.box.height)
        graphics.color = Color(0xFF, 0x55, 0x45)
        graphics.stroke = BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(7f, 5f), 0f)
        graphics.drawRect(region.box.left, region.box.top, region.box.width, region.box.height)
        drawLabel(graphics, "SKIP ${region.kind} #${region.id}", region.box, Color(0xFF, 0x55, 0x45), out.width, out.height)
    }
    for (region in regions) {
        val color = kindColor(region.kind)
        graphics.color = Color(color.red, color.green, color.blue, 40)
        graphics.fillRect(region.box.left, region.box.top, region.box.width, region.box.height)
        graphics.color = color
        graphics.stroke = BasicStroke(2f)
        graphics.drawRect(region.box.left, region.box.top, region.box.width, region.box.height)
        val plate = region.plate
        if (plate != null) {
            graphics.color = Color(0x70, 0xA8, 0xFF)
            graphics.stroke = BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(4f, 4f), 0f)
            graphics.drawRect(plate.left, plate.top, plate.width, plate.height)
        }
        drawLabel(graphics, "#${region.id} ${region.kind}", region.box, color, out.width, out.height)
    }
    for (region in unerased) {
        graphics.color = Color(0xFF, 0xC0, 0x30)
        graphics.stroke = BasicStroke(3f)
        graphics.drawRect(region.box.left, region.box.top, region.box.width, region.box.height)
        drawLabel(graphics, "UNERASED #${region.id}", region.box, Color(0xFF, 0xB0, 0x20), out.width, out.height)
    }
    graphics.dispose()
    return out
}

private fun drawMaskOverlay(source: ArgbImage, masks: List<Pair<TextRegion, TextMask?>>): BufferedImage {
    val pixels = source.pixels.copyOf()
    for (index in pixels.indices) {
        val pixel = pixels[index]
        val grey = (Colors.luminance(pixel) * 0.3f + 30f).toInt().coerceIn(0, 255)
        pixels[index] = Colors.pack(0xFF, grey, grey, grey)
    }
    for ((_, mask) in masks) {
        if (mask == null) continue
        for (y in 0 until mask.height) {
            val row = y * mask.width
            val pageRow = (mask.top + y) * source.width
            for (x in 0 until mask.width) {
                if (mask.data[row + x].toInt() == 0) continue
                val pageX = mask.left + x
                val pageY = mask.top + y
                if (pageX < 0 || pageX >= source.width || pageY < 0 || pageY >= source.height) continue
                pixels[pageRow + pageX] = MAGENTA
            }
        }
    }
    val out = ArgbImage(source.width, source.height, pixels).toBufferedImage()
    val graphics = overlayGraphics(out)
    for ((region, mask) in masks) {
        if (mask == null) {
            graphics.color = Color(0xFF, 0x30, 0x30)
            graphics.stroke = BasicStroke(2.5f)
            graphics.drawRect(region.box.left, region.box.top, region.box.width, region.box.height)
            continue
        }
        graphics.color = Color(0x00, 0xFF, 0xD0, 160)
        graphics.stroke = BasicStroke(1.2f)
        graphics.drawRect(region.box.left, region.box.top, region.box.width, region.box.height)
    }
    graphics.dispose()
    return out
}

/** What a flat fill would paint into the mask: the fitted surface, or the measured paper colour. */
private fun drawFlatErase(source: ArgbImage, masks: List<Pair<TextRegion, TextMask?>>): BufferedImage {
    val pixels = source.pixels.copyOf()
    for ((_, mask) in masks) {
        if (mask == null) continue
        val surface = mask.surface
        for (y in 0 until mask.height) {
            val row = y * mask.width
            val pageRow = (mask.top + y) * source.width
            for (x in 0 until mask.width) {
                if (mask.data[row + x].toInt() == 0) continue
                val pageX = mask.left + x
                val pageY = mask.top + y
                if (pageX < 0 || pageX >= source.width || pageY < 0 || pageY >= source.height) continue
                val paper = surface?.argbAt(x, y) ?: mask.backgroundArgb
                pixels[pageRow + pageX] = paper or 0xFF000000.toInt()
            }
        }
    }
    return ArgbImage(source.width, source.height, pixels).toBufferedImage()
}

private fun writeCrops(
    outDir: File,
    source: ArgbImage,
    masks: List<Pair<TextRegion, TextMask?>>,
    maskOverlay: BufferedImage,
    result: PageProcessingResult,
) {
    val crops = File(outDir, "crops").apply { mkdirs() }
    val filled = result.cleanedImage.toBufferedImage()
    val composed = result.image.toBufferedImage()
    for ((region, mask) in masks) {
        val rect = region.box.expanded(14).clamped(source.width, source.height) ?: continue
        if (rect.width <= 0 || rect.height <= 0) continue
        val name = "%02d".format(region.id)
        ImageIO.write(source.crop(rect).toBufferedImage(), "png", File(crops, "$name-source.png"))
        ImageIO.write(maskOverlay.getSubimage(rect.left, rect.top, rect.width, rect.height), "png", File(crops, "$name-mask.png"))
        ImageIO.write(filled.getSubimage(rect.left, rect.top, rect.width, rect.height), "png", File(crops, "$name-filled.png"))
        ImageIO.write(composed.getSubimage(rect.left, rect.top, rect.width, rect.height), "png", File(crops, "$name-composed.png"))
        if (mask == null) continue
        val reach = RectI(mask.left, mask.top, mask.right, mask.bottom)
        File(crops, "$name-mask.txt").writeText(
            "region=${region.box} mask=$reach marked=${mask.markedCount()} " +
                "coverage=%.3f paper=#%06X ink=#%06X\n".format(
                    mask.coverage(), mask.backgroundArgb and 0xFFFFFF, mask.inkArgb and 0xFFFFFF,
                ),
        )
    }
}

private fun overlayGraphics(image: BufferedImage): Graphics2D = image.createGraphics().apply {
    setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
}

private fun drawLabel(graphics: Graphics2D, text: String, anchor: RectI, color: Color, width: Int, height: Int) {
    graphics.font = Font(Font.SANS_SERIF, Font.BOLD, 13)
    val metrics = graphics.fontMetrics
    val labelWidth = metrics.stringWidth(text) + 8
    val labelHeight = metrics.height + 2
    val x = anchor.left.coerceIn(0, maxOf(0, width - labelWidth))
    var y = anchor.top - labelHeight - 1
    if (y < 0) y = anchor.top + 1
    if (y + labelHeight > height) y = (height - labelHeight).coerceAtLeast(0)
    graphics.color = Color(0, 0, 0, 190)
    graphics.fillRect(x, y, labelWidth, labelHeight)
    graphics.color = color
    graphics.drawString(text, x + 4, y + metrics.ascent + 1)
}

private fun kindColor(kind: RegionKind): Color = when (kind) {
    RegionKind.DIALOGUE -> Color(0x35, 0xE0, 0x90)
    RegionKind.CAPTION -> Color(0x50, 0xA8, 0xFF)
    RegionKind.SOUND_EFFECT -> Color(0xFF, 0x9A, 0x30)
    RegionKind.CREDIT -> Color(0xB0, 0xB0, 0xB8)
    RegionKind.PAGE_NUMBER -> Color(0xC0, 0x80, 0xFF)
    RegionKind.WATERMARK -> Color(0xFF, 0x60, 0xD0)
    RegionKind.UI -> Color(0x40, 0xE0, 0xE8)
}

private fun writeStageOcr(file: File, source: ArgbImage, lines: List<TextRegion>) {
    val document = buildJsonObject {
        put("width", source.width)
        put("height", source.height)
        putJsonArray("boxes") {
            lines.forEach { line ->
                addJsonObject {
                    put("x0", line.box.left)
                    put("y0", line.box.top)
                    put("x1", line.box.right)
                    put("y1", line.box.bottom)
                    put("text", line.text)
                    put("score", line.confidence ?: 0f)
                    put("angle", line.rotationDegrees)
                }
            }
        }
    }
    file.writeText(Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), document))
}

private fun reportStageRecall(truth: StageOcrDocument, read: List<TextRegion>) {
    val found = read.map { it.box }
    var hit = 0
    var close = 0
    val misses = ArrayList<String>()
    for (box in truth.boxes) {
        val truthBox = RectI(box.x0, box.y0, box.x1, box.y1)
        val bestIou = found.maxOfOrNull { it.iou(truthBox) } ?: 0f
        val covered = found.maxOfOrNull { it.coverageBy(truthBox) } ?: 0f
        if (bestIou >= 0.5f) hit++
        if (bestIou >= 0.5f || covered >= 0.8f) close++
        if (bestIou < 0.5f && covered < 0.8f) {
            misses += "  bỏ sót: ${truthBox} iou=${"%.2f".format(bestIou)} " +
                "che=${"%.2f".format(covered)} \"${box.text.take(28)}\""
        }
    }
    val extra = read.count { line ->
        truth.boxes.none { box ->
            val truthBox = RectI(box.x0, box.y0, box.x1, box.y1)
            line.box.iou(truthBox) >= 0.3f || line.box.coverageBy(truthBox) >= 0.5f
        }
    }
    println("Đối chiếu chân lý: iou>=0.5 $hit/${truth.boxes.size}, phủ>=0.8 $close/${truth.boxes.size}, " +
        "đọc thêm ngoài chân lý: $extra/${read.size}")
    misses.forEach(::println)
}

private fun buildStageReport(
    imageFile: File,
    source: ArgbImage,
    rawLines: List<TextRegion>,
    result: PageProcessingResult,
    masks: List<Pair<TextRegion, TextMask?>>,
    layouts: Map<Int, com.manhwatranslate.core.layout.TextLayout>,
    translations: Map<Int, RegionTranslation>,
    measurer: AwtTextMeasurer,
    options: PipelineOptions,
    elapsed: Long,
    pinned: Boolean,
    truth: StageOcrDocument?,
): JsonElement {
    val maskByRegion = masks.toMap()
    val stats = result.regions.map { region ->
        val box = region.box.expanded(-1).clamped(source.width, source.height) ?: region.box
        val before = luminanceStd(source, box)
        val after = luminanceStd(result.cleanedImage, box)
        val inkBefore = inkPixels(source, box)
        val inkAfter = inkPixels(result.cleanedImage, box)
        RegionStats(before, after, inkBefore, inkAfter)
    }
    val changed = changedOutside(source, result.cleanedImage, result.regions)
    val pagePixels = result.pagePixelsInMask.values.sum()
    return buildJsonObject {
        put("page", imageFile.name)
        put("width", source.width)
        put("height", source.height)
        put("ocr", if (pinned) "pinned" else "auto")
        putJsonObject("flags") {
            put("font", System.getProperty("fontmode") ?: "")
            put("comic", options.comicMode.name)
            put("erase", options.eraseMode.name)
            put("rotations", options.rotationAngles.joinToString(","))
        }
        putJsonArray("lines") {
            rawLines.forEach { line ->
                addJsonObject {
                    put("id", line.id)
                    put("box", rectJson(line.box))
                    put("text", line.text)
                    put("score", line.confidence ?: 0f)
                    put("angle", line.rotationDegrees)
                }
            }
        }
        putJsonArray("regions") {
            result.regions.forEachIndexed { index, region ->
                val mask = maskByRegion[region]
                val stat = stats.getOrNull(index)
                addJsonObject {
                    put("id", region.id)
                    put("kind", region.kind.name)
                    put("box", rectJson(region.box))
                    region.plate?.let { plate -> put("plate", rectJson(plate)) }
                    put("text", region.text)
                    put("confidence", region.confidence ?: 0f)
                    put("rotationDegrees", region.rotationDegrees)
                    put("uprightWidthPx", region.uprightWidthPx)
                    put("uprightHeightPx", region.uprightHeightPx)
                    putJsonObject("font") {
                        put("family", region.font.family.name)
                        put("weight", region.font.weight.name)
                        put("italic", region.font.italic)
                        put("tracking", region.font.tracking)
                    }
                    put("originalTextSizePx", region.originalTextSizePx)
                    put("strokeWidthFactor", region.strokeWidthFactor)
                    put("strokeRatio", region.strokeRatio)
                    // The raw measurements the font was chosen from: a page whose lettering comes
                    // out in the wrong weight or slant is diagnosed by these numbers, not by
                    // guessing from the face that was drawn.
                    putJsonObject("inkMetrics") {
                        val metrics = mask?.metrics ?: com.manhwatranslate.core.erase.InkMetrics.Empty
                        put("strokeWidthPx", metrics.strokeWidthPx)
                        put("slant", metrics.slant)
                        put("coverage", metrics.coverage)
                        put("inkCount", metrics.inkCount)
                    }
                    put("originalTextColorArgb", hex(region.originalTextColorArgb))
                    region.lettering?.let { style ->
                        putJsonObject("lettering") {
                            put("ink", hex(style.ink))
                            put("outline", hex(style.outline))
                            put("outlineWidthPx", style.outlineWidthPx)
                            putJsonArray("gradient") {
                                style.gradient?.stops?.forEach { stop ->
                                    addJsonObject {
                                        put("position", stop.position)
                                        put("argb", hex(stop.argb))
                                    }
                                }
                            }
                            style.shadow?.let { shadow ->
                                putJsonObject("shadow") {
                                    put("offsetX", shadow.offsetX)
                                    put("offsetY", shadow.offsetY)
                                    put("spreadPx", shadow.spreadPx)
                                    put("argb", hex(shadow.argb))
                                }
                            }
                        }
                    }
                    putJsonArray("textLines") {
                        region.lines.forEach { line ->
                            addJsonObject {
                                put("box", rectJson(line.box))
                                put("text", line.text)
                            }
                        }
                    }
                    putJsonObject("mask") {
                        put("present", mask != null)
                        put("markedPixels", mask?.markedCount() ?: 0)
                        put("coverage", mask?.coverage() ?: 0f)
                        mask?.let { put("bounds", rectJson(RectI(it.left, it.top, it.right, it.bottom))) }
                        put("paper", hex(mask?.backgroundArgb ?: 0))
                        put("ink", hex(mask?.inkArgb ?: 0))
                        put("surfaceError", mask?.surfaceError ?: 0f)
                    }
                    putJsonObject("layout") {
                        val layout = layouts[region.id]
                        layout?.let { put("box", rectJson(it.box)) }
                        put("textSizePx", layout?.textSizePx ?: 0f)
                        put("weight", layout?.font?.weight?.name ?: "")
                        put("italic", layout?.font?.italic ?: false)
                        put("lines", layout?.lines?.size ?: 0)
                        put("blockHeightPx", layout?.blockHeightPx ?: 0f)
                        put("facePath", layout?.facePath ?: "")
                        put("fits", layout?.fits ?: false)
                        val widest = layout?.lines?.maxOfOrNull { measurer.measureWidth(it, layout.textSizePx, layout.font) } ?: 0f
                        put("scaleToFit", layout?.scaleToFit(widest) ?: 1f)
                    }
                    val layout = layouts[region.id]
                    if (layout != null) {
                        val palette = com.manhwatranslate.core.render.RenderPalette.forBlock(
                            result.cleanedImage,
                            layout,
                            options.render,
                            region.originalTextColorArgb,
                            region.lettering,
                            region.originalTextSizePx,
                        )
                        putJsonObject("palette") {
                            put("text", hex(palette.text))
                            put("stroke", hex(palette.stroke))
                            put("strokeScale", palette.strokeScale)
                            put("shadow", hex(palette.shadow))
                            put("measuredInk", hex(palette.measuredInk))
                            put("measuredOutline", hex(palette.measuredOutline))
                            put("fellBackToAutoContrast", palette.fellBackToAutoContrast)
                            put("usedStandardInk", palette.usedStandardInk)
                            put("background", hex(palette.backgroundArgb))
                            putJsonArray("gradient") {
                                palette.gradient?.stops?.forEach { stop ->
                                    addJsonObject {
                                        put("position", stop.position)
                                        put("argb", hex(stop.argb))
                                    }
                                }
                            }
                        }
                    }
                    stat?.let {
                        putJsonObject("measured") {
                            put("stdBefore", it.stdBefore)
                            put("stdAfter", it.stdAfter)
                            put("inkBefore", it.inkBefore)
                            put("inkAfter", it.inkAfter)
                        }
                    }
                    translations[region.id]?.let { translation ->
                        putJsonObject("translation") {
                            put("source", translation.sourceText)
                            put("translated", translation.translatedText)
                            put("status", translation.status.name)
                        }
                    }
                }
            }
        }
        putJsonArray("skipped") {
            result.skipped.forEach { region ->
                addJsonObject {
                    put("id", region.id)
                    put("kind", region.kind.name)
                    put("box", rectJson(region.box))
                    put("text", region.text)
                    put("confidence", region.confidence ?: 0f)
                }
            }
        }
        putJsonArray("unerased") {
            result.unerased.forEach { region ->
                addJsonObject {
                    put("id", region.id)
                    put("box", rectJson(region.box))
                    put("text", region.text)
                }
            }
        }
        putJsonObject("pageStats") {
            put("maskedPaperPixels", pagePixels)
            put("changedOutsideRegions", changed)
            put("regionsWithoutMask", masks.count { it.second == null })
            put("overflowRegions", result.regions.count { region ->
                val layout = layouts[region.id] ?: return@count false
                val widest = layout.lines.maxOfOrNull { measurer.measureWidth(it, layout.textSizePx, layout.font) } ?: 0f
                widest > layout.box.width || layout.blockHeightPx > layout.box.height
            })
            val medianBefore = stats.map { it.stdBefore }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
            val medianAfter = stats.map { it.stdAfter }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
            put("medianStdBefore", medianBefore)
            put("medianStdAfter", medianAfter)
            put("collapsedRegions", stats.count { it.stdAfter < it.stdBefore * 0.5f })
        }
        putJsonArray("warnings") { result.warnings.forEach { warning -> add(warning) } }
        if (truth != null) {
            putJsonObject("truth") {
                put("boxes", truth.boxes.size)
                val found = rawLines.map { it.box }
                putJsonObject("recall") {
                    put("iou50", truth.boxes.count { box ->
                        val rect = RectI(box.x0, box.y0, box.x1, box.y1)
                        found.any { it.iou(rect) >= 0.5f }
                    })
                    put("covered80", truth.boxes.count { box ->
                        val rect = RectI(box.x0, box.y0, box.x1, box.y1)
                        found.any { it.coverageBy(rect) >= 0.8f }
                    })
                }
            }
        }
    }
}

private data class RegionStats(
    val stdBefore: Float,
    val stdAfter: Float,
    val inkBefore: Int,
    val inkAfter: Int,
)

private fun JsonObjectBuilder.rectJson(rect: RectI): JsonElement = buildJsonObject {
    put("left", rect.left)
    put("top", rect.top)
    put("right", rect.right)
    put("bottom", rect.bottom)
    put("width", rect.width)
    put("height", rect.height)
}

private fun hex(argb: Int): String = if (argb == 0) "" else "#%08X".format(argb)

private fun printStageSummary(
    source: ArgbImage,
    result: PageProcessingResult,
    masks: List<Pair<TextRegion, TextMask?>>,
    layouts: Map<Int, com.manhwatranslate.core.layout.TextLayout>,
    translations: Map<Int, RegionTranslation>,
) {
    val maskByRegion = masks.toMap()
    println("-".repeat(60))
    result.regions.forEach { region ->
        val mask = maskByRegion[region]
        val translation = translations[region.id]
        val layout = layouts[region.id]
        println(
            "#${region.id} ${region.kind} ${region.box} mask=${mask?.markedCount() ?: 0}px " +
                "size=%.1f -> %.1f \"%s\"".format(
                    region.originalTextSizePx,
                    layout?.textSizePx ?: 0f,
                    region.text.take(34),
                ),
        )
        if (translation != null) {
            println("    -> \"${translation.translatedText.take(60)}\" lines=${layout?.lines?.size ?: 0}")
        }
    }
    result.skipped.forEach { region ->
        println("skip #${region.id} ${region.kind} ${region.box} \"${region.text.take(30)}\"")
    }
    result.unerased.forEach { region ->
        println("unerased #${region.id} ${region.box} \"${region.text.take(30)}\"")
    }
    val masked = masks.sumOf { it.second?.markedCount() ?: 0 }
    println("Mask: $masked px trên ${masks.size} vùng; giấy nền còn: ${result.pagePixelsInMask.values.sum()} px")
    println("Cảnh báo: ${result.warnings.size}")
    result.warnings.take(8).forEach { println("  - $it") }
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

private fun changedOutside(source: ArgbImage, cleaned: ArgbImage, regions: List<TextRegion>): Long {
    val boxes = Array(regions.size) { regions[it].box.expanded(3) }
    var changed = 0L
    for (y in 0 until source.height step 2) {
        for (x in 0 until source.width step 2) {
            if (boxes.any { it.contains(x, y) }) continue
            if (Colors.distance(source.get(x, y), cleaned.get(x, y)) > 18f) changed++
        }
    }
    return changed
}
