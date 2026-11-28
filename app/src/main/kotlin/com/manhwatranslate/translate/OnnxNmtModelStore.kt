package com.manhwatranslate.translate

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/**
 * Manages open-source ONNX Neural Machine Translation models (`NLLB-200`, `OPUS-MT EN->VI`)
 * stored locally on the phone with resumable downloads and zero server/API dependency.
 */
class OnnxNmtModelStore(
    context: Context,
    private val httpClient: OkHttpClient = ModelDownloader.client(),
) {
    private val appContext = context.applicationContext
    private val rootDir: File get() = File(appContext.filesDir, "nmt_models").apply { mkdirs() }

    data class Pack(
        val id: String,
        val label: String,
        val hint: String,
        val approxSizeMb: Int,
        val supportsCjkKorean: Boolean,
        val encoderUrl: String,
        val decoderUrl: String,
        val tokenizerUrl: String,
        val configUrl: String,
    )

    data class ResolvedPack(
        val pack: Pack,
        val encoderFile: File,
        val decoderFile: File,
        val tokenizerFile: File,
        val configFile: File?,
    )

    fun packForId(id: String): Pack = PRESETS.firstOrNull { it.id == id } ?: PRESETS.first()

    fun dirForPack(packId: String): File = File(rootDir, packId)

    fun isPackInstalled(packId: String): Boolean {
        val dir = dirForPack(packForId(packId).id)
        return File(dir, ENCODER_FILE).let { it.isFile && it.length() > 1024L } &&
            File(dir, DECODER_FILE).let { it.isFile && it.length() > 1024L } &&
            File(dir, TOKENIZER_FILE).let { it.isFile && it.length() > 100L }
    }

    fun resolve(packId: String): ResolvedPack? {
        val pack = packForId(packId)
        val dir = dirForPack(pack.id)
        val enc = File(dir, ENCODER_FILE)
        val dec = File(dir, DECODER_FILE)
        val tok = File(dir, TOKENIZER_FILE)
        if (!enc.isFile || !dec.isFile || !tok.isFile) return null
        val cfg = File(dir, CONFIG_FILE).takeIf { it.isFile && it.length() > 0L }
        return ResolvedPack(pack, enc, dec, tok, cfg)
    }

    suspend fun downloadPack(
        packId: String,
        onStageProgress: (stageLabel: String, progress: DownloadProgress) -> Unit,
    ) {
        val pack = packForId(packId)
        val dir = dirForPack(pack.id).apply { mkdirs() }
        val files = listOf(
            Triple("Cấu hình & từ vựng", pack.configUrl, CONFIG_FILE),
            Triple("Bộ tách từ (tokenizer.json)", pack.tokenizerUrl, TOKENIZER_FILE),
            Triple("Mạng mã hoá (Encoder)", pack.encoderUrl, ENCODER_FILE),
            Triple("Mạng giải mã (Decoder)", pack.decoderUrl, DECODER_FILE),
        )
        for ((index, entry) in files.withIndex()) {
            val (label, url, fileName) = entry
            val prefix = "[${index + 1}/${files.size}] $label"
            ModelDownloader.downloadFileTo(
                client = httpClient,
                targetDir = dir,
                url = url,
                explicitFileName = fileName,
                onProgress = { progress -> onStageProgress(prefix, progress) },
            )
            val saved = File(dir, fileName)
            if (fileName.endsWith(".json")) {
                val head = withContext(Dispatchers.IO) { saved.bufferedReader().use { it.readLine()?.trimStart().orEmpty() } }
                if (!head.startsWith("{")) {
                    saved.delete()
                    throw IOException("File $fileName tải về không đúng định dạng JSON.")
                }
            }
        }
    }

    companion object {
        const val ENCODER_FILE = "encoder.onnx"
        const val DECODER_FILE = "decoder.onnx"
        const val TOKENIZER_FILE = "tokenizer.json"
        const val CONFIG_FILE = "config.json"

        val PRESETS: List<Pack> = listOf(
            Pack(
                id = "vinai_en2vi",
                label = "VinAI Translate v2 · Anh → Việt SOTA (~477 MB)",
                hint = "VinAI Research: chuyên biệt Anh → Tiếng Việt tự nhiên nhất cho hội thoại truyện chữ Anh.",
                approxSizeMb = 477,
                supportsCjkKorean = false,
                encoderUrl = "https://huggingface.co/huuquyet/vinai-translate-en2vi-v2/resolve/main/onnx/encoder_model_quantized.onnx",
                decoderUrl = "https://huggingface.co/huuquyet/vinai-translate-en2vi-v2/resolve/main/onnx/decoder_model_quantized.onnx",
                tokenizerUrl = "https://huggingface.co/huuquyet/vinai-translate-en2vi-v2/resolve/main/tokenizer.json",
                configUrl = "https://huggingface.co/huuquyet/vinai-translate-en2vi-v2/resolve/main/config.json",
            ),
            Pack(
                id = "envit5",
                label = "VietAI EnViT5 · Anh → Việt nhanh (~305 MB)",
                hint = "VietAI (MTet + PhoMT): nhẹ & nhanh gấp ~3x NLLB, dịch câu thoại Tiếng Việt mượt.",
                approxSizeMb = 305,
                supportsCjkKorean = false,
                encoderUrl = "https://huggingface.co/huuquyet/envit5-translation/resolve/main/onnx/encoder_model_quantized.onnx",
                decoderUrl = "https://huggingface.co/huuquyet/envit5-translation/resolve/main/onnx/decoder_model_quantized.onnx",
                tokenizerUrl = "https://huggingface.co/huuquyet/envit5-translation/resolve/main/tokenizer.json",
                configUrl = "https://huggingface.co/huuquyet/envit5-translation/resolve/main/config.json",
            ),
            Pack(
                id = "nllb_600m",
                label = "NLLB-200 600M Đa ngữ · Hàn/Nhật/Trung/Anh (~865 MB)",
                hint = "Meta AI (MIT) + Manhwa Casual Tuning: tách vế thông minh chống rớt chữ, dịch đa ngữ Hàn/Nhật/Trung/Anh mượt hơn.",
                approxSizeMb = 865,
                supportsCjkKorean = true,
                encoderUrl = "https://huggingface.co/Xenova/nllb-200-distilled-600M/resolve/main/onnx/encoder_model_quantized.onnx",
                decoderUrl = "https://huggingface.co/Xenova/nllb-200-distilled-600M/resolve/main/onnx/decoder_model_quantized.onnx",
                tokenizerUrl = "https://huggingface.co/Xenova/nllb-200-distilled-600M/resolve/main/tokenizer.json",
                configUrl = "https://huggingface.co/Xenova/nllb-200-distilled-600M/resolve/main/config.json",
            ),
            Pack(
                id = "opus_en_vi",
                label = "OPUS-MT · Anh → Việt siêu nhẹ (~101 MB)",
                hint = "Helsinki-NLP: gói nhỏ gọn cho máy cấu hình yếu đọc truyện Tiếng Anh.",
                approxSizeMb = 101,
                supportsCjkKorean = false,
                encoderUrl = "https://huggingface.co/Xenova/opus-mt-en-vi/resolve/main/onnx/encoder_model_quantized.onnx",
                decoderUrl = "https://huggingface.co/Xenova/opus-mt-en-vi/resolve/main/onnx/decoder_model_quantized.onnx",
                tokenizerUrl = "https://huggingface.co/Xenova/opus-mt-en-vi/resolve/main/tokenizer.json",
                configUrl = "https://huggingface.co/Xenova/opus-mt-en-vi/resolve/main/config.json",
            ),
        )
    }
}
