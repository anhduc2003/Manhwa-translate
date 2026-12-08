package com.manhwatranslate.demo

import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.erase.MiganBackgroundFiller
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.planImage
import com.manhwatranslate.core.model.PipelineProgress
import com.manhwatranslate.core.model.PipelineStage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.core.render.RenderStyle
import com.manhwatranslate.core.translate.TranslationService
import com.manhwatranslate.core.web.ChapterTranslationSession
import com.manhwatranslate.core.web.PageMemory
import com.manhwatranslate.core.web.WebPipelineProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

/**
 * Times a whole chapter, the way the reader runs it: several strips in flight, one backend.
 *
 * `mode=page` gives every strip its own translation service, which is what the reader did before
 * the chapter session existed. `mode=chapter` shares one [ChapterTranslationSession] across the
 * chapter so repeated lines come from memory and strips that reach the backend together share one
 * call. `workers=N` sets how many strips are in flight, matching the reader's three.
 */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val files = args.filter { it.endsWith(".jpg") || it.endsWith(".png") }
    val speed = when {
        args.contains("quality") -> TranslationSpeedPreset.QUALITY
        args.contains("fast") -> TranslationSpeedPreset.FAST
        else -> TranslationSpeedPreset.BALANCED
    }
    val workers = args.firstOrNull { it.startsWith("workers=") }?.substringAfter('=')?.toIntOrNull() ?: 3
    // The reader splits a strip too tall for its pixel budget into native-width slices, and every
    // slice is a page of its own: one OCR pass and one translate request each. `slices=N` models
    // that path so the translation calls of a low-memory phone can be compared.
    val slices = args.firstOrNull { it.startsWith("slices=") }?.substringAfter('=')?.toIntOrNull() ?: 1
    val chapterMode = args.contains("chapter")
    val printAll = args.contains("all")
    val heapMb = 512L
    val budgetMb = PageMemory.budgetMb(192, heapMb * 1024 * 1024)
    val caps = when (speed) {
        TranslationSpeedPreset.QUALITY -> 8_500_000
        TranslationSpeedPreset.FAST -> 5_000_000
        else -> 6_500_000
    }
    val maxPixels = PageMemory.pagePixels(caps, budgetMb)
    val base = PipelineOptions(
        script = SourceScript.AUTO,
        target = TranslationLanguage.VIETNAMESE,
        eraseMode = EraseMode.AUTO,
        render = RenderStyle(),
    )
    val measurer = AwtTextMeasurer()
    val filler = File("models/migan-core-fp16.onnx").takeIf { it.isFile }?.let {
        MiganBackgroundFiller(DesktopInpaintModel(it.toPath()))
    }
    // `gemini` runs the chapter through the app's prompt and batching against the real API, so a
    // quality/speed claim is measured on the same text the reader would get.
    val geminiKey = System.getenv("GEMINI_API_KEY").orEmpty()
    val model = System.getenv("GEMINI_MODEL") ?: "gemini-2.5-flash"
    val provider = CountingProvider(
        if (args.contains("gemini")) GeminiDemoProvider(geminiKey, model) else googleFreeProvider(),
    )
    val session = if (chapterMode) {
        ChapterTranslationSession(
            service = TranslationService(provider),
            batchLines = if (args.contains("gemini")) 32 else 24,
        )
    } else {
        null
    }
    // One recogniser per worker: the ONNX graphs are shared by the process, but each keeps its own
    // scratch buffers and a chapter run reads several strips at once.
    val ocrs = (0 until workers).map { newOcr() }
    println(
        "backend=${if (args.contains("gemini")) model else "google-free"} " +
            "mode=${if (chapterMode) "chapter" else "page"} workers=$workers slices=$slices heap=${heapMb}MB " +
            "budget=${budgetMb}MB pixels=$maxPixels speed=$speed " +
            "ocr=${ocrs.all { it != null }} filler=${filler != null}",
    )
    val started = System.nanoTime()
    val results = ArrayList<String>()
    runBlocking {
        val index = AtomicInteger(0)
        (0 until workers).map { worker ->
            async(Dispatchers.Default) {
                val ocr = ocrs[worker]
                while (true) {
                    val position = index.getAndIncrement()
                    if (position >= files.size) break
                    val name = files[position]
                    val line = runOne(
                        name = name,
                        maxPixels = maxPixels,
                        speed = speed,
                        base = base,
                        measurer = measurer,
                        filler = filler,
                        ocr = ocr,
                        translator = session ?: TranslationService(provider),
                        index = position,
                        slices = slices,
                        printAll = printAll,
                    )
                    synchronized(results) { results += line }
                }
            }
        }.awaitAll()
    }
    val wall = (System.nanoTime() - started) / 1_000_000
    session?.close()
    ocrs.forEach { (it as? AutoCloseable)?.close() }
    (filler as? AutoCloseable)?.close()
    println(results.sortedBy { it.substringBefore(' ') }.joinToString("\n"))
    println(
        "TOTAL wall=${wall}ms strips=${files.size} slices=$slices calls=${provider.calls} " +
            "lines=${provider.lines} reused=${session?.reusedCount ?: 0} sharedCalls=${session?.callCount ?: 0}",
    )
    File("out-webperf").mkdirs()
    File("out-webperf/chapter-${if (chapterMode) "chapter" else "page"}-w$workers.txt").writeText(
        "mode=${if (chapterMode) "chapter" else "page"} workers=$workers slices=$slices wall=${wall}ms " +
            "calls=${provider.calls} lines=${provider.lines} reused=${session?.reusedCount ?: 0}\n" +
            results.joinToString("\n") + "\n",
    )
}

