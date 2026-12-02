package com.manhwatranslate.vision

import android.content.Context
import com.manhwatranslate.translate.ModelDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Fetches the colorization graph the first time a page asks for colour.
 *
 * The graph is 66 MB, which is a third of the whole download, so it is not shipped inside the APK:
 * colour is an extra feature and the people who use it can pay for it once, while everyone else
 * stops paying for it in every update. It is fetched from this repository's own release, written
 * under a temporary name and only moved into place once its bytes match the pinned SHA-256 — a
 * graph that is silently truncated produces plausible-looking colour on every page, which is worse
 * than an error. A build that still bundles the asset copies that instead, so an old APK keeps
 * working offline.
 */
class ColorizeModelStore(context: Context) {

    private val appContext = context.applicationContext

    private val target: File
        get() = File(appContext.filesDir, "colorize/model.onnx").apply { parentFile?.mkdirs() }

    /**
     * The graph, unpacking it if needed. Returns null when the copy cannot be completed or its bytes
     * do not match the pinned hash; the caller reports that and leaves the page as it was.
     */
    suspend fun ensure(onProgress: (Float) -> Unit = {}): File? = withContext(Dispatchers.IO) {
        target.takeIf { it.isFile && it.length() == MODEL_BYTES }?.let { return@withContext it }
        if (bundled()) return@withContext unpack(onProgress)
        download(onProgress)
    }

    /** True when this build still carries the graph in its assets. */
    private fun bundled(): Boolean = runCatching {
        appContext.assets.open(MODEL_ASSET).close()
        true
    }.getOrDefault(false)

    private suspend fun download(onProgress: (Float) -> Unit): File? = withContext(Dispatchers.IO) {
        val temporary = File(target.absolutePath + ".part")
        try {
            val download = ModelDownloader.downloadFileTo(
                client = ModelDownloader.client(),
                targetDir = target.parentFile ?: appContext.filesDir,
                url = MODEL_URL,
                explicitFileName = MODEL_FILE,
                onProgress = { onProgress(it.fraction) },
            )
            val downloaded = File(download.path)
            if (downloaded.length() != MODEL_BYTES) throw IOException("expected $MODEL_BYTES bytes, got ${downloaded.length()}")
            val digest = MessageDigest.getInstance("SHA-256")
            downloaded.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val count = input.read(buffer)
                    if (count <= 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != MODEL_SHA256) throw IOException("checksum mismatch")
            if (downloaded.absolutePath != target.absolutePath) {
                if (!downloaded.renameTo(target)) throw IOException("could not move the model into place")
            }
            target
        } catch (_: Throwable) {
            temporary.delete()
            null
        }
    }

    private suspend fun unpack(onProgress: (Float) -> Unit): File? = withContext(Dispatchers.IO) {
        val temporary = File(target.absolutePath + ".part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            appContext.assets.open(MODEL_ASSET).use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    var read = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count <= 0) break
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        read += count
                        onProgress(read.toFloat() / MODEL_BYTES)
                    }
                }
            }
            if (temporary.length() != MODEL_BYTES) {
                throw IOException("expected $MODEL_BYTES bytes, got ${temporary.length()}")
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != MODEL_SHA256) throw IOException("checksum mismatch")
            if (!temporary.renameTo(target)) throw IOException("could not move the model into place")
            target
        } catch (_: Throwable) {
            temporary.delete()
            null
        }
    }

    private companion object {
        /**
         * ColorUNet-Manga-61M, fp16 ONNX, MIT. Chosen over a full-resolution GAN because it answers
         * a page in a fraction of a second instead of ten, and puts less colour on the line art.
         */
        const val MODEL_ASSET = "onnx/colorizer-fp16.onnx"
        const val MODEL_FILE = "colorizer-fp16.onnx"

        /** Where the graph lives when the APK does not carry it: this repository's model release. */
        const val MODEL_URL =
            "https://github.com/anhduc2003/Manhwa-translate/releases/download/models-v1/colorizer-fp16.onnx"
        const val MODEL_SHA256 = "6635a423146e10d3e253fd15c118b187c159a7916fa29b8c2c49ccc1c472a552"
        const val MODEL_BYTES = 66_146_262L
    }
}
