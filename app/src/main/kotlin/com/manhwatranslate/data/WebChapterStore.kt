package com.manhwatranslate.data

import android.content.Context
import com.manhwatranslate.core.web.WebChapterIndex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/** One translated strip of a web chapter, as it was served to the WebView. */
@Serializable
data class WebChapterPage(
    val index: Int,
    /** The absolute image URL the site served, which is how the page finds it again. */
    val src: String,
    /** File name under the chapter directory; also the URL the local host answers. */
    val token: String,
    val bytes: Long = 0,
)

/** A chapter the reader has translated, kept so it can be reopened without paying again. */
@Serializable
data class WebChapterRecord(
    val url: String,
    val key: String,
    val title: String = "",
    val series: String = "",
    val chapter: String = "",
    val pages: List<WebChapterPage> = emptyList(),
    /** How many strips the chapter had when it was translated, for the progress line. */
    val total: Int = 0,
    val updatedAt: Long = 0,
    val lastReadAt: Long = 0,
    val scrollY: Int = 0,
    /** Backend + target + prompt fingerprint the pages were produced with. */
    val variant: String = "",
    /** File name of the cached series cover under the chapter directory, when there is one. */
    val cover: String = "",
) {
    val translated: Int get() = pages.size
    val displayName: String
        get() = title.ifBlank {
            if (series.isNotBlank() || chapter.isNotBlank()) {
                listOf(series, chapter.takeIf { it.isNotBlank() }?.let { "Chương $it" }.orEmpty())
                    .filter { it.isNotBlank() }
                    .joinToString(" - ")
            } else {
                url
            }
        }
}

/** The saved series cover for this chapter, when it still exists on disk. */
fun WebChapterRecord.coverFile(context: Context): File? = WebChapterStore.coverFile(context, this)

/**
 * The web reader's chapter history and its translated pages on disk.
 *
 * The WebView and its ViewModel die when the reader is left, and Android may then clear the
 * WebView's own cache at any point; a chapter that took minutes to translate would be gone after
 * one trip to the library. Each chapter keeps one directory with a small JSON record and the
 * JPEGs the local host served, keyed by the normalised chapter URL, so returning to it — by the
 * back button inside the reader or by opening it again from the history — restores the finished
 * pages instead of translating them a second time.
 */
class WebChapterStore(context: Context) {

    companion object {
        private const val COVER_DIR = "web-chapters"
        private const val RECORD_FILE = "chapter.json"
        private const val MAX_COVER_BYTES = 4 * 1024 * 1024

        fun coverFile(context: Context, record: WebChapterRecord): File? =
            coverFile(File(File(context.filesDir, COVER_DIR), record.key), record.cover)

        fun coverFile(dir: File, name: String): File? {
            if (name.isBlank() || name.contains('/') || name.contains('\\') || name.contains("..")) return null
            return File(dir, name).takeIf { it.isFile && it.length() > 0 }
        }
    }

