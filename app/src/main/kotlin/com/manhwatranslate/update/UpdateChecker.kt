package com.manhwatranslate.update

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

/**
 * Asks GitHub for the latest published release of this repository and turns it into an
 * [UpdateInfo] when it is newer than the installed build. The release page is the source of truth
 * for the APK: the workflow publishes one APK per ABI plus a SHA256SUMS.txt, so the checker picks
 * the asset that matches the phone and keeps the checksum link for the downloader to verify.
 */
class UpdateChecker(
    private val currentVersionName: String,
    private val client: OkHttpClient = defaultClient(),
    private val apiUrl: String = DEFAULT_API_URL,
    private val abis: List<String> = deviceAbis(),
) {

    suspend fun check(): UpdateCheckResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ManhwaTranslate/$currentVersionName")
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext UpdateCheckResult.Failed(
                        when (response.code) {
                            403, 429 -> "GitHub đang giới hạn lượt kiểm tra, thử lại sau ít phút"
                            404 -> "Chưa có bản phát hành nào trên GitHub"
                            else -> "Máy chủ trả về lỗi ${response.code}"
                        },
                    )
                }
                parse(response.body?.string().orEmpty())
            }
        } catch (e: IOException) {
            UpdateCheckResult.Failed("Không kết nối được tới GitHub")
        }
    }

    internal fun parse(body: String): UpdateCheckResult {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return UpdateCheckResult.Failed("Phản hồi từ GitHub không hợp lệ")
        val tag = root.str("tag_name") ?: return UpdateCheckResult.Failed("Bản phát hành thiếu thẻ phiên bản")
        val version = tag.removePrefix("v").removePrefix("V")
        if (!UpdateVersions.isNewer(version, currentVersionName)) return UpdateCheckResult.UpToDate
        val assets = (root["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val apks = assets.filter { it.str("name")?.endsWith(".apk", ignoreCase = true) == true }
        val apkName = UpdateVersions.chooseApk(apks.mapNotNull { it.str("name") }, abis)
            ?: return UpdateCheckResult.Failed("Bản phát hành chưa có tệp APK")
        val apk = apks.first { it.str("name") == apkName }
        val apkUrl = apk.str("browser_download_url")
            ?: return UpdateCheckResult.Failed("Thiếu đường dẫn tải APK")
        val shaAsset = assets.firstOrNull { it.str("name") == "SHA256SUMS.txt" }
        val abiLabel = when {
            apkName.contains("arm64-v8a") -> "arm64-v8a"
            apkName.contains("armeabi-v7a") -> "armeabi-v7a"
            apkName.contains("x86_64") -> "x86_64"
            else -> "đa kiến trúc"
        }
        return UpdateCheckResult.Available(
            UpdateInfo(
                versionName = version,
                tagName = tag,
                title = root.str("name")?.takeIf { it.isNotBlank() } ?: "Manhwa Translate $version",
                notes = root.str("body").orEmpty(),
                publishedAt = root.str("published_at").orEmpty(),
                apkName = apkName,
                apkUrl = apkUrl,
                apkSize = apk.long("size") ?: 0L,
                sha256Url = shaAsset?.str("browser_download_url"),
                htmlUrl = root.str("html_url").orEmpty(),
                abiLabel = abiLabel,
            ),
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull

    companion object {
        const val DEFAULT_API_URL =
            "https://api.github.com/repos/anhduc2003/manhwa-translate/releases/latest"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        private fun deviceAbis(): List<String> =
            runCatching { Build.SUPPORTED_ABIS.toList() }.getOrDefault(emptyList())
    }
}
