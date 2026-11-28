package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure-JVM HuggingFace `tokenizer.json` + `config.json` codec supporting on-device Seq2Seq NMT
 * architectures:
 * - **NLLB-200** (`m2m_100` + BPE): `[srcLang, ...tokens..., eos]` -> `[eos, tgtLang, ...]`
 * - **VinAI Translate v2** (`mbart` + Unigram): `[...tokens..., eos, en_XX]` -> `[vi_VN, ...]`
 * - **VietAI EnViT5** (`t5` + Unigram): `"en: "` prefix, strips `"vi:"` output
 * - **OPUS-MT** (`marian` + Unigram): `[...tokens..., eos]` -> `[pad/decStart, ...]`
 */
class OnnxNmtTokenizer private constructor(
    val modelType: ModelType,
    val architecture: ArchType,
    val eosTokenId: Int,
    val padTokenId: Int,
    val unkTokenId: Int,
    val decoderStartTokenId: Int,
    private val idToToken: Map<Int, String>,
    private val specialIds: Set<Int>,
    private val addedTokenIds: Map<String, Int>,
    private val bpeVocab: Map<String, Int>,
    private val mergeRanks: Map<Pair<String, String>, Int>,
    private val unigramScores: Map<String, Pair<Int, Float>>,
    private val maxUnigramLen: Int,
) {
    enum class ModelType { BPE, UNIGRAM }

    enum class ArchType { NLLB, MBART, T5, MARIAN }

    fun tokenId(token: String): Int? = addedTokenIds[token] ?: bpeVocab[token] ?: unigramScores[token]?.first

    fun decoderPrefix(targetNllbCode: String? = null, mbartTargetLang: String = "vi_VN"): IntArray =
        when (architecture) {
            ArchType.NLLB -> {
                val tgtId = targetNllbCode?.let(::tokenId)
                if (tgtId != null) intArrayOf(decoderStartTokenId, tgtId) else intArrayOf(decoderStartTokenId)
            }
            ArchType.MBART -> {
                val tgtId = tokenId(mbartTargetLang) ?: tokenId("vi_VN") ?: decoderStartTokenId
                intArrayOf(tgtId)
            }
            ArchType.T5, ArchType.MARIAN -> intArrayOf(decoderStartTokenId)
        }

    fun encode(text: String, srcLangToken: String? = null): IntArray {
        val base = ComicTextNormalizer.normalize(text)
            .replace(MULTI_SPACE, " ")
            .trim()
        val prepared = if (architecture == ArchType.T5 && base.isNotEmpty()) "en: $base" else base

        if (prepared.isEmpty()) {
            return when (architecture) {
                ArchType.NLLB -> {
                    val srcId = srcLangToken?.let(::tokenId) ?: unkTokenId
                    intArrayOf(srcId, eosTokenId)
                }
                ArchType.MBART -> {
                    val srcId = tokenId(srcLangToken ?: "en_XX") ?: tokenId("en_XX") ?: unkTokenId
                    intArrayOf(eosTokenId, srcId)
                }
                ArchType.T5, ArchType.MARIAN -> intArrayOf(eosTokenId)
            }
        }

        val ids = ArrayList<Int>(prepared.length / 2 + 6)
        if (architecture == ArchType.NLLB && srcLangToken != null) {
            tokenId(srcLangToken)?.let { ids += it }
        }

        when (modelType) {
            ModelType.BPE -> encodeBpe(prepared, ids)
            ModelType.UNIGRAM -> encodeUnigram(prepared, ids)
        }
        ids += eosTokenId
        if (architecture == ArchType.MBART) {
            val langId = tokenId(srcLangToken ?: "en_XX") ?: tokenId("en_XX")
            if (langId != null) ids += langId
        }
        return ids.toIntArray()
    }

    fun decode(ids: IntArray): String {
        val sb = StringBuilder()
        for (id in ids) {
            if (id == eosTokenId || id == padTokenId || id == decoderStartTokenId || id in specialIds) continue
            val token = idToToken[id] ?: continue
            sb.append(token)
        }
        val text = sb.toString()
            .replace(METASPACE, ' ')
            .replace(MULTI_SPACE, " ")
            .trim()
        return if (architecture == ArchType.T5) {
            text.replace(Regex("""^(?:vi|en)\s*:\s*""", RegexOption.IGNORE_CASE), "").trim()
        } else {
            text
        }
    }

    private fun encodeBpe(text: String, out: MutableList<Int>) {
        // HuggingFace Metaspace(add_prefix_space=true, replacement='▁') splits on whitespace first,
        // then applies SentencePiece BPE within each '▁' + word token independently.
        val words = text.split(' ').filter { it.isNotEmpty() }
        for (word in words) {
            val surface = "$METASPACE$word"
            val symbols = MutableList(surface.length) { surface[it].toString() }
            while (symbols.size >= 2) {
                var bestRank = Int.MAX_VALUE
                var bestIdx = -1
                for (i in 0 until symbols.size - 1) {
                    val rank = mergeRanks[symbols[i] to symbols[i + 1]]
                    if (rank != null && rank < bestRank) {
                        bestRank = rank
                        bestIdx = i
                    }
                }
                if (bestIdx < 0) break
                val merged = symbols[bestIdx] + symbols[bestIdx + 1]
                symbols[bestIdx] = merged
                symbols.removeAt(bestIdx + 1)
            }
            for (piece in symbols) {
                val id = bpeVocab[piece] ?: addedTokenIds[piece]
                if (id != null) {
                    out += id
                } else {
                    for (ch in piece) {
                        out += (bpeVocab[ch.toString()] ?: unkTokenId)
                    }
                }
            }
        }
    }

    private fun encodeUnigram(text: String, out: MutableList<Int>) {
        val words = text.split(' ').filter { it.isNotEmpty() }
        for (word in words) {
            val surface = "$METASPACE$word"
            val n = surface.length
            val bestScore = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
            val bestPrev = IntArray(n + 1) { -1 }
            val bestId = IntArray(n + 1) { unkTokenId }
            bestScore[0] = 0f

            for (end in 1..n) {
                val minStart = maxOf(0, end - maxUnigramLen)
                for (start in minStart until end) {
                    val prev = bestScore[start]
                    if (prev == Float.NEGATIVE_INFINITY) continue
                    val piece = surface.substring(start, end)
                    val entry = unigramScores[piece]
                    if (entry != null) {
                        val cand = prev + entry.second
                        if (cand > bestScore[end]) {
                            bestScore[end] = cand
                            bestPrev[end] = start
                            bestId[end] = entry.first
                        }
                    } else if (end - start == 1) {
                        val cand = prev - 100f
                        if (cand > bestScore[end]) {
                            bestScore[end] = cand
                            bestPrev[end] = start
                            bestId[end] = unkTokenId
                        }
                    }
                }
            }

            val reversed = ArrayList<Int>(n)
            var cursor = n
            while (cursor > 0) {
                val id = bestId[cursor]
                if (!(id == unkTokenId && reversed.lastOrNull() == unkTokenId)) {
                    reversed += id
                }
                val prev = bestPrev[cursor]
                if (prev < 0) break
                cursor = prev
            }
            for (i in reversed.lastIndex downTo 0) {
                out += reversed[i]
            }
        }
    }

    companion object {
        private const val METASPACE = '\u2581'
        private val MULTI_SPACE = Regex(" {2,}")
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun detectNllbSourceLang(text: String, hint: SourceScript): String {
            return when (hint) {
                SourceScript.KOREAN -> "kor_Hang"
                SourceScript.JAPANESE -> "jpn_Jpan"
                SourceScript.CHINESE -> "zho_Hans"
                SourceScript.LATIN -> "eng_Latn"
                SourceScript.AUTO -> {
                    var hangul = 0
                    var kana = 0
                    var cjk = 0
                    var latin = 0
                    for (ch in text) {
                        val code = ch.code
                        when {
                            code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F -> hangul++
                            code in 0x3040..0x30FF || code in 0x31F0..0x31FF -> kana++
                            code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> cjk++
                            ch.isLetter() && code < 0x0250 -> latin++
                        }
                    }
                    when {
                        hangul > 0 && hangul >= latin -> "kor_Hang"
                        kana > 0 -> "jpn_Jpan"
                        cjk > 0 && cjk >= latin -> "zho_Hans"
                        else -> "eng_Latn"
                    }
                }
            }
        }

        fun parse(tokenizerJson: String, configJson: String? = null): OnnxNmtTokenizer {
            val root = json.parseToJsonElement(tokenizerJson).jsonObject
            val cfg = configJson?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
            val model = root["model"]?.jsonObject
                ?: error("Thiếu mục 'model' trong tokenizer.json")
            val rawType = model["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val modelType = when (rawType) {
                "BPE" -> ModelType.BPE
                "Unigram" -> ModelType.UNIGRAM
                else -> error("Kiểu tokenizer không hỗ trợ: $rawType")
            }

            val addedIds = HashMap<String, Int>()
            val idToToken = HashMap<Int, String>()
            val specialIds = HashSet<Int>()
            root["added_tokens"]?.jsonArray?.forEach { elem ->
                val obj = elem.jsonObject
                val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return@forEach
                val content = obj["content"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                addedIds[content] = id
                idToToken[id] = content
                if (obj["special"]?.jsonPrimitive?.contentOrNull == "true") {
                    specialIds += id
                }
            }

            val rawArch = cfg?.get("model_type")?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
            val architecture = when {
                rawArch == "mbart" || "en_XX" in addedIds -> ArchType.MBART
                rawArch == "t5" || "<extra_id_0>" in addedIds -> ArchType.T5
                modelType == ModelType.BPE || rawArch == "m2m_100" -> ArchType.NLLB
                else -> ArchType.MARIAN
            }

            val bpeVocab = HashMap<String, Int>()
            val mergeRanks = HashMap<Pair<String, String>, Int>()
            val unigramScores = HashMap<String, Pair<Int, Float>>()
            var maxUnigramLen = 1

            if (modelType == ModelType.BPE) {
                model["vocab"]?.jsonObject?.forEach { (tok, idElem) ->
                    val id = idElem.jsonPrimitive.intOrNull ?: return@forEach
                    bpeVocab[tok] = id
                    idToToken.putIfAbsent(id, tok)
                }
                model["merges"]?.jsonArray?.forEachIndexed { idx, entry ->
                    when (entry) {
                        is JsonPrimitive -> {
                            val parts = entry.content.split(' ')
                            if (parts.size == 2) mergeRanks[parts[0] to parts[1]] = idx
                        }
                        is JsonArray -> {
                            if (entry.size == 2) {
                                val a = entry[0].jsonPrimitive.contentOrNull
                                val b = entry[1].jsonPrimitive.contentOrNull
                                if (a != null && b != null) mergeRanks[a to b] = idx
                            }
                        }
                        else -> Unit
                    }
                }
            } else {
                model["vocab"]?.jsonArray?.forEachIndexed { id, elem ->
                    val pair = elem.jsonArray
                    if (pair.size >= 2) {
                        val tok = pair[0].jsonPrimitive.contentOrNull ?: return@forEachIndexed
                        val score = pair[1].jsonPrimitive.floatOrNull ?: -10f
                        unigramScores[tok] = id to score
                        idToToken.putIfAbsent(id, tok)
                        if (tok.length > maxUnigramLen) maxUnigramLen = tok.length
                    }
                }
            }

            val defaultEos = when (architecture) {
                ArchType.NLLB, ArchType.MBART -> 2
                ArchType.T5 -> 1
                ArchType.MARIAN -> 0
            }
            val defaultPad = when (architecture) {
                ArchType.NLLB, ArchType.MBART -> 1
                ArchType.T5 -> 0
                ArchType.MARIAN -> (unigramScores.size.coerceAtLeast(1) - 1)
            }
            val defaultUnk = when (architecture) {
                ArchType.NLLB, ArchType.MBART -> 3
                ArchType.T5 -> 2
                ArchType.MARIAN -> 1
            }

            val eosId = cfg?.get("eos_token_id")?.jsonPrimitive?.intOrNull
                ?: addedIds["</s>"] ?: defaultEos
            val padId = cfg?.get("pad_token_id")?.jsonPrimitive?.intOrNull
                ?: addedIds["<pad>"] ?: defaultPad
            val unkId = model["unk_id"]?.jsonPrimitive?.intOrNull
                ?: addedIds["<unk>"] ?: defaultUnk
            val decStartId = cfg?.get("decoder_start_token_id")?.jsonPrimitive?.intOrNull
                ?: when (architecture) {
                    ArchType.MBART -> addedIds["vi_VN"] ?: eosId
                    ArchType.NLLB -> eosId
                    ArchType.T5, ArchType.MARIAN -> padId
                }

            return OnnxNmtTokenizer(
                modelType = modelType,
                architecture = architecture,
                eosTokenId = eosId,
                padTokenId = padId,
                unkTokenId = unkId,
                decoderStartTokenId = decStartId,
                idToToken = idToToken,
                specialIds = specialIds,
                addedTokenIds = addedIds,
                bpeVocab = bpeVocab,
                mergeRanks = mergeRanks,
                unigramScores = unigramScores,
                maxUnigramLen = maxUnigramLen,
            )
        }
    }
}
