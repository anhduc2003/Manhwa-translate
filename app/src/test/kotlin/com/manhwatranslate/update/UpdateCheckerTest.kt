package com.manhwatranslate.update

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UpdateCheckerTest {

    private fun jsonString(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun releaseJson(
        tag: String = "v2.6.50",
        body: String = "## What's Changed\n* ui: something by @anhduc2003 in https://github.com/x/y/pull/1\n\n**Full Changelog**: https://github.com/x/y/compare/v2.6.49...v2.6.50",
        assets: List<Pair<String, Long>> = listOf(
            "app-arm64-v8a-release.apk" to 179_000_000L,
            "app-armeabi-v7a-release.apk" to 162_000_000L,
            "app-universal-release.apk" to 311_000_000L,
            "SHA256SUMS.txt" to 367L,
        ),
    ): String {
        val assetJson = assets.joinToString(",") { (name, size) ->
            """{"name":"$name","size":$size,"browser_download_url":"https://github.com/anhduc2003/Manhwa-translate/releases/download/$tag/$name"}"""
        }
        return """{"tag_name":"$tag","name":"Manhwa Translate $tag","body":${jsonString(body)},"published_at":"2026-12-22T06:02:56Z","html_url":"https://github.com/anhduc2003/Manhwa-translate/releases/tag/$tag","assets":[$assetJson]}"""
    }

    @Test
    fun `version comparison is numeric and ignores a leading v`() {
        assertTrue(UpdateVersions.isNewer("2.6.50", "2.6.49"))
        assertTrue(UpdateVersions.isNewer("v2.7.0", "2.6.99"))
        assertTrue(UpdateVersions.isNewer("3.0", "2.9.9"))
        assertFalse(UpdateVersions.isNewer("2.6.49", "2.6.49"))
        assertFalse(UpdateVersions.isNewer("2.6.48", "2.6.49"))
        assertFalse(UpdateVersions.isNewer("2.6.49", "2.6.49.1"))
    }

    @Test
    fun `the apk for the phone abi wins over the universal build`() {
        val names = listOf("app-arm64-v8a-release.apk", "app-armeabi-v7a-release.apk", "app-universal-release.apk")
        assertEquals("app-arm64-v8a-release.apk", UpdateVersions.chooseApk(names, listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("app-armeabi-v7a-release.apk", UpdateVersions.chooseApk(names, listOf("armeabi-v7a")))
        assertEquals("app-universal-release.apk", UpdateVersions.chooseApk(names, listOf("mips")))
    }

    @Test
    fun `notes keep the whats changed list and drop the install instructions`() {
        val body = """
            APK ký bằng một chứng chỉ cố định (**v1 JAR SHA-256 + v2 + v3**), nên bản mới **cài đè**
            lên bản trước mà không mất dữ liệu.

            ## What's Changed
            * ui: refresh home by @anhduc2003 in https://github.com/anhduc2003/Manhwa-translate/pull/163
            * fix(web): recover by @anhduc2003 in https://github.com/anhduc2003/Manhwa-translate/pull/162

            **Full Changelog**: https://github.com/anhduc2003/Manhwa-translate/compare/v2.6.48...v2.6.49
        """.trimIndent()
        val notes = UpdateVersions.notes(body)
        assertEquals(listOf("ui: refresh home", "fix(web): recover"), notes.map { it.text })
    }

    @Test
    fun `a newer release picks the matching apk and keeps the checksum link`() {
        val checker = UpdateChecker(currentVersionName = "2.6.49", abis = listOf("arm64-v8a"))
        val result = checker.parse(releaseJson())
        assertTrue(result is UpdateCheckResult.Available)
        val info = (result as UpdateCheckResult.Available).info
        assertEquals("2.6.50", info.versionName)
        assertEquals("app-arm64-v8a-release.apk", info.apkName)
        assertEquals("arm64-v8a", info.abiLabel)
        assertEquals(179_000_000L, info.apkSize)
        assertTrue(info.apkUrl.endsWith("v2.6.50/app-arm64-v8a-release.apk"))
        assertTrue(info.sha256Url!!.endsWith("SHA256SUMS.txt"))
    }

    @Test
    fun `the same or an older release is up to date`() {
        val checker = UpdateChecker(currentVersionName = "2.6.49", abis = listOf("arm64-v8a"))
        assertEquals(UpdateCheckResult.UpToDate, checker.parse(releaseJson(tag = "v2.6.49")))
        assertEquals(UpdateCheckResult.UpToDate, checker.parse(releaseJson(tag = "v2.6.48")))
    }

    @Test
    fun `a release without an apk fails with a readable message`() {
        val checker = UpdateChecker(currentVersionName = "2.6.49", abis = listOf("arm64-v8a"))
        val result = checker.parse(releaseJson(assets = listOf("SHA256SUMS.txt" to 367L)))
        assertTrue(result is UpdateCheckResult.Failed)
    }

    @Test
    fun `check reads the latest release from the api`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(releaseJson()))
        server.start()
        try {
            val checker = UpdateChecker(
                currentVersionName = "2.6.49",
                apiUrl = server.url("/releases/latest").toString(),
                abis = listOf("arm64-v8a"),
            )
            val result = checker.check()
            assertTrue(result is UpdateCheckResult.Available)
            val request = server.takeRequest()
            assertEquals("ManhwaTranslate/2.6.49", request.getHeader("User-Agent"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a rate limited api answers with a retry hint instead of crashing`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"message":"API rate limit exceeded"}"""))
        server.start()
        try {
            val checker = UpdateChecker(
                currentVersionName = "2.6.49",
                apiUrl = server.url("/releases/latest").toString(),
                abis = listOf("arm64-v8a"),
            )
            val result = checker.check()
            assertTrue(result is UpdateCheckResult.Failed)
            assertTrue((result as UpdateCheckResult.Failed).message.contains("giới hạn"))
        } finally {
            server.shutdown()
        }
    }
}
