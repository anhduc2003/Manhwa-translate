package com.manhwatranslate.translate

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.TensorInfo
import com.manhwatranslate.core.model.AccelerationMode
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.translate.ComicStyleLocalizer
import com.manhwatranslate.core.translate.ComicTextNormalizer
import com.manhwatranslate.core.translate.OnnxNmtTokenizer
import com.manhwatranslate.core.translate.TranslationFailure
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.vision.OnnxAccelerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * Fully on-device open-source Seq2Seq neural machine translator (`NLLB-200`, `VinAI Translate v2`,
 * `VietAI EnViT5`, `OPUS-MT`) running encoder-decoder ONNX models via [OnnxAccelerator]
 * (CPU SIMD / GPU NNAPI) with:
 * - Configurable speed/quality beam search (`Beam 1 / 3 / 5`) & minimum length coverage guard so
 *   clauses and short exclamations never drop silently.
 * - OCR de-hyphenation + clause segmentation (`ComicTextNormalizer.splitClauses`) for multi-sentence bubbles.
 * - Casual Vietnamese manhwa/manga localization, pronouns, uncensored sharpness & custom glossary
 *   applied without needing to reload the ONNX sessions.
 */
class OnnxNmtTranslationProvider(
    val packId: String,
    private val modelStore: OnnxNmtModelStore,
    private val accelerator: OnnxAccelerator,
    private val tuningProvider: () -> TranslationTuning = { TranslationTuning() },
) : TranslationProvider, Closeable {

    override val id: String = "onnx-nmt"
    override val displayName: String = "AI Dịch ONNX"
    override val recommendedBatchSize: Int = 8

    private data class LoadedSessions(
        val encoder: OnnxAccelerator.ManagedSession,
        val decoder: OnnxAccelerator.ManagedSession,
        val tokenizer: OnnxNmtTokenizer,
        val modeAtLoad: AccelerationMode,
    ) : Closeable {
        override fun close() {
            runCatching { encoder.close() }
            runCatching { decoder.close() }
        }
    }

    private data class Beam(
        val tokens: IntArray,
        val logProb: Float,
        val finished: Boolean,
    ) {
        fun normalizedScore(prefixLen: Int, lengthPenaltyAlpha: Float): Float {
            val genLen = (tokens.size - prefixLen).coerceAtLeast(1).toFloat()
            val lengthPenalty = ((5f + genLen) / 6f).pow(lengthPenaltyAlpha)
            return logProb / lengthPenalty
        }
    }

    private val mutex = Mutex()
    private var loaded: LoadedSessions? = null

    private fun ensureLoaded(): LoadedSessions {
        val currentMode = accelerator.mode
        loaded?.let { existing ->
            if (existing.modeAtLoad == currentMode) return existing
            existing.close()
            loaded = null
        }

        val resolved = modelStore.resolve(packId)
            ?: throw TranslationFailure(
                "Chưa tải gói AI Dịch ONNX (${modelStore.packForId(packId).label}). " +
                    "Hãy vào Cài đặt → AI Dịch ONNX để tải về máy.",
                transient = false,
            )

        return try {
            val tokenizer = OnnxNmtTokenizer.parse(
                tokenizerJson = resolved.tokenizerFile.readText(Charsets.UTF_8),
                configJson = resolved.configFile?.readText(Charsets.UTF_8),
            )
            val enc = accelerator.openFromFile(
                modelName = "NMT Encoder (${resolved.pack.id})",
                filePath = resolved.encoderFile.absolutePath,
                preferGpuForAuto = false,
            )
            val dec = accelerator.openFromFile(
                modelName = "NMT Decoder (${resolved.pack.id})",
                filePath = resolved.decoderFile.absolutePath,
                preferGpuForAuto = false,
            )
            LoadedSessions(enc, dec, tokenizer, currentMode).also { loaded = it }
        } catch (error: Throwable) {
            throw TranslationFailure(
                "Không nạp được model ONNX NMT (${error.message ?: error.javaClass.simpleName})",
                cause = error,
                transient = false,
            )
        }
    }

    override suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> {
        if (texts.isEmpty()) return emptyList()
        val tuning = tuningProvider()
        return mutex.withLock {
            withContext(Dispatchers.Default) {
                val bundle = ensureLoaded()
                val pack = modelStore.packForId(packId)
                if (!pack.supportsCjkKorean && target != TranslationLanguage.VIETNAMESE) {
                    throw TranslationFailure(
                        "Gói ${pack.label} chỉ dịch Tiếng Anh → Tiếng Việt. Hãy chọn NLLB-200 600M cho ngôn ngữ khác.",
                        transient = false,
                    )
                }

                val outputs = ArrayList<String>(texts.size)
                for (rawText in texts) {
                    if (!currentCoroutineContext().isActive) {
                        throw CancellationException("Người dùng đã huỷ dịch ONNX")
                    }
                    val trimmed = rawText.trim()
                    if (trimmed.isEmpty()) {
                        outputs += rawText
                        continue
                    }
                    if (!pack.supportsCjkKorean && hasCjkOrHangul(trimmed)) {
                        throw TranslationFailure(
                            "Gói ${pack.label} chỉ dịch chữ Anh/Latinh. Hãy chọn NLLB-200 600M để dịch chữ Hàn/Nhật/Trung.",
                            transient = false,
                        )
                    }
                    outputs += translateBubble(bundle, trimmed, sourceLanguage, target, tuning)
                }
                outputs
            }
        }
    }

    private suspend fun translateBubble(
        bundle: LoadedSessions,
        rawText: String,
        script: SourceScript,
        target: TranslationLanguage,
        tuning: TranslationTuning,
    ): String {
        val cleanText = ComicTextNormalizer.normalize(rawText)
        val clauses = ComicTextNormalizer.splitClauses(cleanText)
        val translatedClauses = if (clauses.size <= 1) {
            listOf(translateClause(bundle, cleanText, script, target, tuning))
        } else {
            clauses.map { clause -> translateClause(bundle, clause, script, target, tuning) }
        }
        val joined = translatedClauses.joinToString(" ") { it.trim() }.trim()
        val localized = ComicStyleLocalizer.localize(
            translated = joined,
            source = rawText,
            target = target,
            tuning = tuning,
        )
        return localized.ifBlank { rawText }
    }

    private suspend fun translateClause(
        bundle: LoadedSessions,
        cleanClause: String,
        script: SourceScript,
        target: TranslationLanguage,
        tuning: TranslationTuning,
    ): String {
        val tok = bundle.tokenizer
        val srcTag = when (tok.architecture) {
            OnnxNmtTokenizer.ArchType.NLLB -> OnnxNmtTokenizer.detectNllbSourceLang(cleanClause, script)
            OnnxNmtTokenizer.ArchType.MBART -> "en_XX"
            else -> null
        }
        val srcIds = tok.encode(cleanClause, srcLangToken = srcTag)
        if (srcIds.isEmpty()) return cleanClause

        val encSeqLen = srcIds.size
        val encIdsLong = LongArray(encSeqLen) { srcIds[it].toLong() }
        val encMaskLong = LongArray(encSeqLen) { 1L }
        val encShape = longArrayOf(1L, encSeqLen.toLong())

        val env = accelerator.env
        val encSession = bundle.encoder.session
        val encInputNames = encSession.inputNames

        val (encHiddenData, encHiddenShape) = OnnxTensor.createTensor(env, LongBuffer.wrap(encIdsLong), encShape).use { idTensor ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(encMaskLong), encShape).use { maskTensor ->
                val encInputs = buildMap<String, OnnxTensor> {
                    put("input_ids", idTensor)
                    if ("attention_mask" in encInputNames) put("attention_mask", maskTensor)
                }
                encSession.run(encInputs).use { result ->
                    val hidden = result[0] as? OnnxTensor
                        ?: throw TranslationFailure("Encoder ONNX không trả về tensor hidden_states", transient = false)
                    val shape = (hidden.info as? TensorInfo)?.shape
                        ?: longArrayOf(1L, encSeqLen.toLong(), 0L)
                    val data = FloatArray(hidden.floatBuffer.remaining())
                    hidden.floatBuffer.rewind()
                    hidden.floatBuffer.get(data)
                    data to shape
                }
            }
        }

        val speed = tuning.speedPreset
        val prefix = tok.decoderPrefix(targetNllbCode = target.nllbCode)
        val maxNewTokens = (encSeqLen * 3 + 12).coerceIn(28, 128)
        val contentTokens = (encSeqLen - 2).coerceAtLeast(1)
        val minTargetTokens = (contentTokens * speed.minCoverageRatio).toInt().coerceIn(2, maxNewTokens / 2)

        val outIds = runCatching {
            decodeBeam(
                bundle = bundle,
                encHiddenData = encHiddenData,
                encHiddenShape = encHiddenShape,
                encMaskLong = encMaskLong,
                encSeqLen = encSeqLen,
                prefix = prefix,
                minTargetTokens = minTargetTokens,
                maxNewTokens = maxNewTokens,
                beamWidth = speed.beamWidth,
                lengthPenaltyAlpha = speed.lengthPenalty,
            )
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            decodeBeam(
                bundle = bundle,
                encHiddenData = encHiddenData,
                encHiddenShape = encHiddenShape,
                encMaskLong = encMaskLong,
                encSeqLen = encSeqLen,
                prefix = prefix,
                minTargetTokens = minTargetTokens,
                maxNewTokens = maxNewTokens,
                beamWidth = 1,
                lengthPenaltyAlpha = speed.lengthPenalty,
            )
        }

        val decoded = tok.decode(outIds)
        return decoded.ifBlank { cleanClause }
    }

    private suspend fun decodeBeam(
        bundle: LoadedSessions,
        encHiddenData: FloatArray,
        encHiddenShape: LongArray,
        encMaskLong: LongArray,
        encSeqLen: Int,
        prefix: IntArray,
        minTargetTokens: Int,
        maxNewTokens: Int,
        beamWidth: Int,
        lengthPenaltyAlpha: Float,
    ): IntArray {
        val tok = bundle.tokenizer
        val env = accelerator.env
        val decSession = bundle.decoder.session
        val decInputNames = decSession.inputNames
        val hiddenDim = encHiddenShape.last()

        var beams = listOf(Beam(prefix, logProb = 0f, finished = false))
        val completed = ArrayList<Beam>(beamWidth * 2)

        for (step in 0 until maxNewTokens) {
            if (!currentCoroutineContext().isActive) {
                throw CancellationException("Người dùng đã huỷ dịch ONNX")
            }
            val active = beams.filter { !it.finished }
            if (active.isEmpty()) break

            val batch = active.size
            val curLen = active.first().tokens.size
            val decIdsFlat = LongArray(batch * curLen)
            for (b in 0 until batch) {
                val src = active[b].tokens
                val offset = b * curLen
                for (t in 0 until curLen) decIdsFlat[offset + t] = src[t].toLong()
            }

            // Tile encoder outputs cleanly to [batch, encSeqLen, ...] so all beams run in 1 ORT call.
            val batchedHidden = if (batch == 1) {
                encHiddenData
            } else {
                FloatArray(batch * encHiddenData.size).also { dst ->
                    for (b in 0 until batch) {
                        System.arraycopy(encHiddenData, 0, dst, b * encHiddenData.size, encHiddenData.size)
                    }
                }
            }
            val batchedMask = if (batch == 1) {
                encMaskLong
            } else {
                LongArray(batch * encSeqLen) { idx -> encMaskLong[idx % encSeqLen] }
            }

            val candidates = ArrayList<Beam>(batch * beamWidth * 2)

            OnnxTensor.createTensor(env, LongBuffer.wrap(decIdsFlat), longArrayOf(batch.toLong(), curLen.toLong())).use { decTensor ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(batchedHidden), longArrayOf(batch.toLong(), encSeqLen.toLong(), hiddenDim)).use { hiddenTensor ->
                    OnnxTensor.createTensor(env, LongBuffer.wrap(batchedMask), longArrayOf(batch.toLong(), encSeqLen.toLong())).use { maskTensor ->
                        val decInputs = buildMap<String, OnnxTensor> {
                            put("input_ids", decTensor)
                            if ("encoder_hidden_states" in decInputNames) put("encoder_hidden_states", hiddenTensor)
                            if ("encoder_attention_mask" in decInputNames) put("encoder_attention_mask", maskTensor)
                        }
                        decSession.run(decInputs).use { result ->
                            val outTensor = result[0] as? OnnxTensor ?: return prefix
                            val outShape = (outTensor.info as? TensorInfo)?.shape ?: return prefix
                            val vocabSize = outShape.last().toInt()
                            if (vocabSize <= 0) return prefix
                            val buf = outTensor.floatBuffer
                            val stepLogits = FloatArray(vocabSize)
                            // Guard against premature EOS truncation on long sentences before minimum coverage.
                            val eosPenalty = if (step < minTargetTokens) -3.2f else 0f

                            for (b in 0 until batch) {
                                val beam = active[b]
                                val blocked = blockedBy3Gram(beam.tokens)
                                buf.position((b * curLen + (curLen - 1)) * vocabSize)
                                buf.get(stepLogits)
                                if (eosPenalty != 0f && tok.eosTokenId in stepLogits.indices) {
                                    stepLogits[tok.eosTokenId] += eosPenalty
                                }
                                val topK = topKLogProbs(stepLogits, blocked, tok.padTokenId, beamWidth + 1)
                                for ((tokId, logP) in topK) {
                                    val nextTokens = beam.tokens + tokId
                                    val totalScore = beam.logProb + logP
                                    if (tokId == tok.eosTokenId) {
                                        completed += Beam(nextTokens, totalScore, finished = true)
                                    } else {
                                        candidates += Beam(nextTokens, totalScore, finished = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (candidates.isEmpty()) break
            beams = candidates
                .sortedByDescending { it.normalizedScore(prefix.size, lengthPenaltyAlpha) }
                .take(beamWidth)
            if (completed.size >= beamWidth && step >= minTargetTokens) {
                val bestCompleted = completed.maxOf { it.normalizedScore(prefix.size, lengthPenaltyAlpha) }
                val bestActive = beams.maxOf { it.normalizedScore(prefix.size, lengthPenaltyAlpha) }
                if (bestCompleted >= bestActive) break
            }
        }

        val winner = (completed + beams)
            .maxByOrNull { it.normalizedScore(prefix.size, lengthPenaltyAlpha) }
            ?: beams.first()
        return winner.tokens
    }

    private fun topKLogProbs(
        logits: FloatArray,
        blocked: Set<Int>,
        padId: Int,
        k: Int,
    ): List<Pair<Int, Float>> {
        var maxLogit = Float.NEGATIVE_INFINITY
        for (i in logits.indices) {
            if (i != padId && i !in blocked && logits[i] > maxLogit) maxLogit = logits[i]
        }
        var sumExp = 0.0
        for (i in logits.indices) {
            if (i != padId && i !in blocked) {
                val diff = logits[i] - maxLogit
                if (diff > -30f) sumExp += exp(diff.toDouble())
            }
        }
        val logZ = maxLogit + ln(sumExp.coerceAtLeast(1e-12)).toFloat()

        val topIds = IntArray(k) { -1 }
        val topScores = FloatArray(k) { Float.NEGATIVE_INFINITY }
        for (i in logits.indices) {
            if (i == padId || i in blocked) continue
            val lp = logits[i] - logZ
            if (lp > topScores[k - 1]) {
                var pos = k - 1
                while (pos > 0 && lp > topScores[pos - 1]) {
                    topScores[pos] = topScores[pos - 1]
                    topIds[pos] = topIds[pos - 1]
                    pos--
                }
                topScores[pos] = lp
                topIds[pos] = i
            }
        }
        return buildList(k) {
            for (i in 0 until k) {
                if (topIds[i] >= 0) add(topIds[i] to topScores[i])
            }
        }
    }

    /** Prevents 3-gram phrase loops without distorting probabilities of normal function words. */
    private fun blockedBy3Gram(generated: IntArray): Set<Int> {
        val n = generated.size
        if (n < 3) return emptySet()
        val prev2 = generated[n - 2]
        val prev1 = generated[n - 1]
        val blocked = HashSet<Int>(4)
        for (i in 0..n - 3) {
            if (generated[i] == prev2 && generated[i + 1] == prev1) {
                blocked += generated[i + 2]
            }
        }
        return blocked
    }

    private fun hasCjkOrHangul(text: String): Boolean = text.any { ch ->
        val c = ch.code
        c in 0xAC00..0xD7AF || c in 0x3040..0x30FF || c in 0x4E00..0x9FFF
    }

    override fun close() {
        loaded?.close()
        loaded = null
    }
}
