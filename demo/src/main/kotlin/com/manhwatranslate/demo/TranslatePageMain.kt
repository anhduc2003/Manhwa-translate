package com.manhwatranslate.demo

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.DialogueIssueKind
import com.manhwatranslate.core.translate.DialoguePolish
import com.manhwatranslate.core.translate.DialogueQuality
import com.manhwatranslate.core.translate.LlmPrompt
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.scan.RegionGrouper
import com.manhwatranslate.core.scan.RegionSplitter
import de.kherud.llama.InferenceParameters
import de.kherud.llama.LlamaModel
import de.kherud.llama.ModelParameters
import de.kherud.llama.Pair
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.imageio.ImageIO
import kotlin.system.exitProcess

/**
 * Translates the boxes an OCR pass found on one real page with the same GGUF prompt and repair
 * gate the app runs, then writes the pair file `:demo:realPage -Ptranslations=` reads.
 *
 * Run after `:demo:realPage` has written `*-ocr-auto.json`:
 *   ./gradlew :demo:translatePage -Pargs="page.jpg ocr-auto.json pairs.json model.gguf"
 */

@Serializable
private data class PageBox(
    val text: String,
    val score: Float = 0f,
    val x0: Int = 0,
    val y0: Int = 0,
    val x1: Int = 0,
    val y1: Int = 0,
)

@Serializable
private data class PageOcr(
    val width: Int = 0,
    val height: Int = 0,
    val boxes: List<PageBox> = emptyList(),
)

fun main(args: Array<String>) {
    val code = try {
        runPage(args)
        0
    } catch (error: Throwable) {
        error.printStackTrace()
        1
    }
    // llama.cpp leaves a non-daemon worker behind.
    exitProcess(code)
}

