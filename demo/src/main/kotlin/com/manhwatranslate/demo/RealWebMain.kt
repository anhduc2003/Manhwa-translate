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
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import com.manhwatranslate.core.web.PageMemory
import com.manhwatranslate.core.web.WebPipelineProfile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import javax.imageio.ImageIO

/** Times the web reader's profile on a real chapter strip, stage by stage. */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val files = args.filter { it.endsWith(".jpg") || it.endsWith(".png") }
    val speed = when {
        args.contains("quality") -> TranslationSpeedPreset.QUALITY
        args.contains("fast") -> TranslationSpeedPreset.FAST
        else -> TranslationSpeedPreset.BALANCED
    }
    val heapMb = 512L
    val budgetMb = PageMemory.budgetMb(192, heapMb * 1024 * 1024)
    val caps = when (speed) {
        TranslationSpeedPreset.QUALITY -> 8_500_000
        TranslationSpeedPreset.FAST -> 5_000_000
        else -> 6_500_000
    }
    val maxPixels = PageMemory.pagePixels(caps, budgetMb)
    val ocr = run {
        val onnx = File("app/src/main/assets/onnx")
        val det = File(onnx, "tiny_det.onnx")
        val dict = File(onnx, "small_rec_dict.json")
        val rec = listOf(File(onnx, "small_rec.onnx"), File("models/small_rec.onnx")).firstOrNull { it.isFile }
        if (det.isFile && rec != null && dict.isFile) {
            DesktopPaddleOcr(det.toPath(), rec.toPath(), dict.toPath())
        } else {
            null
        }
    }
    val measurer = AwtTextMeasurer()
    val base = PipelineOptions(
        script = SourceScript.AUTO,
        target = TranslationLanguage.VIETNAMESE,
        eraseMode = EraseMode.AUTO,
        render = RenderStyle(),
    )
    val filler = File("models/migan-core-fp16.onnx").takeIf { it.isFile }?.let {
        MiganBackgroundFiller(DesktopInpaintModel(it.toPath()))
    }
    println("heap=${heapMb}MB budget=${budgetMb}MB pixels=$maxPixels speed=$speed ocr=${ocr != null} filler=${filler != null}")
    for (name in files) {
        val file = File(name)
        val bytes = file.readBytes()
        val bounds = javax.imageio.ImageIO.createImageInputStream(bytes.inputStream()).use { input ->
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
        val options = WebPipelineProfile.options(base, speed, decoded.height)
        // The app's default backend (FREE_AUTO -> Google's public endpoint), called exactly the
        // way the reader calls it, so the rendered page shows a real translation.
        val provider = object : TranslationProvider {
            override val id = "google_free"
            override val displayName = "Google Dịch (miễn phí)"
            override val recommendedBatchSize = 24
            override suspend fun translate(
                texts: List<String>,
                sourceLanguage: SourceScript,
                target: TranslationLanguage,
            ): List<String> {
                val fields = texts.joinToString("&") { "q=" + java.net.URLEncoder.encode(it, "UTF-8") }
                val code = when (sourceLanguage) {
                    SourceScript.KOREAN -> "ko"
                    SourceScript.JAPANESE -> "ja"
                    SourceScript.CHINESE -> "zh-CN"
                    else -> "en"
                }
                val connection = java.net.URI(
                    "https://translate.googleapis.com/translate_a/t?client=gtx&sl=$code&tl=vi&ie=UTF-8&oe=UTF-8",
                ).toURL().openConnection()
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.connectTimeout = 15000
                connection.readTimeout = 20000
                connection.outputStream.use { it.write(fields.toByteArray()) }
                val raw = connection.inputStream.bufferedReader().readText()
                val element = kotlinx.serialization.json.Json.parseToJsonElement(raw)
                // The endpoint answers either one string per line or a [text, romanisation, ...]
                // row per line; the app's own provider accepts both.
                val values = (element as kotlinx.serialization.json.JsonArray).map { entry ->
                    when (entry) {
                        is kotlinx.serialization.json.JsonArray ->
                            (entry.firstOrNull() as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
                        is kotlinx.serialization.json.JsonPrimitive -> entry.content
                        else -> ""
                    }
                }
                return if (values.size != texts.size) texts else values
            }
        }
        val pipeline = TranslationPipeline(
            recognizer = ocr ?: GroundTruthRecognizer(emptyList()),
            translationService = TranslationService(provider),
            measurer = measurer,
            compositor = Java2DCompositor(measurer),
            backgroundFiller = filler,
        )
        val stage = LinkedHashMap<PipelineStage, Long>()
        var last: PipelineStage? = null
        var since = System.nanoTime()
        val began = System.nanoTime()
        val result = runBlocking {
            pipeline.process(decoded, options) { progress: PipelineProgress ->
                if (progress.stage != last) {
                    val now = System.nanoTime()
                    last?.let { stage[it] = (stage[it] ?: 0L) + (now - since) }
                    last = progress.stage
                    since = now
                }
            }
        }
        val now = System.nanoTime()
        last?.let { stage[it] = (stage[it] ?: 0L) + (now - since) }
        val total = (now - began) / 1_000_000
        val encodeBegan = System.nanoTime()
        val out = java.io.ByteArrayOutputStream()
        ImageIO.write(result.image.toBufferedImage(), "jpg", out)
        val encodeMs = (System.nanoTime() - encodeBegan) / 1_000_000
        File("out-webperf").mkdirs()
        result.image.toBufferedImage().let { rendered ->
            ImageIO.write(rendered, "png", File("out-webperf/${file.nameWithoutExtension}-translated.png"))
            val source = decoded.toBufferedImage()
            for ((n, region) in result.regions.take(4).withIndex()) {
                val pad = 40
                val x = (region.box.left - pad).coerceAtLeast(0)
                val y = (region.box.top - pad).coerceAtLeast(0)
                val w = (region.box.width + pad * 2).coerceAtMost(rendered.width - x)
                val h = (region.box.height + pad * 2).coerceAtMost(rendered.height - y)
                if (w <= 0 || h <= 0) continue
                val before = source.getSubimage(x, y, w, h)
                val after = rendered.getSubimage(x, y, w, h)
                val pair = java.awt.image.BufferedImage(w * 2 + 12, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
                val g = pair.createGraphics()
                g.color = java.awt.Color(30, 30, 30)
                g.fillRect(0, 0, pair.width, pair.height)
                g.drawImage(before, 0, 0, null)
                g.drawImage(after, w + 12, 0, null)
                g.dispose()
                ImageIO.write(pair, "png", File("out-webperf/${file.nameWithoutExtension}-bubble$n.png"))
            }
        }
        println(
            "${file.name} ${bounds.first}x${bounds.second} -> ${plan.width}x${plan.height} " +
                "(${plan.pixels / 1_000_000} MP) decode+scale=${decodeMs}ms pipeline=${total}ms " +
                "encode=${encodeMs}ms regions=${result.regions.size} " +
                stage.entries.joinToString(" ") { "${it.key}=${it.value / 1_000_000}ms" },
        )
        if (result.warnings.isNotEmpty()) println("  warnings: ${result.warnings.take(4)}")
        result.regions.take(4).forEach { region ->
            val translation = result.translations.firstOrNull { it.regionId == region.id }
            println("  [${region.box}] \"${region.text.take(48)}\" -> \"${translation?.translatedText?.take(64)}\"" )
        }
    }
    (ocr as? AutoCloseable)?.close()
}