private fun newOcr(): DesktopPaddleOcr? {
    val onnx = File("app/src/main/assets/onnx")
    val det = File(onnx, "tiny_det.onnx")
    val dict = File(onnx, "small_rec_dict.json")
    val rec = listOf(File(onnx, "small_rec.onnx"), File("models/small_rec.onnx")).firstOrNull { it.isFile }
    return if (det.isFile && rec != null && dict.isFile) {
        DesktopPaddleOcr(det.toPath(), rec.toPath(), dict.toPath())
    } else {
        null
    }
}

private suspend fun runOne(
    name: String,
    maxPixels: Int,
    speed: TranslationSpeedPreset,
    base: PipelineOptions,
    measurer: AwtTextMeasurer,
    filler: MiganBackgroundFiller?,
    ocr: DesktopPaddleOcr?,
    translator: com.manhwatranslate.core.translate.RegionTranslator,
    index: Int,
    slices: Int,
    printAll: Boolean = false,
): String {
    val file = File(name)
    val bytes = file.readBytes()
    val bounds = ImageIO.createImageInputStream(bytes.inputStream()).use { input ->
        val reader = ImageIO.getImageReaders(input).next()
        reader.input = input
        reader.getWidth(0) to reader.getHeight(0)
    }
    val plan = planImage(bounds.first, bounds.second, maxPixels)
    val decodeBegan = System.nanoTime()
    val source = ImageIO.read(bytes.inputStream()).toArgbImage()
    val decoded = if (plan.width != source.width || plan.height != source.height) {
        val scaled = java.awt.image.BufferedImage(plan.width, plan.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = scaled.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(source.toBufferedImage(), 0, 0, plan.width, plan.height, null)
        g.dispose()
        scaled.toArgbImage()
    } else {
        source
    }
    val decodeMs = (System.nanoTime() - decodeBegan) / 1_000_000
    val parts = if (slices <= 1) listOf(decoded) else {
        val step = decoded.height / slices
        (0 until slices).map { part ->
            val top = part * step
            val bottom = if (part == slices - 1) decoded.height else top + step
            decoded.crop(com.manhwatranslate.core.geometry.RectI(0, top, decoded.width, bottom))
        }
    }
    val stage = LinkedHashMap<PipelineStage, Long>()
    var regions = 0
    val began = System.nanoTime()
    var lastPart: ArgbImage? = null
    for (part in parts) {
        val options = WebPipelineProfile.options(base, speed, part.height)
        val pipeline = TranslationPipeline(
            recognizer = ocr ?: GroundTruthRecognizer(emptyList()),
            translationService = translator,
            measurer = measurer,
            compositor = Java2DCompositor(measurer),
            backgroundFiller = filler,
        )
        var last: PipelineStage? = null
        var since = System.nanoTime()
        val result = pipeline.process(part, options) { progress: PipelineProgress ->
            if (progress.stage != last) {
                val now = System.nanoTime()
                last?.let { stage[it] = (stage[it] ?: 0L) + (now - since) }
                last = progress.stage
                since = now
            }
        }
        val now = System.nanoTime()
        last?.let { stage[it] = (stage[it] ?: 0L) + (now - since) }
        regions += result.regions.size
        if (printAll) {
            result.regions.forEach { region ->
                val translation = result.translations.firstOrNull { it.regionId == region.id }
                println("  [${region.box}] \"${region.text.take(46)}\" -> \"${translation?.translatedText?.take(60)}\"")
            }
        }
        lastPart = result.image
    }
    val total = (System.nanoTime() - began) / 1_000_000
    File("out-webperf").mkdirs()
    lastPart?.let { ImageIO.write(it.toBufferedImage(), "png", File("out-webperf/ch${index + 1}-translated.png")) }
    return "${file.name} ${bounds.first}x${bounds.second} -> ${plan.width}x${plan.height}x$slices " +
        "decode+scale=${decodeMs}ms pipeline=${total}ms regions=$regions " +
        stage.entries.joinToString(" ") { "${it.key}=${it.value / 1_000_000}ms" }
}