private fun runPage(args: Array<String>) {
    val imageFile = args.getOrNull(0) ?: error("cần page.jpg")
    val ocrFile = args.getOrNull(1) ?: error("cần ocr.json")
    val outFile = args.getOrNull(2) ?: error("cần pairs.json")
    val modelPath = args.getOrNull(3) ?: error("cần model.gguf")
    val threads = args.getOrNull(4)?.toIntOrNull() ?: Runtime.getRuntime().availableProcessors()

    val ocr = Json { ignoreUnknownKeys = true }.decodeFromString(PageOcr.serializer(), File(ocrFile).readText())
    val source = ImageIO.read(File(imageFile)).toArgbImage()
    val lines = ocr.boxes.filter { it.text.isNotBlank() }.mapIndexed { index, box ->
        TextRegion(
            id = index,
            box = RectI(box.x0, box.y0, box.x1, box.y1),
            lines = listOf(TextLine(RectI(box.x0, box.y0, box.x1, box.y1), box.text)),
            text = box.text,
            script = SourceScript.LATIN,
        )
    }
    val regions = RegionSplitter.split(source, RegionGrouper.group(source, lines))
    val texts = regions.map { it.text.trim() }.filter { it.isNotEmpty() }
    println("Trang ${ocr.width}x${ocr.height} · ${lines.size} dòng OCR · ${texts.size} bong bóng")

    val tuning = TranslationTuning(speedPreset = TranslationSpeedPreset.BALANCED)
    val model = LlamaModel(
        ModelParameters()
            .setModel(modelPath)
            .setCtxSize(tuning.speedPreset.llmCtxSize)
            .setBatchSize(256)
            .setUbatchSize(256)
            .setThreads(threads)
            .setThreadsBatch(threads)
            .setGpuLayers(0)
            .skipWarmup(),
    )

    val translations = LinkedHashMap<String, String>()
    try {
        val context = TranslationContext(
            pageIndex = 1,
            pageCount = 1,
            chapterTitle = File(ocrFile).nameWithoutExtension,
            sourceLines = texts.distinct(),
        )
        val pending = texts.distinct()
        for (batch in pending.chunked(4)) {
            val system = LlmPrompt.system(TranslationLanguage.VIETNAMESE, tuning, compact = true, source = SourceScript.LATIN)
            val user = LlmPrompt.user(batch, context, maxContextLines = 40, maxContextChars = 2_000)
            val raw = generate(model, buildPrompt(model, system, user), maxPredict(batch), tuning.llmTemperature)
            val parsed = runCatching { LlmPrompt.parse(raw, batch.size) }.getOrElse {
                println("  mô hình phá định dạng ở nhóm ${batch.size}: ${it.message}")
                emptyList()
            }
            batch.forEachIndexed { index, source ->
                val line = parsed.getOrNull(index)
                    ?: runCatching {
                        val single = generate(
                            model,
                            buildPrompt(model, system, LlmPrompt.user(listOf(source), context)),
                            maxPredict(listOf(source)),
                            tuning.llmTemperature,
                        )
                        LlmPrompt.parse(single, 1).first()
                    }.getOrElse { source }
                translations[source] = DialoguePolish.polish(source, line, TranslationLanguage.VIETNAMESE)
            }
        }

        var repaired = 0
        for ((source, draft) in translations.toList()) {
            if (repaired >= 8) break
            val issues = DialogueQuality.inspect(source, draft, TranslationLanguage.VIETNAMESE)
            if (DialogueQuality.blocking(issues).isEmpty()) continue
            repaired++
            val system = LlmPrompt.system(TranslationLanguage.VIETNAMESE, tuning, compact = true, source = SourceScript.LATIN)
            val fixed = runCatching {
                val raw = generate(
                    model,
                    buildPrompt(model, system, LlmPrompt.repairUser(source, draft, issues, TranslationLanguage.VIETNAMESE)),
                    maxPredict(listOf(source)),
                    0.1f,
                )
                DialoguePolish.polish(source, DialoguePolish.firstDialogueBlock(raw), TranslationLanguage.VIETNAMESE)
            }.getOrNull() ?: continue
            val after = DialogueQuality.blocking(
                DialogueQuality.inspect(source, fixed, TranslationLanguage.VIETNAMESE),
            )
            if (after.none { it.kind == DialogueIssueKind.MARKUP_LEAK } &&
                after.size < DialogueQuality.blocking(issues).size
            ) {
                translations[source] = fixed
            }
        }
    } finally {
        model.close()
    }

    val pairs = translations.map { (source, target) -> listOf(source, target) }
    File(outFile).writeText(Json.encodeToString(pairs))
    println("\nBản dịch (${pairs.size} câu):")
    translations.forEach { (source, target) ->
        println("  EN: $source")
        println("  VI: $target")
    }
    println("\nĐã ghi $outFile")
}

private fun maxPredict(texts: List<String>): Int =
    (texts.sumOf { it.length } * 2.4f + texts.size * 24).toInt().coerceIn(96, 360)

private fun generate(model: LlamaModel, prompt: String, maxPredict: Int, temperature: Float): String {
    val params = InferenceParameters(prompt)
        .setTemperature(temperature)
        .setTopP(0.9f)
        .setRepeatPenalty(1.16f)
        .setRepeatLastN(48)
        .setNPredict(maxPredict)
        .setStopStrings(
            "</s>",
            "<|im_end|>",
            "<|eot_id|>",
            "<end_of_turn>",
            "<|end|>",
            "<|endoftext|>",
        )
    val sb = StringBuilder()
    for (token in model.generate(params)) sb.append(token.text)
    return sb.toString()
}

private fun buildPrompt(model: LlamaModel, system: String, user: String): String {
    val templated = runCatching {
        model.applyTemplate(InferenceParameters("").setMessages(system, listOf(Pair("user", user))))
    }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: runCatching {
            model.applyTemplate(InferenceParameters("").setMessages("", listOf(Pair("user", "$system\n\n$user"))))
        }.getOrNull().orEmpty()
    val trimmed = templated.trimEnd()
    return when {
        trimmed.endsWith("<|im_end|>") -> "$trimmed\n<|im_start|>assistant\n"
        trimmed.endsWith("<|eot_id|>") -> "$trimmed<|start_header_id|>assistant<|end_header_id|>\n\n"
        trimmed.endsWith("<end_of_turn>") -> "$trimmed\n<start_of_turn>model\n"
        else -> templated
    }
}
