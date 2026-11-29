package com.manhwatranslate.vision

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Unpacks the colorization graph that ships inside the APK, once per install.
 *
 * The graph is bundled at `assets/onnx/colorizer-fp16.onnx` — no server, no download, nothing to
 * prompt for — but ONNX Runtime wants a file, so the asset is copied out to the app's files
 * directory the first time a page asks for it. The copy is verified against a pinned SHA-256 as it
 * streams and lands in a temporary name until it verifies: a graph that is silently truncated
 * produces plausible-looking colour on every page, which is worse than an error. Nothing here
 * touches the network.
 */
class ColorizeModelStore(context: Context) {

    private val appContext = context.applicationContext

    private val target: File
        get() = File(appContext.filesDir, "colorize/model.onnx").apply { parentFile?.mkdirs() }

    /** The unpacked graph, or null when it has not been unpacked yet. */
    fun cached(): File? = target.takeIf { it.isFile && it.length() == MODEL_BYTES }

    /**
     * The graph, unpacking it if needed. Returns null when the copy cannot be completed or its bytes
     * do not match the pinned hash; the caller reports that and leaves the page as it was.
     */
    suspend fun ensure(onProgress: (Float) -> Unit = {}): File? = withContext(Dispatchers.IO) {
        cached()?.let { return@withContext it }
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
        const val MODEL_SHA256 = "6635a423146e10d3e253fd15c118b187c159a7916fa29b8c2c49ccc1c472a552"
        const val MODEL_BYTES = 66_146_262L
    }
}
