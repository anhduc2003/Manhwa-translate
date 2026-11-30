package com.manhwatranslate.translate

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Result of a model download, ready to be pointed at by [LocalLlmTranslationProvider]. */
data class ModelDownload(
    val path: String,
    val name: String,
    val bytes: Long,
)

/** Progress of a running model download, in 0..1. */
data class DownloadProgress(
    val fraction: Float = 0f,
    val bytes: Long = 0L,
    val total: Long = 0L,
)

/**
 * Streams a .gguf file from the network into app storage, reporting progress so the settings
 * screen can show how much of the model has arrived. The file is written to a temp name first and
 * only moved into place once it is complete, so an interrupted download never leaves a half
 * model behind that the loader would try to open.
 *
 * The partial file survives the app being closed: the next attempt asks the server for the rest
 * with a Range request and appends to it, so a model that is hundreds of megabytes does not start
 * over every time the phone leaves the app or the connection drops.
 */
class ModelDownloader(
    private val context: Context,
    private val client: OkHttpClient,
) {

    private val modelsDir: File get() = File(context.filesDir, "models").apply { mkdirs() }

    companion object {
        /**
         * Downloads run on their own client because a model is hundreds of megabytes to a few
         * gigabytes: the shared translation client would hit its 45s read timeout on a slow
         * connection long before the file arrived. This one only bounds the connect/read stalls
         * between bytes, not the whole transfer.
         */
        fun client(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.MINUTES)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS) // unlimited: a 4 GB file can take a while
            .build()

        /**
         * Streams [input] into [target] while reporting progress. Kept in the companion so the
         * write-and-progress logic can be verified without an Android device.
         */
        fun streamTo(
            target: File,
            input: java.io.InputStream,
            total: Long,
            onProgress: (DownloadProgress) -> Unit,
        ) {
            streamTo(target, input, total, start = 0L, append = false, onProgress = onProgress)
        }

        /**
         * Streams [input] into [target], starting from [start] bytes already there when [append] is
         * set, so the progress the caller sees counts the part that was downloaded before.
         */
        fun streamTo(
            target: File,
            input: java.io.InputStream,
            total: Long,
            start: Long,
            append: Boolean,
            onProgress: (DownloadProgress) -> Unit,
        ) {
            val stream = if (append) java.io.FileOutputStream(target, true) else target.outputStream()
            stream.use { output ->
                val buffer = ByteArray(64 * 1024)
                var read: Int
                var downloaded = start
                while (input.read(buffer).also { read = it } != -1) {
                    output.write(buffer, 0, read)
                    downloaded += read
                    onProgress(
                        DownloadProgress(
                            fraction = if (total > 0) downloaded.toFloat() / total else 0f,
                            bytes = downloaded,
                            total = total,
                        ),
                    )
                }
            }
        }

        /** Total size out of `Content-Range: bytes 1000-1999/2000`, or null when the server hides it. */
        fun totalFromContentRange(header: String?): Long? {
            val total = header?.substringAfterLast('/', "")?.trim().orEmpty()
            return total.toLongOrNull()?.takeIf { it > 0 }
        }

        /** Packaged builds and archives, none of which a GGUF loader can open. */
        private val notAModel = listOf(".tar.gz", ".tgz", ".zip", ".7z", ".rar", ".tar", ".bin", ".exe", ".sh")

        /**
         * Why [url] cannot be used as a model, or null when it looks like a .gguf file.
         *
         * A llama.cpp CLI build is not a model. Saving it under a .gguf name only moves the
         * failure from the download to the loader, after the user has paid for a gigabyte of
         * traffic, so the link is refused while it is still just text.
         */
        fun urlProblem(url: String): String? {
            if (url.isBlank()) return "Dán link tới file mô hình .gguf trước"
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                return "Link phải bắt đầu bằng http:// hoặc https://"
            }
            val path = url.substringBefore('?').substringBefore('#').lowercase()
            val packaged = notAModel.firstOrNull { path.endsWith(it) }
            if (packaged != null) {
                return "Link này là file $packaged, không phải mô hình .gguf. Dán link tới file .gguf."
            }
            if (!path.endsWith(".gguf")) {
                return "Link này không trỏ tới file .gguf. Dán link tới file .gguf."
            }
            return null
        }

        /** A model name that stays on the local filesystem no matter what the server calls it. */
        fun fileNameFrom(url: String, disposition: String?): String {
            val fromDisposition = disposition
                ?.split(';')
                ?.map { it.trim() }
                ?.firstOrNull { it.startsWith("filename=") }
                ?.substringAfter('=')
                ?.trim('"')
            val raw = fromDisposition ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "model.gguf" }
            val safe = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(80)
            return if (safe.endsWith(".gguf")) safe else "$safe.gguf"
        }

        /**
         * Streams [url] into [targetDir] with [client]. The target directory is injected so the
         * network path can be exercised in a JVM test without an Android Context.
         */
        suspend fun downloadTo(
            client: OkHttpClient,
            targetDir: File,
            url: String,
            onProgress: (DownloadProgress) -> Unit,
        ): ModelDownload = downloadFileTo(
            client = client,
            targetDir = targetDir,
            url = url,
            explicitFileName = null,
            onProgress = onProgress,
        )

        /**
         * Streams any model/asset [url] into [targetDir], saving as [explicitFileName] when set or
         * deriving a `.gguf` filename otherwise. Preserves `.part` files for HTTP Range resume.
         */
        suspend fun downloadFileTo(
            client: OkHttpClient,
            targetDir: File,
            url: String,
            explicitFileName: String? = null,
            onProgress: (DownloadProgress) -> Unit,
        ): ModelDownload = withContext(Dispatchers.IO) {
            targetDir.mkdirs()
            val safeExplicit = explicitFileName
                ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
                ?.takeIf { it.isNotBlank() }
            val partial = safeExplicit?.let { File(targetDir, ".$it.part") } ?: partialFile(targetDir, url)
            val already = if (partial.exists()) partial.length() else 0L
            val request = Request.Builder()
                .url(url)
                .apply { if (already > 0) header("Range", "bytes=$already-") }
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Máy chủ trả lỗi HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("Không có dữ liệu tải về")
                // A server that ignores the Range header answers 200 with the whole file; only a
                // 206 means the bytes after `already` are what is arriving.
                val appending = already > 0 && response.code == 206
                val start = if (appending) already else 0L
                val total = if (appending) {
                    totalFromContentRange(response.header("Content-Range"))
                        ?: (start + body.contentLength()).coerceAtLeast(0L)
                } else {
                    body.contentLength().coerceAtLeast(0L)
                }
                val name = safeExplicit ?: fileNameFrom(url, response.header("Content-Disposition"))
                val final = File(targetDir, name)
                body.byteStream().use { input ->
                    streamTo(partial, input, total, start, appending, onProgress)
                }
                if (total > 0 && partial.length() < total) {
                    // Keep the part file: the next attempt asks for the rest instead of starting over.
                    throw IOException(
                        "Tải chưa xong (${partial.length()}/$total byte) — bấm tải lại để tải tiếp",
                    )
                }
                if (name.endsWith(".gguf", ignoreCase = true) && !hasGgufMagic(partial)) {
                    partial.delete()
                    throw IOException(
                        "Tệp tải về không phải định dạng GGUF hợp lệ (link có thể yêu cầu đăng nhập hoặc trả về trang HTML).",
                    )
                }
                if (final.exists()) final.delete()
                if (!partial.renameTo(final)) {
                    throw IOException("Không lưu được mô hình vào bộ nhớ")
                }
                ModelDownload(final.absolutePath, name, final.length())
            }
        }

        /** The half-downloaded file for [url], named so the same URL resumes the same bytes. */
        fun partialFile(targetDir: File, url: String): File =
            File(targetDir, ".${fileNameFrom(url, null)}.part")

        fun hasGgufMagic(file: File): Boolean {
            if (!file.isFile || file.length() < 4L) return false
            val magic = ByteArray(4)
            val read = file.inputStream().use { it.read(magic) }
            return read == 4 &&
                magic[0] == 'G'.code.toByte() &&
                magic[1] == 'G'.code.toByte() &&
                magic[2] == 'U'.code.toByte() &&
                magic[3] == 'F'.code.toByte()
        }
    }

    /**
     * Downloads [url] into app storage. [onProgress] is called from a background thread; the
     * caller is responsible for marshalling it to the UI thread if needed.
     */
    suspend fun download(
        url: String,
        onProgress: (DownloadProgress) -> Unit,
    ): ModelDownload = downloadTo(client, modelsDir, url, onProgress)

    /** Drops the half-downloaded file for [url]: bytes that can never become a usable model. */
    fun discardPartial(url: String): Long {
        if (url.isBlank()) return 0L
        val partial = partialFile(modelsDir, url)
        val bytes = if (partial.exists()) partial.length() else 0L
        partial.delete()
        return bytes
    }

    /** Bytes of [url] already on disk from an earlier attempt, for the settings screen to show. */
    fun partialBytes(url: String): Long {
        if (url.isBlank()) return 0L
        val partial = partialFile(modelsDir, url)
        return if (partial.exists()) partial.length() else 0L
    }
}
