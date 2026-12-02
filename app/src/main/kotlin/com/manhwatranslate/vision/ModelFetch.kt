package com.manhwatranslate.vision

import android.content.Context
import com.manhwatranslate.translate.ModelDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Puts one graph on disk, either out of this build's assets or from the repository's model release.
 *
 * Every graph is counted and hashed before it is moved into place. A truncated graph does not fail
 * loudly the way a missing one does: it produces plausible-looking colour, fill or text on every
 * page, which is a much worse thing to hand someone than an error. The temporary file is thrown
 * away on any failure, so the next attempt starts from a clean read.
 */
internal object ModelFetch {

    /**
     * The graph at [target], fetching it if needed. Null when it could not be placed with the pinned
     * bytes; the caller then keeps whatever it already has.
     */
    suspend fun ensure(
        context: Context,
        target: File,
        assetPath: String?,
        url: String,
        bytes: Long,
        sha256: String,
        onProgress: (Float) -> Unit = {},
    ): File? = withContext(Dispatchers.IO) {
        if (target.isFile && target.length() == bytes) return@withContext target
        target.parentFile?.mkdirs()
        when {
            assetPath != null && isBundled(context, assetPath) ->
                unpack(context, target, assetPath, bytes, sha256, onProgress)
            else -> download(target, url, bytes, sha256, onProgress)
        }
    }

    /** True when this build still carries [assetPath], which is what an older APK keeps working on. */
    fun isBundled(context: Context, assetPath: String): Boolean = runCatching {
        context.assets.open(assetPath).close()
        true
    }.getOrDefault(false)

    private suspend fun download(
        target: File,
        url: String,
        bytes: Long,
        sha256: String,
        onProgress: (Float) -> Unit,
    ): File? = withContext(Dispatchers.IO) {
        try {
            val download = ModelDownloader.downloadFileTo(
                client = ModelDownloader.client(),
                targetDir = target.parentFile ?: target,
                url = url,
                explicitFileName = target.name,
                onProgress = { onProgress(it.fraction) },
            )
            val fetched = File(download.path)
            if (fetched.length() != bytes) {
                fetched.delete()
                throw IOException("expected $bytes bytes, got ${fetched.length()}")
            }
            if (sha256Of(fetched) != sha256) {
                fetched.delete()
                throw IOException("checksum mismatch")
            }
            if (fetched.absolutePath != target.absolutePath && !fetched.renameTo(target)) {
                throw IOException("could not move the model into place")
            }
            target
        } catch (_: Throwable) {
            File(target.absolutePath + ".part").delete()
            null
        }
    }

    private suspend fun unpack(
        context: Context,
        target: File,
        assetPath: String,
        bytes: Long,
        sha256: String,
        onProgress: (Float) -> Unit,
    ): File? = withContext(Dispatchers.IO) {
        val temporary = File(target.absolutePath + ".part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            context.assets.open(assetPath).use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    var read = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count <= 0) break
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        read += count
                        onProgress(read.toFloat() / bytes)
                    }
                }
            }
            if (temporary.length() != bytes) {
                throw IOException("expected $bytes bytes, got ${temporary.length()}")
            }
            if (digest.digest().joinToString("") { "%02x".format(it) } != sha256) {
                throw IOException("checksum mismatch")
            }
            if (!temporary.renameTo(target)) throw IOException("could not move the model into place")
            target
        } catch (_: Throwable) {
            temporary.delete()
            null
        }
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val count = input.read(buffer)
                if (count <= 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
