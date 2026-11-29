package com.manhwatranslate.vision

import android.content.Context
import com.manhwatranslate.translate.ModelDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Fetches and caches the colorization graph on first use, so the APK does not grow.
 *
 * The download is verified against a pinned SHA-256 before it is allowed near the reader: a graph
 * that is silently truncated or swapped produces plausible-looking colour on every page, which is
 * worse than an error. The file lands in a temporary name and is renamed only after it verifies, so
 * an interrupted download can never be mistaken for a complete one.
 */
class ColorizeModelStore(
    context: Context,
    private val httpClient: OkHttpClient = ModelDownloader.client(),
) {
    private val appContext = context.applicationContext

    private val target: File
        get() = File(appContext.filesDir, "colorize/model.onnx").apply { parentFile?.mkdirs() }

    /** The cached graph, or null when it has never been downloaded. */
    fun cached(): File? = target.takeIf { it.isFile && it.length() == MODEL_BYTES }

    /**
     * The graph, downloading it if needed. Returns null when the download cannot be completed or the
     * bytes do not match the pinned hash; the caller reports that and leaves the page as it was.
     */
    suspend fun ensure(onProgress: (Float) -> Unit = {}): File? = withContext(Dispatchers.IO) {
        cached()?.let { return@withContext it }
        val temporary = File(target.absolutePath + ".part")
        try {
            withContext(Dispatchers.IO) {
                val request = okhttp3.Request.Builder().url(MODEL_URL).build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val body = response.body ?: throw IOException("empty body")
                    val total = body.contentLength().coerceAtLeast(1L)
                    body.byteStream().use { input ->
                        temporary.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var read = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count <= 0) break
                                output.write(buffer, 0, count)
                                read += count
                                onProgress(read.toFloat() / total)
                            }
                        }
                    }
                }
            }
            if (temporary.length() != MODEL_BYTES) {
                throw IOException("expected $MODEL_BYTES bytes, got ${temporary.length()}")
            }
            if (!temporary.sha256().equals(MODEL_SHA256, ignoreCase = true)) {
                throw IOException("checksum mismatch")
            }
            target.parentFile?.mkdirs()
            if (!temporary.renameTo(target)) throw IOException("could not move the model into place")
            target
        } catch (_: Throwable) {
            temporary.delete()
            null
        }
    }

    private fun File.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val count = input.read(buffer)
                if (count <= 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        /**
         * ColorUNet-Manga-61M, fp16 ONNX, MIT. Chosen over a full-resolution GAN because it answers
         * a page in a fraction of a second instead of ten, and puts less colour on the line art.
         */
        const val MODEL_URL =
            "https://huggingface.co/PianoNic/ColorUNet-Manga-61M/resolve/main/onnx/colorizer-fp16.onnx"
        const val MODEL_SHA256 = "6635a423146e10d3e253fd15c118b187c159a7916fa29b8c2c49ccc1c472a552"
        const val MODEL_BYTES = 66_146_262L
    }
}
