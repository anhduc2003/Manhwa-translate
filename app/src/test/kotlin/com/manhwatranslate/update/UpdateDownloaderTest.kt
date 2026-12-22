package com.manhwatranslate.update

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class UpdateDownloaderTest {

    private val context = RuntimeEnvironment.getApplication()

    private fun info(
        url: String,
        shaUrl: String?,
        size: Long,
        name: String = "app-arm64-v8a-release.apk",
    ) = UpdateInfo(
        versionName = "2.6.50",
        tagName = "v2.6.50",
        title = "Manhwa Translate 2.6.50",
        notes = "",
        publishedAt = "",
        apkName = name,
        apkUrl = url,
        apkSize = size,
        sha256Url = shaUrl,
        htmlUrl = "",
        abiLabel = "arm64-v8a",
    )

    @Test
    fun `a download reports progress and verifies the published checksum`() = runBlocking {
        val payload = ByteArray(200_000) { (it % 251).toByte() }
        val expected = File(context.cacheDir, "expected.apk").apply { writeBytes(payload) }
        val sha = UpdateDownloader.sha256(expected)
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        server.enqueue(MockResponse().setBody("$sha  app-arm64-v8a-release.apk\n"))
        server.start()
        try {
            val downloader = UpdateDownloader(context)
            val seen = mutableListOf<Long>()
            val file = downloader.download(
                info(
                    url = server.url("/apk").toString(),
                    shaUrl = server.url("/SHA256SUMS.txt").toString(),
                    size = payload.size.toLong(),
                ),
            ) { done, _ -> seen += done }
            assertEquals(payload.size.toLong(), file.length())
            assertEquals(sha, UpdateDownloader.sha256(file))
            assertEquals(payload.size.toLong(), seen.last())
            assertTrue(seen.size > 1)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a partial file is resumed with a range request`() = runBlocking {
        val payload = ByteArray(50_000) { (it % 199).toByte() }
        val half = 20_000
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes $half-${payload.size - 1}/${payload.size}")
                .setBody(Buffer().write(payload, half, payload.size - half)),
        )
        server.start()
        try {
            val downloader = UpdateDownloader(context)
            val target = downloader.targetFile(info(server.url("/apk").toString(), null, payload.size.toLong()))
            target.parentFile?.mkdirs()
            target.writeBytes(payload.copyOfRange(0, half))
            val file = downloader.download(info(server.url("/apk").toString(), null, payload.size.toLong())) { _, _ -> }
            assertEquals(payload.size.toLong(), file.length())
            assertTrue(payload.contentEquals(file.readBytes()))
            assertEquals("bytes=$half-", server.takeRequest().getHeader("Range"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a partial file is not offered as a cached update`() {
        val downloader = UpdateDownloader(context)
        val info = info("https://example.com/apk", null, 50_000L)
        val target = downloader.targetFile(info)
        target.writeBytes(ByteArray(20_000))

        assertTrue("a partial download must not be installable", downloader.cachedApk(info) == null)

        target.writeBytes(ByteArray(50_000))
        assertEquals(target, downloader.cachedApk(info))
    }

    @Test
    fun `a cached file whose checksum does not match is discarded`() = runBlocking {
        val payload = ByteArray(4096) { 7 }
        val expected = File(context.cacheDir, "expected-cached.apk").apply { writeBytes(payload) }
        val sha = UpdateDownloader.sha256(expected)
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("$sha  app-arm64-v8a-release.apk" + "\n"))
        server.start()
        try {
            val downloader = UpdateDownloader(context)
            val info = info("https://example.com/apk", server.url("/sums").toString(), payload.size.toLong())
            val target = downloader.targetFile(info)
            target.writeBytes(ByteArray(payload.size) { 1 })

            assertTrue("a corrupt file must not be offered", downloader.verifiedCachedApk(info) == null)
            assertFalse(target.exists())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a partial file from an older release is not resumed for a newer one`() = runBlocking {
        val payload = ByteArray(40_000) { (it % 173).toByte() }
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        server.start()
        try {
            val downloader = UpdateDownloader(context)
            val old = info(server.url("/apk").toString(), null, payload.size.toLong())
            val oldTarget = downloader.targetFile(old).apply { writeBytes(ByteArray(15_000)) }
            val newer = old.copy(
                versionName = "2.6.53",
                tagName = "v2.6.53",
                apkUrl = server.url("/apk").toString(),
            )

            val file = downloader.download(newer) { _, _ -> }

            assertTrue(payload.contentEquals(file.readBytes()))
            assertEquals(null, server.takeRequest().getHeader("Range"))
            assertFalse("the old partial should be cleared away", oldTarget.exists())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a complete file from an older release is not offered for a newer one`() {
        val downloader = UpdateDownloader(context)
        val old = info("https://example.com/apk", null, 4096L)
        val newer = old.copy(versionName = "2.6.53", tagName = "v2.6.53")
        downloader.targetFile(old).writeBytes(ByteArray(4096))

        assertTrue(downloader.cachedApk(newer) == null)
    }

    @Test
    fun `a truncated download is rejected even without a checksum`() = runBlocking {
        val payload = ByteArray(1024) { 3 }
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(Buffer().write(payload, 0, 500)))
        server.start()
        try {
            val downloader = UpdateDownloader(context)
            val info = info(server.url("/apk").toString(), null, payload.size.toLong())
            var failed = false
            try {
                downloader.download(info) { _, _ -> }
            } catch (e: Exception) {
                failed = true
            }
            assertTrue(failed)
            assertFalse(downloader.targetFile(info).exists())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a checksum mismatch deletes the file and fails`() = runBlocking {
        val payload = ByteArray(1024) { 1 }
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        server.enqueue(MockResponse().setBody("${"0".repeat(64)}  app-arm64-v8a-release.apk\n"))
        server.start()
        try {
            val downloader = UpdateDownloader(context)
            val target = downloader.targetFile(info(server.url("/apk").toString(), null, payload.size.toLong()))
            target.delete()
            var failed = false
            try {
                downloader.download(
                    info(
                        url = server.url("/apk").toString(),
                        shaUrl = server.url("/sums").toString(),
                        size = payload.size.toLong(),
                    ),
                ) { _, _ -> }
            } catch (e: Exception) {
                failed = true
            }
            assertTrue(failed)
            assertFalse(target.exists())
        } finally {
            server.shutdown()
        }
    }
}
