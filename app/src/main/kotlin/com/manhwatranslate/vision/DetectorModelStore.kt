package com.manhwatranslate.vision

import android.content.Context
import com.manhwatranslate.translate.DownloadProgress
import com.manhwatranslate.translate.ModelDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/**
 * The optional, downloaded comic-text-detector graph.
 *
 * The bundled segmentation model is small and answers with lettering pixels; this one is a full
 * page detector that answers with text blocks as well, and reads stylised lettering drawn straight
 * onto the artwork better. It costs about 95 MB and roughly twice the time per page, so it is
 * downloaded only when the reader asks for it and never ships inside the APK.
 */
class DetectorModelStore(
    context: Context,
    private val httpClient: OkHttpClient = ModelDownloader.client(),
) {
    private val appContext = context.applicationContext

    private val dir: File get() = File(appContext.filesDir, "detectors").apply { mkdirs() }

    val modelFile: File get() = File(dir, FILE_NAME)

    fun isInstalled(): Boolean = modelFile.isFile && modelFile.length() >= MIN_BYTES

    fun installedBytes(): Long = if (isInstalled()) modelFile.length() else 0L

    fun delete() {
        runCatching { modelFile.delete() }
    }

    suspend fun download(onProgress: (DownloadProgress) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            ModelDownloader.downloadFileTo(
                client = httpClient,
                targetDir = dir,
                url = URL,
                explicitFileName = FILE_NAME,
                onProgress = onProgress,
            )
            val file = modelFile
            if (!file.isFile || file.length() < MIN_BYTES) {
                file.delete()
                throw IOException("File tải về không phải mô hình dò chữ (chỉ ${file.length()} byte)")
            }
        }
    }

    companion object {
        const val FILE_NAME = "comic-text-detector.onnx"
        const val URL =
            "https://huggingface.co/mayocream/comic-text-detector-onnx/resolve/main/comic-text-detector.onnx"

        /** What the file is called in the settings screen, and whose model it is. */
        const val LABEL = "Comic Text Detector (dmMaze)"

        const val APPROX_SIZE_MB = 95

        /** Smaller than this cannot be the graph, whatever the server said it sent. */
        private const val MIN_BYTES = 50L * 1024 * 1024
    }
}
