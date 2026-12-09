package com.manhwatranslate.demo

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.AddressTerms
import com.manhwatranslate.core.translate.ChapterThread
import com.manhwatranslate.core.translate.DialoguePolish
import com.manhwatranslate.core.translate.DialogueQuality
import com.manhwatranslate.core.translate.DialogueIssue
import com.manhwatranslate.core.translate.DialogueIssueKind
import com.manhwatranslate.core.translate.LlmPrompt
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.TranslationPair
import com.manhwatranslate.core.translate.TranslationScore
import de.kherud.llama.InferenceParameters
import de.kherud.llama.LlamaModel
import de.kherud.llama.ModelParameters
import de.kherud.llama.Pair
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.system.exitProcess

/**
 * Measures the on-device GGUF translator against a professional Vietnamese reference instead of
 * eyeballing a page.
 *
 * Usage:
 *   ./gradlew :demo:translateBench -Pargs="Qwen2.5-1.5B-Instruct-Q4_K_M.gguf"
 *   ./gradlew :demo:translateBench -Pargs="model.gguf demo/src/main/resources/translate/ko-vi-manhwa.json --variants=base,gate"
 *
 * The fixture holds Korean webtoon dialogue and the Vietnamese a scanlator would print, so a
 * prompt or post-processing change can be kept only when chrF goes up and blocked bubbles go down.
 * `base` translates through the prompt the app uses; `gate` adds the per-line repair pass. The
 * provider also retries a whole broken batch without page context, which the app runs on devices.
 */

@Serializable
private data class BenchLine(val source: String, val reference: String)

@Serializable
private data class BenchPage(
    val id: String,
    val genre: String,
    val lines: List<BenchLine>,
    val lang: String = "ko",
)

@Serializable
private data class BenchFixture(val suite: String, val note: String = "", val pages: List<BenchPage>)

private data class Variant(
    val name: String,
    val repair: Boolean,
    val native: Boolean = false,
    val englishFrame: Boolean = false,
    /** Carry the pages already translated in this run, as the web reader does. */
    val chapterContext: Boolean = false,
    /** The one-screen prompt a 1.5B on-device model can actually follow. */
    val tightPrompt: Boolean = false,
    /** The exact prompt the app's on-device provider builds, with the chapter memory it sends. */
    val productionLocal: Boolean = false,
    /** Which half of the chapter memory this variant keeps, to price each one separately. */
    val localMemory: String = "both",
)

private data class VariantResult(
    val name: String,
    val chrF: Double,
    val blocking: Int,
    val lostEnding: Int,
    /** How many times the pronoun pair changed from one page to the next. */
    val voiceShifts: Int,
    val seconds: Double,
    val outputs: List<String>,
    val references: List<String>,
)

fun main(args: Array<String>) {
    // llama.cpp leaves a non-daemon worker behind, so every path must end the JVM itself.
    val code = try {
        runBench(args)
        0
    } catch (error: Throwable) {
        error.printStackTrace()
        1
    }
    exitProcess(code)
}