    private val root = File(context.filesDir, COVER_DIR).apply { mkdirs() }
    private val sessionFile = File(root, "session.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()

    private val _history = MutableStateFlow(history())

    /** Recent translated chapters, kept current for the home screen. */
    val historyFlow: StateFlow<List<WebChapterRecord>> = _history

    /**
     * The record for [url], whether or not its pages were produced with the current settings.
     *
     * The exact key is tried first. A site that appends a fresh query token to the same chapter,
     * or redirects a link to a canonical form, would otherwise look like a new chapter even
     * though its translated pages are already on disk; the series and chapter number (or, when
     * the chapter lives in the query, the path alone and only if unambiguous) identify it.
     */
    fun load(url: String): WebChapterRecord? {
        val normalized = WebChapterIndex.normalizeUrl(url) ?: return null
        val key = WebChapterIndex.keyOf(normalized)
        readRecord(key)?.let { return it }
        val series = WebChapterIndex.seriesKey(normalized)
        val chapter = WebChapterIndex.chapterNumber(normalized)
        val records = root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .mapNotNull { dir -> readRecord(dir.name) }
        if (chapter != null) {
            records.firstOrNull {
                WebChapterIndex.chapterNumber(it.url) == chapter &&
                    WebChapterIndex.seriesKey(it.url) == series
            }?.let { return it }
        }
        val path = normalized.substringBefore('?').substringBefore('#')
        val byPath = records.filter {
            it.url.substringBefore('?').substringBefore('#') == path
        }
        return byPath.singleOrNull()
    }

    /** The pages that can be reused for [url] under [variant], in index order. */
    fun reusablePages(url: String, variant: String): List<WebChapterPage> {
        val record = load(url) ?: return emptyList()
        if (record.variant != variant) return emptyList()
        return allPages(url)
    }

    /**
     * Every stored page of [url], whatever settings produced it. The reader restores these when
     * the chapter is reopened; the variant is informational (a settings change can leave the old
     * wording, but losing the whole translation is worse than reading it until the user clears).
     */
    fun allPages(url: String): List<WebChapterPage> {
        val record = load(url) ?: return emptyList()
        return record.pages.filter { it.token.isNotBlank() && pageFile(it.token)?.isFile == true }
            .sortedBy { it.index }
    }

    /**
     * Writes one translated page and updates the record. [url] is the chapter the page belongs
     * to; [src] is the absolute image URL the site served. Returns the stable token.
     */
    fun putPage(
        url: String,
        index: Int,
        src: String,
        jpeg: ByteArray,
        total: Int,
        title: String = "",
        series: String = "",
        chapter: String = "",
        variant: String = "",
    ): WebChapterPage? {
        val normalized = WebChapterIndex.normalizeUrl(url) ?: return null
        val key = load(normalized)?.key ?: WebChapterIndex.keyOf(normalized)
        val token = tokenFor(key, index, src)
        val dir = File(root, key).apply { mkdirs() }
        val target = File(dir, token)
        val written = runCatching {
            val temp = File(dir, "$token.tmp")
            temp.writeBytes(jpeg)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target.isFile && target.length() > 0
        }.getOrDefault(false)
        if (!written) return null
        val page = WebChapterPage(index = index, src = src, token = token, bytes = target.length())
        synchronized(lock) {
            val existing = readRecord(key)
            val now = System.currentTimeMillis()
            val pages = (existing?.pages.orEmpty().filterNot { it.index == index } + page)
                .sortedBy { it.index }
            val record = WebChapterRecord(
                url = normalized,
                key = key,
                title = WebChapterIndex.cleanTitle(title, existing?.title.orEmpty()),
                series = series.ifBlank { existing?.series.orEmpty() },
                chapter = chapter.ifBlank { existing?.chapter.orEmpty() },
                pages = pages,
                total = maxOf(total, existing?.total ?: 0, pages.size),
                updatedAt = now,
                lastReadAt = existing?.lastReadAt ?: now,
                scrollY = existing?.scrollY ?: 0,
                variant = variant.ifBlank { existing?.variant.orEmpty() },
                cover = existing?.cover.orEmpty(),
            )
            writeRecord(record)
            // A page on disk is already a resumable session, even if the process dies before the
            // batch finishes.
            writeSession(normalized)
        }
        refreshHistory()
        return page
    }

    /**
     * Caches the series cover beside the chapter's pages so the history keeps showing it after
     * the site is offline or the image cache is cleared. Returns the saved file name.
     */
    fun putCover(url: String, bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > MAX_COVER_BYTES) return null
        val normalized = WebChapterIndex.normalizeUrl(url) ?: return null
        val key = load(normalized)?.key ?: WebChapterIndex.keyOf(normalized)
        val dir = File(root, key).apply { mkdirs() }
        val name = coverName(bytes) ?: return null
        val target = File(dir, name)
        val written = runCatching {
            val temp = File(dir, "$name.tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target.isFile && target.length() > 0
        }.getOrDefault(false)
        if (!written) return null
        synchronized(lock) {
            val existing = readRecord(key)
            val previous = existing?.cover.orEmpty()
            if (previous.isNotBlank() && previous != name) File(dir, previous).delete()
            val now = System.currentTimeMillis()
            val record = (existing ?: WebChapterRecord(url = normalized, key = key, updatedAt = now, lastReadAt = now))
                .copy(cover = name)
            writeRecord(record)
        }
        refreshHistory()
        return name
    }

    /** The cached cover file for [record], or null when it was never saved or was pruned. */
    fun coverFile(record: WebChapterRecord): File? = coverFile(File(root, record.key), record.cover)

    private fun coverName(bytes: ByteArray): String? = when {
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() -> "cover.png"
        bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte() -> "cover.webp"
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "cover.jpg"
        bytes.size >= 6 &&
            bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte() -> "cover.gif"
        else -> null
    }

    /** Saves the page's title and identity once the reader knows them. */
    fun touch(
        url: String,
        title: String = "",
        series: String = "",
        chapter: String = "",
        total: Int = 0,
        variant: String = "",
        read: Boolean = false,
    ) {
        val normalized = WebChapterIndex.normalizeUrl(url) ?: return
        val key = WebChapterIndex.keyOf(normalized)
        synchronized(lock) {
            val existing = readRecord(key)
            val now = System.currentTimeMillis()
            val record = (existing ?: WebChapterRecord(url = normalized, key = key)).copy(
                title = WebChapterIndex.cleanTitle(title, existing?.title.orEmpty()),
                series = series.ifBlank { existing?.series.orEmpty() },
                chapter = chapter.ifBlank { existing?.chapter.orEmpty() },
                total = maxOf(total, existing?.total ?: 0, existing?.pages?.size ?: 0),
                variant = variant.ifBlank { existing?.variant.orEmpty() },
                lastReadAt = if (read) now else existing?.lastReadAt ?: now,
            )
            if (record.pages.isEmpty() && title.isBlank() && series.isBlank()) return
            writeRecord(record)
            if (read) writeSession(normalized)
        }
        refreshHistory()
    }

    fun saveScroll(url: String, scrollY: Int) {
        val normalized = WebChapterIndex.normalizeUrl(url) ?: return
        val key = WebChapterIndex.keyOf(normalized)
        synchronized(lock) {
            val record = readRecord(key) ?: return
            if (record.scrollY == scrollY) return
            writeRecord(record.copy(scrollY = scrollY.coerceAtLeast(0)))
        }
    }

    fun markRead(url: String) {
        val normalized = WebChapterIndex.normalizeUrl(url) ?: return
        val key = WebChapterIndex.keyOf(normalized)
        synchronized(lock) {
            val record = readRecord(key)
            if (record != null) writeRecord(record.copy(lastReadAt = System.currentTimeMillis()))
            writeSession(normalized)
        }
    }

    /** Where the reader should resume when it is opened with no chapter explicitly chosen. */
    fun lastSessionUrl(): String? = runCatching {
        if (!sessionFile.isFile) return@runCatching null
        val url = json.decodeFromString(SessionFile.serializer(), sessionFile.readText()).url
        val normalized = WebChapterIndex.normalizeUrl(url) ?: return@runCatching null
        if (load(normalized) == null) {
            sessionFile.delete()
            return@runCatching null
        }
        normalized
    }.getOrNull()

    fun clearSession() {
        sessionFile.delete()
    }

    /** Recent chapters, newest first, for the home screen's web history. */
    fun history(limit: Int = 20): List<WebChapterRecord> = synchronized(lock) {
        root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .mapNotNull { dir -> readRecord(dir.name) }
            .filter { it.pages.isNotEmpty() }
            .sortedByDescending { it.lastReadAt }
            .take(limit)
    }

    fun delete(url: String) {
        val key = WebChapterIndex.keyOf(url)
        synchronized(lock) {
            File(root, key).deleteRecursively()
            if (lastSessionUrl()?.let { WebChapterIndex.keyOf(it) } == key) clearSession()
        }
        refreshHistory()
    }

    fun clearHistory() {
        synchronized(lock) {
            root.listFiles().orEmpty().filter { it.isDirectory }.forEach { it.deleteRecursively() }
            root.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".tmp") }.forEach { it.delete() }
            sessionFile.delete()
        }
        refreshHistory()
    }

    /** The file behind a token served by the local host, or null when it was pruned. */
    fun pageFile(token: String): File? {
        val key = token.substringBefore('-')
        if (key.length != 32 || key.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        val file = File(File(root, key), token)
        return file.takeIf { it.isFile && it.length() > 0 }
    }

    fun pageBytes(token: String): ByteArray? = runCatching { pageFile(token)?.readBytes() }.getOrNull()

    /** Drops the oldest chapters once the history outgrows [keep] or the disk budget. */
    fun prune(keep: Int = 8, maxBytes: Long = 320L * 1024L * 1024L) {
        synchronized(lock) {
            val chapters = root.listFiles().orEmpty().filter { it.isDirectory }
                .mapNotNull { dir -> readRecord(dir.name)?.let { it to dir } }
                .sortedByDescending { it.first.lastReadAt }
            val lastKey = lastSessionUrl()?.let { load(it)?.key ?: WebChapterIndex.keyOf(it) }
            var total = chapters.sumOf { (_, dir) -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
            val removed = HashSet<String>()
            for ((index, entry) in chapters.withIndex()) {
                if (total <= maxBytes && index < keep) continue
                if (entry.first.key == lastKey) continue
                val size = entry.second.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                entry.second.deleteRecursively()
                total -= size
                removed += entry.first.key
            }
            if (removed.isNotEmpty()) {
                val session = lastSessionUrl()
                if (session == null || WebChapterIndex.keyOf(session) in removed) clearSession()
                refreshHistory()
            }
        }
    }

    private fun refreshHistory() {
        _history.value = history()
    }

    private fun writeSession(url: String) {
        runCatching {
            val temp = File(root, "session.json.tmp")
            temp.writeText(json.encodeToString(SessionFile.serializer(), SessionFile(url)))
            if (!temp.renameTo(sessionFile)) {
                temp.copyTo(sessionFile, overwrite = true)
                temp.delete()
            }
        }
    }

    private fun storedKeys(): Set<String> = root.listFiles().orEmpty()
        .filter { it.isDirectory }
        .map { it.name }
        .toSet()

    private fun readRecord(key: String): WebChapterRecord? = runCatching {
        val file = File(File(root, key), RECORD_FILE)
        if (!file.isFile) return@runCatching null
        json.decodeFromString(WebChapterRecord.serializer(), file.readText())
    }.getOrNull()

    private fun writeRecord(record: WebChapterRecord) {
        runCatching {
            val dir = File(root, record.key).apply { mkdirs() }
            val target = File(dir, RECORD_FILE)
            val temp = File(dir, "$RECORD_FILE.tmp")
            temp.writeText(json.encodeToString(WebChapterRecord.serializer(), record))
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }
    }

    private fun tokenFor(key: String, index: Int, src: String): String =
        "$key-$index-${sha1(src).take(10)}.jpg"

    private fun sha1(text: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }

    @Serializable
    private data class SessionFile(val url: String)
}
