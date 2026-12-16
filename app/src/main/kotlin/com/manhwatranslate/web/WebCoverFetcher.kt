package com.manhwatranslate.web

import android.webkit.CookieManager
import com.manhwatranslate.core.web.WebChapterIndex
import com.manhwatranslate.data.WebChapterStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Fetches and caches the series cover for a translated chapter. The series page carries the
 * portrait cover in its Open Graph image; the chapter page is used as a fallback. Covers are
 * stored beside the chapter pages so the history still has them offline.
 */
class WebCoverFetcher(private val chapterStore: WebChapterStore) {

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MAX_COVER_BYTES = 4 * 1024 * 1024
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /**
     * Ensures [chapterUrl] has a cached cover. Returns true when a cover already exists or was
     * saved, false when every candidate failed. Safe to call from several places at once.
     */
    suspend fun fetch(chapterUrl: String): Boolean = withContext(Dispatchers.IO) {
        val chapter = WebChapterIndex.normalizeUrl(chapterUrl) ?: return@withContext false
        if (!inFlight.add(chapter)) return@withContext false
        try {
            val existing = runCatching { chapterStore.load(chapter) }.getOrNull()
            if (existing?.cover?.isNotBlank() == true && chapterStore.coverFile(existing) != null) {
                return@withContext true
            }
            val series = WebChapterIndex.seriesKey(chapter)
            val pages = if (series != chapter) listOf(series, chapter) else listOf(chapter)
            for (page in pages) {
                val html = fetchText(page, chapter) ?: continue
                val coverUrl = WebChapterIndex.coverUrl(html, page) ?: continue
                val bytes = fetchImage(coverUrl, chapter) ?: continue
                if (chapterStore.putCover(chapter, bytes) != null) return@withContext true
            }
            false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            false
        } finally {
            inFlight.remove(chapter)
        }
    }

    private fun fetchText(url: String, referer: String): String? = runCatching {
        val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Referer", referer)
        cookie?.let { builder.header("Cookie", it) }
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) return@use null
            response.body?.string()
        }
    }.getOrNull()

    private fun fetchImage(url: String, referer: String): ByteArray? {
        for (attempt in 0 until 2) {
            val bytes = runCatching {
                val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
                val builder = Request.Builder()
                    .url(url)
                    .header("User-Agent", if (attempt == 0) USER_AGENT else DESKTOP_USER_AGENT)
                    .header("Accept", "image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8")
                if (attempt == 0) builder.header("Referer", referer)
                cookie?.let { builder.header("Cookie", it) }
                client.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val type = response.header("Content-Type").orEmpty().lowercase()
                    if (type.isNotEmpty() && !type.startsWith("image/")) return@use null
                    val body = response.body?.bytes() ?: return@use null
                    body.takeIf { it.isNotEmpty() && it.size <= MAX_COVER_BYTES }
                }
            }.getOrNull()
            if (bytes != null) return bytes
        }
        return null
    }
}