private fun runBench(args: Array<String>) {
    val options = args.filter { it.startsWith("--") }
        .associate { it.removePrefix("--").substringBefore('=') to it.substringAfter('=', "") }
    val positional = args.filterNot { it.startsWith("--") }
    val modelPath = positional.firstOrNull()
    if (modelPath == null) {
        System.err.println("Dùng: translateBench <model.gguf> [fixture.json] [--variants=base,gate] [--threads=4]")
        exitProcess(2)
    }
    val fixturePath = positional.getOrNull(1) ?: "demo/src/main/resources/translate/ko-vi-manhwa.json"
    val fixture = loadFixture(fixturePath)
    val threads = options["threads"]?.toIntOrNull() ?: Runtime.getRuntime().availableProcessors()
    val wanted = options["variants"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
    val variants = defaultVariants().filter { wanted == null || it.name in wanted }
    if (variants.isEmpty()) {
        System.err.println("Không có biến thể nào khớp --variants")
        exitProcess(2)
    }

    println("Mô hình : ${File(modelPath).name}")
    println("Bộ đề   : ${fixture.suite} · ${fixture.pages.sumOf { it.lines.size }} dòng · ${fixture.pages.size} trang")
    println("Biến thể: ${variants.joinToString { it.name }} · ${threads} luồng")
    println()

    val tuning = TranslationTuning()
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

    val results = ArrayList<VariantResult>()
    try {
        for (variant in variants) {
            results += runVariant(model, fixture, variant, tuning)
        }
    } finally {
        model.close()
    }

    printReport(fixture, results)
}

private fun defaultVariants(): List<Variant> = listOf(
    Variant(name = "base", repair = false),
    Variant(name = "gate", repair = true),
    // The app hands each page the pages before it; this variant measures that memory, so a
    // prompt or address-term change is kept only when chrF rises and the voice stops drifting.
    Variant(name = "chapter", repair = false, chapterContext = true),
    Variant(name = "tight", repair = false, tightPrompt = true),
    Variant(name = "local", repair = false, productionLocal = true, chapterContext = true),
    Variant(name = "localSig", repair = false, productionLocal = true, chapterContext = true, localMemory = "signals"),
    Variant(name = "localPrev", repair = false, productionLocal = true, chapterContext = true, localMemory = "previous"),
    Variant(name = "native", repair = false, native = true),
    Variant(name = "latin", repair = false, englishFrame = true),
)

private fun runVariant(
    model: LlamaModel,
    fixture: BenchFixture,
    variant: Variant,
    tuning: TranslationTuning,
): VariantResult {
    val outputs = ArrayList<String>()
    val references = ArrayList<String>()
    var blocking = 0
    var lostEnding = 0
    var voiceShifts = 0
    var lastVoice: String? = null
    val startedAt = System.nanoTime()

    val chapter = ChapterThread()
    for ((pageIndex, page) in fixture.pages.withIndex()) {
        val sources = page.lines.map { it.source }
        val pageScript = if (page.lang == "en") SourceScript.LATIN else SourceScript.KOREAN
        val context = if (variant.chapterContext) {
            chapter.context(
                stripIndex = pageIndex,
                pageUrl = "bench://${page.id}",
                pageCount = fixture.pages.size,
                chapterTitle = page.genre,
                sourceLines = sources,
            ).copy(addressSignals = AddressTerms.signals(sources, pageScript))
        } else {
            TranslationContext(
                pageIndex = pageIndex + 1,
                pageCount = fixture.pages.size,
                chapterTitle = page.genre,
                sourceLines = sources,
                addressSignals = AddressTerms.signals(sources, pageScript),
            )
        }
        val translated = if (variant.native) {
            sources.map { translateNative(model, it, tuning) }.toMutableList()
        } else {
            val baseSystem = if (variant.productionLocal) {
                LlmPrompt.localSystem(TranslationLanguage.VIETNAMESE, tuning, lineCount = sources.size, source = pageScript)
            } else if (variant.tightPrompt) {
                tightSystem(sources.size)
            } else {
                LlmPrompt.system(
                    target = TranslationLanguage.VIETNAMESE,
                    tuning = tuning,
                    compact = true,
                    source = pageScript,
                )
            }
            // An English page read by a model that was told it is translating Korean keeps the
            // Korean failure modes; this variant only changes the framing line.
            val system = if (variant.englishFrame) {
                baseSystem.replaceFirst(
                    "Bạn là dịch giả truyện tranh Hàn Quốc/Nhật Bản sang tiếng Việt.",
                    "Bạn là biên tập viên Việt hóa truyện tranh, đọc bản tiếng Anh của một trang manhwa/webtoon.",
                )
            } else {
                baseSystem
            }
            val user = when {
                variant.productionLocal -> LlmPrompt.localUser(
                    sources,
                    when (variant.localMemory) {
                        "signals" -> context.copy(recentPairs = emptyList())
                        "previous" -> context.copy(addressSignals = emptyList())
                        else -> context
                    },
                )
                variant.tightPrompt -> sources.mapIndexed { i, line -> "[[${i + 1}]] $line" }.joinToString("\n")
                else -> LlmPrompt.user(sources, context)
            }
            val raw = generate(model, buildPrompt(model, system, user), maxPredictFor(sources), tuning.llmTemperature)
            val parsed = runCatching { LlmPrompt.parse(raw, sources.size) }.getOrElse {
                println("  [${variant.name}/${page.id}] mô hình phá định dạng: ${it.message}")
                sources
            }
            parsed.mapIndexed { index, line ->
                DialoguePolish.polish(sources[index], line, TranslationLanguage.VIETNAMESE)
            }.toMutableList()
        }

        if (variant.chapterContext) {
            chapter.record(
                stripIndex = pageIndex,
                script = pageScript,
                translated = sources.indices.map { TranslationPair(sources[it], translated[it]) },
            )
        }

        if (variant.repair) {
            for (index in translated.indices) {
                val issues = DialogueQuality.inspect(sources[index], translated[index], TranslationLanguage.VIETNAMESE)
                if (DialogueQuality.blocking(issues).isEmpty()) continue
                val fixed = repairLine(model, sources[index], translated[index], issues, pageScript, tuning)
                if (fixed != null) {
                    val candidate = DialogueQuality.blocking(
                        DialogueQuality.inspect(sources[index], fixed, TranslationLanguage.VIETNAMESE),
                    )
                    if (candidate.none { it.kind == DialogueIssueKind.MARKUP_LEAK } &&
                        candidate.size < DialogueQuality.blocking(issues).size
                    ) {
                        translated[index] = fixed
                    }
                }
            }
        }

        for (index in sources.indices) {
            val issues = DialogueQuality.inspect(sources[index], translated[index], TranslationLanguage.VIETNAMESE)
            blocking += DialogueQuality.blocking(issues).size
            lostEnding += issues.count { it.kind == DialogueIssueKind.LOST_ENDING }
            outputs += translated[index]
            references += page.lines[index].reference
        }
        dominantVoice(translated)?.let { voice ->
            if (lastVoice != null && voice != lastVoice) voiceShifts++
            lastVoice = voice
        }
    }

    val seconds = (System.nanoTime() - startedAt) / 1_000_000_000.0
    return VariantResult(
        name = variant.name,
        chrF = TranslationScore.averageChrF(outputs, references),
        blocking = blocking,
        lostEnding = lostEnding,
        voiceShifts = voiceShifts,
        seconds = seconds,
        outputs = outputs,
        references = references,
    )
}

/**
 * Translation-specialised checkpoints (Hunyuan-MT, Seed-X) are trained on one instruction and one
 * segment at a time, so they are scored on that prompt; otherwise the report would measure the
 * scanlation prompt instead of the model.
 */
private fun translateNative(model: LlamaModel, source: String, tuning: TranslationTuning): String {
    val instruction = "Translate the following segment into Vietnamese, without additional explanation."
    val raw = generate(
        model = model,
        prompt = buildPrompt(model, system = "", user = "$instruction\n\n$source"),
        maxPredict = 160,
        temperature = tuning.llmTemperature,
    )
    return DialoguePolish.polish(source, DialoguePolish.firstDialogueBlock(raw), TranslationLanguage.VIETNAMESE)
}

private fun repairLine(
    model: LlamaModel,
    source: String,
    draft: String,
    issues: List<DialogueIssue>,
    sourceScript: SourceScript,
    tuning: TranslationTuning,
): String? {
    val system = LlmPrompt.system(
        TranslationLanguage.VIETNAMESE,
        tuning,
        compact = true,
        source = sourceScript,
    )
    val user = LlmPrompt.repairUser(source, draft, issues)
    val raw = generate(
        model,
        buildPrompt(model, system, user),
        maxPredict = (source.length * (tuning.speedPreset.llmPredictMultiplier + 0.5f)).toInt().coerceIn(32, 128),
        temperature = 0.1f,
    )
    val answer = DialoguePolish.firstDialogueBlock(raw)
    if (answer.isBlank()) return null
    return DialoguePolish.polish(source, answer, TranslationLanguage.VIETNAMESE)
}

private fun maxPredictFor(texts: List<String>): Int {
    val budget = texts.sumOf { it.length }
    return (budget * TranslationTuning().speedPreset.llmPredictMultiplier + texts.size * 24)
        .toInt()
        .coerceIn(64, 320)
}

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
    for (token in model.generate(params)) {
        sb.append(token.text)
    }
    return sb.toString()
}

