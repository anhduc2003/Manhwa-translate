package com.manhwatranslate.vision

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.translate.DownloadProgress
import com.manhwatranslate.translate.ModelDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/**
 * Manages on-device PaddleOCR ONNX models:
 * - Built-in bundled models inside `assets/onnx/` (`tiny_det.onnx`, `tiny_rec.onnx`, `small_rec.onnx`,
 *   `tiny_rec_dict.json`, `small_rec_dict.json`) that work immediately offline with zero server/download.
 * - Optional extra language packs (e.g. Korean Hangul) and custom user-imported `.onnx`/dict files.
 */
class OnnxOcrModelStore(
    context: Context,
    private val httpClient: OkHttpClient = ModelDownloader.client(),
) {
    private val appContext = context.applicationContext
    private val rootDir: File get() = File(appContext.filesDir, "ocr_models").apply { mkdirs() }

    enum class FileKind(val defaultFileName: String) {
        DET("det_custom.onnx"),
        REC("rec_custom.onnx"),
        DICT("dict_custom.txt"),
    }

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
        val detUrl: String = "",
        val recUrl: String = "",
        val dictUrl: String? = null,
        val bundledDetAsset: String? = null,
        val bundledRecAsset: String? = null,
        val bundledDictAsset: String? = null,
        /** Pinned size and digest of [recUrl] when it is this repository's own graph. */
        val recBytes: Long = 0L,
        val recSha256: String = "",
    ) {
        val isBuiltIn: Boolean get() = bundledRecAsset != null
    }

    data class ResolvedFiles(
        val detSource: ModelSource?,
        val recSource: ModelSource?,
        val dictSource: ModelSource?,
        val packId: String,
    ) {
        val isReady: Boolean get() = recSource != null
        val usesCustomFiles: Boolean
            get() = (detSource as? ModelSource.DiskFile)?.file?.name == FileKind.DET.defaultFileName ||
                (recSource as? ModelSource.DiskFile)?.file?.name == FileKind.REC.defaultFileName ||
                (dictSource as? ModelSource.DiskFile)?.file?.name == FileKind.DICT.defaultFileName
    }

    data class ImportedFile(
        val kind: FileKind,
        val path: String,
        val displayName: String,
        val bytes: Long,
    )

    fun packForId(id: String): Pack = PRESETS.firstOrNull { it.id == id } ?: PRESETS.first()

    fun dirForPack(packId: String): File = File(rootDir, packId)

    fun isPackInstalled(packId: String): Boolean {
        val pack = packForId(packId)
        if (pack.isBuiltIn) return true
        val dir = dirForPack(pack.id)
        val recOk = File(dir, REC_FILE).isFile && File(dir, REC_FILE).length() > 0L
        val dictOk = pack.dictUrl == null || (File(dir, DICT_FILE).isFile && File(dir, DICT_FILE).length() > 0L)
        return recOk && dictOk
    }

    fun packBytes(packId: String): Long {
        val dir = dirForPack(packId)
        if (!dir.isDirectory) return 0L
        return dir.listFiles()?.filter { !it.name.startsWith(".") }?.sumOf { it.length() } ?: 0L
    }

    fun resolve(settings: AppSettings): ResolvedFiles {
        val pack = packForId(settings.onnxOcrPackId)
        val packDir = dirForPack(pack.id)
        val customDet = settings.onnxOcrDetPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        val customRec = settings.onnxOcrRecPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        val customDict = settings.onnxOcrDictPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }

        val det = customDet?.let { ModelSource.DiskFile(it) }
            ?: File(packDir, DET_FILE).takeIf { it.isFile && it.length() > 0L }?.let { ModelSource.DiskFile(it) }
            ?: pack.bundledDetAsset?.let { ModelSource.BundledAsset(it) }
            ?: ModelSource.BundledAsset(BUNDLED_TINY_DET)

        val rec = customRec?.let { ModelSource.DiskFile(it) }
            ?: File(packDir, REC_FILE).takeIf { it.isFile && it.length() > 0L }?.let { ModelSource.DiskFile(it) }
            ?: pack.bundledRecAsset?.let { ModelSource.BundledAsset(it) }

        val dict = customDict?.let { ModelSource.DiskFile(it) }
            ?: File(packDir, DICT_FILE).takeIf { it.isFile && it.length() > 0L }?.let { ModelSource.DiskFile(it) }
            ?: pack.bundledDictAsset?.let { ModelSource.BundledAsset(it) }

        // A pack that is chosen but not downloaded yet, or whose download failed, still leaves the
        // app able to read a page: the smallest recognizer this build carries answers instead, which
        // is why the bundled tiny pair is never a wasted megabyte.
        val tiny = ModelSource.BundledAsset(BUNDLED_TINY_REC)
        return ResolvedFiles(
            detSource = det,
            recSource = rec ?: tiny,
            dictSource = dict ?: if (rec == null) ModelSource.BundledAsset(BUNDLED_TINY_DICT) else null,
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
        val plan = downloadPlan(pack)
        for ((index, entry) in plan.withIndex()) {
            val (stage, url, fileName) = entry
            val prefix = "[${index + 1}/${plan.size}] $stage"
            if (fileName == REC_FILE && pack.recSha256.isNotEmpty()) {
                ModelFetch.ensure(
                    context = appContext,
                    target = File(dir, fileName),
                    assetPath = pack.bundledRecAsset,
                    url = url,
                    bytes = pack.recBytes,
                    sha256 = pack.recSha256,
                    onProgress = { fraction -> onStageProgress(prefix, DownloadProgress(fraction)) },
                ) ?: throw IOException("Không tải được mô hình nhận dạng chữ")
            } else {
                ModelDownloader.downloadFileTo(
                    client = httpClient,
                    targetDir = dir,
                    url = url,
                    explicitFileName = fileName,
                    onProgress = { progress -> onStageProgress(prefix, progress) },
                )
            }
        }
    }

    suspend fun importCustomFile(uri: Uri, kind: FileKind): ImportedFile = withContext(Dispatchers.IO) {
        val dir = File(rootDir, "custom").apply { mkdirs() }
        val target = File(dir, kind.defaultFileName)
        val temp = File(dir, ".${kind.defaultFileName}.tmp")
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IOException("Không đọc được file đã chọn")
        input.use { src ->
            temp.outputStream().use { dst -> src.copyTo(dst, 64 * 1024) }
        }
        if (temp.length() == 0L) {
            temp.delete()
            throw IOException("File trống hoặc không hợp lệ")
        }
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            temp.delete()
            throw IOException("Không lưu được file vào bộ nhớ ứng dụng")
        }
        val name = queryDisplayName(uri) ?: target.name
        ImportedFile(kind, target.absolutePath, name, target.length())
    }

    fun deletePack(packId: String) {
        if (packForId(packId).isBuiltIn) return
        dirForPack(packId).deleteRecursively()
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme != "content") return uri.lastPathSegment
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (col >= 0 && cursor.moveToFirst()) cursor.getString(col) else null
                }
        }.getOrNull()
    }

    companion object {
        const val DET_FILE = "det.onnx"
        const val REC_FILE = "rec.onnx"
        const val DICT_FILE = "dict.txt"

        /**
         * The files [downloadPack] fetches for [pack], in order. A stage with no URL is skipped,
         * which is how a pack can keep its detector or its character table in the APK and fetch
         * only the graph that is too big to ship.
         */
        fun downloadPlan(pack: Pack): List<Triple<String, String, String>> = buildList {
            pack.detUrl.takeIf { it.isNotBlank() }
                ?.let { add(Triple("Mô hình dò vùng chữ (det.onnx)", it, DET_FILE)) }
            pack.recUrl.takeIf { it.isNotBlank() }
                ?.let { add(Triple("Mô hình nhận dạng chữ (rec.onnx)", it, REC_FILE)) }
            pack.dictUrl?.takeIf { it.isNotBlank() }
                ?.let { add(Triple("Bảng ký tự (dict.txt)", it, DICT_FILE)) }
        }

        const val BUNDLED_TINY_DET = "onnx/tiny_det.onnx"
        const val BUNDLED_TINY_REC = "onnx/tiny_rec.onnx"
        const val BUNDLED_TINY_DICT = "onnx/tiny_rec_dict.json"
        const val BUNDLED_SMALL_DICT = "onnx/small_rec_dict.json"

        private const val MONKT_BASE = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main"
        private const val RAPID_V4_BASE = "https://huggingface.co/SWHL/RapidOCR/resolve/main/PP-OCRv4"

        val PRESETS: List<Pack> = listOf(
            Pack(
                id = "small",
                label = "Trung / Nhật / Anh (Small Rec · Tải thêm)",
                hint = "Bộ đọc 18.709 ký tự, tải một lần 21 MB. Đọc tốt Manhua, Manga & Comic.",
                approxSizeMb = 21,
                recUrl = "${ModelRelease.BASE}/${ModelRelease.SMALL_REC_FILE}",
                bundledDetAsset = BUNDLED_TINY_DET,
                bundledDictAsset = BUNDLED_SMALL_DICT,
                recBytes = ModelRelease.SMALL_REC_BYTES,
                recSha256 = ModelRelease.SMALL_REC_SHA256,
            ),
            Pack(
                id = "bundled_tiny",
                label = "Tích hợp sẵn · Siêu nhanh Trung / Anh (Tiny Rec)",
                hint = "Sẵn trong máy (tiny_det + tiny_rec 6.905 ký tự). Tốc độ rất nhanh cho truyện Anh / Trung.",
                approxSizeMb = 6,
                bundledDetAsset = BUNDLED_TINY_DET,
                bundledRecAsset = BUNDLED_TINY_REC,
                bundledDictAsset = BUNDLED_TINY_DICT,
            ),
            Pack(
                id = "korean",
                label = "Tiếng Hàn (Manhwa Raw · Tải thêm)",
                hint = "PP-OCR DBNet + Recognizer tiếng Hàn & Hangul. Cần tải 1 lần để đọc chữ Hàn thuần ONNX.",
                approxSizeMb = 16,
                detUrl = "$MONKT_BASE/detection/v3/det.onnx",
                recUrl = "$MONKT_BASE/languages/korean/rec.onnx",
                dictUrl = "$MONKT_BASE/languages/korean/dict.txt",
            ),
            Pack(
                id = "english",
                label = "Tiếng Anh (Manga/Comic EN · Tải thêm)",
                hint = "PP-OCR DBNet v3 + Recognizer tiếng Anh gọn nhẹ.",
                approxSizeMb = 10,
                detUrl = "$MONKT_BASE/detection/v3/det.onnx",
                recUrl = "$MONKT_BASE/languages/english/rec.onnx",
                dictUrl = "$MONKT_BASE/languages/english/dict.txt",
            ),
            Pack(
                id = "latin",
                label = "Latin / Tiếng Việt (Tải thêm)",
                hint = "Hỗ trợ đầy đủ chữ Latin có dấu.",
                approxSizeMb = 10,
                detUrl = "$MONKT_BASE/detection/v3/det.onnx",
                recUrl = "$MONKT_BASE/languages/latin/rec.onnx",
                dictUrl = "$MONKT_BASE/languages/latin/dict.txt",
            ),
            Pack(
                id = "ch_v4",
                label = "Trung / Nhật / Anh (PP-OCRv4 · Tải thêm)",
                hint = "Bản RapidOCR PP-OCRv4 mở rộng.",
                approxSizeMb = 16,
                detUrl = "$RAPID_V4_BASE/ch_PP-OCRv4_det_infer.onnx",
                recUrl = "$RAPID_V4_BASE/ch_PP-OCRv4_rec_infer.onnx",
                dictUrl = null,
            ),
        )
    }
}
