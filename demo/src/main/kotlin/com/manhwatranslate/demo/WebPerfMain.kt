package com.manhwatranslate.demo

import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.erase.MiganBackgroundFiller
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.PipelineProgress
import com.manhwatranslate.core.model.PipelineStage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.core.render.RenderStyle
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import com.manhwatranslate.core.web.WebPipelineProfile
import kotlinx.coroutines.runBlocking
import java.io.File
import javax.imageio.ImageIO

/**
 * Times the web reader's profile on a tall, text-heavy strip, stage by stage.
 *
 * Run with `./gradlew :demo:webPerf -Pargs="4 out  [auto|diffusion|solid|patch|model] [none|fill]
 * [fast|balanced|quality]"`: four copies of the synthetic page stacked into one 800x6240 strip by
 * default, an erase mode, whether the MI-GAN filler from `models/` is wired in, and the speed
 * preset the reader would use. The output is the time each pipeline stage took, how many times
 * the OCR and the translation backend were called, and the rendered page.
 */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val copies = args.getOrNull(0)?.toIntOrNull() ?: 4
    val outputDir = File(args.getOrNull(1) ?: "out-webperf").apply { mkdirs() }
    val measurer = AwtTextMeasurer()
    val one = SyntheticPage(measurer).render(width = 800, height = 1560)
    val tall = ArgbImage(800, 1560 * copies, IntArray(800 * 1560 * copies))
    val texts = ArrayList<SyntheticPage.GroundTruthText>()
    for (copy in 0 until copies) {
        val offset = copy * 1560
        val piece = one.image.toArgbImage()
        tall.blit(piece, 0, offset)
        one.texts.forEach { truth ->
            texts += truth.copy(
                box = truth.box.translated(0, offset),
                lines = truth.lines.map { it.copy(box = it.box.translated(0, offset)) },
            )
        }
    }
    ImageIO.write(tall.toBufferedImage(), "png", File(outputDir, "source.png"))

    val eraseMode = when (args.getOrNull(2)?.lowercase()) {
        "solid" -> EraseMode.SOLID
        "diffusion" -> EraseMode.DIFFUSION
        "patch" -> EraseMode.PATCH
        "model" -> EraseMode.MODEL
        else -> EraseMode.AUTO
    }
    val base = PipelineOptions(
        script = SourceScript.AUTO,
        target = TranslationLanguage.VIETNAMESE,
        eraseMode = eraseMode,
        render = RenderStyle(),
    )
    val speed = when (args.getOrNull(4)?.lowercase()) {
        "quality" -> TranslationSpeedPreset.QUALITY
        "fast" -> TranslationSpeedPreset.FAST
        else -> TranslationSpeedPreset.BALANCED
    }
    val web = WebPipelineProfile.options(base, speed, tall.height)
    println("page ${tall.width}x${tall.height}, tile=${web.maxTileHeight}, band=${web.maxBandHeight}")

    val recognizer = TimedRecognizer(GroundTruthRecognizer(texts))
    val provider = TimedProvider(PhrasebookTranslator(Phrasebook.ENGLISH_TO_VIETNAMESE))
    val filler = if (args.getOrNull(3) == "fill") {
        val model = DesktopInpaintModel(File("models/migan-core-fp16.onnx").toPath())
        MiganBackgroundFiller(model)
    } else {
        null
    }
    val pipeline = TranslationPipeline(
        recognizer = recognizer,
        translationService = TranslationService(provider),
        measurer = measurer,
        compositor = Java2DCompositor(measurer),
        backgroundFiller = filler,
    )

    val stage = HashMap<PipelineStage, Long>()
    var last: PipelineStage? = null
    var since = System.nanoTime()
    val started = System.nanoTime()
    val result = runBlocking {
        pipeline.process(tall, web) { progress: PipelineProgress ->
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
    val total = (now - started) / 1_000_000
    println("total=${total}ms regions=${result.regions.size} warnings=${result.warnings}")
    stage.forEach { (key, nanos) -> println("  $key=${nanos / 1_000_000}ms") }
    println("  recognise=${recognizer.millis}ms (${recognizer.calls} calls)")
    println("  translate=${provider.millis}ms (${provider.calls} calls)")
    ImageIO.write(result.image.toBufferedImage(), "png", File(outputDir, "translated.png"))
}

private class TimedRecognizer(private val delegate: TileRecognizer) : TileRecognizer {
    var millis = 0L
    var calls = 0

    override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
        val began = System.nanoTime()
        calls++
        return delegate.recognize(tile, script).also { millis += (System.nanoTime() - began) / 1_000_000 }
    }
}

private class TimedProvider(private val delegate: TranslationProvider) : TranslationProvider {
    var millis = 0L
    var calls = 0
    override val id: String get() = delegate.id
    override val displayName: String get() = delegate.displayName
    override val recommendedBatchSize: Int get() = delegate.recommendedBatchSize

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> {
        val began = System.nanoTime()
        calls++
        kotlinx.coroutines.delay(300)
        return delegate.translate(texts, sourceLanguage, target)
            .also { millis += (System.nanoTime() - began) / 1_000_000 }
    }
}