private fun buildPrompt(model: LlamaModel, system: String, user: String): String {
    val templated = runCatching {
        model.applyTemplate(
            InferenceParameters("").setMessages(system, listOf(Pair("user", user))),
        )
    }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: runCatching {
            model.applyTemplate(
                InferenceParameters("").setMessages("", listOf(Pair("user", "$system\n\n$user"))),
            )
        }.getOrNull().orEmpty()

    val trimmed = templated.trimEnd()
    return when {
        trimmed.endsWith("<|im_end|>") -> "$trimmed\n<|im_start|>assistant\n"
        trimmed.endsWith("<|eot_id|>") -> "$trimmed<|start_header_id|>assistant<|end_header_id|>\n\n"
        trimmed.endsWith("<end_of_turn>") -> "$trimmed\n<start_of_turn>model\n"
        else -> templated
    }
}

/**
 * The pair a page's dialogue settled into, when both halves are used at least twice. Two pages
 * that answer the same question with different pairs are the seam a reader notices, so the
 * report counts the changes instead of only the chrF.
 */
/**
 * The prompt a 1.5B phone model can follow. The long scanlation prompt is written for a cloud
 * model: on-device it fills half the context window, and a small model answers by echoing the
 * prompt's own example lines instead of translating.
 */
private fun tightSystem(count: Int): String = """
    Dịch ${'$'}count dòng thoại manhwa Hàn Quốc sang tiếng Việt tự nhiên, ngắn gọn như bong bóng truyện.
    Xuất đúng ${'$'}count dòng, mỗi dòng mở đầu bằng [[1]], [[2]]… theo đúng thứ tự đầu vào.
    Mỗi dòng chỉ là câu thoại tiếng Việt: không lời dẫn "Anh nói:", không ngoặc kép, không giải thích, không chép câu gốc.
    Xưng hô: mỗi cặp quan hệ dùng một cặp đại từ nhất quán (tôi–cậu, em–anh, con–mẹ…); tao–mày chỉ khi nguyên văn thô lỗ; ta–ngươi chỉ khi cổ trang.
""".trimIndent()

