package com.manhwatranslate.web

import java.io.File

/**
 * JPEGs the WebView may ask for again, kept on the device's cache directory instead of the heap.
 *
 * A chapter of tall strips is 30–60 MB of JPEG after rendering. Holding those bytes in RAM while
 * the next page is being decoded is what pushed a low-heap phone into the OOM fallback; the file
 * system has the room, and a local read costs a few milliseconds when the WebView requests a page.
 * A write that fails (storage full, cache directory removed) keeps that one page in memory so the
 * reader still shows it instead of a broken image.
 */
internal class PageJpegCache(
    private val directory: File,
    private val limitBytes: Long,
    /** A failed disk write must not turn the whole cache into a 128 MB heap cache. */
    private val memoryLimitBytes: Long = 16L * 1024L * 1024L,
) {

    private data class Entry(
        val file: File?,
        val bytes: ByteArray?,
        val size: Long,
    )

    private val entries = LinkedHashMap<String, Entry>()
    private var storedBytes = 0L
    private var memoryBytes = 0L

    init {
        directory.mkdirs()
    }

    @Synchronized
    fun put(token: String, jpeg: ByteArray) {
        var tempFile: File? = null
        val file = runCatching {
            directory.mkdirs()
            val target = File(directory, token)
            val temp = File(directory, "$token.tmp").also { tempFile = it }
            temp.writeBytes(jpeg)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target
        }.getOrNull()
        if (file == null) tempFile?.delete()
        val entry = if (file != null && file.length() == jpeg.size.toLong()) {
            Entry(file, null, file.length())
        } else {
            file?.delete()
            Entry(null, jpeg, jpeg.size.toLong())
        }
        entries.remove(token)?.let {
            storedBytes -= it.size
            if (it.file == null) memoryBytes -= it.size
            it.file?.delete()
        }
        entries[token] = entry
        storedBytes += entry.size
        if (entry.file == null) memoryBytes += entry.size
        evictOldest()
        evictMemory()
    }

    @Synchronized
    fun get(token: String): ByteArray? {
        val entry = entries[token] ?: return null
        entry.bytes?.let { return it }
        val bytes = runCatching { entry.file?.readBytes() }.getOrNull()
        if (bytes == null) {
            entries.remove(token)
            storedBytes -= entry.size
            if (entry.file == null) memoryBytes -= entry.size
            entry.file?.delete()
        }
        return bytes
    }

    @Synchronized
    fun count(): Int = entries.size

    @Synchronized
    fun clear() {
        entries.values.forEach { it.file?.delete() }
        entries.clear()
        storedBytes = 0
        memoryBytes = 0
        directory.listFiles()?.forEach { it.delete() }
    }

    private fun evictOldest() {
        while (storedBytes > limitBytes && entries.size > 1) {
            val oldest = entries.entries.iterator().next()
            entries.remove(oldest.key)
            storedBytes -= oldest.value.size
            if (oldest.value.file == null) memoryBytes -= oldest.value.size
            oldest.value.file?.delete()
        }
    }

    private fun evictMemory() {
        while (memoryBytes > memoryLimitBytes && entries.size > 1) {
            val oldestMemory = entries.entries.firstOrNull { it.value.file == null } ?: return
            entries.remove(oldestMemory.key)
            storedBytes -= oldestMemory.value.size
            memoryBytes -= oldestMemory.value.size
        }
    }
}
