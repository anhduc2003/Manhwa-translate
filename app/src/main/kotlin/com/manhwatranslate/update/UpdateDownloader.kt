package com.manhwatranslate.update

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Streams the release APK into the app cache and checks it against the release's SHA256SUMS.txt
 * before handing it to the installer. A partial file survives a cancelled or dropped download and
 * the next attempt asks the server for the rest with a Range request, so a 180 MB APK does not
 * start over every time the connection blinks.
 */
class UpdateDownloader(
    private val context: Context,
    private val client: OkHttpClient = defaultClient(),
) {

    /**
     * Where [info]'s APK is downloaded. The directory carries the release version: a partial file
     * left by an interrupted download of an older release must never be resumed as a prefix of a
     * newer one, and a complete old file must never be offered as the new release's download.
     */
    fun targetFile(info: UpdateInfo): File {
        val version = info.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(File(context.cacheDir, "updates/$version").apply { mkdirs() }, info.apkName)
    }

    /**
     * The cached APK for [info] when it is complete. A file that exists but is shorter than the
     * release's asset is a partial download; handing it to the installer is what made the phone
     * answer "Đã xảy ra sự cố khi phân tích cú pháp gói".
     */
    fun cachedApk(info: UpdateInfo): File? {
        val file = targetFile(info)
        if (!file.exists()) return null
        if (info.apkSize > 0 && file.length() != info.apkSize) return null
        return file
    }

    /**
     * The cached APK once its bytes match the release's published checksum, when the checksum can
     * be read. A file that fails the check is deleted so the next attempt downloads it again.
     */
    suspend fun verifiedCachedApk(info: UpdateInfo): File? {
        val file = cachedApk(info) ?: return null
        val expected = withContext(Dispatchers.IO) { expectedSha256(info) } ?: return file
        val actual = withContext(Dispatchers.IO) { sha256(file) }
        if (!actual.equals(expected, ignoreCase = true)) {
            file.delete()
            return null
        }
        return file
    }

    suspend fun download(
        info: UpdateInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val target = targetFile(info)
        clearOlderVersions(info)
        if (target.exists() && info.apkSize > 0 && target.length() > info.apkSize) target.delete()
        val existing = if (target.exists()) target.length() else 0L
        val resume = existing > 0 && (info.apkSize <= 0 || existing < info.apkSize)
        val request = Request.Builder()
            .url(info.apkUrl)
            .header("User-Agent", "ManhwaTranslate")
            .apply { if (resume) header("Range", "bytes=$existing-") }
            .build()
        val call = client.newCall(request)
        val job = coroutineContext[Job]
        val handle = job?.invokeOnCompletion {
            if (it is CancellationException) runCatching { call.cancel() }
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("Máy chủ trả về lỗi ${response.code}")
                val append = resume && response.code == 206
                val body = response.body ?: throw IOException("Phản hồi rỗng")
                val total = when {
                    append && info.apkSize > 0 -> info.apkSize
                    body.contentLength() > 0 -> body.contentLength()
                    else -> info.apkSize
                }
                val start = if (append) existing else 0L
                val output = if (append) FileOutputStream(target, true) else target.outputStream()
                output.use { out ->
                    val input = body.byteStream()
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = start
                    onProgress(downloaded, total)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
        } finally {
            handle?.dispose()
        }
        verify(info, target)
        target
    }

    /** Drops downloads of other releases (and the flat files older builds left behind). */
    private fun clearOlderVersions(info: UpdateInfo) {
        val root = File(context.cacheDir, "updates")
        val keep = targetFile(info).parentFile?.name ?: return
        root.listFiles()?.forEach { child ->
            when {
                child.isDirectory && child.name != keep -> child.deleteRecursively()
                child.isFile && child.name.endsWith(".apk", ignoreCase = true) -> child.delete()
            }
        }
    }

    private fun verify(info: UpdateInfo, apk: File) {
        if (info.apkSize > 0 && apk.length() != info.apkSize) {
            val got = apk.length()
            apk.delete()
            throw IOException("Tệp tải về chưa đủ dung lượng ($got/${info.apkSize})")
        }
        val expected = expectedSha256(info) ?: return
        val actual = sha256(apk)
        if (!actual.equals(expected, ignoreCase = true)) {
            apk.delete()
            throw IOException("Tệp tải về không khớp mã kiểm tra SHA-256")
        }
    }

    private fun expectedSha256(info: UpdateInfo): String? {
        val url = info.sha256Url ?: return null
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "ManhwaTranslate")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.string()?.lineSequence()
                    ?.map { it.trim() }
                    ?.firstOrNull { it.endsWith(" ${info.apkName}") || it.endsWith("\t${info.apkName}") }
                    ?.substringBefore(' ')
                    ?.takeIf { it.length == 64 }
            }
        }.getOrNull()
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
