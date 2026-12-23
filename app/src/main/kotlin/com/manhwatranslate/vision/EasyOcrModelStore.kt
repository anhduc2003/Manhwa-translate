package com.manhwatranslate.vision

import android.content.Context
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.translate.DownloadProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Manages the EasyOCR gen2 CRNN recognizers that replaced the legacy OCR packs.
 *
 * The Latin/Vietnamese model ships inside the APK so the new engine works offline on first launch.
 * The English, Korean, Japanese and Simplified Chinese models are fetched once from the pinned
 * Hugging Face repositories; every download is checked against its exact byte count and SHA-256.
 * The detector is the bundled CTD-1024 comic text segmenter, so no legacy OCR graph is used.
 */
class EasyOcrModelStore(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val rootDir: File get() = File(appContext.filesDir, "easyocr_models").apply { mkdirs() }

    enum class ScriptGroup { LATIN, KOREAN, JAPANESE, CHINESE }

    sealed class ModelSource {
        abstract val key: String

        data class DiskFile(val file: File) : ModelSource() {
            override val key: String get() = "file:${file.absolutePath}"
        }

        data class BundledAsset(val assetPath: String) : ModelSource() {
            override val key: String get() = "asset:$assetPath"
        }
    }

    data class Pack(
        val id: String,
        val label: String,
        val hint: String,
        val approxSizeMb: Int,
        val script: ScriptGroup,
        val charsetAsset: String,
        val modelUrl: String = "",
        val modelBytes: Long = 0L,
        val modelSha256: String = "",
        val bundledModelAsset: String? = null,
    ) {
        val isBuiltIn: Boolean get() = bundledModelAsset != null
    }

    data class ResolvedFiles(
        val modelSource: ModelSource,
        val charsetSource: ModelSource,
        val packId: String,
    )

    fun packForId(id: String): Pack = PRESETS.firstOrNull { it.id == id } ?: PRESETS.first()

    fun dirForPack(packId: String): File = File(rootDir, packId)

    fun isPackInstalled(packId: String): Boolean {
        val pack = packForId(packId)
        if (pack.isBuiltIn) return true
        val model = File(dirForPack(pack.id), MODEL_FILE)
        return model.isFile && model.length() == pack.modelBytes
    }

    fun packBytes(packId: String): Long {
        val dir = dirForPack(packId)
        if (!dir.isDirectory) return 0L
        return dir.listFiles()?.filter { !it.name.startsWith(".") }?.sumOf { it.length() } ?: 0L
    }

    /**
     * Picks the recognizer for [script]. A selected pack that is not installed falls back to the
     * bundled Latin model for Latin pages; for a CJK page it falls back to another installed pack
     * for that script, and returns null when none is available so the caller can use ML Kit.
     */
    fun resolve(settings: AppSettings, script: SourceScript): ResolvedFiles? {
        val selected = packForId(settings.onnxOcrPackId)
        val target = when (script) {
            SourceScript.AUTO -> selected.script
            SourceScript.LATIN -> ScriptGroup.LATIN
            SourceScript.KOREAN -> ScriptGroup.KOREAN
            SourceScript.JAPANESE -> ScriptGroup.JAPANESE
            SourceScript.CHINESE -> ScriptGroup.CHINESE
        }
        val candidates = buildList {
            if (selected.script == target) add(selected)
            addAll(PRESETS.filter { it.script == target && it.id != selected.id })
        }
        val pack = candidates.firstOrNull { isPackInstalled(it.id) } ?: return null
        val modelSource = if (pack.isBuiltIn) {
            ModelSource.BundledAsset(pack.bundledModelAsset!!)
        } else {
            ModelSource.DiskFile(File(dirForPack(pack.id), MODEL_FILE))
        }
        return ResolvedFiles(
            modelSource = modelSource,
            charsetSource = ModelSource.BundledAsset(pack.charsetAsset),
            packId = pack.id,
        )
    }

    suspend fun downloadPack(
        packId: String,
        onStageProgress: (stageLabel: String, progress: DownloadProgress) -> Unit,
    ) {
        val pack = packForId(packId)
        if (pack.isBuiltIn) return
        val dir = dirForPack(pack.id).apply { mkdirs() }
        val target = File(dir, MODEL_FILE)
        val prefix = "Mô hình EasyOCR (${pack.label})"
        val fetched = ModelFetch.ensure(
            context = appContext,
            target = target,
            assetPath = null,
            url = pack.modelUrl,
            bytes = pack.modelBytes,
            sha256 = pack.modelSha256,
            onProgress = { fraction -> onStageProgress(prefix, DownloadProgress(fraction)) },
        ) ?: throw IOException("Không tải được mô hình EasyOCR: ${pack.label}")
        if (fetched.length() != pack.modelBytes) {
            fetched.delete()
            throw IOException("Mô hình EasyOCR tải về không đủ dung lượng")
        }
    }

    fun deletePack(packId: String) {
        if (packForId(packId).isBuiltIn) return
        dirForPack(packId).deleteRecursively()
    }

    companion object {
        const val MODEL_FILE = "model.onnx"

        fun downloadPlan(pack: Pack): List<Triple<String, String, String>> =
            if (pack.isBuiltIn || pack.modelUrl.isBlank()) {
                emptyList()
            } else {
                listOf(Triple("Mô hình EasyOCR (${pack.label})", pack.modelUrl, MODEL_FILE))
            }

        val PRESETS: List<Pack> = listOf(
            Pack(
                id = "latin",
                label = "Latin / Tiếng Việt (EasyOCR Gen2 · tích hợp sẵn)",
                hint = "Bộ đọc CRNN 352 ký tự: tiếng Việt, Anh, Tây Ban Nha, Pháp... chạy ngay không cần tải.",
                approxSizeMb = 15,
                script = ScriptGroup.LATIN,
                charsetAsset = "onnx/easyocr/latin_g2.txt",
                modelBytes = ModelRelease.EASYOCR_LATIN_BYTES,
                modelSha256 = ModelRelease.EASYOCR_LATIN_SHA256,
                bundledModelAsset = "onnx/easyocr/${ModelRelease.EASYOCR_LATIN_FILE}",
            ),
            Pack(
                id = "english",
                label = "Tiếng Anh (EasyOCR Gen2 · tải thêm)",
                hint = "Bộ đọc CRNN 97 ký tự chuyên truyện Anh, nét in và chữ cách điệu.",
                approxSizeMb = 15,
                script = ScriptGroup.LATIN,
                charsetAsset = "onnx/easyocr/english_g2.txt",
                modelUrl = ModelRelease.EASYOCR_ENGLISH_URL,
                modelBytes = ModelRelease.EASYOCR_ENGLISH_BYTES,
                modelSha256 = ModelRelease.EASYOCR_ENGLISH_SHA256,
            ),
            Pack(
                id = "korean",
                label = "Tiếng Hàn (EasyOCR Gen2 · tải thêm)",
                hint = "Bộ đọc CRNN 1.009 ký tự Hangul, đọc truyện Hàn.",
                approxSizeMb = 16,
                script = ScriptGroup.KOREAN,
                charsetAsset = "onnx/easyocr/korean_g2.txt",
                modelUrl = ModelRelease.EASYOCR_KOREAN_URL,
                modelBytes = ModelRelease.EASYOCR_KOREAN_BYTES,
                modelSha256 = ModelRelease.EASYOCR_KOREAN_SHA256,
            ),
            Pack(
                id = "japanese",
                label = "Tiếng Nhật (EasyOCR Gen2 · tải thêm)",
                hint = "Bộ đọc CRNN 2.215 ký tự Kanji/Kana, đọc manga.",
                approxSizeMb = 17,
                script = ScriptGroup.JAPANESE,
                charsetAsset = "onnx/easyocr/japanese_g2.txt",
                modelUrl = ModelRelease.EASYOCR_JAPANESE_URL,
                modelBytes = ModelRelease.EASYOCR_JAPANESE_BYTES,
                modelSha256 = ModelRelease.EASYOCR_JAPANESE_SHA256,
            ),
            Pack(
                id = "chinese",
                label = "Trung giản thể (EasyOCR Gen2 · tải thêm)",
                hint = "Bộ đọc CRNN 6.719 ký tự Hán, đọc manhua.",
                approxSizeMb = 22,
                script = ScriptGroup.CHINESE,
                charsetAsset = "onnx/easyocr/zh_sim_g2.txt",
                modelUrl = ModelRelease.EASYOCR_CHINESE_URL,
                modelBytes = ModelRelease.EASYOCR_CHINESE_BYTES,
                modelSha256 = ModelRelease.EASYOCR_CHINESE_SHA256,
            ),
        )
    }
}
