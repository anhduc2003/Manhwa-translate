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
 * Manages on-device PP-OCR ONNX model files (detection `det.onnx`, recognition `rec.onnx`, and
 * character dictionary `dict.txt`), supporting 1-tap curated language-pack downloads and custom
 * local file imports directly on the phone without any OCR server.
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

    data class Pack(
        val id: String,
        val label: String,
        val hint: String,
        val approxSizeMb: Int,
        val detUrl: String,
        val recUrl: String,
        val dictUrl: String?,
    )

    data class ResolvedFiles(
        val detFile: File?,
        val recFile: File?,
        val dictFile: File?,
        val packId: String,
    ) {
        val isReady: Boolean get() = recFile != null && recFile.isFile && recFile.length() > 0L
        val usesCustomFiles: Boolean get() = recFile?.name == FileKind.REC.defaultFileName ||
            detFile?.name == FileKind.DET.defaultFileName ||
            dictFile?.name == FileKind.DICT.defaultFileName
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
        val packDir = dirForPack(settings.onnxOcrPackId)
        val customDet = settings.onnxOcrDetPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        val customRec = settings.onnxOcrRecPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        val customDict = settings.onnxOcrDictPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }

        val det = customDet ?: File(packDir, DET_FILE).takeIf { it.isFile && it.length() > 0L }
        val rec = customRec ?: File(packDir, REC_FILE).takeIf { it.isFile && it.length() > 0L }
        val dict = customDict ?: File(packDir, DICT_FILE).takeIf { it.isFile && it.length() > 0L }
        return ResolvedFiles(detFile = det, recFile = rec, dictFile = dict, packId = settings.onnxOcrPackId)
    }

    suspend fun downloadPack(
        packId: String,
        onStageProgress: (stageLabel: String, progress: DownloadProgress) -> Unit,
    ) {
        val pack = packForId(packId)
        val dir = dirForPack(pack.id).apply { mkdirs() }
        val files = buildList {
            add(Triple("Mô hình dò vùng chữ (det.onnx)", pack.detUrl, DET_FILE))
            add(Triple("Mô hình nhận dạng chữ (rec.onnx)", pack.recUrl, REC_FILE))
            pack.dictUrl?.let { add(Triple("Bảng ký tự (dict.txt)", it, DICT_FILE)) }
        }
        val totalFiles = files.size
        for ((index, entry) in files.withIndex()) {
            val (stage, url, fileName) = entry
            val prefix = "[${index + 1}/$totalFiles] $stage"
            ModelDownloader.downloadFileTo(
                client = httpClient,
                targetDir = dir,
                url = url,
                explicitFileName = fileName,
                onProgress = { progress -> onStageProgress(prefix, progress) },
            )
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

        private const val MONKT_BASE = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main"
        private const val RAPID_V4_BASE = "https://huggingface.co/SWHL/RapidOCR/resolve/main/PP-OCRv4"

        val PRESETS: List<Pack> = listOf(
            Pack(
                id = "korean",
                label = "Tiếng Hàn (Manhwa Raw)",
                hint = "PP-OCR DBNet v3 + Recognizer tiếng Hàn & Hangul. Chạy ngoại tuyến trên máy.",
                approxSizeMb = 16,
                detUrl = "$MONKT_BASE/detection/v3/det.onnx",
                recUrl = "$MONKT_BASE/languages/korean/rec.onnx",
                dictUrl = "$MONKT_BASE/languages/korean/dict.txt",
            ),
            Pack(
                id = "english",
                label = "Tiếng Anh (Manga/Comic EN)",
                hint = "PP-OCR DBNet v3 + Recognizer tiếng Anh gọn nhẹ.",
                approxSizeMb = 10,
                detUrl = "$MONKT_BASE/detection/v3/det.onnx",
                recUrl = "$MONKT_BASE/languages/english/rec.onnx",
                dictUrl = "$MONKT_BASE/languages/english/dict.txt",
            ),
            Pack(
                id = "latin",
                label = "Latin / Tiếng Việt / Đa chữ cái",
                hint = "Hỗ trợ đầy đủ chữ Latin có dấu, phù hợp truyện tiếng Việt/Pháp/Tây Ban Nha.",
                approxSizeMb = 10,
                detUrl = "$MONKT_BASE/detection/v3/det.onnx",
                recUrl = "$MONKT_BASE/languages/latin/rec.onnx",
                dictUrl = "$MONKT_BASE/languages/latin/dict.txt",
            ),
            Pack(
                id = "ch_v4",
                label = "Trung / Nhật / Anh (PP-OCRv4)",
                hint = "Độ chính xác cao cho Manhua tiếng Trung, chữ Hán & ký tự hỗn hợp.",
                approxSizeMb = 16,
                detUrl = "$RAPID_V4_BASE/ch_PP-OCRv4_det_infer.onnx",
                recUrl = "$RAPID_V4_BASE/ch_PP-OCRv4_rec_infer.onnx",
                dictUrl = null,
            ),
        )
    }
}