private fun dominantVoice(lines: List<String>): String? {
    if (lines.isEmpty()) return null
    val text = lines.joinToString("\n")
    var best: String? = null
    var bestScore = 1
    for (pair in VOICE_PAIRS) {
        val score = minOf(countTerm(text, pair.first), countTerm(text, pair.second))
        if (score > bestScore) {
            bestScore = score
            best = "${pair.first}–${pair.second}"
        }
    }
    return best
}

private fun countTerm(text: String, term: String): Int =
    Regex("""(?<![\\p{L}\\p{N}])""" + Regex.escape(term) + """(?![\\p{L}\\p{N}])""", RegexOption.IGNORE_CASE)
        .findAll(text)
        .count()

private val VOICE_PAIRS = listOf(
    "tao" to "mày",
    "tôi" to "cậu",
    "ta" to "ngươi",
    "em" to "anh",
    "em" to "chị",
    "anh" to "em",
    "tôi" to "anh",
    "tôi" to "chị",
    "mình" to "cậu",
)

private fun loadFixture(path: String): BenchFixture {
    val json = Json { ignoreUnknownKeys = true }
    val file = File(path)
    val text = if (file.isFile) file.readText() else {
        TranslateBenchMarker::class.java.classLoader
            .getResourceAsStream("translate/ko-vi-manhwa.json")
            ?.bufferedReader()
            ?.readText()
            ?: error("Không tìm thấy bộ đề $path")
    }
    return json.decodeFromString(BenchFixture.serializer(), text)
}

private object TranslateBenchMarker

private fun printReport(fixture: BenchFixture, results: List<VariantResult>) {
    val references = results.first().references
    println()
    println("──────────────────────────────────────────────────────────────────────")
    println("Bản dịch theo biến thể (đối chiếu bản tham chiếu)")
    println("──────────────────────────────────────────────────────────────────────")
    var cursor = 0
    for (page in fixture.pages) {
        println("\n▸ ${page.id} — ${page.genre}")
        for (line in page.lines) {
            println("  Hàn : ${line.source}")
            println("  Tham: ${line.reference}")
            for (result in results) {
                println("  ${result.name.padEnd(8)}: ${result.outputs[cursor]}")
            }
            cursor++
        }
    }

    println()
    println("──────────────────────────────────────────────────────────────────────")
    println("%-10s %8s %10s %14s %10s %8s".format("biến thể", "chrF", "lỗi nặng", "mất dấu cuối", "đổi cặp", "giây"))
    for (result in results) {
        println(
            "%-10s %8.3f %10d %14d %10d %8.1f".format(
                result.name,
                result.chrF,
                result.blocking,
                result.lostEnding,
                result.voiceShifts,
                result.seconds,
            ),
        )
    }
    val referenceLines = references.size
    println()
    println("$referenceLines dòng · chrF càng cao càng sát bản tham chiếu")
}
