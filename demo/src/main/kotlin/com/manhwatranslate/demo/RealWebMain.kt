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
        val provider = object : TranslationProvider {
            override val id = "fake"
            override val displayName = "Fake"
            override val recommendedBatchSize = 24
            override suspend fun translate(
                texts: List<String>,
                sourceLanguage: SourceScript,
                target: TranslationLanguage,
            ): List<String> {
                kotlinx.coroutines.delay(400)
                return texts.map { "BẢN DỊCH $it" }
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
        println(
            "${file.name} ${bounds.first}x${bounds.second} -> ${plan.width}x${plan.height} " +
                "(${plan.pixels / 1_000_000} MP) decode+scale=${decodeMs}ms pipeline=${total}ms " +
                "encode=${encodeMs}ms regions=${result.regions.size} " +
                stage.entries.joinToString(" ") { "${it.key}=${it.value / 1_000_000}ms" },
        )
        if (result.warnings.isNotEmpty()) println("  warnings: ${result.warnings.take(4)}")
    }
    (ocr as? AutoCloseable)?.close()
}
